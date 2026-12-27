package com.xkitty.vpn;

import android.util.Base64;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

final class Profile {
    static final int MTU = 1400;
    final String name;
    final String protocol;
    final String savedValue;
    final String id;
    final JSONObject outbound;
    final XrayProfile xray;

    private Profile(String name, String protocol, String host, String link,
                    JSONObject outbound) throws Exception {
        this.name = title(name, host);
        this.protocol = protocol;
        this.savedValue = link;
        this.outbound = outbound;
        this.xray = null;
        this.id = hash(outbound.toString());
    }

    private Profile(XrayProfile xray) throws Exception {
        this.name = xray.name;
        this.protocol = xray.protocol;
        this.savedValue = xray.savedValue();
        this.outbound = xray.proxy;
        this.xray = xray;
        this.id = hash(xray.config.toString());
    }

    static String hash(String value) throws Exception {
        byte[] bytes = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder result = new StringBuilder(64);
        for (byte b : bytes) result.append(String.format(Locale.ROOT, "%02x", b & 255));
        return result.toString();
    }

    static String title(String value, String fallback) {
        String clean = value == null ? "" : value.replaceAll("[\\p{Cc}\\p{Cf}]", "").trim();
        if (clean.isEmpty()) return fallback;
        return clean.length() <= 100 ? clean : clean.substring(0, 100);
    }

    static JSONObject object(Object... fields) throws JSONException {
        JSONObject result = new JSONObject();
        for (int i = 0; i < fields.length; i += 2) result.put((String) fields[i], fields[i + 1]);
        return result;
    }

    static JSONArray array(Object... values) {
        JSONArray result = new JSONArray();
        for (Object value : values) result.put(value);
        return result;
    }

    static final class Import {
        final List<Profile> profiles;
        final int skipped;

        Import(List<Profile> profiles, int skipped) {
            this.profiles = profiles;
            this.skipped = skipped;
        }
    }

    static Import parse(String payload) {
        String text = payload.trim().replaceFirst("^\uFEFF", "").trim();
        if (!text.contains("://") && !text.startsWith("[") && !text.startsWith("{")) {
            try {
                text = decode64(text).trim().replaceFirst("^\uFEFF", "").trim();
            } catch (IllegalArgumentException ignored) {
                return new Import(new ArrayList<>(), 0);
            }
        }
        List<String> links = new ArrayList<>();
        if (text.startsWith("[") || text.startsWith("{")) {
            try {
                if (text.startsWith("[")) collect(new JSONArray(text), links, 0);
                else collect(new JSONObject(text), links, 0);
            } catch (JSONException ignored) {
                return new Import(new ArrayList<>(), 0);
            }
        } else {
            for (String line : text.split("\\r?\\n")) {
                line = line.trim();
                if (line.contains("://") && !line.startsWith("#")) links.add(line);
            }
        }
        Map<String, Profile> profiles = new LinkedHashMap<>();
        int skipped = 0;
        for (String link : links) {
            if (profiles.size() == 250) {
                skipped++;
                continue;
            }
            try {
                Profile profile = read(link);
                if (!profile.hiddenCountry()) profiles.putIfAbsent(profile.id, profile);
            } catch (Exception ignored) {
                skipped++;
            }
        }
        return new Import(new ArrayList<>(profiles.values()), skipped);
    }

    private static void collect(Object value, List<String> links, int depth) {
        if (depth > 4 || links.size() >= 1000) return;
        if (value instanceof String) {
            String[] lines = ((String) value).split("\\r?\\n");
            for (String line : lines) {
                if (line.trim().contains("://") && links.size() < 1000) links.add(line.trim());
            }
        } else if (value instanceof JSONArray) {
            JSONArray array = (JSONArray) value;
            for (int i = 0; i < array.length() && links.size() < 1000; i++) {
                collect(array.opt(i), links, depth + 1);
            }
        } else if (value instanceof JSONObject) {
            JSONObject obj = (JSONObject) value;
            if (obj.optJSONArray("outbounds") != null) {
                links.add(obj.toString());
                return;
            }
            for (String key : new String[]{"links", "servers", "proxies", "configs", "profiles", "data", "url", "link"}) {
                collect(obj.opt(key), links, depth + 1);
            }
        }
    }

    static boolean isSubscription(String value) {
        String lower = value.toLowerCase(Locale.ROOT);
        return lower.startsWith("https://") || lower.startsWith("http://");
    }

