package com.xkitty.vpn;

import android.os.Build;
import android.os.SystemClock;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;

final class Subscription {
    private static final int MAX_BYTES = 2 * 1024 * 1024;

    static final class Failure extends Exception {
        Failure(String message) { super(message); }
    }

    static final class Download {
        final String payload;
        final long expiresAt;
        final String renewalUrl;
        final long upload, download, total;
        final String pageUrl, supportUrl;

        Download(String payload, long expiresAt, String renewalUrl) {
            this(payload, expiresAt, renewalUrl, -1, -1, -1, "", "");
        }

        Download(String payload, long expiresAt, String renewalUrl, long upload, long download,
                 long total, String pageUrl, String supportUrl) {
            this.payload = payload;
            this.expiresAt = expiresAt;
            this.renewalUrl = renewalUrl;
            this.upload = upload;
            this.download = download;
            this.total = total;
            this.pageUrl = pageUrl;
            this.supportUrl = supportUrl;
        }
    }

    static Download fetch(String source, String deviceId) throws Exception {
        URL original = subscriptionUrl(source);
        URL url = original;
        for (int hop = 0; hop <= 3; hop++) {
            HttpURLConnection connection = (HttpURLConnection) url.openConnection();
            connection.setInstanceFollowRedirects(false);
            connection.setUseCaches(false);
            connection.setConnectTimeout(8500);
            connection.setReadTimeout(8500);
            connection.setRequestProperty("Accept", "text/plain, application/json;q=0.9, */*;q=0.1");
            connection.setRequestProperty("User-Agent", "xkittyVPN/1.3.1 (Android)");
            connection.setRequestProperty("x-hwid", deviceId);
            connection.setRequestProperty("x-device-os", "Android");
            connection.setRequestProperty("x-ver-os", ascii(Build.VERSION.RELEASE));
            connection.setRequestProperty("x-device-model", ascii(Build.MANUFACTURER + " " + Build.MODEL));
            try {
                int status = connection.getResponseCode();
                if (flag(connection, "x-hwid-max-devices-reached")) {
                    String limit = connection.getHeaderField("x-hwid-limit");
                    String count = limit != null && limit.matches("[0-9]{1,3}") ? " (" + limit + ")" : "";
                    throw new Failure("Достигнут лимит устройств" + count
                            + ". Освободи слот у провайдера и обнови подписку.");
                }
                if (status == 428 || flag(connection, "x-hwid-not-supported")) {
                    throw new Failure("Провайдер не принял идентификатор этого устройства.");
                }
                if (status == 401 || status == 403 || status == 404 || status == 410) {
                    throw new Failure("Подписка недоступна (HTTP " + status + "). Проверь ссылку и её срок действия.");
                }
                if (status == 429) throw new Failure("Слишком много запросов. Попробуй обновить подписку чуть позже.");
                if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
                    String location = connection.getHeaderField("Location");
                    if (location == null) break;
                    url = subscriptionUrl(new URL(url, location).toExternalForm());
                    if (!url.getHost().equalsIgnoreCase(original.getHost()) || port(url) != port(original)) {
                        throw new Failure("Подписка перенаправляет на другой домен. Вставь конечную HTTPS-ссылку.");
                    }
                    continue;
                }
                if (status != 200) throw new Failure("Сервер подписки вернул HTTP " + status + ".");
                String type = connection.getContentType();
                if (type != null && type.toLowerCase(java.util.Locale.ROOT).startsWith("text/html")) {
                    throw new Failure("По ссылке открывается веб-страница. Нужна прямая ссылка подписки.");
                }
                if (connection.getContentLength() > MAX_BYTES) throw new Failure("Подписка слишком большая.");
                try (InputStream raw = connection.getInputStream();
                     InputStream stream = "gzip".equalsIgnoreCase(connection.getContentEncoding()) ?
                             new GZIPInputStream(raw) : raw;
                     ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                    long deadline = SystemClock.elapsedRealtime() + 20000;
                    byte[] buffer = new byte[8192];
                    int count;
                    while ((count = stream.read(buffer)) != -1) {
                        if (out.size() + count > MAX_BYTES) throw new Failure("Подписка слишком большая.");
                        if (SystemClock.elapsedRealtime() > deadline) throw new IOException("Timeout");
                        out.write(buffer, 0, count);
                    }
                    String userInfo = connection.getHeaderField("Subscription-Userinfo");
                    return new Download(new String(out.toByteArray(), StandardCharsets.UTF_8),
                            SubscriptionExpiry.fromHeader(userInfo),
                            renewalUrl(connection.getHeaderField("sub-expire-button-link")),
                            counter(userInfo, "upload"), counter(userInfo, "download"), counter(userInfo, "total"),
                            renewalUrl(connection.getHeaderField("profile-web-page-url")),
                            renewalUrl(connection.getHeaderField("support-url")));
                }
            } finally {
                connection.disconnect();
            }
        }
        throw new Failure("Сервер подписки слишком много раз перенаправил запрос.");
    }

    private static URL subscriptionUrl(String source) throws Failure {
        try {
            URI uri = URI.create(source);
            if (!"https".equalsIgnoreCase(uri.getScheme()) || uri.getHost() == null ||
                    uri.getRawUserInfo() != null || source.length() > 8192) throw new IllegalArgumentException();
            return uri.toURL();
        } catch (Exception error) {
            throw new Failure("Вставь корректную HTTPS-ссылку подписки.");
        }
    }

    private static String renewalUrl(String value) {
        if (value == null) return "";
        try {
            return subscriptionUrl(value.trim()).toExternalForm();
        } catch (Failure invalidLink) {
            return "";
        }
    }

    static long counter(String header, String key) {
        if (header != null) for (String part : header.split(";")) {
            String[] pair = part.trim().split("=", 2);
            if (pair.length != 2 || !key.equalsIgnoreCase(pair[0].trim())) continue;
            try { long value = Long.parseLong(pair[1].trim()); return value >= 0 ? value : -1; }
            catch (NumberFormatException ignored) { return -1; }
        }
        return -1;
    }

    private static int port(URL url) {
        return url.getPort() < 0 ? 443 : url.getPort();
    }

    private static boolean flag(HttpURLConnection connection, String header) {
        String value = connection.getHeaderField(header);
        return "true".equalsIgnoreCase(value) || "1".equals(value);
    }

    private static String ascii(String value) {
        return value.replaceAll("[^ -~]", "?").trim();
    }
}
