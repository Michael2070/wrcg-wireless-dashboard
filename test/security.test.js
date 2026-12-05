"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const crypto = require("node:crypto");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { once } = require("node:events");
const {
  SecurityManager,
  deriveSessionKey,
  hmacBase64Url
} = require("../src/security");
const { createDashboardServer } = require("../src/server");

test("pairing creates an encrypted per-device credential and trusted reconnect", () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "wrcg-security-"));
  try {
    const manager = new SecurityManager({ dataDirectory: directory });
    const pairing = manager.publicPairingInfo();
    const pairingKey = manager.pairing.current().pairingKey;
    const pairId = manager.pairing.current().pairId;
    const clientKeys = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
    const clientPublicKey = clientKeys.publicKey.export({ format: "der", type: "spki" })
      .toString("base64url");
    const clientNonce = crypto.randomBytes(16).toString("base64url");
    const messages = [];
    const client = {
      remoteAddress: "192.168.1.50",
      sendJson(value) { messages.push(value); },
      close() {}
    };

    manager.beginAuthentication(client, {
      mode: "pair",
      pairId,
      deviceId: "android-device-1234",
      deviceName: "测试手机",
      clientNonce,
      clientPublicKey
    });
    const challenge = messages.shift();
    assert.equal(challenge.type, "auth-challenge");
    const transcript = buildTranscript({
      mode: "pair",
      pairId,
      serverId: manager.serverId,
      deviceId: "android-device-1234",
      clientNonce,
      serverNonce: challenge.serverNonce,
      clientPublicKey,
      serverPublicKey: challenge.serverPublicKey
    });
    assert.equal(
      challenge.proof,
      hmacBase64Url(pairingKey, `server|${transcript}`)
    );

    manager.handleAuthenticationProof(client, {
      challengeId: challenge.challengeId,
      proof: hmacBase64Url(pairingKey, `client|${transcript}`)
    });
    const authOk = messages.shift();
    assert.equal(authOk.type, "auth-ok");
    assert.equal(authOk.authMode, "paired");
    assert.ok(authOk.protected);

    const sharedSecret = crypto.diffieHellman({
      privateKey: clientKeys.privateKey,
      publicKey: crypto.createPublicKey({
        key: Buffer.from(challenge.serverPublicKey, "base64url"),
        format: "der",
        type: "spki"
      })
    });
    const sessionKey = deriveSessionKey(sharedSecret, transcript);
    const protectedPayload = JSON.parse(decryptAesGcm(
      sessionKey,
      Buffer.from(`auth-ok|${challenge.challengeId}`),
      Buffer.from(authOk.protected.iv, "base64url"),
      Buffer.from(authOk.protected.ciphertext, "base64url")
    ).toString("utf8"));
    assert.equal(protectedPayload.serverId, manager.serverId);
    assert.equal(Buffer.from(protectedPayload.deviceSecret, "base64url").length, 32);
    assert.equal(manager.publicDevices().length, 1);
    assert.notEqual(manager.pairing.current().pairId, pairId);

    const encryptedFrame = manager.encryptForClient(client, {
      type: "telemetry",
      frame: { speedKph: 88 }
    });
    assert.equal(encryptedFrame[0], 2);
    const sequence = encryptedFrame.readBigUInt64BE(1);
    const decryptedFrame = JSON.parse(decryptAesGcm(
      sessionKey,
      Buffer.concat([Buffer.from([2]), encryptedFrame.subarray(1, 9)]),
      encryptedFrame.subarray(9, 21),
      encryptedFrame.subarray(21)
    ).toString("utf8"));
    assert.equal(sequence, 1n);
    assert.equal(decryptedFrame.frame.speedKph, 88);

    const trustedMessages = [];
    const trustedClient = {
      remoteAddress: "192.168.1.50",
      sendJson(value) { trustedMessages.push(value); },
      close() {}
    };
    const trustedNonce = crypto.randomBytes(16).toString("base64url");
    manager.beginAuthentication(trustedClient, {
      mode: "trusted",
      deviceId: "android-device-1234",
      deviceName: "测试手机",
      clientNonce: trustedNonce,
      clientPublicKey
    });
    const trustedChallenge = trustedMessages.shift();
    const trustedTranscript = buildTranscript({
      mode: "trusted",
      pairId: null,
      serverId: manager.serverId,
      deviceId: "android-device-1234",
      clientNonce: trustedNonce,
      serverNonce: trustedChallenge.serverNonce,
      clientPublicKey,
      serverPublicKey: trustedChallenge.serverPublicKey
    });
    const deviceSecret = Buffer.from(protectedPayload.deviceSecret, "base64url");
    manager.handleAuthenticationProof(trustedClient, {
      challengeId: trustedChallenge.challengeId,
      proof: hmacBase64Url(deviceSecret, `client|${trustedTranscript}`)
    });
    assert.equal(trustedMessages.shift().authMode, "trusted");
  } finally {
    fs.rmSync(directory, { recursive: true, force: true });
  }
});

