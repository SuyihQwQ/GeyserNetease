/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.util;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;

/**
 * 扩展共用的延迟任务调度器。
 *
 * <p>重生同步、旁观者自动重生、保活兜底、冷却条收尾都需要“延迟一会儿再做”，
 * 但它们原来各自 {@code newSingleThreadScheduledExecutor}，一个扩展里挂 3 个常驻线程。
 * 任务都是毫秒级轻量操作，共用一条守护线程即可，线程数降到 1，也不会阻止 JVM 退出。</p>
 */
public final class NeteaseTimers {
    private static final ScheduledExecutorService TIMER = Executors.newSingleThreadScheduledExecutor(
        new ThreadFactory() {
            @Override
            public Thread newThread(Runnable task) {
                Thread thread = new Thread(task, "geyser-netease-timer");
                thread.setDaemon(true);
                return thread;
            }
        });

    private NeteaseTimers() {}

    /** 延迟执行一次。 */
    public static ScheduledFuture<?> schedule(Runnable task, long delayMillis) {
        return TIMER.schedule(task, delayMillis, TimeUnit.MILLISECONDS);
    }

    /** 延迟执行；任务内部抛出的异常只记录，不影响后续任务。 */
    public static ScheduledFuture<?> scheduleQuietly(Runnable task, long delayMillis) {
        return TIMER.schedule(() -> {
            try {
                task.run();
            } catch (Throwable ignored) {
                // 定时任务里的异常不能让调度线程退出。
            }
        }, delayMillis, TimeUnit.MILLISECONDS);
    }
}
