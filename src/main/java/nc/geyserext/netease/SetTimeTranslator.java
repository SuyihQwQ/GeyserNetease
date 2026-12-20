/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease;

import org.cloudburstmc.protocol.bedrock.packet.SetTimePacket;
import org.geysermc.geyser.session.GeyserSession;
import org.geysermc.geyser.translator.protocol.PacketTranslator;
import org.geysermc.mcprotocollib.protocol.packet.ingame.clientbound.level.ClientboundSetTimePacket;

import java.lang.reflect.Method;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 昼夜同步修正。
 *
 * <p>Geyser 原版只认 {@code clockUpdates} 里当前维度默认时钟的 totalTicks；部分服务端
 * 这一项缺失时客户端会一直停在原来的时间，所以这里保留“读时钟表，读不到就用 dayTime 兜底”。</p>
 *
 * <p>注意 {@code gameTime} 是“世界总游戏刻”，{@code /time set} 改的是**昼夜时钟**
 * （dayTime），并不会改变 gameTime。所以兜底顺序是：时钟表 → 服务端世界的 dayTime →
 * 最后才用 gameTime。</p>
 *
 * <p>编译期 Geyser core / mcprotocollib 比线上版本旧（{@code ClientboundSetTimePacket}
 * 还没有 clockUpdates，{@code GeyserSession} 也没有时间相关方法），因此这些调用全部走反射，
 * 句柄只在启动时解析一次并缓存：SetTime 会周期性下发，不能每个包都做类查找。</p>
 *
 * <p>能拿到内部方法时优先更新 Geyser 的时钟状态（它会自己发出 SetTime）；
 * 拿不到时直接发一个 SetTimePacket，保证旧运行时也能用。</p>
 */
public final class SetTimeTranslator extends PacketTranslator<ClientboundSetTimePacket> {

    /** Bedrock 一天的长度；与 GeyserSession#synchronizeTime 保持一致。 */
    private static final long BEDROCK_DAY_TICKS = 192000L;

    /** 时钟表只在第一条 SetTime 时打印一次，便于现场确认服务端到底发了什么。 */
    private static final AtomicBoolean CLOCK_LOGGED = new AtomicBoolean();

    /** 运行时才能解析的反射句柄，解析一次后复用；解析失败缓存为 null。 */
    private static final class Reflect {
        static final Method CLOCK_UPDATES = method(ClientboundSetTimePacket.class, "getClockUpdates");
        static final Method DIMENSION_TYPE = method(GeyserSession.class, "getDimensionType");
        static final Method SET_GAME_TICKS = method(GeyserSession.class, "setGameTicks", long.class);
        static final Method SET_TIME_TICKS = method(GeyserSession.class, "setTimeTicks", long.class, float.class);
        static final Method SET_CLOCK_RATE = method(GeyserSession.class, "setClockRate", float.class);
        static final Object WORLD_CLOCK = worldClock();
        static final Method JAVA_REGISTRIES = method(GeyserSession.class, "javaRegistries");
        static final Method CLOCK_ID = clockId(WORLD_CLOCK);
        static final Method BUKKIT_GET_WORLDS = bukkitGetWorlds();

        static Method method(Class<?> owner, String name, Class<?>... parameterTypes) {
            try {
                return owner.getMethod(name, parameterTypes);
            } catch (Throwable e) {
                return null;
            }
        }

        static Object worldClock() {
            try {
                // Geyser 2.12.2 的实际包名是 org.geysermc.geyser.registry.java.JavaRegistries
                Class<?> registries = Class.forName("org.geysermc.geyser.registry.java.JavaRegistries");
                return registries.getField("WORLD_CLOCK").get(null);
            } catch (Throwable e) {
                return null;
            }
        }

