"use strict";

const crypto = require("node:crypto");
const fs = require("node:fs");
const path = require("node:path");
const { EventEmitter } = require("node:events");

const PROTOCOL_VERSION = 2;
const PAIRING_TTL_MS = 2 * 60 * 1000;
const MAX_AUTH_FAILURES_PER_MINUTE = 5;
const DISCOVERY_PROTOCOL = "wrcg-discovery-v2";
const DISCOVERY_GROUP = "239.255.42.87";
const DISCOVERY_PORT = 8788;

class SecurityError extends Error {
  constructor(message, code = "security-error") {
    super(message);
    this.name = "SecurityError";
    this.code = code;
  }
}

class DeviceStore {
  constructor(directory) {
    this.directory = directory;
    this.identityPath = path.join(directory, "security-identity.json");
    this.devicesPath = path.join(directory, "trusted-devices.json");
    fs.mkdirSync(directory, { recursive: true });
    this.identity = this.loadIdentity();
    this.devices = this.loadDevices();
  }

  loadIdentity() {
    if (fs.existsSync(this.identityPath)) {
      const saved = JSON.parse(fs.readFileSync(this.identityPath, "utf8"));
      if (saved.version === 1 && saved.privateKeyPem && saved.publicKey && saved.serverId) {
        return {
          version: 1,
          serverName: saved.serverName || "WRCG 电脑端",
          privateKeyPem: saved.privateKeyPem,
          publicKey: saved.publicKey,
          serverId: saved.serverId
        };
      }
    }

    const pair = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
    const publicKey = pair.publicKey.export({ format: "der", type: "spki" }).toString("base64url");
    const identity = {
      version: 1,
      serverName: "WRCG 电脑端",
      privateKeyPem: pair.privateKey.export({ format: "pem", type: "pkcs8" }).toString(),
      publicKey,
      serverId: sha256(publicKey).subarray(0, 16).toString("hex")
    };
    this.writePrivateJson(this.identityPath, identity);
    return identity;
  }

  loadDevices() {
    if (!fs.existsSync(this.devicesPath)) return [];
    try {
      const saved = JSON.parse(fs.readFileSync(this.devicesPath, "utf8"));
      if (saved.version !== 1 || !Array.isArray(saved.devices)) return [];
      return saved.devices.filter((device) =>
        device
        && typeof device.id === "string"
        && typeof device.deviceId === "string"
        && typeof device.secret === "string"
      );
    } catch {
      return [];
    }
  }

  saveDevices() {
    this.writePrivateJson(this.devicesPath, { version: 1, devices: this.devices });
  }

  writePrivateJson(filePath, value) {
    const temporary = `${filePath}.tmp`;
    fs.writeFileSync(temporary, `${JSON.stringify(value, null, 2)}\n`, {
      encoding: "utf8",
      mode: 0o600
    });
    fs.renameSync(temporary, filePath);
    try {
      fs.chmodSync(filePath, 0o600);
    } catch {
      // Windows permissions are inherited from the user's profile.
    }
  }

  find(deviceId) {
    return this.devices.find((device) => device.deviceId === deviceId) || null;
  }

  addOrUpdate(device) {
    const now = Date.now();
    const existing = this.find(device.deviceId);
    if (existing) {
      existing.name = device.name || existing.name;
      existing.secret = device.secret;
      if (device.lastAddress) existing.lastAddress = device.lastAddress;
      existing.lastSeenAt = now;
      this.saveDevices();
      return existing;
    }
    const record = {
      id: crypto.randomBytes(16).toString("hex"),
      deviceId: device.deviceId,
      name: device.name || `Android 手机 ${device.deviceId.slice(-4).toUpperCase()}`,
      secret: device.secret,
      lastAddress: device.lastAddress || null,
      createdAt: now,
      lastSeenAt: now
    };
    this.devices.push(record);
    this.saveDevices();
    return record;
  }

  touch(deviceId, remoteAddress = null) {
    const record = this.find(deviceId);
    if (!record) return null;
    record.lastSeenAt = Date.now();
    if (remoteAddress) record.lastAddress = normalizeRemoteAddress(remoteAddress);
    this.saveDevices();
    return record;
  }

  rename(id, name) {
    const record = this.devices.find((device) => device.id === id);
    if (!record) return null;
    record.name = String(name || "").trim().slice(0, 40) || record.name;
    this.saveDevices();
    return record;
  }

  remove(id) {
    const before = this.devices.length;
    this.devices = this.devices.filter((device) => device.id !== id);
    if (this.devices.length === before) return false;
    this.saveDevices();
    return true;
  }

  listPublic() {
    return this.devices.map((device) => ({
      id: device.id,
      deviceId: device.deviceId,
      name: device.name,
      createdAt: device.createdAt,
      lastSeenAt: device.lastSeenAt
    }));
  }

