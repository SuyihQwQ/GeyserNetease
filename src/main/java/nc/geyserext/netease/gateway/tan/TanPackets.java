/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.tan;

import java.util.ArrayList;
import java.util.List;

/**
 * Tan 房间/中转协议数据包编解码（与 Go nemc-tan-lobby-solver 线格式一致）。
 */
public final class TanPackets {
    public static final int ID_LOGIN_REQUEST = 0;
    public static final int ID_LOGIN_RESPONSE = 0;
    public static final int ID_CREATE_ROOM_REQUEST = 1;
    public static final int ID_CREATE_ROOM_RESPONSE = 1;
    public static final int ID_ENTER_ROOM_RESPONSE = 3;
    public static final int ID_NEW_GUEST_RESPONSE = 4;
    public static final int ID_LEAVE_ROOM_RESPONSE = 5;
    public static final int ID_KICK_OUT_RESPONSE = 6;
    public static final int ID_NOTIFY_SERVER_READY = 7;

    private TanPackets() {}

    public record LoginRequest(long playerId, byte[] rand, byte[] aesRand, String playerName) {
        public byte[] encode() {
            TanCodec.Writer w = new TanCodec.Writer();
            w.u16(ID_LOGIN_REQUEST);
            w.u32(playerId);
            w.bytes(rand);
            w.bytes(aesRand);
            w.u8String(playerName);
            return w.toByteArray();
        }
    }

    public record LoginResponse(int errorCode) {}

    public record CreateRoomRequest(int capacity, int privacy, String name, TanCodec.RoomTips tips,
                                    long minLevel, boolean pvp, long teamId, long playerAuth,
                                    String password, String slogan, long mapId,
                                    boolean enableWebRtc, int ownerPing, int perfLv,
                                    String netherNetId, String serverAddress) {
        public byte[] encode() {
            TanCodec.Writer w = new TanCodec.Writer();
            w.u16(ID_CREATE_ROOM_REQUEST);
            w.u8(capacity);
            w.u8(privacy);
            w.utf(name);
            w.roomTips(tips);
            w.u8(0); // ItemIDs: uint8 length + uint64 each
            w.u32(minLevel);
            w.bool(pvp);
            w.u64(teamId);
            w.u32(playerAuth);
            w.utf(password);
            w.utf(slogan);
            w.u64(mapId);
            w.bool(enableWebRtc);
            w.u8(ownerPing);
            w.u8(perfLv);
            // 真实客户端在标准字段后追加 NetherNetID 与 ServerAddress
            w.utf(netherNetId);
            w.utf(serverAddress);
            return w.toByteArray();
        }
    }

    public record CreateRoomResponse(int errorCode, long roomId) {}

    /** 群聊/中转服务端下发的进房响应（服务器端 → 客户端）。 */
    public record EnterRoomResponse(int errorCode, List<Long> playerIds, List<Long> itemIds) {}

    public record NewGuestResponse(int errorCode, List<Long> playerIds) {}

    /** 玩家离开房间通知（TanLeaveRoomResponse）：playerId 为离开的玩家。 */
    public record LeaveRoomResponse(long playerId) {}

    /** 被踢出房间通知（TanKickOutResponse），无字段。 */
    public record KickOutResponse() {}

    /** 当前版本不认识的服务端包：不抛异常，交给调用方忽略/记录。 */
    public record UnknownServerPacket(int id, int payloadBytes) {}

    public record NotifyServerReady(String serverAddress, String serverRaknetGuid,
                                    String rtcRoomId, String netherNetId,
                                    boolean webRtcCompressEnabled) {
        public byte[] encode() {
            TanCodec.Writer w = new TanCodec.Writer();
            w.u16(ID_NOTIFY_SERVER_READY);
            w.utf(serverAddress);
            w.utf(serverRaknetGuid);
            w.utf(rtcRoomId);
            w.utf(netherNetId);
            w.bool(webRtcCompressEnabled);
            return w.toByteArray();
        }
    }

    public static Object decodeServerPacket(byte[] data) {
        TanCodec.Reader r = new TanCodec.Reader(data);
        int id = r.u16();
        return switch (id) {
            case ID_LOGIN_RESPONSE -> new LoginResponse(r.i8());
            case ID_CREATE_ROOM_RESPONSE -> {
                int error = r.i8();
                yield new CreateRoomResponse(error, error == 0 ? r.u32() : 0);
            }
            case ID_ENTER_ROOM_RESPONSE -> {
                int error = r.i8();
                if (error != 0) yield new EnterRoomResponse(error, List.of(), List.of());
                int count = r.u8();
                List<Long> ids = new ArrayList<>(count);
                for (int i = 0; i < count; i++) ids.add(r.u32());
                int itemCount = r.u8();
                List<Long> itemIds = new ArrayList<>(itemCount);
                for (int i = 0; i < itemCount; i++) itemIds.add(r.u64());
                yield new EnterRoomResponse(error, List.copyOf(ids), List.copyOf(itemIds));
            }
            case ID_NEW_GUEST_RESPONSE -> {
                int error = r.i8();
                if (error != 0) yield new NewGuestResponse(error, List.of());
                int count = r.u8();
                List<Long> ids = new ArrayList<>(count);
                for (int i = 0; i < count; i++) ids.add(r.u32());
                yield new NewGuestResponse(error, List.copyOf(ids));
            }
            case ID_LEAVE_ROOM_RESPONSE -> new LeaveRoomResponse(r.u32());
            case ID_KICK_OUT_RESPONSE -> new KickOutResponse();
            case ID_NOTIFY_SERVER_READY -> new NotifyServerReady(
                r.utf(), r.utf(), r.utf(), r.utf(), r.bool());
            default -> new UnknownServerPacket(id, r.remaining());
        };
    }
}