    static Profile read(String link) throws Exception {
        if (link.startsWith("{")) {
            if (link.length() > 2 * 1024 * 1024) throw new IllegalArgumentException();
            return new Profile(XrayProfile.read(new JSONObject(link)));
        }
        if (link.length() > 20000) throw new IllegalArgumentException();
        int delimiter = link.indexOf("://");
        if (delimiter <= 0) throw new IllegalArgumentException();
        String scheme = link.substring(0, delimiter).toLowerCase(Locale.ROOT);
        String data = link.substring(delimiter + 3);
        if (scheme.equals("vmess")) return vmess(link, data);
        if (scheme.equals("ss")) return shadowsocks(link, data);
        URI uri = URI.create(scheme + "://" + data.replace(" ", "%20"));
        Map<String, String> query = pairs(uri.getRawQuery());
        String host = validHost(uri.getHost());
        int port = validPort(uri.getPort() < 0 && (scheme.equals("trojan") ||
                scheme.equals("hysteria2") || scheme.equals("hy2")) ? 443 : uri.getPort());
        String name = percent(uri.getRawFragment());
        String user = percent(uri.getRawUserInfo());
        if (scheme.equals("vless")) {
            UUID.fromString(user);
            JSONObject auth = object("id", user, "encryption", query.getOrDefault("encryption", "none"));
            copy(auth, "flow", query, "flow");
            return new Profile(name, "VLESS", host, link,
                    endpoint("vless", "vnext", object("address", host, "port", port, "users", array(auth)),
                            stream(query, "none", host)));
        }
        if (scheme.equals("trojan")) {
            require(user);
            return new Profile(name, "Trojan", host, link,
                    endpoint("trojan", "servers", object("address", host, "port", port, "password", user),
                            stream(query, "tls", host)));
        }
        if (scheme.equals("hysteria2") || scheme.equals("hy2")) {
            return hysteria(link, name, host, port, user, query);
        }
        if (scheme.equals("socks5") || scheme.equals("socks")) {
            JSONObject remote = object("address", host, "port", port);
            if (!user.isEmpty()) {
                int split = user.indexOf(':');
                if (split < 1) throw new IllegalArgumentException();
                remote.put("users", array(object("user", user.substring(0, split), "pass", user.substring(split + 1))));
            }
            return new Profile(name, "SOCKS5", host, link, endpoint("socks", "servers", remote, null));
        }
        throw new IllegalArgumentException();
    }

    private static Profile hysteria(String link, String name, String host, int port, String user,
                                    Map<String, String> options) throws Exception {
        if (options.containsKey("mport") || options.containsKey("mportHopInt")) throw new IllegalArgumentException();
        Map<String, String> tls = new LinkedHashMap<>(options);
        tls.put("type", "hysteria");
        tls.put("security", "tls");
        if (options.containsKey("pinSHA256")) tls.put("pcs", options.get("pinSHA256"));
        if ("1".equals(options.get("insecure")) && !tls.containsKey("pcs")) throw new IllegalArgumentException();
        JSONObject transport = stream(tls, "tls", host);
        transport.put("hysteriaSettings", object("version", 2, "auth", require(user)));
        String obfs = options.getOrDefault("obfs", "");
        if (!obfs.isEmpty()) {
            if (!obfs.equals("salamander")) throw new IllegalArgumentException();
            transport.put("finalmask", object("udp", array(object("type", "salamander",
                    "settings", object("password", require(options.get("obfs-password")))))));
        }
        JSONObject outbound = object("protocol", "hysteria", "tag", "proxy", "streamSettings", transport,
                "settings", object("version", 2, "address", host, "port", port));
        return new Profile(name, "Hysteria2", host, link, outbound);
    }

    private static Profile vmess(String link, String data) throws Exception {
        JSONObject config = new JSONObject(decode64(data.split("#", 2)[0]));
        String host = validHost(config.getString("add"));
        int port = validPort(config.getInt("port"));
        String uuid = config.getString("id");
        UUID.fromString(uuid);
        Map<String, String> query = new LinkedHashMap<>();
        for (String key : new String[]{"host", "path", "sni", "fp", "alpn"}) {
            if (config.has(key)) query.put(key, config.getString(key));
        }
        query.put("type", config.optString("net", "tcp"));
        if (query.get("type").equals("grpc")) query.put("serviceName", config.optString("path"));
        query.put("headerType", config.optString("type"));
        JSONObject user = object("id", uuid, "alterId", config.optInt("aid"), "security", config.optString("scy", "auto"));
        return new Profile(config.optString("ps"), "VMess", host, link,
                endpoint("vmess", "vnext", object("address", host, "port", port, "users", array(user)),
                        stream(query, "tls".equalsIgnoreCase(config.optString("tls")) ? "tls" : "none", host)));
    }