  discoveryTargets() {
    return this.devices
      .map((device) => device.lastAddress)
      .filter((address) => typeof address === "string" && /^\d{1,3}(?:\.\d{1,3}){3}$/.test(address));
  }
}

class PairingTokenManager {
  constructor(options = {}) {
    this.ttlMs = options.ttlMs || PAIRING_TTL_MS;
    this.now = options.now || Date.now;
    this.rotate();
  }

  rotate() {
    this.pairId = crypto.randomBytes(16).toString("hex");
    this.pairingKey = crypto.randomBytes(32);
    this.manualCode = String(crypto.randomInt(0, 1000000)).padStart(6, "0");
    this.expiresAt = this.now() + this.ttlMs;
    return this.current();
  }

  current() {
    if (this.now() >= this.expiresAt) this.rotate();
    return {
      pairId: this.pairId,
      pairingKey: this.pairingKey,
      manualCode: this.manualCode,
      expiresAt: this.expiresAt
    };
  }

  pairingSecret(pairId) {
    const current = this.current();
    if (!safeEqual(pairId, current.pairId)) return null;
    return current.pairingKey;
  }

  verifyManualCode(value) {
    const current = this.current();
    return safeEqual(String(value || ""), current.manualCode);
  }
}

class SecurityManager extends EventEmitter {
  constructor(options = {}) {
    super();
    this.now = options.now || Date.now;
    this.store = new DeviceStore(options.dataDirectory || path.resolve(".wrcg-data"));
    this.pairing = new PairingTokenManager({ ttlMs: options.pairingTtlMs, now: this.now });
    this.pendingManual = new Map();
    this.authFailures = new Map();
  }

  get serverId() {
    return this.store.identity.serverId;
  }

  get serverName() {
    return this.store.identity.serverName;
  }

  get publicKey() {
    return this.store.identity.publicKey;
  }

  rotatePairing() {
    const pairing = this.pairing.rotate();
    this.emit("pairing-rotated", this.publicPairingInfo());
    return pairing;
  }

  publicPairingInfo() {
    const pairing = this.pairing.current();
    return {
      serverId: this.serverId,
      serverName: this.serverName,
      manualCode: pairing.manualCode,
      expiresAt: pairing.expiresAt
    };
  }

  qrPayload(wsUrl) {
    const pairing = this.pairing.current();
    const query = new URLSearchParams({
      url: wsUrl,
      id: pairing.pairId,
      key: pairing.pairingKey.toString("base64url"),
      server: this.serverName,
      serverId: this.serverId
    });
    return `wrcg://connect?${query.toString()}`;
  }

  beginAuthentication(client, message) {
    const remote = normalizeRemoteAddress(client.remoteAddress);
    this.assertRateLimit(remote);
    const mode = String(message.mode || "");
    const deviceId = cleanIdentifier(message.deviceId, 16, 128);
    const deviceName = String(message.deviceName || "").trim().slice(0, 40)
      || `Android 手机 ${deviceId.slice(-4).toUpperCase()}`;
    const clientNonce = cleanBase64Url(message.clientNonce, 16, 64);
    const clientPublicKey = cleanBase64Url(message.clientPublicKey, 64, 512);

    let secret;
    let pairId = null;
    if (mode === "pair") {
      pairId = String(message.pairId || "");
      secret = this.pairing.pairingSecret(pairId);
      if (!secret) {
        this.recordFailure(remote);
        throw new SecurityError("配对令牌已失效，请重新扫码", "pair-expired");
      }
    } else if (mode === "manual") {
      if (!this.pairing.verifyManualCode(message.manualCode)) {
        this.recordFailure(remote);
        throw new SecurityError("验证令牌错误或已失效", "manual-code-invalid");
      }
      secret = Buffer.from(String(message.manualCode), "ascii");
    } else if (mode === "trusted") {
      const device = this.store.find(deviceId);
      if (!device) {
        this.recordFailure(remote);
        throw new SecurityError("设备不在可信列表中", "device-untrusted");
      }
      secret = Buffer.from(device.secret, "base64url");
    } else {
      this.recordFailure(remote);
      throw new SecurityError("不支持的连接模式", "auth-mode-invalid");
    }

    const keyPair = crypto.generateKeyPairSync("ec", { namedCurve: "prime256v1" });
    const serverNonce = crypto.randomBytes(16).toString("base64url");
    const serverPublicKey = keyPair.publicKey.export({ format: "der", type: "spki" })
      .toString("base64url");
    const challengeId = crypto.randomBytes(16).toString("hex");
    const transcript = buildTranscript({
      mode,
      pairId,
      serverId: this.serverId,
      deviceId,
      clientNonce,
      serverNonce,
      clientPublicKey,
      serverPublicKey
    });
    const context = {
      challengeId,
      mode,
      deviceId,
      deviceName,
      clientNonce,
      serverNonce,
      clientPublicKey,
      serverPublicKey,
      transcript,
      secret,
      keyPair,
      remote,
      createdAt: this.now()
    };
    client.authContext = context;
    client.sendJson({
      type: "auth-challenge",
      version: PROTOCOL_VERSION,
      challengeId,
      serverId: this.serverId,
      serverName: this.serverName,
      serverNonce,
      serverPublicKey,
      proof: hmacBase64Url(secret, `server|${transcript}`)
    });
  }

