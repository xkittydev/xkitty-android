package com.xkitty.vpn;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

final class ProfilePresentation {
    final String name, mark, detail, location, transport;

    ProfilePresentation(Profile p) {
        String s = p.name;
        String lower = s.toLowerCase(Locale.ROOT);
        String flag = "";
        for (int i = 0; i < s.length();) {
            int a = s.codePointAt(i), j = i + Character.charCount(a);
            if (a >= 0x1f1e6 && a <= 0x1f1ff && j < s.length()) {
                int b = s.codePointAt(j);
                if (b >= 0x1f1e6 && b <= 0x1f1ff) {
                    flag = "" + (char)('A'+a-0x1f1e6) + (char)('A'+b-0x1f1e6);
                    s = (s.substring(0,i) + s.substring(j + Character.charCount(b))).trim();
                    break;
                }
            }
            i = j;
        }
        if (p.autoSelection()) flag = "AUTO";
        else if (lower.contains("xkitty lte")) flag = "";
        else if (lower.contains("netherland") || lower.contains("нидерланд")) flag = "NL";
        else if (lower.contains("finland") || lower.contains("финлянд")) flag = "FI";
        else if (lower.contains("sweden") || lower.contains("швеци")) flag = "SE";
        else if (lower.contains("germany") || lower.contains("германи")) flag = "DE";
        else if (lower.contains("russia") || lower.contains("росси")) flag = "RU";
        s = s.replaceFirst("^[🌐🌍🌎🌏]\\uFE0F?\\s*", "").trim();
        if ("SO".equals(flag)) flag = "";
        name = s.isEmpty() ? "Сервер" : s;
        mark = flag;
        if (mark.length() == 2) {
            location = new Locale("", mark).getDisplayCountry(new Locale("ru", "RU"));
        } else if (lower.contains("xkitty lte")) {
            location = "xKitty LTE";
        } else if (mark.equals("AUTO")) {
            location = "Автовыбор";
        } else {
            location = name;
        }
        if (!p.autoSelection() || p.xray == null || p.xray.proxyCount == 1) {
            detail = describe(p.outbound) + (p.xray != null ? " / JSON" : "");
        } else {
            Set<String> profiles = new LinkedHashSet<>(), protocols = new LinkedHashSet<>();
            JSONArray os = p.xray.config.optJSONArray("outbounds");
            for (int i=0; os != null && i < os.length(); i++) {
                JSONObject o=os.optJSONObject(i);
                if (o == null) continue;
                switch(o.optString("protocol")) {
                    case "dns": case "freedom": case "blackhole": case "loopback": continue;
                    default: profiles.add(describe(o)); protocols.add(proto(o));
                }
            }
            StringBuilder joined = new StringBuilder();
            for (String protocol : protocols) { if (joined.length() > 0) joined.append(" + "); joined.append(protocol); }
            detail = (profiles.size()==1 ? profiles.iterator().next() :
                    joined + " / Несколько маршрутов") + " / JSON";
        }
        String[] parts = detail.split(" / ");
        String network = parts.length > 1 ? parts[1] : "";
        transport = network.equals("GRPC") ? "gRPC" : network;
    }

    private static String proto(JSONObject o) {
        switch(o.optString("protocol")) {
            case "socks": return "SOCKS5";
            case "hysteria": return "HYSTERIA 2";
            default: return o.optString("protocol").toUpperCase(Locale.ROOT);
        }
    }

    private static String describe(JSONObject o) {
        String protocol = proto(o);
        JSONObject stream = o.optJSONObject("streamSettings");
        String fallback = protocol.equals("WIREGUARD") || protocol.equals("HYSTERIA 2") ? "UDP" : "TCP";
        String net = stream == null ? fallback : stream.optString("network",fallback).toUpperCase(Locale.ROOT);
        if (net.equals("SPLITHTTP")) net = "XHTTP";
        else if (net.equals("WEBSOCKET")) net = "WS";
        else if (net.equals("HYSTERIA")) net = "UDP";
        String sec = stream == null ? "" : stream.optString("security").toUpperCase(Locale.ROOT);
        return protocol + " / " + net + (sec.isEmpty() || sec.equals("NONE") ? "" : " / " + sec);
    }
}
