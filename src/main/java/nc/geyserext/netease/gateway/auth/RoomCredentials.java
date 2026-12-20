/*
 * Copyright (c) 2026 EiluDick/ZDarkZ
 * Released under the MIT License.
 */

package nc.geyserext.netease.gateway.auth;

/**
 * 开房凭据：Tan RakNet 登录、加密密钥、信令地址与票据。
 */
public record RoomCredentials(
    long userUniqueId,
    String userPlayerName,
    String raknetServerAddress,
    byte[] raknetRand,
    byte[] raknetAesRand,
    byte[] encryptKeyBytes,
    byte[] decryptKeyBytes,
    String signalingServerAddress,
    byte[] signalingSeed,
    byte[] signalingTicket
) {}