  handleAuthenticationProof(client, message) {
    const context = client.authContext;
    if (!context || !safeEqual(String(message.challengeId || ""), context.challengeId)) {
      throw new SecurityError("认证上下文无效", "challenge-invalid");
    }
    const proof = cleanBase64Url(message.proof, 32, 128);
    const expected = hmacBase64Url(context.secret, `client|${context.transcript}`);
    if (!safeEqual(proof, expected)) {
      this.recordFailure(context.remote);
      throw new SecurityError("设备认证失败", "proof-invalid");
    }

    if (context.mode === "manual") {
      if (this.pendingManual.has(context.challengeId)) return;
      const request = {
        requestId: context.challengeId,
        deviceId: context.deviceId,
        deviceName: context.deviceName,
        remote: context.remote,
        createdAt: this.now(),
        expiresAt: this.now() + 60000
      };
      this.pendingManual.set(request.requestId, { request, context, client });
      client.sendJson({
        type: "auth-pending",
        requestId: request.requestId,
        expiresAt: request.expiresAt
      });
      this.emit("pending", request);
      return;
    }

    this.completeAuthentication(client, context);
  }

  listPending() {
    this.prunePending();
    return [...this.pendingManual.values()].map(({ request }) => ({ ...request }));
  }

  approvePending(requestId) {
    this.prunePending();
    const pending = this.pendingManual.get(requestId);
    if (!pending) throw new SecurityError("配对请求已失效", "pair-request-expired");
    this.pendingManual.delete(requestId);
    return this.completeAuthentication(pending.client, pending.context);
  }

  denyPending(requestId) {
    const pending = this.pendingManual.get(requestId);
    if (!pending) return false;
    this.pendingManual.delete(requestId);
    pending.client.sendJson({ type: "auth-denied", message: "电脑端拒绝了配对请求" });
    pending.client.close();
    this.emit("pending-changed");
    return true;
  }

  prunePending() {
    let changed = false;
    for (const [requestId, pending] of this.pendingManual) {
      if (pending.request.expiresAt > this.now()) continue;
      this.pendingManual.delete(requestId);
      pending.client.sendJson({ type: "auth-denied", message: "配对请求已超时" });
      pending.client.close();
      changed = true;
    }
    if (changed) this.emit("pending-changed");
  }

  completeAuthentication(client, context) {
    let deviceSecret = null;
    let deviceRecord = null;
    if (context.mode === "pair" || context.mode === "manual") {
      deviceSecret = crypto.randomBytes(32);
      deviceRecord = this.store.addOrUpdate({
        deviceId: context.deviceId,
        name: context.deviceName,
        secret: deviceSecret.toString("base64url"),
        lastAddress: context.remote
      });
    } else {
      deviceRecord = this.store.touch(context.deviceId, context.remote);
    }

    const peerPublicKey = crypto.createPublicKey({
      key: Buffer.from(context.clientPublicKey, "base64url"),
      format: "der",
      type: "spki"
    });
    const sharedSecret = crypto.diffieHellman({
      privateKey: context.keyPair.privateKey,
      publicKey: peerPublicKey
    });
    const sessionKey = deriveSessionKey(sharedSecret, context.transcript);
    client.authContext = null;
    client.authenticated = true;
    client.authMode = "secure";
    client.authMetadata = {
      deviceId: context.deviceId,
      deviceName: deviceRecord?.name || context.deviceName,
      serverId: this.serverId
    };
    client.secureSession = {
      key: sessionKey,
      outboundSequence: 0,
      challengeId: context.challengeId
    };

    const response = {
      type: "auth-ok",
      version: PROTOCOL_VERSION,
      authMode: context.mode === "trusted" ? "trusted" : "paired",
      serverId: this.serverId,
      serverName: this.serverName,
      serverPublicKey: this.publicKey
    };
    if (deviceSecret) {
      const protectedPayload = encryptAesGcm(
        sessionKey,
        Buffer.from(`auth-ok|${context.challengeId}`),
        Buffer.from(JSON.stringify({
          deviceSecret: deviceSecret.toString("base64url"),
          serverId: this.serverId,
          serverName: this.serverName,
          serverPublicKey: this.publicKey
        }), "utf8")
      );
      response.protected = {
        iv: protectedPayload.iv.toString("base64url"),
        ciphertext: protectedPayload.ciphertext.toString("base64url")
      };
      this.rotatePairing();
    }
    client.sendJson(response);
    client.onAuthenticationComplete?.();
    this.emit("authenticated", {
      deviceId: context.deviceId,
      deviceName: deviceRecord?.name || context.deviceName,
      mode: context.mode
    });
    return response;
  }

