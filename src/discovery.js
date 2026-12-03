"use strict";

const crypto = require("node:crypto");
const dgram = require("node:dgram");
const {
  DISCOVERY_GROUP,
  DISCOVERY_PORT,
  DISCOVERY_PROTOCOL
} = require("./security");

function startDiscoveryAnnouncer(options) {
  const socket = dgram.createSocket({ type: "udp4", reuseAddr: true });
  let timer = null;
  let closed = false;

  socket.on("error", (error) => {
    if (!closed) console.warn(`[discovery] ${error.message}`);
  });

  socket.bind(0, "0.0.0.0", () => {
    try {
      socket.setMulticastTTL(1);
      socket.setMulticastLoopback(false);
    } catch {
      // Some virtual adapters reject multicast settings.
    }
    timer = setInterval(broadcast, 1000);
    timer.unref();
    broadcast();
  });

  function broadcast() {
    if (closed || !options.security) return;
    const port = options.port();
    if (!port) return;
    const endpoints = options.endpoints()
      .filter((entry) => entry.score < 500 && entry.address !== "127.0.0.1");
    for (const endpoint of endpoints) {
      const fields = {
        version: 2,
        serverId: options.security.serverId,
        address: endpoint.address,
        port,
        nonce: crypto.randomBytes(12).toString("base64url"),
        timestamp: Date.now()
      };
      const packet = Buffer.from(JSON.stringify({
        type: DISCOVERY_PROTOCOL,
        ...fields,
        publicKey: options.security.publicKey,
        signature: options.security.signDiscovery(fields)
      }), "utf8");
      try {
        socket.setMulticastInterface(endpoint.address);
      } catch {
        // Continue with the default interface for this endpoint.
      }
      socket.send(packet, DISCOVERY_PORT, DISCOVERY_GROUP, () => {});
      const broadcastAddress = broadcastFor(endpoint.address, endpoint.netmask);
      if (broadcastAddress) {
        socket.send(packet, DISCOVERY_PORT, broadcastAddress, () => {});
      }
    }
    for (const target of options.targets()) {
      const packet = Buffer.from(JSON.stringify({
        type: DISCOVERY_PROTOCOL,
        version: 2,
        serverId: options.security.serverId,
        address: options.securityPrimaryAddress(),
        port,
        nonce: crypto.randomBytes(12).toString("base64url"),
        timestamp: Date.now(),
        publicKey: options.security.publicKey,
        signature: ""
      }), "utf8");
      try {
        const fields = JSON.parse(packet.toString("utf8"));
        fields.signature = options.security.signDiscovery(fields);
        socket.send(Buffer.from(JSON.stringify(fields), "utf8"), DISCOVERY_PORT, target, () => {});
      } catch {
        // Ignore a stale address and continue with the other discovery paths.
      }
    }
  }

  return {
    close() {
      closed = true;
      if (timer) clearInterval(timer);
      try {
        socket.close();
      } catch {
        // Already closed.
      }
    }
  };
}

function broadcastFor(address, netmask) {
  if (!netmask || netmask === "255.255.255.255") return null;
  const ip = ipv4ToInt(address);
  const mask = ipv4ToInt(netmask);
  if (ip === null || mask === null) return null;
  return intToIpv4((ip | (~mask >>> 0)) >>> 0);
}

function ipv4ToInt(value) {
  const parts = String(value || "").split(".").map(Number);
  if (parts.length !== 4 || parts.some((part) => !Number.isInteger(part) || part < 0 || part > 255)) {
    return null;
  }
  return ((parts[0] << 24) | (parts[1] << 16) | (parts[2] << 8) | parts[3]) >>> 0;
}

function intToIpv4(value) {
  return [
    value >>> 24,
    (value >>> 16) & 0xff,
    (value >>> 8) & 0xff,
    value & 0xff
  ].join(".");
}

module.exports = { startDiscoveryAnnouncer };
