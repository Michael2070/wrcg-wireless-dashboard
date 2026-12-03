package com.pacenote.wrcgdash;

final class PairingInvite {
    final String wsUrl;
    final String pairId;
    final String pairingKey;
    final String serverId;
    final String serverName;

    PairingInvite(
        String wsUrl,
        String pairId,
        String pairingKey,
        String serverId,
        String serverName
    ) {
        this.wsUrl = wsUrl;
        this.pairId = pairId;
        this.pairingKey = pairingKey;
        this.serverId = serverId;
        this.serverName = serverName;
    }
}