        /** JavaRegistryKey#getIdOrThrow(JavaRegistryProvider, Key)：取当前维度默认时钟的 id。 */
        static Method clockId(Object worldClock) {
            if (worldClock == null) return null;
            for (Method candidate : worldClock.getClass().getMethods()) {
                Class<?>[] parameters = candidate.getParameterTypes();
                if (candidate.getName().equals("getIdOrThrow") && parameters.length == 2
                        && parameters[1] == net.kyori.adventure.key.Key.class) {
                    return candidate;
                }
            }
            return null;
        }

        static Method bukkitGetWorlds() {
            try {
                return Class.forName("org.bukkit.Bukkit").getMethod("getWorlds");
            } catch (Throwable e) {
                return null;
            }
        }
    }

    /** 运行时类 → 方法；按类缓存，避免每包查找。找不到的类单独记入 MISSING 集合。 */
    private static final Map<Class<?>, Method> DEFAULT_CLOCK = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Method> TOTAL_TICKS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Method> PARTIAL_TICK = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Method> CLOCK_RATE = new ConcurrentHashMap<>();
    private static final Set<String> MISSING = ConcurrentHashMap.newKeySet();

    /** Bukkit 第一个世界及其 getTime()，解析后复用（世界对象一般不会变）。 */
    private static volatile Object bukkitWorld;
    private static volatile Method bukkitGetTime;

    @Override
    public void translate(GeyserSession session, ClientboundSetTimePacket packet) {
        Map<?, ?> updates = clockUpdates(packet);
        if (CLOCK_LOGGED.compareAndSet(false, true)) {
            NeteaseExtension.debug("[GeyserNetease] SetTime: gameTime=" + packet.getGameTime()
                + "，clocks=" + updates);
        }

        long gameTime = packet.getGameTime();
        Object state = updates == null || updates.isEmpty() ? null : clockState(session, updates);
        if (state != null) {
            long totalTicks = number(state, TOTAL_TICKS, "totalTicks", gameTime);
            float partialTick = (float) number(state, PARTIAL_TICK, "partialTick", 0L);
            float rate = (float) number(state, CLOCK_RATE, "rate", 1L);
            if (applyClock(session, gameTime, totalTicks, partialTick, rate)) return;
            sendTimePacket(session, totalTicks);
            return;
        }

        // 没有时钟表：dayTime 才是 /time set 的结果；非 Bukkit 平台读不到时只更新 gameTime，
        // 不要把 dayTime 覆盖成 gameTime（否则 /time set 会被总游戏刻冲掉）。
        long ticks = bukkitDayTime();
        if (ticks < 0) {
            if (Reflect.SET_GAME_TICKS != null) {
                try {
                    Reflect.SET_GAME_TICKS.invoke(session, gameTime);
                } catch (Throwable ignored) {}
            }
            return;
        }
        if (applyClock(session, gameTime, ticks, 0.0F, null)) return;
        sendTimePacket(session, ticks);
    }

    /**
     * 更新 Geyser 自己的时钟状态（它会立刻同步一次 SetTime，并让内部时间继续走）。
     *
     * @return 是否成功通过内部方法同步；false 表示运行时没有这些方法，需要手动发包。
     */
    private static boolean applyClock(GeyserSession session, long gameTime, long ticks,
                                      float partialTick, Float rate) {
        Method setTimeTicks = Reflect.SET_TIME_TICKS;
        if (setTimeTicks == null) return false;
        try {
            if (Reflect.SET_GAME_TICKS != null) {
                Reflect.SET_GAME_TICKS.invoke(session, gameTime);
            }
            setTimeTicks.invoke(session, ticks, partialTick);
            if (rate != null && Reflect.SET_CLOCK_RATE != null) {
                Reflect.SET_CLOCK_RATE.invoke(session, rate);
            }
            return true;
        } catch (Throwable e) {
            return false;
        }
    }

    private static void sendTimePacket(GeyserSession session, long ticks) {
        SetTimePacket setTime = new SetTimePacket();
        setTime.setTime((int) (Math.abs(ticks) % BEDROCK_DAY_TICKS));
        session.sendUpstreamPacket(setTime);
    }