  encryptForClient(client, value) {
    if (!client.secureSession) return null;
    client.secureSession.outboundSequence += 1;
    const sequence = BigInt(client.secureSession.outboundSequence);
    const sequenceBytes = Buffer.alloc(8);
    sequenceBytes.writeBigUInt64BE(sequence);
    const aad = Buffer.concat([Buffer.from([PROTOCOL_VERSION]), sequenceBytes]);
    const encrypted = encryptAesGcm(
      client.secureSession.key,
      aad,
      Buffer.from(JSON.stringify(value), "utf8")
    );
    return Buffer.concat([
      Buffer.from([PROTOCOL_VERSION]),
      sequenceBytes,
      encrypted.iv,
      encrypted.ciphertext
    ]);
  }

  signDiscovery(fields) {
    const canonical = discoveryTranscript(fields);
    return crypto.sign("sha256", Buffer.from(canonical, "utf8"), this.store.identity.privateKeyPem)
      .toString("base64url");
  }

  publicDevices() {
    return this.store.listPublic();
  }

  discoveryTargets() {
    return this.store.discoveryTargets();
  }

  renameDevice(id, name) {
    return this.store.rename(id, name);
  }

  removeDevice(id) {
    return this.store.remove(id);
  }

  assertRateLimit(remote) {
    const now = this.now();
    const attempts = (this.authFailures.get(remote) || []).filter((time) => now - time < 60000);
    this.authFailures.set(remote, attempts);
    if (attempts.length >= MAX_AUTH_FAILURES_PER_MINUTE) {
      throw new SecurityError("认证尝试过多，请稍后再试", "rate-limited");
    }
  }

  recordFailure(remote) {
    const attempts = this.authFailures.get(remote) || [];
    attempts.push(this.now());
    this.authFailures.set(remote, attempts);
  }
}

function buildTranscript(fields) {
  return JSON.stringify({
    version: PROTOCOL_VERSION,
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

function deriveSessionKey(sharedSecret, transcript) {
  const salt = sha256(transcript);
  const info = Buffer.from(`WRCG2 session|${transcript}`, "utf8");
  return Buffer.from(crypto.hkdfSync("sha256", sharedSecret, salt, info, 32));
}

function encryptAesGcm(key, aad, plaintext) {
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv("aes-256-gcm", key, iv);
  cipher.setAAD(aad);
  const ciphertext = Buffer.concat([cipher.update(plaintext), cipher.final(), cipher.getAuthTag()]);
  return { iv, ciphertext };
}

function discoveryTranscript(fields) {
  return [
    DISCOVERY_PROTOCOL,
    fields.serverId,
    fields.address,
    fields.port,
    fields.nonce,
    fields.timestamp
  ].join("|");
}

function hmacBase64Url(secret, value) {
  return crypto.createHmac("sha256", secret).update(value).digest("base64url");
}

function sha256(value) {
  return crypto.createHash("sha256").update(value).digest();
}

function safeEqual(left, right) {
  const leftBuffer = Buffer.from(String(left || ""), "utf8");
  const rightBuffer = Buffer.from(String(right || ""), "utf8");
  return leftBuffer.length === rightBuffer.length && crypto.timingSafeEqual(leftBuffer, rightBuffer);
}

function cleanIdentifier(value, minLength, maxLength) {
  const text = String(value || "");
  if (text.length < minLength || text.length > maxLength || !/^[A-Za-z0-9._:-]+$/.test(text)) {
    throw new SecurityError("设备标识无效", "device-id-invalid");
  }
  return text;
}

function cleanBase64Url(value, minLength, maxLength) {
  const text = String(value || "");
  if (text.length < minLength || text.length > maxLength || !/^[A-Za-z0-9_-]+$/.test(text)) {
    throw new SecurityError("认证数据格式无效", "auth-data-invalid");
  }
  return text;
}

function normalizeRemoteAddress(value) {
  return String(value || "").replace(/^::ffff:/, "");
}

module.exports = {
  DISCOVERY_GROUP,
  DISCOVERY_PORT,
  DISCOVERY_PROTOCOL,
  PROTOCOL_VERSION,
  SecurityError,
  SecurityManager,
  deriveSessionKey,
  discoveryTranscript,
  encryptAesGcm,
  hmacBase64Url
};
