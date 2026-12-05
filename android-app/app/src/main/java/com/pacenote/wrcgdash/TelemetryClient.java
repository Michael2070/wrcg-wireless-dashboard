package com.pacenote.wrcgdash;

import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.Arrays;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.net.ssl.SSLSocketFactory;

final class TelemetryClient {
    interface Listener {
        void onConnectionState(int state, String detail);
        void onTelemetry(TelemetryFrame telemetry);
        void onLatency(long roundTripMs);
        void onPaired(TrustedServerRecord trustedServer);
    }

    static final int STATE_CONNECTING = 0;
    static final int STATE_CONNECTED = 1;
    static final int STATE_DISCONNECTED = 2;
    static final int STATE_REJECTED = 3;

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int MAX_FRAME_BYTES = 1024 * 1024;
    private static final int AUTH_TIMEOUT_MS = 90000;
    private static final int STREAM_TIMEOUT_MS = 25000;

    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final SecureRandom random = new SecureRandom();
    private final Object sendLock = new Object();
    private final ExecutorService sendExecutor = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "WRCG-WebSocket-Send");
        thread.setDaemon(true);
        return thread;
    });

    private final String endpoint;
    private final String deviceId;
    private final String deviceName;
    private final TrustedServerRecord trustedServer;
    private final PairingInvite pairingInvite;
    private final String manualCode;
    private final String mode;

    private volatile boolean running;
    private volatile Socket socket;
    private volatile OutputStream output;
    private Thread worker;
    private long lastSecureSequence = -1L;

    TelemetryClient(
        android.content.Context context,
        String serverUrl,
        TrustedServerRecord trustedServer,
        PairingInvite pairingInvite,
        String manualCode,
        Listener listener
    ) {
        TrustedServerStore serverStore = new TrustedServerStore(context);
        this.endpoint = serverUrl;
        this.deviceId = serverStore.deviceId();
        this.deviceName = serverStore.deviceName();
        this.trustedServer = trustedServer;
        this.pairingInvite = pairingInvite;
        this.manualCode = manualCode == null ? "" : manualCode.trim();
        this.listener = listener;
        this.mode = pairingInvite != null ? "pair" : trustedServer != null ? "trusted" : "manual";
    }

    void start() {
        if (running) return;
        running = true;
        worker = new Thread(this::connectionLoop, "WRCG-WebSocket");
        worker.setDaemon(true);
        worker.start();
    }

    void shutdown() {
        running = false;
        closeSocket();
        sendExecutor.shutdownNow();
        Thread thread = worker;
        if (thread != null) thread.interrupt();
        worker = null;
    }

    void ping() {
        if (!running || output == null) return;
        try {
            sendExecutor.execute(() -> {
                try {
                    sendText("{\"type\":\"ping\",\"sentAt\":" + System.currentTimeMillis() + "}");
                } catch (IOException ignored) {
                    // A reconnect cycle will recover the connection.
                }
            });
        } catch (RuntimeException ignored) {
            // Client was shut down between the running check and task submission.
        }
    }

    private void connectionLoop() {
        while (running) {
            notifyState(STATE_CONNECTING, connectionLabel());
            try {
                URI uri = URI.create(endpoint);
                String host = uri.getHost();
                String scheme = uri.getScheme();
                int port = uri.getPort() > 0 ? uri.getPort() : 8787;
                String path = uri.getRawPath();
                if (path == null || path.isEmpty()) path = "/ws";

                Socket connectedSocket = "wss".equalsIgnoreCase(scheme)
                    ? SSLSocketFactory.getDefault().createSocket()
                    : new Socket();
                connectedSocket.connect(new InetSocketAddress(host, port), 4000);
                connectedSocket.setTcpNoDelay(true);
                connectedSocket.setKeepAlive(true);
                connectedSocket.setSoTimeout(AUTH_TIMEOUT_MS);
                socket = connectedSocket;

                InputStream rawInput = new BufferedInputStream(connectedSocket.getInputStream(), 8192);
                OutputStream rawOutput = new BufferedOutputStream(connectedSocket.getOutputStream(), 8192);
                output = rawOutput;
                handshake(rawInput, rawOutput, host, port, path);

                AuthenticationResult authentication = authenticate(rawInput, rawOutput);
                connectedSocket.setSoTimeout(STREAM_TIMEOUT_MS);
                lastSecureSequence = -1L;
                notifyState(STATE_CONNECTED, "安全连接");

                while (running) {
                    readAuthenticatedPacket(rawInput, authentication.sessionKey);
                }
            } catch (AuthenticationException error) {
                if (running) notifyState(STATE_REJECTED, shortMessage(error));
                running = false;
                break;
            } catch (Exception error) {
                if (running) notifyState(STATE_DISCONNECTED, shortMessage(error));
            } finally {
                closeSocket();
            }

            if (running) {
                try {
                    Thread.sleep(1200L);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
    }

    private AuthenticationResult authenticate(InputStream input, OutputStream stream)
        throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"), random);
        KeyPair clientKeys = generator.generateKeyPair();
        String clientPublicKey = encodeBase64Url(clientKeys.getPublic().getEncoded());
        String clientNonce = encodeBase64Url(randomBytes(16));

        JSONObject hello = new JSONObject()
            .put("type", "auth-hello")
            .put("version", 2)
            .put("mode", mode)
            .put("deviceId", deviceId)
            .put("deviceName", deviceName)
            .put("clientNonce", clientNonce)
            .put("clientPublicKey", clientPublicKey);
        if ("pair".equals(mode)) {
            hello.put("pairId", pairingInvite.pairId);
        } else if ("manual".equals(mode)) {
            if (manualCode.length() != 6) {
                throw new AuthenticationException("请输入电脑端显示的六位验证令牌");
            }
            hello.put("manualCode", manualCode);
        }
        sendText(hello.toString());

        JSONObject challenge = readControlMessage(input);
        requireType(challenge, "auth-challenge");
        String serverId = challenge.getString("serverId");
        String serverNonce = challenge.getString("serverNonce");
        String serverPublicKey = challenge.getString("serverPublicKey");
        String challengeId = challenge.getString("challengeId");
        if (pairingInvite != null && !pairingInvite.serverId.equals(serverId)) {
            throw new AuthenticationException("二维码对应的电脑身份不匹配");
        }
        if (trustedServer != null && !trustedServer.serverId.equals(serverId)) {
            throw new AuthenticationException("可信电脑身份发生变化");
        }

        String transcript = buildTranscript(
            mode,
            pairingInvite == null ? null : pairingInvite.pairId,
            serverId,
            deviceId,
            clientNonce,
            serverNonce,
            clientPublicKey,
            serverPublicKey
        );
        byte[] authenticationSecret = authenticationSecret();
        String expectedServerProof = hmacBase64Url(
            authenticationSecret,
            "server|" + transcript
        );
        if (!constantTimeEquals(expectedServerProof, challenge.getString("proof"))) {
            throw new AuthenticationException("无法验证电脑端身份");
        }

        sendText(new JSONObject()
            .put("type", "auth-proof")
            .put("challengeId", challengeId)
            .put("proof", hmacBase64Url(authenticationSecret, "client|" + transcript))
            .toString());

        if ("manual".equals(mode)) {
            JSONObject pending = readControlMessage(input);
            if ("auth-error".equals(pending.optString("type"))
                || "auth-denied".equals(pending.optString("type"))) {
                throw new AuthenticationException(pending.optString("message", "配对失败"));
            }
            requireType(pending, "auth-pending");
            notifyState(STATE_CONNECTING, "等待电脑端确认配对");
        }

        JSONObject authOk = readControlMessage(input);
        requireType(authOk, "auth-ok");
        if (!serverId.equals(authOk.optString("serverId"))) {
            throw new AuthenticationException("电脑端认证结果不一致");
        }

        PublicKey serverPublic = KeyFactory.getInstance("EC").generatePublic(
            new X509EncodedKeySpec(decodeBase64Url(serverPublicKey))
        );
        KeyAgreement agreement = KeyAgreement.getInstance("ECDH");
        agreement.init(clientKeys.getPrivate());
        agreement.doPhase(serverPublic, true);
        byte[] sessionKey = deriveSessionKey(agreement.generateSecret(), transcript);

        JSONObject protectedPayload = authOk.optJSONObject("protected");
        if (protectedPayload != null) {
            byte[] plaintext = decryptAesGcm(
                sessionKey,
                ("auth-ok|" + challengeId).getBytes(StandardCharsets.UTF_8),
                decodeBase64Url(protectedPayload.getString("iv")),
                decodeBase64Url(protectedPayload.getString("ciphertext"))
            );
            JSONObject credentials = new JSONObject(new String(plaintext, StandardCharsets.UTF_8));
            if (!serverId.equals(credentials.getString("serverId"))) {
                throw new AuthenticationException("电脑端配对凭据无效");
            }
            TrustedServerRecord paired = new TrustedServerRecord(
                serverId,
                credentials.optString("serverName", authOk.optString("serverName", "WRCG 电脑端")),
                endpoint,
                credentials.getString("serverPublicKey"),
                credentials.getString("deviceSecret"),
                System.currentTimeMillis()
            );
            mainHandler.post(() -> listener.onPaired(paired));
        } else if (trustedServer != null) {
            if (!trustedServer.serverPublicKey.equals(authOk.optString("serverPublicKey"))) {
                throw new AuthenticationException("可信电脑公钥发生变化");
            }
        } else {
            throw new AuthenticationException("电脑端未返回配对凭据");
        }
        return new AuthenticationResult(sessionKey);
    }

    private byte[] authenticationSecret() {
        if (pairingInvite != null) return decodeBase64Url(pairingInvite.pairingKey);
        if (trustedServer != null) return decodeBase64Url(trustedServer.deviceSecret);
        return manualCode.getBytes(StandardCharsets.US_ASCII);
    }

    private String connectionLabel() {
        if ("trusted".equals(mode)) return "安全重连 " + endpoint;
        if ("pair".equals(mode)) return "正在完成安全配对";
        return "正在验证六位令牌";
    }

    private void handshake(InputStream input, OutputStream stream, String host, int port, String path)
        throws IOException {
        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = Base64.encodeToString(nonce, Base64.NO_WRAP);
        String request = "GET " + path + " HTTP/1.1\r\n"
            + "Host: " + host + ":" + port + "\r\n"
            + "Upgrade: websocket\r\n"
            + "Connection: Upgrade\r\n"
            + "Sec-WebSocket-Key: " + key + "\r\n"
            + "Sec-WebSocket-Version: 13\r\n"
            + "\r\n";
        stream.write(request.getBytes(StandardCharsets.US_ASCII));
        stream.flush();

        StringBuilder headers = new StringBuilder();
        int matched = 0;
        while (headers.length() < 8192) {
            int value = input.read();
            if (value < 0) throw new EOFException("WebSocket handshake closed");
            headers.append((char) value);
            if ((matched == 0 && value == '\r') || (matched == 1 && value == '\n')
                || (matched == 2 && value == '\r') || (matched == 3 && value == '\n')) {
                matched += 1;
            } else {
                matched = value == '\r' ? 1 : 0;
            }
            if (matched == 4) break;
        }
        String response = headers.toString();
        if (!response.startsWith("HTTP/1.1 101") && !response.startsWith("HTTP/1.0 101")) {
            throw new AuthenticationException("电脑端拒绝了连接");
        }
    }

    private JSONObject readControlMessage(InputStream input) throws IOException {
        while (running) {
            Packet packet = readPacket(input);
            if (packet.opcode == 0x1) {
                try {
                    JSONObject message = new JSONObject(
                        new String(packet.payload, StandardCharsets.UTF_8)
                    );
                    String type = message.optString("type");
                    if ("auth-error".equals(type) || "auth-denied".equals(type)) {
                        throw new AuthenticationException(message.optString("message", "认证失败"));
                    }
                    return message;
                } catch (AuthenticationException error) {
                    throw error;
                } catch (Exception error) {
                    throw new AuthenticationException("电脑端认证消息无效");
                }
            }
        }
        throw new EOFException("WebSocket closed");
    }

    private void readAuthenticatedPacket(InputStream input, byte[] sessionKey) throws IOException {
        Packet packet = readPacket(input);
        if (packet.opcode == 0x9) {
            sendFrame(0xA, packet.payload);
            return;
        }
        if (packet.opcode == 0x1) {
            parseTextMessage(new String(packet.payload, StandardCharsets.UTF_8));
            return;
        }
        if (packet.opcode != 0x2) return;
        if (packet.payload.length < 37 || packet.payload[0] != 2) {
            throw new IOException("Unsupported secure frame");
        }
        long sequence = readInt64(packet.payload, 1);
        if (sequence <= lastSecureSequence) {
            throw new IOException("Rejected replayed telemetry frame");
        }
        lastSecureSequence = sequence;
        byte[] aad = Arrays.copyOfRange(packet.payload, 0, 9);
        byte[] iv = Arrays.copyOfRange(packet.payload, 9, 21);
        byte[] ciphertext = Arrays.copyOfRange(packet.payload, 21, packet.payload.length);
        byte[] plaintext;
        try {
            plaintext = decryptAesGcm(sessionKey, aad, iv, ciphertext);
        } catch (Exception error) {
            throw new IOException("Secure telemetry authentication failed");
        }
        parseMessage(new String(plaintext, StandardCharsets.UTF_8));
    }

    private Packet readPacket(InputStream input) throws IOException {
        int first = input.read();
        if (first < 0) throw new EOFException("WebSocket closed");
        int second = input.read();
        if (second < 0) throw new EOFException("WebSocket closed");

        boolean masked = (second & 0x80) != 0;
        long length = second & 0x7f;
        if (length == 126) {
            length = ((long) input.read() << 8) | input.read();
        } else if (length == 127) {
            length = 0;
            for (int index = 0; index < 8; index += 1) {
                int next = input.read();
                if (next < 0) throw new EOFException("WebSocket closed");
                length = (length << 8) | next;
            }
        }
        if (length < 0 || length > MAX_FRAME_BYTES) throw new IOException("WebSocket frame too large");

        byte[] mask = null;
        if (masked) {
            mask = new byte[4];
            readFully(input, mask, 0, 4);
        }
        byte[] payload = new byte[(int) length];
        readFully(input, payload, 0, payload.length);
        if (mask != null) {
            for (int index = 0; index < payload.length; index += 1) {
                payload[index] ^= mask[index % 4];
            }
        }
        int opcode = first & 0x0f;
        if (opcode == 0x8) throw new EOFException("WebSocket closed");
        return new Packet(opcode, payload);
    }

    private void parseTextMessage(String text) {
        try {
            JSONObject message = new JSONObject(text);
            if ("pong".equals(message.optString("type"))) {
                long sentAt = message.optLong("sentAt", 0L);
                if (sentAt > 0L) {
                    long roundTrip = Math.max(0L, System.currentTimeMillis() - sentAt);
                    mainHandler.post(() -> listener.onLatency(roundTrip));
                }
            }
        } catch (Exception ignored) {
            // Ignore malformed control messages after authentication.
        }
    }

    private void parseMessage(String text) {
        try {
            JSONObject message = new JSONObject(text);
            if ("pong".equals(message.optString("type"))) {
                parseTextMessage(text);
                return;
            }
            if (!"telemetry".equals(message.optString("type"))) return;
            JSONObject frame = message.optJSONObject("frame");
            if (frame == null) return;
            float wheelSpeed = (float) frame.optDouble("speedKph", 0);
            float rpm = (float) frame.optDouble("rpm", 0);
            float maxRpm = (float) frame.optDouble("maxRpm", 8000);
            String gear = frame.optString("gear", "N");
            float throttle = (float) frame.optDouble("throttle", 0);
            float brake = (float) frame.optDouble("brake", 0);
            float clutch = (float) frame.optDouble("clutch", 0);
            float steering = (float) frame.optDouble("steering", 0);
            org.json.JSONArray wheelArray = frame.optJSONArray("wheelSpeedsKph");
            float[] contactSpeeds = new float[]{0f, 0f, 0f, 0f};
            if (wheelArray != null) {
                for (int index = 0; index < contactSpeeds.length; index += 1) {
                    contactSpeeds[index] = (float) wheelArray.optDouble(index, 0);
                }
            }
            TelemetryFrame telemetry = new TelemetryFrame(
                wheelSpeed,
                rpm,
                maxRpm,
                gear,
                throttle,
                brake,
                clutch,
                steering,
                contactSpeeds,
                (float) frame.optDouble("stageTimeMs", 0),
                (float) frame.optDouble("stageProgress", 0),
                (float) frame.optDouble("stageDistanceKm", 0),
                (float) frame.optDouble("stageLengthKm", 0)
            );
            mainHandler.post(() -> listener.onTelemetry(telemetry));
        } catch (Exception ignored) {
            // Ignore incomplete or non-telemetry messages.
        }
    }

    private void sendText(String text) throws IOException {
        sendFrame(0x1, text.getBytes(StandardCharsets.UTF_8));
    }

    private void sendFrame(int opcode, byte[] payload) throws IOException {
        synchronized (sendLock) {
            OutputStream stream = output;
            if (stream == null) throw new IOException("WebSocket is not connected");
            int length = payload.length;
            int headerLength = length < 126 ? 2 : length < 65536 ? 4 : 10;
            byte[] frame = new byte[headerLength + 4 + length];
            frame[0] = (byte) (0x80 | opcode);
            int offset = 2;
            if (length < 126) {
                frame[1] = (byte) (0x80 | length);
            } else if (length < 65536) {
                frame[1] = (byte) (0x80 | 126);
                frame[2] = (byte) (length >>> 8);
                frame[3] = (byte) length;
                offset = 4;
            } else {
                frame[1] = (byte) (0x80 | 127);
                long longLength = length;
                for (int index = 9; index >= 2; index -= 1) {
                    frame[index] = (byte) longLength;
                    longLength >>>= 8;
                }
                offset = 10;
            }
            byte[] mask = new byte[4];
            random.nextBytes(mask);
            System.arraycopy(mask, 0, frame, offset, 4);
            int payloadOffset = offset + 4;
            for (int index = 0; index < length; index += 1) {
                frame[payloadOffset + index] = (byte) (payload[index] ^ mask[index % 4]);
            }
            stream.write(frame);
            stream.flush();
        }
    }

    private static void readFully(InputStream input, byte[] target, int offset, int length)
        throws IOException {
        while (length > 0) {
            int count = input.read(target, offset, length);
            if (count < 0) throw new EOFException("WebSocket closed");
            offset += count;
            length -= count;
        }
    }

    private void notifyState(int state, String detail) {
        if (!running && state != STATE_DISCONNECTED) return;
        mainHandler.post(() -> listener.onConnectionState(state, detail));
    }

    private static String buildTranscript(
        String mode,
        String pairId,
        String serverId,
        String deviceId,
        String clientNonce,
        String serverNonce,
        String clientPublicKey,
        String serverPublicKey
    ) {
        return "{"
            + "\"version\":2,"
            + "\"mode\":" + JSONObject.quote(mode) + ","
            + "\"pairId\":" + (pairId == null ? "null" : JSONObject.quote(pairId)) + ","
            + "\"serverId\":" + JSONObject.quote(serverId) + ","
            + "\"deviceId\":" + JSONObject.quote(deviceId) + ","
            + "\"clientNonce\":" + JSONObject.quote(clientNonce) + ","
            + "\"serverNonce\":" + JSONObject.quote(serverNonce) + ","
            + "\"clientPublicKey\":" + JSONObject.quote(clientPublicKey) + ","
            + "\"serverPublicKey\":" + JSONObject.quote(serverPublicKey)
            + "}";
    }

    private static byte[] deriveSessionKey(byte[] sharedSecret, String transcript)
        throws Exception {
        byte[] salt = MessageDigest.getInstance("SHA-256")
            .digest(transcript.getBytes(StandardCharsets.UTF_8));
        byte[] prk = hmac(salt, sharedSecret);
        byte[] info = ("WRCG2 session|" + transcript).getBytes(StandardCharsets.UTF_8);
        byte[] blockInput = Arrays.copyOf(info, info.length + 1);
        blockInput[info.length] = 1;
        return Arrays.copyOf(hmac(prk, blockInput), 32);
    }

    private static byte[] decryptAesGcm(byte[] key, byte[] aad, byte[] iv, byte[] encrypted)
        throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(128, iv));
        cipher.updateAAD(aad);
        return cipher.doFinal(encrypted);
    }

    private static String hmacBase64Url(byte[] key, String value) {
        try {
            return encodeBase64Url(hmac(key, value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception error) {
            throw new IllegalStateException(error);
        }
    }

    private static byte[] hmac(byte[] key, byte[] value) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(value);
    }

    private static byte[] randomBytes(int length) {
        byte[] value = new byte[length];
        new SecureRandom().nextBytes(value);
        return value;
    }

    private static String encodeBase64Url(byte[] value) {
        return Base64.encodeToString(
            value,
            Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
        );
    }

    private static byte[] decodeBase64Url(String value) {
        return Base64.decode(value, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    private static boolean constantTimeEquals(String left, String right) {
        return MessageDigest.isEqual(
            left.getBytes(StandardCharsets.US_ASCII),
            right.getBytes(StandardCharsets.US_ASCII)
        );
    }

    private static void requireType(JSONObject message, String expected)
        throws AuthenticationException {
        if (!expected.equals(message.optString("type"))) {
            throw new AuthenticationException(message.optString("message", "电脑端认证失败"));
        }
    }

    private static long readInt64(byte[] value, int offset) {
        long result = 0L;
        for (int index = 0; index < 8; index += 1) {
            result = (result << 8) | (value[offset + index] & 0xffL);
        }
        return result;
    }

    private static String shortMessage(Exception error) {
        String value = error.getMessage();
        if (value == null || value.isEmpty()) value = error.getClass().getSimpleName();
        return value.length() > 80 ? value.substring(0, 80) : value;
    }

    private void closeSocket() {
        output = null;
        Socket current = socket;
        socket = null;
        if (current != null) {
            try {
                current.close();
            } catch (IOException ignored) {
                // Already closed.
            }
        }
    }

    private static final class Packet {
        final int opcode;
        final byte[] payload;

        Packet(int opcode, byte[] payload) {
            this.opcode = opcode;
            this.payload = payload;
        }
    }

    private static final class AuthenticationResult {
        final byte[] sessionKey;

        AuthenticationResult(byte[] sessionKey) {
            this.sessionKey = sessionKey;
        }
    }

    private static final class AuthenticationException extends IOException {
        AuthenticationException(String message) {
            super(message);
        }
    }
}