    /** 运行时才存在的方法；旧版 mcprotocollib 返回 null。 */
    @SuppressWarnings("unchecked")
    private static Map<?, ?> clockUpdates(ClientboundSetTimePacket packet) {
        Method method = Reflect.CLOCK_UPDATES;
        if (method == null) return null;
        try {
            Object value = method.invoke(packet);
            return value instanceof Map<?, ?> map ? map : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 取当前维度默认时钟在本次更新里的状态；取不到返回 null。 */
    private static Object clockState(GeyserSession session, Map<?, ?> updates) {
        try {
            Method dimensionType = Reflect.DIMENSION_TYPE;
            Object dimension = dimensionType != null ? dimensionType.invoke(session) : null;
            if (dimension == null) return null;
            Method defaultClock = cached(dimension.getClass(), DEFAULT_CLOCK, "defaultClock");
            Object clockKey = defaultClock != null ? defaultClock.invoke(dimension) : null;
            if (clockKey == null || Reflect.WORLD_CLOCK == null || Reflect.CLOCK_ID == null
                    || Reflect.JAVA_REGISTRIES == null) {
                return singleState(updates);
            }
            Object provider = Reflect.JAVA_REGISTRIES.invoke(session);
            Object id = Reflect.CLOCK_ID.invoke(Reflect.WORLD_CLOCK, provider, clockKey);
            if (id instanceof Integer clockId) {
                Object state = updates.get(clockId);
                if (state != null) return state;
            }
        } catch (Throwable ignored) {
            // 反射失败就退回下面的通用选择。
        }
        return singleState(updates);
    }

    /** 主世界时钟一般是 id 0；再退一步：只有一个时钟时就取它。 */
    private static Object singleState(Map<?, ?> updates) {
        Object state = updates.get(0);
        if (state == null && updates.size() == 1) {
            state = updates.values().iterator().next();
        }
        return state;
    }

    private static long number(Object state, Map<Class<?>, Method> cache, String name, long fallback) {
        Method method = cached(state.getClass(), cache, name);
        if (method == null) return fallback;
        try {
            Object value = method.invoke(state);
            return value instanceof Number n ? n.longValue() : fallback;
        } catch (Throwable e) {
            return fallback;
        }
    }

    private static Method cached(Class<?> type, Map<Class<?>, Method> cache, String name) {
        Method method = cache.get(type);
        if (method != null || MISSING.contains(missingKey(type, name))) return method;
        try {
            method = type.getMethod(name);
        } catch (Throwable e) {
            MISSING.add(missingKey(type, name));
            return null;
        }
        cache.put(type, method);
        return method;
    }

    /** 用方法名区分同一个类里查不到的不同方法。 */
    private static String missingKey(Class<?> type, String name) {
        return type.getName() + '#' + name;
    }

    /**
     * Spigot/Paper 上的兜底：直接读第一个世界的 dayTime（0..23999）。
     * {@code /time set} 改的就是它；非 Bukkit 平台（Standalone/Velocity）读不到则返回 -1。
     */
    private static long bukkitDayTime() {
        Method getWorlds = Reflect.BUKKIT_GET_WORLDS;
        if (getWorlds == null) return -1;

        Object world = bukkitWorld;
        Method getTime = bukkitGetTime;
        try {
            if (world == null || getTime == null) {
                Object worlds = getWorlds.invoke(null);
                if (!(worlds instanceof List<?> list) || list.isEmpty()) return -1;
                world = list.get(0);
                getTime = world.getClass().getMethod("getTime");
                // 先写 getTime 再写 world，读方看到 world 时句柄一定已就绪。
                bukkitGetTime = getTime;
                bukkitWorld = world;
            }
            Object time = getTime.invoke(world);
            if (time instanceof Number n) return n.longValue();
        } catch (Throwable e) {
            // 世界对象失效（reload/卸载）时清空缓存，下个包重新解析。
            bukkitWorld = null;
            bukkitGetTime = null;
        }
        return -1;
    }
}