    private static Profile shadowsocks(String link, String data) throws Exception {
        String[] parts = data.split("#", 2);
        String name = parts.length == 2 ? percent(parts[1]) : "";
        String[] payload = parts[0].split("\\?", 2);
        if (payload.length > 1 && pairs(payload[1]).containsKey("plugin")) throw new IllegalArgumentException();
        String endpoint = payload[0];
        if (!endpoint.contains("@")) endpoint = decode64(percent(endpoint));
        int at = endpoint.lastIndexOf('@');
        if (at < 1) throw new IllegalArgumentException();
        String user = percent(endpoint.substring(0, at));
        if (!user.contains(":")) user = decode64(user);
        int colon = user.indexOf(':');
        if (colon < 1) throw new IllegalArgumentException();
        URI uri = URI.create("ss://" + endpoint.substring(at + 1));
        String host = validHost(uri.getHost());
        int port = validPort(uri.getPort());
        String method = user.substring(0, colon);
        String password = require(user.substring(colon + 1));
        return new Profile(name, "Shadowsocks", host, link,
                endpoint("shadowsocks", "servers",
                        object("address", host, "port", port, "method", method, "password", password), null));
    }

    private static JSONObject endpoint(String type, String key, JSONObject server, JSONObject stream) throws JSONException {
        JSONObject out = object("protocol", type, "tag", "proxy", "settings", object(key, array(server)));
        if (stream != null) out.put("streamSettings", stream);
        return out;
    }

    private static JSONObject stream(Map<String, String> options, String defaultSecurity, String host) throws JSONException {
        String type = options.getOrDefault("type", "tcp").toLowerCase(Locale.ROOT);
        String security = options.getOrDefault("security", defaultSecurity).toLowerCase(Locale.ROOT);
        JSONObject stream = object("network", type, "security", security);
        String path = options.getOrDefault("path", "/");
        switch (type) {
            case "tcp":
            case "raw":
                String headerType = options.getOrDefault("headerType", "");
                if (headerType.equals("http")) {
                    JSONObject headers = object("Host", array(options.getOrDefault("host", host)));
                    stream.put("tcpSettings", object("header", object("type", "http",
                            "request", object("path", array(path), "headers", headers))));
                }
                break;
            case "ws":
            case "websocket":
                stream.put("wsSettings", object("path", path, "host", options.getOrDefault("host", "")));
                break;
            case "grpc":
                stream.put("grpcSettings", object("serviceName", options.getOrDefault("serviceName", ""),
                        "authority", options.getOrDefault("authority", ""),
                        "multiMode", "multi".equals(options.get("mode"))));
                break;
            case "httpupgrade":
                stream.put("httpupgradeSettings", object("path", path, "host", options.getOrDefault("host", "")));
                break;
            case "hysteria":
                break;
            case "splithttp":
            case "xhttp":
                JSONObject http = object("path", path, "host", options.getOrDefault("host", ""),
                        "mode", options.getOrDefault("mode", "auto"));
                String extra = options.get("extra");
                if (extra != null && !extra.isEmpty()) http.put("extra", new JSONObject(extra));
                stream.put("xhttpSettings", http);
                break;
            default:
                throw new IllegalArgumentException();
        }
        String serverName = options.getOrDefault("sni", host);
        if (security.equals("tls")) {
            JSONObject tls = object("serverName", serverName);
            copy(tls, "fingerprint", options, "fp");
            copy(tls, "pinnedPeerCertSha256", options, "pcs");
            copy(tls, "verifyPeerCertByName", options, "vcn");
            String alpn = options.get("alpn");
            if (alpn != null && !alpn.isEmpty()) tls.put("alpn", new JSONArray(java.util.Arrays.asList(alpn.split(","))));
            stream.put("tlsSettings", tls);
        } else if (security.equals("reality")) {
            JSONObject reality = object("serverName", serverName, "fingerprint", options.getOrDefault("fp", "chrome"),
                    "publicKey", require(options.get("pbk")), "shortId", options.getOrDefault("sid", ""),
                    "spiderX", options.getOrDefault("spx", "/"));
            copy(reality, "mldsa65Verify", options, "pqv");
            stream.put("realitySettings", reality);
        } else if (!security.equals("none")) {
            throw new IllegalArgumentException();
        }
        return stream;
    }

    String coreConfig() throws JSONException {
        return coreConfig(false, false);
    }

    String coreConfig(boolean russianWebDirect, boolean preferTcp) throws JSONException {
        return coreConfig(russianWebDirect, preferTcp, MTU);
    }

