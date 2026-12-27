package com.xkitty.vpn;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

final class TunnelRouting {
    private static final String BROWSER = "_xkitty_browser";

    private TunnelRouting() {}

    /** Inject app-owned rules ahead of provider rules in the runtime config only. */
    static void apply(JSONObject config, boolean russianWebDirect, boolean preferTcp, int browserProxyPort) throws JSONException {
        boolean browserProxy = browserProxyPort > 0;
        if (!russianWebDirect && !preferTcp && !browserProxy) return;
        if (browserProxy) {
            config.getJSONArray("inbounds").put(Profile.object(
                    "tag", BROWSER, "listen", "127.0.0.1", "port", browserProxyPort, "protocol", "http",
                    "settings", Profile.object("allowTransparent", false),
                    "sniffing", Profile.object("enabled", true, "destOverride", Profile.array("http", "tls"),
                            "routeOnly", true)));
        }
        JSONArray outbounds = config.getJSONArray("outbounds");
        Set<String> names = new HashSet<>();
        for (int i = 0; i < outbounds.length(); i++) names.add(outbounds.getJSONObject(i).optString("tag"));
        JSONArray firstRules = new JSONArray();
        if (preferTcp) {
            String reject = addOutbound(outbounds, names, "_xkitty_skip_quic", "blackhole");
            firstRules.put(Profile.object("type", "field", "inboundTag", Profile.array("vpn"),
                    "network", "udp", "port", "443", "outboundTag", reject));
        }
        if (russianWebDirect) {
            String direct = addOutbound(outbounds, names, "_xkitty_russian_web", "freedom");
            JSONArray inbounds = browserProxy ? Profile.array("vpn", BROWSER) : Profile.array("vpn");
            firstRules.put(Profile.object("type", "field", "inboundTag", inbounds,
                    "domain", Profile.array("domain:ru", "domain:xn--p1ai"), "outboundTag", direct));
        }
        JSONObject routing = config.optJSONObject("routing");
        if (routing == null) config.put("routing", routing = new JSONObject());
        JSONArray original = routing.optJSONArray("rules");
        for (int i = 0; original != null && i < original.length(); i++) {
            Object rule = original.get(i);
            if (browserProxy && rule instanceof JSONObject) mirrorVpnInbound((JSONObject) rule);
            firstRules.put(rule);
        }
        routing.put("rules", firstRules);
    }

    private static void mirrorVpnInbound(JSONObject rule) throws JSONException {
        JSONArray tags = rule.optJSONArray("inboundTag");
        if (tags == null && "vpn".equals(rule.optString("inboundTag"))) {
            rule.put("inboundTag", Profile.array("vpn", BROWSER));
            return;
        }
        boolean usesVpn = false;
        for (int i = 0; tags != null && i < tags.length(); i++) {
            String tag = tags.optString(i);
            if (BROWSER.equals(tag)) return;
            if ("vpn".equals(tag)) usesVpn = true;
        }
        if (usesVpn) tags.put(BROWSER);
    }

    private static String addOutbound(JSONArray outbounds, Set<String> names, String name, String protocol)
            throws JSONException {
        while (!names.add(name)) name += "_";
        outbounds.put(Profile.object("protocol", protocol, "tag", name));
        return name;
    }
}
