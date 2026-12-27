package com.xkitty.vpn;

import android.content.Context;
import android.content.SharedPreferences;
import android.provider.Settings;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class Store {
    private static Store shared;
    private static final String ALIAS = "xkitty-profile-store";
    private final Context context;
    private final SharedPreferences prefs;
    private Snapshot cached;
    private boolean readFailed;

    static synchronized Store get(Context context) {
        if (shared == null) shared = new Store(context.getApplicationContext());
        return shared;
    }

    private Store(Context context) {
        this.context = context;
        prefs = context.getSharedPreferences("connections", Context.MODE_PRIVATE);
    }

    static final class Snapshot {
        final String url;
        final List<Profile> profiles;
        final String selectedId;
        final long updatedAt;
        final long expiresAt;
        final String renewalUrl;
        final long upload, download, total;
        final String pageUrl, supportUrl;

        Snapshot(String url, List<Profile> profiles, String selectedId, long updatedAt, long expiresAt, String renewalUrl) {
            this(url, profiles, selectedId, updatedAt, expiresAt, renewalUrl, -1, -1, -1, "", "");
        }
        Snapshot(String url, List<Profile> profiles, String selectedId, long updatedAt, long expiresAt,
                 String renewalUrl, long upload, long download, long total, String pageUrl, String supportUrl) {
            this.url = url;
            this.profiles = java.util.Collections.unmodifiableList(new ArrayList<>(profiles));
            this.selectedId = selectedId;
            this.updatedAt = updatedAt;
            this.expiresAt = expiresAt;
            this.renewalUrl = renewalUrl;
            this.upload = upload; this.download = download; this.total = total;
            this.pageUrl = pageUrl; this.supportUrl = supportUrl;
        }

        Profile selected() {
            for (Profile profile : profiles) {
                if (profile.id.equals(selectedId)) return profile;
            }
            return profiles.isEmpty() ? null : profiles.get(0);
        }
    }

    synchronized Snapshot read() {
        if (cached != null) return cached;
        String packed = prefs.getString("encrypted", "");
        List<Profile> profiles = new ArrayList<>();
        if (!packed.isEmpty()) {
            try {
                String[] parts = packed.split("\\.", 2);
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key(), new GCMParameterSpec(128, decode(parts[0])));
                JSONObject json = new JSONObject(new String(cipher.doFinal(decode(parts[1])), StandardCharsets.UTF_8));
                JSONArray entries = json.getJSONArray("profiles");
                for (int i = 0; i < entries.length(); i++) {
                    try {
                        Profile profile = Profile.read(entries.getString(i));
                        if (!profile.hiddenCountry()) profiles.add(profile);
                    } catch (Exception ignored) {
                        // A newer parser may reject a previously saved entry.
                    }
                }
                cached = new Snapshot(json.getString("url"), profiles, prefs.getString("selected", ""),
                        json.optLong("updated"), json.optLong("expiresAt", SubscriptionExpiry.UNKNOWN),
                        json.optString("renewalUrl", ""), json.optLong("upload", -1),
                        json.optLong("download", -1), json.optLong("total", -1),
                        json.optString("pageUrl", ""), json.optString("supportUrl", ""));
                return cached;
            } catch (Exception error) {
                readFailed = true;
            }
        }
        cached = new Snapshot("", profiles, "", 0, SubscriptionExpiry.UNKNOWN, "");
        return cached;
    }

    synchronized boolean readFailed() {
        return readFailed;
    }

    synchronized void replace(String url, List<Profile> profiles, Subscription.Download download) throws Exception {
        Snapshot old = read();
        String selected = old.selectedId;
        if (profiles.stream().noneMatch(p -> p.id.equals(old.selectedId))) selected = profiles.get(0).id;
        long updated = System.currentTimeMillis();
        JSONArray entries = new JSONArray();
        for (Profile profile : profiles) entries.put(profile.savedValue);
        JSONObject json = Profile.object("url", url, "profiles", entries, "updated", updated,
                "expiresAt", download.expiresAt, "renewalUrl", download.renewalUrl,
                "upload", download.upload, "download", download.download, "total", download.total,
                "pageUrl", download.pageUrl, "supportUrl", download.supportUrl);
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key());
        String packed = encode(cipher.getIV()) + "." + encode(cipher.doFinal(json.toString().getBytes(StandardCharsets.UTF_8)));
        if (!prefs.edit().putString("encrypted", packed).putString("selected", selected).commit()) {
            throw new java.io.IOException();
        }
        cached = new Snapshot(url, profiles, selected, updated, download.expiresAt, download.renewalUrl,
                download.upload, download.download, download.total, download.pageUrl, download.supportUrl);
        readFailed = false;
    }

    synchronized void select(Profile profile) {
        Snapshot old = read();
        if (old.profiles.stream().noneMatch(candidate -> candidate.id.equals(profile.id))) return;
        prefs.edit().putString("selected", profile.id).apply();
        cached = new Snapshot(old.url, old.profiles, profile.id, old.updatedAt, old.expiresAt, old.renewalUrl,
                old.upload, old.download, old.total, old.pageUrl, old.supportUrl);
    }

    synchronized void clear() {
        prefs.edit().remove("encrypted").remove("selected").apply();
        cached = new Snapshot("", new ArrayList<>(), "", 0, SubscriptionExpiry.UNKNOWN, "");
        readFailed = false;
    }

    synchronized String deviceId() throws Exception {
        String id = prefs.getString("device", "");
        if (!id.isEmpty()) return id;
        String androidId = Settings.Secure.getString(context.getContentResolver(), Settings.Secure.ANDROID_ID);
        if (androidId == null || androidId.isEmpty() || "9774d56d682e549c".equals(androidId)) {
            androidId = UUID.randomUUID().toString();
        }
        id = Profile.hash("xkitty-vpn:" + androidId);
        if (!prefs.edit().putString("device", id).commit()) throw new java.io.IOException();
        return id;
    }

    private SecretKey key() throws Exception {
        KeyStore keystore = KeyStore.getInstance("AndroidKeyStore");
        keystore.load(null);
        java.security.Key key = keystore.getKey(ALIAS, null);
        if (key instanceof SecretKey) return (SecretKey) key;
        KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return generator.generateKey();
    }

    private static byte[] decode(String value) {
        return Base64.decode(value, Base64.NO_WRAP);
    }

    private static String encode(byte[] bytes) {
        return Base64.encodeToString(bytes, Base64.NO_WRAP);
    }
}
