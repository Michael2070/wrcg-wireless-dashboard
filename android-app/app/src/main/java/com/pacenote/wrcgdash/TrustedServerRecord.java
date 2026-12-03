package com.pacenote.wrcgdash;

final class TrustedServerRecord {
    final String serverId;
    final String serverName;
    final String wsUrl;
    final String serverPublicKey;
    final String deviceSecret;
    long lastConnectedAt;

    TrustedServerRecord(
        String serverId,
        String serverName,
        String wsUrl,
        String serverPublicKey,
        String deviceSecret,
        long lastConnectedAt
    ) {
        this.serverId = serverId;
        this.serverName = serverName;
        this.wsUrl = wsUrl;
        this.serverPublicKey = serverPublicKey;
        this.deviceSecret = deviceSecret;
        this.lastConnectedAt = lastConnectedAt;
    }

    TrustedServerRecord withEndpoint(String endpoint) {
        return new TrustedServerRecord(
            serverId,
            serverName,
            endpoint,
            serverPublicKey,
            deviceSecret,
            lastConnectedAt
        );
    }
}
