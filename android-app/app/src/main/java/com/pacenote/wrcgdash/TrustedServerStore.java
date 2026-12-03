package com.pacenote.wrcgdash;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class TrustedServerStore {
    private static final String LOG_TAG = "WRCGTrustedStore";
    private static final String PREFS = "wrcg_trusted_servers_v2";
    private static final String KEY_RECORDS = "records";
    private static final String KEY_DEVICE_ID = "device_id";
    private static final String KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "wrcg_trusted_server_secret_v2";

    private final SharedPreferences preferences;

    TrustedServerStore(Context context) {
        preferences = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    String deviceId() {
        String saved = preferences.getString(KEY_DEVICE_ID, null);
        if (saved != null && !saved.isEmpty()) return saved;
        String generated = UUID.randomUUID().toString().replace("-", "");
        preferences.edit().putString(KEY_DEVICE_ID, generated).apply();
        return generated;
    }

    String deviceName() {
        String deviceId = deviceId();
        return "Android 手机 " + deviceId.substring(deviceId.length() - 4).toUpperCase(Locale.ROOT);
    }

    List<TrustedServerRecord> all() {
        List<TrustedServerRecord> records = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(preferences.getString(KEY_RECORDS, "[]"));
            for (int index = 0; index < array.length(); index += 1) {
                JSONObject item = array.optJSONObject(index);
                if (item == null) continue;
                try {
                    String secret = decrypt(
                        item.getString("iv"),
                        item.getString("secret")
                    );
                    records.add(new TrustedServerRecord(
                        item.getString("serverId"),
                        item.optString("serverName", "WRCG 电脑端"),
                        item.getString("wsUrl"),
                        item.getString("serverPublicKey"),
                        secret,
                        item.optLong("lastConnectedAt", 0L)
                    ));
                } catch (Exception error) {
                    Log.w(LOG_TAG, "Unable to decrypt trusted server record", error);
                    // A lost Android Keystore key makes the old record unusable.
                }
            }
        } catch (Exception error) {
            Log.w(LOG_TAG, "Unable to read trusted server records", error);
            return records;
        }
        return records;
    }

    TrustedServerRecord find(String serverId) {
        for (TrustedServerRecord record : all()) {
            if (record.serverId.equals(serverId)) return record;
        }
        return null;
    }

    TrustedServerRecord findByUrl(String wsUrl) {
        for (TrustedServerRecord record : all()) {
            if (record.wsUrl.equals(wsUrl)) return record;
        }
        return null;
    }

    void save(TrustedServerRecord record) {
        try {
            JSONArray existing = new JSONArray(preferences.getString(KEY_RECORDS, "[]"));
            JSONArray next = new JSONArray();
            for (int index = 0; index < existing.length(); index += 1) {
                JSONObject item = existing.optJSONObject(index);
                if (item != null && !record.serverId.equals(item.optString("serverId"))) {
                    next.put(item);
                }
            }
            EncryptedValue encrypted = encrypt(record.deviceSecret);
            next.put(new JSONObject()
                .put("serverId", record.serverId)
                .put("serverName", record.serverName)
                .put("wsUrl", record.wsUrl)
                .put("serverPublicKey", record.serverPublicKey)
                .put("iv", Base64.encodeToString(encrypted.iv, Base64.NO_WRAP))
                .put("secret", Base64.encodeToString(encrypted.ciphertext, Base64.NO_WRAP))
                .put("lastConnectedAt", record.lastConnectedAt));
            preferences.edit().putString(KEY_RECORDS, next.toString()).apply();
        } catch (Exception error) {
            Log.e(LOG_TAG, "Unable to persist trusted server record", error);
            // Pairing remains valid for the current session but cannot persist.
        }
    }

    void rename(String serverId, String name) {
        TrustedServerRecord record = find(serverId);
        if (record == null) return;
        String normalized = name == null ? "" : name.trim();
        if (normalized.isEmpty()) normalized = record.serverName;
        save(new TrustedServerRecord(
            record.serverId,
            normalized.substring(0, Math.min(40, normalized.length())),
            record.wsUrl,
            record.serverPublicKey,
            record.deviceSecret,
            record.lastConnectedAt
        ));
    }

    void remove(String serverId) {
        try {
            JSONArray existing = new JSONArray(preferences.getString(KEY_RECORDS, "[]"));
            JSONArray next = new JSONArray();
            for (int index = 0; index < existing.length(); index += 1) {
                JSONObject item = existing.optJSONObject(index);
                if (item != null && !serverId.equals(item.optString("serverId"))) {
                    next.put(item);
                }
            }
            preferences.edit().putString(KEY_RECORDS, next.toString()).apply();
        } catch (Exception ignored) {
            // Leave the existing record if the local store cannot be parsed.
        }
    }

    private EncryptedValue encrypt(String value) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        return new EncryptedValue(
            cipher.getIV(),
            cipher.doFinal(value.getBytes(StandardCharsets.UTF_8))
        );
    }

    private String decrypt(String encodedIv, String encodedValue) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            new GCMParameterSpec(128, Base64.decode(encodedIv, Base64.NO_WRAP))
        );
        return new String(
            cipher.doFinal(Base64.decode(encodedValue, Base64.NO_WRAP)),
            StandardCharsets.UTF_8
        );
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(KEYSTORE);
        keyStore.load(null);
        if (keyStore.containsAlias(KEY_ALIAS)) {
            return (SecretKey) keyStore.getKey(KEY_ALIAS, null);
        }
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build());
        return generator.generateKey();
    }

    private static final class EncryptedValue {
        final byte[] iv;
        final byte[] ciphertext;

        EncryptedValue(byte[] iv, byte[] ciphertext) {
            this.iv = iv;
            this.ciphertext = ciphertext;
        }
    }
}