    String coreConfig(boolean russianWebDirect, boolean preferTcp, int mtu) throws JSONException {
        return coreConfig(russianWebDirect, preferTcp, mtu, 0);
    }

    String coreConfig(boolean russianWebDirect, boolean preferTcp, int mtu, int browserProxyPort) throws JSONException {
        JSONArray sniffProtocols = preferTcp ? array("http", "tls") : array("http", "tls", "quic");
        JSONObject tun = object("tag", "vpn", "protocol", "tun", "settings", object("name", "xkitty", "mtu", mtu),
                "sniffing", object("enabled", true, "destOverride", sniffProtocols, "routeOnly", true));
        JSONObject runtime = xray == null
                ? object("log", object("loglevel", "none"), "inbounds", array(tun),
                    "outbounds", array(new JSONObject(outbound.toString())))
                : xray.runtimeConfig(tun);
        TunnelRouting.apply(runtime, russianWebDirect, preferTcp, browserProxyPort);
        return withTrafficStats(runtime);
    }

    /** Modify only the runtime config. Imported identifiers, saved profiles, routing and policy levels stay intact. */
    static String withTrafficStats(JSONObject runtime) throws JSONException {
        if (runtime.optJSONObject("stats") == null) runtime.put("stats", new JSONObject());
        JSONObject policy = runtime.optJSONObject("policy");
        if (policy == null) runtime.put("policy", policy = new JSONObject());
        JSONObject system = policy.optJSONObject("system");
        if (system == null) policy.put("system", system = new JSONObject());
        system.put("statsOutboundUplink", true);
        system.put("statsOutboundDownlink", true);
        // Xray only allocates counters for tagged outbounds. Preserve existing tags and outbound order.
        JSONArray outbounds = runtime.getJSONArray("outbounds");
        java.util.Set<String> used = new java.util.HashSet<>();
        for (int i = 0; i < outbounds.length(); i++) used.add(outbounds.getJSONObject(i).optString("tag"));
        for (int i = 0; i < outbounds.length(); i++) {
            JSONObject o = outbounds.getJSONObject(i);
            if (!o.optString("tag").isEmpty()) continue;
            String tag = "_xkitty_meter_" + i;
            while (!used.add(tag)) tag += "_";
            o.put("tag", tag);
        }
        return runtime.toString();
    }

    private static final java.util.regex.Pattern HIDDEN_COUNTRY = java.util.regex.Pattern.compile(
            "(?iu)(?<![\\p{L}\\p{N}])(somalia|сомали|самоли|самали)(?![\\p{L}\\p{N}])");

    boolean hiddenCountry() {
        return HIDDEN_COUNTRY.matcher(name).find();
    }

    boolean autoSelection() {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.contains("auto server") || lower.contains("auto lte") || lower.contains("автовыбор");
    }

    String label() {
        String security = outbound.optJSONObject("streamSettings") == null ? "" :
                outbound.optJSONObject("streamSettings").optString("security");
        if ("reality".equals(security)) return protocol + " · REALITY";
        if ("tls".equals(security)) return protocol + " · TLS";
        return protocol;
    }

    private static void copy(JSONObject target, String to, Map<String, String> values, String from) throws JSONException {
        String value = values.get(from);
        if (value != null && !value.isEmpty()) target.put(to, value);
    }

    private static String validHost(String value) {
        String host = require(value);
        return host.startsWith("[") && host.endsWith("]") ? host.substring(1, host.length() - 1) : host;
    }

    private static String require(String value) {
        if (value == null || value.isEmpty()) throw new IllegalArgumentException();
        return value;
    }

    private static int validPort(int port) {
        if (port < 1 || port > 65535) throw new IllegalArgumentException();
        return port;
    }

    private static String decode64(String value) {
        // Android's decoder can silently discard characters from the other alphabet.
        String normalized = value.replaceAll("[\\r\\n\\t ]", "");
        if (!normalized.matches("[A-Za-z0-9+/_-]*={0,2}")) throw new IllegalArgumentException();
        return new String(Base64.decode(normalized.replace('-', '+').replace('_', '/'), Base64.DEFAULT),
                StandardCharsets.UTF_8);
    }

    private static String percent(String value) throws Exception {
        return value == null ? "" : URLDecoder.decode(value.replace("+", "%2B"), "UTF-8");
    }

    private static Map<String, String> pairs(String value) throws Exception {
        Map<String, String> result = new LinkedHashMap<>();
        if (value != null) {
            for (String part : value.split("&")) {
                String[] pair = part.split("=", 2);
                result.put(percent(pair[0]), pair.length == 2 ? percent(pair[1]) : "");
            }
        }
        return result;
    }
}
