package nc.geyserext.netease.gateway;

import com.fasterxml.jackson.databind.ObjectMapper;
import nc.geyserext.netease.config.GatewayQqBotConfig;

import java.util.List;

/**
 * 无 JUnit 依赖的 QQ 机器人自检：模板占位符、@所有人 过滤与房间快照。
 */
public final class QqBotSelfTest {
    private static int checks;

    public static void main(String[] args) {
        GatewayRoomState state = new GatewayRoomState(
            "account-1", 952597L, "来和我一起玩吧！", "direct.example.com:19133",
            "9372982035170577749", "alive", 2, "2026-12-19T14:06:02Z");

        String out = GatewayQqBotService.formatTemplate(
            "【GeyserNetEase】{account} 房间号：{room_id}（{room_name}） 目标：{target} "
                + "host={host_nether_id} status={status} rec={recreations} at={updated_at}", state);
        check(out.contains("account-1") && out.contains("952597") && out.contains("来和我一起玩吧！")
            && out.contains("direct.example.com:19133") && out.contains("9372982035170577749")
            && out.contains("alive") && out.contains("2") && out.contains("2026-12-19T14:06:02Z"),
            "template placeholders");

        check(GatewayQqBotService.isAtAllMention("@所有人 房间号是多少"), "@所有人 detected");
        check(GatewayQqBotService.isAtAllMention("@全体成员"), "@全体成员 detected");
        check(GatewayQqBotService.isAtAllMention("hi @everyone"), "@everyone detected");
        check(GatewayQqBotService.isAtAllMention("<@everyone>"), "<@everyone> detected");
        check(!GatewayQqBotService.isAtAllMention("房间号有多少"), "normal text not at-all");
        check(!GatewayQqBotService.isAtAllMention("@机器人 房间号"), "at-bot text not at-all");
        check(!GatewayQqBotService.isAtAllMention(""), "empty text not at-all");

        GatewayRoomState state2 = new GatewayRoomState(
            "account-2", 952600L, "来和我一起玩吧！", "direct.example.com:19133",
            "9372982035170577749", "alive", 0, "2026-12-19T14:06:02Z");
        GatewayRoomState dead = new GatewayRoomState(
            "account-3", 0L, "来和我一起玩吧！", "direct.example.com:19133",
            "1", "dead", 1, "2026-12-19T14:06:02Z");
        String reply = GatewayQqBotService.buildRoomReply(List.of(state, state2, dead));
        check(reply.equals("当前可用房间\naccount-1: 952597\naccount-2: 952600"),
            "markdown reply multi-account: " + reply);
        check(GatewayQqBotService.buildRoomReply(List.of()).equals("当前可用房间\n暂无"),
            "markdown reply empty");

        String labelled = GatewayQqBotService.formatTemplate(
            "【GeyserNetEase】{account} {event_label}：{old_room_id}→{room_id}",
            state2, GatewayRoomEvent.ROOM_CHANGED, state);
        check(labelled.contains("房间号已变更") && labelled.contains("952597→952600"), "event label and old room id");

        GatewayQqBotConfig cfg = new GatewayQqBotConfig();
        GatewayQqBotService svc = new GatewayQqBotService(cfg, new ObjectMapper(), List::of);
        check(svc.isAnnounceEvent(GatewayRoomEvent.ROOM_ALIVE), "default announce room_alive");
        check(svc.isAnnounceEvent(GatewayRoomEvent.ROOM_DEAD), "default announce room_dead");
        check(svc.isAnnounceEvent(GatewayRoomEvent.ROOM_RECOVERED), "default announce room_recovered");
        check(svc.isAnnounceEvent(GatewayRoomEvent.ROOM_CLOSED), "default announce room_closed (reload/shutdown)");
        cfg.announceEvents = List.of("room_dead");
        check(svc.isAnnounceEvent(GatewayRoomEvent.ROOM_CLOSED), "old config without room_closed still notifies via announce-room-closed");
        cfg.announceRoomClosed = false;
        check(!svc.isAnnounceEvent(GatewayRoomEvent.ROOM_CLOSED), "announce-room-closed=false disables room_closed");
        check(!svc.isAnnounceEvent(GatewayRoomEvent.ROOM_UPDATE), "never announce room_update");
        cfg.announceEvents = List.of("room_dead");
        check(svc.isAnnounceEvent(GatewayRoomEvent.ROOM_DEAD) && !svc.isAnnounceEvent(GatewayRoomEvent.ROOM_ALIVE),
            "custom announce-events filter");
        svc.stop();

        GatewayRoomState deadState = new GatewayRoomState("a", 0, "n", "t", "h", "dead", 0, "");
        GatewayRoomState recovered = new GatewayRoomState("a", 952600L, "n", "t", "h", "alive", 1, "");
        check(NeteaseGatewayManager.classifyEvent(null, state) == GatewayRoomEvent.ROOM_ALIVE, "classify first alive");
        check(NeteaseGatewayManager.classifyEvent(state, state2) == GatewayRoomEvent.ROOM_CHANGED, "classify changed");
        check(NeteaseGatewayManager.classifyEvent(state, deadState) == GatewayRoomEvent.ROOM_DEAD, "classify dead");
        check(NeteaseGatewayManager.classifyEvent(deadState, recovered) == GatewayRoomEvent.ROOM_RECREATED, "classify recreated");
        check(NeteaseGatewayManager.classifyEvent(state, state) == GatewayRoomEvent.ROOM_UPDATE, "classify update");

        try {
            ObjectMapper m = new ObjectMapper();
            check(GatewayQqBotService.isAtAllEvent(m.readTree(
                "{\"content\":\"x\",\"mentions\":[{\"scope\":\"all\"}]}")), "mentions scope all detected");
            check(!GatewayQqBotService.isAtAllEvent(m.readTree(
                "{\"content\":\"x\",\"mentions\":[{\"scope\":\"single\"}]}")), "mentions single not at-all");
            check(!GatewayQqBotService.isAtAllEvent(m.readTree(
                "{\"content\":\"x\",\"mentions\":[]}")), "empty mentions not at-all");
        } catch (Exception e) {
            throw new AssertionError(e);
        }

        System.out.println("QqBotSelfTest OK (" + checks + " checks)");
    }

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) throw new AssertionError("FAILED: " + name);
    }
}