test("manual pairing waits for explicit computer approval", () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "wrcg-manual-"));
  try {
    const manager = new SecurityManager({ dataDirectory: directory });
    const clientKeys = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
    const clientPublicKey = clientKeys.publicKey.export({ format: "der", type: "spki" })
      .toString("base64url");
    const clientNonce = crypto.randomBytes(16).toString("base64url");
    const messages = [];
    const client = {
      remoteAddress: "192.168.1.51",
      sendJson(value) { messages.push(value); },
      close() {}
    };

    manager.beginAuthentication(client, {
      mode: "manual",
      manualCode: manager.publicPairingInfo().manualCode,
      deviceId: "android-device-5678",
      clientNonce,
      clientPublicKey
    });
    const challenge = messages.shift();
    const transcript = buildTranscript({
      mode: "manual",
      pairId: null,
      serverId: manager.serverId,
      deviceId: "android-device-5678",
      clientNonce,
      serverNonce: challenge.serverNonce,
      clientPublicKey,
      serverPublicKey: challenge.serverPublicKey
    });
    const manualSecret = Buffer.from(manager.publicPairingInfo().manualCode, "ascii");
    manager.handleAuthenticationProof(client, {
      challengeId: challenge.challengeId,
      proof: hmacBase64Url(manualSecret, `client|${transcript}`)
    });
    assert.equal(messages.at(-1).type, "auth-pending");
    assert.equal(manager.publicDevices().length, 0);
    assert.equal(manager.listPending().length, 1);

    manager.approvePending(challenge.challengeId);
    assert.equal(messages.at(-1).type, "auth-ok");
    assert.equal(manager.publicDevices().length, 1);
  } finally {
    fs.rmSync(directory, { recursive: true, force: true });
  }
});

test("discovery beacons are signed by the paired server identity", () => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "wrcg-discovery-"));
  try {
    const manager = new SecurityManager({ dataDirectory: directory });
    const fields = {
      version: 2,
      serverId: manager.serverId,
      address: "192.168.1.20",
      port: 8787,
      nonce: "discovery-nonce",
      timestamp: 1700000000000
    };
    const signature = manager.signDiscovery(fields);
    const canonical = [
      "wrcg-discovery-v2",
      fields.serverId,
      fields.address,
      fields.port,
      fields.nonce,
      fields.timestamp
    ].join("|");
    assert.equal(crypto.verify(
      "sha256",
      Buffer.from(canonical),
      crypto.createPublicKey({
        key: Buffer.from(manager.publicKey, "base64url"),
        format: "der",
        type: "spki"
      }),
      Buffer.from(signature, "base64url")
    ), true);
  } finally {
    fs.rmSync(directory, { recursive: true, force: true });
  }
});

test("unauthenticated WebSocket clients never receive telemetry", async (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "wrcg-server-auth-"));
  const app = createDashboardServer({
    host: "127.0.0.1",
    port: 0,
    udpPort: 0,
    open: false,
    capture: false,
    dataDirectory: directory,
    localAccess: false
  });
  app.server.listen(0, "127.0.0.1");
  await Promise.all([once(app.server, "listening"), once(app.udpSocket, "listening")]);
  const socket = new WebSocket(`ws://127.0.0.1:${app.server.address().port}/ws`);
  t.after(async () => {
    socket.close();
    await app.close();
    fs.rmSync(directory, { recursive: true, force: true });
  });
  await once(socket, "open");
  socket.send(JSON.stringify({ type: "hello" }));
  const [event] = await once(socket, "message");
  const message = JSON.parse(String(event.data));
  assert.equal(message.type, "auth-error");
  assert.notEqual(message.type, "telemetry");
});

test("the local computer browser retains direct dashboard access", async (t) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "wrcg-local-auth-"));
  const app = createDashboardServer({
    host: "127.0.0.1",
    port: 0,
    udpPort: 0,
    open: false,
    capture: false,
    dataDirectory: directory,
    localAccess: true
  });
  app.server.listen(0, "127.0.0.1");
  await Promise.all([once(app.server, "listening"), once(app.udpSocket, "listening")]);
  const socket = new WebSocket(`ws://127.0.0.1:${app.server.address().port}/ws`);
  t.after(async () => {
    socket.close();
    await app.close();
    fs.rmSync(directory, { recursive: true, force: true });
  });
  await once(socket, "open");
  const telemetryMessage = new Promise((resolve) => {
    const onMessage = (event) => {
      const value = JSON.parse(String(event.data));
      if (value.type !== "telemetry") return;
      socket.removeEventListener("message", onMessage);
      resolve(value);
    };
    socket.addEventListener("message", onMessage);
  });
  socket.send(JSON.stringify({ type: "hello" }));
  const message = await telemetryMessage;
  assert.equal(message.type, "telemetry");
  assert.equal(typeof message.frame.speedKph, "number");
});

function buildTranscript(fields) {
  return JSON.stringify({
    version: 2,
    mode: fields.mode,
    pairId: fields.pairId,
    serverId: fields.serverId,
    deviceId: fields.deviceId,
    clientNonce: fields.clientNonce,
    serverNonce: fields.serverNonce,
    clientPublicKey: fields.clientPublicKey,
    serverPublicKey: fields.serverPublicKey
  });
}

function decryptAesGcm(key, aad, iv, encrypted) {
  const tag = encrypted.subarray(encrypted.length - 16);
  const ciphertext = encrypted.subarray(0, encrypted.length - 16);
  const decipher = crypto.createDecipheriv("aes-256-gcm", key, iv);
  decipher.setAAD(aad);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ciphertext), decipher.final()]);
}
