package com.xkitty.vpn;

import org.json.JSONArray;
import org.json.JSONObject;
import java.util.HashSet;
import java.util.Set;

/** Accumulates reset-on-read byte counters for one VPN session. */
final class TrafficMeter {
    static final class Totals {
        final long received, sent;

        Totals(long received, long sent) {
            this.received = received;
            this.sent = sent;
        }
    }

    private volatile Totals totals = new Totals(0, 0);
    private final Set<String> countedTags = new HashSet<>();

    Totals totals() { return totals; }

    /** Called on the core worker before counters from a new core are read. */
    void configure(JSONArray outbounds) {
        Set<String> proxies = new HashSet<>();
        for (int i = 0; i < outbounds.length(); i++) {
            JSONObject outbound = outbounds.optJSONObject(i);
            if (outbound == null) continue;
            String tag = outbound.optString("tag");
            switch (outbound.optString("protocol")) {
                case "freedom": case "blackhole": case "dns": case "loopback": case "":
                    break;
                default:
                    if (!tag.isEmpty()) proxies.add(tag);
                    break;
            }
        }
        countedTags.clear();
        countedTags.addAll(proxies);
        for (int i = 0; i < outbounds.length(); i++) {
            JSONObject outbound = outbounds.optJSONObject(i);
            if (outbound == null) continue;
            JSONObject stream = outbound.optJSONObject("streamSettings");
            JSONObject socket = stream == null ? null : stream.optJSONObject("sockopt");
            String next = socket == null ? "" : socket.optString("dialerProxy");
            JSONObject proxy = outbound.optJSONObject("proxySettings");
            if (next.isEmpty() && proxy != null) next = proxy.optString("tag");
            String tag = outbound.optString("tag");
            if (!tag.equals(next) && proxies.contains(next)) countedTags.remove(tag);
        }
    }

    void add(String deltaCounters) {
        if (deltaCounters == null || deltaCounters.isEmpty()) return;
        Totals previous = totals;
        long received = previous.received;
        long sent = previous.sent;
        for (String entry : deltaCounters.split(";")) {
            int amountAt = entry.lastIndexOf(',');
            int directionAt = entry.lastIndexOf(',', amountAt - 1);
            if (directionAt < 1 || amountAt <= directionAt + 1 ||
                    !countedTags.contains(entry.substring(0, directionAt))) continue;
            long bytes;
            try {
                bytes = Long.parseLong(entry.substring(amountAt + 1));
            } catch (NumberFormatException ignored) {
                continue;
            }
            if (bytes <= 0) continue;
            String direction = entry.substring(directionAt + 1, amountAt);
            if ("uplink".equals(direction)) sent = addWithoutOverflow(sent, bytes);
            if ("downlink".equals(direction)) received = addWithoutOverflow(received, bytes);
        }
        if (received != previous.received || sent != previous.sent) totals = new Totals(received, sent);
    }

    private static long addWithoutOverflow(long current, long delta) {
        return delta > Long.MAX_VALUE - current ? Long.MAX_VALUE : current + delta;
    }
}
