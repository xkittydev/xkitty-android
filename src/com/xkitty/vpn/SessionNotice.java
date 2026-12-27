package com.xkitty.vpn;

import java.util.Locale;

/** Time and TCP labels shared by the foreground notification. */
final class SessionNotice {
    private SessionNotice() {}

    static long elapsed(long started, long nowElapsed) {
        return started <= 0 ? 0 : Math.max(0, nowElapsed - started);
    }

    static long when(long started, long nowElapsed, long nowWall) {
        // Android's builder takes wall time; System UI runs its chronometer on elapsed realtime.
        return nowWall - elapsed(started, nowElapsed);
    }

    static long sessionBase(long previouslyActiveMs, long connectedAtElapsed) {
        return Math.max(1, connectedAtElapsed - Math.max(0, previouslyActiveMs));
    }

    static String duration(long elapsedMs) {
        long s = Math.max(0, elapsedMs) / 1000;
        return s >= 3600 ? String.format(Locale.ROOT, "%d:%02d:%02d", s/3600, s/60%60, s%60)
                : String.format(Locale.ROOT, "%02d:%02d", s/60, s%60);
    }

    static String latency(TcpLatency.Result result) {
        if (result == null) return "TCP …";
        switch (result.status) {
            case OK: return "TCP " + result.millis + " мс";
            case TIMEOUT: return "TCP: тайм-аут";
            case FAILED: return "TCP: нет ответа";
            case GROUP: return result.millis>=0?"TCP мин. "+result.millis+" мс":"TCP: автовыбор";
            default: return "TCP недоступен";
        }
    }
}
