package com.xkitty.vpn;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

final class XrayProfile {
    private static final String[] OPTIONS = {"dns", "routing", "policy", "observatory", "burstObservatory"};
    final String name;
    final String protocol;
    final JSONObject config;
    final JSONObject proxy;
    final int proxyCount;

    private XrayProfile(String name, String protocol, JSONObject config, JSONObject proxy, int proxyCount) {
        this.name = name;
        this.protocol = protocol;
        this.config = config;
        this.proxy = proxy;
        this.proxyCount = proxyCount;
    }

    static XrayProfile read(JSONObject incoming) throws JSONException {
        JSONArray outbounds = incoming.getJSONArray("outbounds");
        if (outbounds.length() == 0 || outbounds.length() > 100) throw new JSONException("Invalid outbounds");
        JSONObject config = Profile.object("outbounds", outbounds);
        for (String key : OPTIONS) {
            if (incoming.optJSONObject(key) != null) config.put(key, incoming.getJSONObject(key));
        }
        replaceInboundTags(config.optJSONObject("routing"), incoming.optJSONArray("inbounds"));

        JSONObject proxy = null;
        String label = "";
        int count = 0;
        for (int i = 0; i < outbounds.length(); i++) {
            JSONObject outbound = outbounds.getJSONObject(i);
            String protocol = outbound.getString("protocol");
            String protocolLabel = proxyLabel(protocol);
            if (!protocolLabel.isEmpty()) {
                if (proxy == null) {
                    proxy = outbound;
                    label = protocolLabel;
                }
                count++;
            } else if (!Arrays.asList("freedom", "blackhole", "dns", "loopback").contains(protocol)) {
                throw new JSONException("Unsupported outbound protocol");
            }
        }
        if (proxy == null) throw new JSONException("No proxy outbound");

        String fallback = host(proxy);
        String name = Profile.title(incoming.optString("remarks", incoming.optString("name")), fallback);
        return new XrayProfile(name, label, config, proxy, count);
    }

    private static void replaceInboundTags(JSONObject routing, JSONArray inbounds) throws JSONException {
        if (routing == null || inbounds == null) return;
        JSONArray rules = routing.optJSONArray("rules");
        if (rules == null) return;
        Set<String> replaced = new HashSet<>();
        for (int i = 0; i < inbounds.length(); i++) {
            JSONObject inbound = inbounds.optJSONObject(i);
            if (inbound != null && Arrays.asList("http", "socks", "tun", "mixed").contains(inbound.optString("protocol"))) {
                String tag = inbound.optString("tag");
                if (!tag.isEmpty()) replaced.add(tag);
            }
        }
        if (replaced.isEmpty()) return;
        for (int i = 0; i < rules.length(); i++) {
            JSONObject rule = rules.optJSONObject(i);
            if (rule == null || !rule.has("inboundTag")) continue;
            JSONArray original = rule.optJSONArray("inboundTag");
            if (original == null) original = Profile.array(rule.getString("inboundTag"));
            Set<String> unique = new java.util.LinkedHashSet<>();
            for (int j = 0; j < original.length(); j++) {
                String tag = original.getString(j);
                unique.add(replaced.contains(tag) ? "vpn" : tag);
            }
            rule.put("inboundTag", new JSONArray(unique));
        }
    }

    private static String host(JSONObject proxy) {
        JSONObject settings = proxy.optJSONObject("settings");
        if (settings != null) {
            for (String key : new String[]{"vnext", "servers"}) {
                JSONArray list = settings.optJSONArray(key);
                JSONObject endpoint = list == null ? null : list.optJSONObject(0);
                if (endpoint != null && !endpoint.optString("address").isEmpty()) return endpoint.optString("address");
            }
            if (!settings.optString("address").isEmpty()) return settings.optString("address");
        }
        return Profile.title(proxy.optString("tag"), "Сервер Xray");
    }

    private static String proxyLabel(String protocol) {
        switch (protocol) {
            case "vless": return "VLESS";
            case "vmess": return "VMess";
            case "trojan": return "Trojan";
            case "shadowsocks": return "Shadowsocks";
            case "socks": return "SOCKS5";
            case "http": return "HTTP";
            case "hysteria": return "Hysteria2";
            case "wireguard": return "WireGuard";
            default: return "";
        }
    }

    String savedValue() throws JSONException {
        return new JSONObject(config.toString()).put("remarks", name).toString();
    }

    JSONObject runtimeConfig(JSONObject tun) throws JSONException {
        JSONObject result = new JSONObject(config.toString());
        result.put("log", Profile.object("loglevel", "none"));
        result.put("inbounds", Profile.array(tun));
        return result;
    }
}
