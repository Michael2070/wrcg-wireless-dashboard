package com.pacenote.wrcgdash;

import android.content.Context;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;

import org.json.JSONObject;

import java.net.DatagramPacket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.MulticastSocket;
import java.net.NetworkInterface;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.X509EncodedKeySpec;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.Map;

final class TrustedServerDiscovery {
    interface Listener {
        void onTrustedServerFound(TrustedServerRecord trustedServer, String discoveredUrl);
    }

    private static final String GROUP_ADDRESS = "239.255.42.87";
    private static final int GROUP_PORT = 8788;

    private final TrustedServerStore store;
    private final Listener listener;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Map<String, Long> lastSeen = new HashMap<>();
    private final WifiManager.MulticastLock multicastLock;

    private volatile boolean running;
    private MulticastSocket socket;
    private Thread worker;

    TrustedServerDiscovery(Context context, TrustedServerStore store, Listener listener) {
        this.store = store;
        this.listener = listener;
        WifiManager wifi = (WifiManager) context.getApplicationContext()
            .getSystemService(Context.WIFI_SERVICE);
        multicastLock = wifi == null
            ? null
            : wifi.createMulticastLock("WRCG-Trusted-Server-Discovery");
        if (multicastLock != null) multicastLock.setReferenceCounted(false);
    }

    void start() {
        if (running) return;
        running = true;
        if (multicastLock != null) multicastLock.acquire();
        worker = new Thread(this::listen, "WRCG-Trusted-Discovery");
        worker.setDaemon(true);
        worker.start();
    }

    void stop() {
        running = false;
        MulticastSocket current = socket;
        socket = null;
        if (current != null) current.close();
        Thread thread = worker;
        if (thread != null) thread.interrupt();
        worker = null;
        if (multicastLock != null && multicastLock.isHeld()) multicastLock.release();
    }

    private void listen() {
        try {
            socket = new MulticastSocket(null);
            socket.setReuseAddress(true);
            socket.setBroadcast(true);
            socket.bind(new InetSocketAddress(GROUP_PORT));
            InetAddress group = InetAddress.getByName(GROUP_ADDRESS);
            Enumeration<NetworkInterface> interfaces = NetworkInterface.getNetworkInterfaces();
            while (interfaces.hasMoreElements()) {
                NetworkInterface network = interfaces.nextElement();
                if (!network.isUp() || network.isLoopback()) continue;
                try {
                    socket.joinGroup(new InetSocketAddress(group, GROUP_PORT), network);
                } catch (Exception ignored) {
                    // Not every interface supports multicast.
                }
            }

            byte[] buffer = new byte[4096];
            while (running) {
                DatagramPacket packet = new DatagramPacket(buffer, buffer.length);
                socket.receive(packet);
                handlePacket(packet);
            }
        } catch (Exception ignored) {
            // Discovery is an optional fast path; manual and QR connections remain available.
        }
    }

    private void handlePacket(DatagramPacket packet) {
        try {
            String text = new String(
                packet.getData(),
                packet.getOffset(),
                packet.getLength(),
                StandardCharsets.UTF_8
            );
            JSONObject beacon = new JSONObject(text);
            if (!"wrcg-discovery-v2".equals(beacon.optString("type"))
                || beacon.optInt("version", 0) != 2) {
                return;
            }
            String serverId = beacon.getString("serverId");
            TrustedServerRecord trusted = store.find(serverId);
            if (trusted == null) return;
            String advertisedAddress = beacon.getString("address");
            String sourceAddress = packet.getAddress().getHostAddress();
            if (!advertisedAddress.equals(sourceAddress)) return;
            long timestamp = beacon.getLong("timestamp");
            if (Math.abs(System.currentTimeMillis() - timestamp) > 10000L) return;

            int port = beacon.getInt("port");
            String nonce = beacon.getString("nonce");
            String canonical = String.join("|",
                "wrcg-discovery-v2",
                serverId,
                advertisedAddress,
                String.valueOf(port),
                nonce,
                String.valueOf(timestamp)
            );
            PublicKey publicKey = KeyFactory.getInstance("EC").generatePublic(
                new X509EncodedKeySpec(Base64.decode(
                    trusted.serverPublicKey,
                    Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
                ))
            );
            Signature verifier = Signature.getInstance("SHA256withECDSA");
            verifier.initVerify(publicKey);
            verifier.update(canonical.getBytes(StandardCharsets.UTF_8));
            boolean valid = verifier.verify(Base64.decode(
                beacon.getString("signature"),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
            ));
            if (!valid) return;

            String discoveredUrl = "ws://" + sourceAddress + ":" + port + "/ws";
            long now = System.currentTimeMillis();
            Long previous = lastSeen.get(serverId);
            if (previous != null && now - previous < 12000L && trusted.wsUrl.equals(discoveredUrl)) {
                return;
            }
            lastSeen.put(serverId, now);
            mainHandler.post(() -> listener.onTrustedServerFound(trusted, discoveredUrl));
        } catch (Exception ignored) {
            // Ignore malformed or unsigned discovery packets.
        }
    }
}
