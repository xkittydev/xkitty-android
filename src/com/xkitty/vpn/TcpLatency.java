package com.xkitty.vpn;

import org.json.JSONArray;
import org.json.JSONObject;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.*;

/** One direct TCP handshake at the configured proxy endpoint. No proxy credentials or application data are sent. */
final class TcpLatency {
    enum Status { OK, TIMEOUT, FAILED, GROUP, UNSUPPORTED }
    static final class Result {
        final Status status;
        final int millis;
        Result(Status status, int millis) { this.status = status; this.millis = millis; }
        static Result of(Status status) { return new Result(status, -1); }
    }
    interface Listener { void onResult(String profileId, Result value); }
    interface Resolver { InetAddress[] resolve(String host) throws IOException; }
    private static final int TIMEOUT_MS = 3500;
    private static final int PARALLEL = 4;
    // Platform DNS can ignore interrupts. A capped pool prevents abandoned requests accumulating across runs.
    private static final ThreadPoolExecutor DNS = new ThreadPoolExecutor(PARALLEL, PARALLEL, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(PARALLEL), r -> daemon(r, "xkitty-tcp-dns"));
    static { DNS.allowCoreThreadTimeOut(true); }
    private static Thread daemon(Runnable r, String name) {
        Thread t = new Thread(r, name);
        t.setDaemon(true);
        return t;
    }
    static final class Batch {
        private final ExecutorService workers = Executors.newFixedThreadPool(PARALLEL, r -> daemon(r, "xkitty-tcp"));
        private final Set<Socket> sockets = new HashSet<>();
        private volatile boolean cancelled;
        private synchronized boolean track(Socket s) {
            if (cancelled) return false;
            sockets.add(s);
            return true;
        }
        private synchronized void forget(Socket s) { sockets.remove(s); }
        void cancel() {
            List<Socket> open;
            synchronized (this) {
                cancelled = true;
                open = new ArrayList<>(sockets);
                sockets.clear();
            }
            workers.shutdownNow();
            for (Socket s : open) try { s.close(); } catch (IOException ignored) {}
        }
    }
    static Batch run(List<Profile> profiles, Executor delivery, Listener listener) {
        return run(profiles, delivery, listener, InetAddress::getAllByName, TIMEOUT_MS);
    }
    static Batch run(List<Profile> profiles, Executor delivery, Listener listener, Resolver resolver, int timeoutMs) {
        Batch batch = new Batch();
        for (Profile p : profiles) batch.workers.execute(() -> {
            if (batch.cancelled) return;
            Result result = check(batch, p, resolver, timeoutMs);
            if (!batch.cancelled) delivery.execute(() -> { if (!batch.cancelled) listener.onResult(p.id, result); });
        });
        batch.workers.shutdown();
        return batch;
    }
    private static Result check(Batch batch, Profile profile, Resolver resolver, int timeoutMs) {
        if (profile.autoSelection() && profile.xray != null && profile.xray.proxyCount > 1) {
            long deadline=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            int minimum=Integer.MAX_VALUE;
            JSONArray candidates=profile.xray.config.optJSONArray("outbounds");
            for(int i=0;candidates!=null&&i<candidates.length()&&!batch.cancelled;i++){
                long remaining=TimeUnit.NANOSECONDS.toMillis(deadline-System.nanoTime());
                if(remaining<=0)break;
                JSONObject outbound=candidates.optJSONObject(i);
                if(outbound==null)continue;
                String protocol=outbound.optString("protocol");
                if("freedom".equals(protocol)||"blackhole".equals(protocol)||"dns".equals(protocol)||"loopback".equals(protocol))continue;
                Result result=checkOutbound(batch,profile,outbound,resolver,(int)Math.min(remaining,850));
                if(result.status==Status.OK)minimum=Math.min(minimum,result.millis);
            }
            // A group measurement describes its fastest responding TCP member, not the route chosen by Xray.
            return new Result(Status.GROUP,minimum==Integer.MAX_VALUE?-1:minimum);
        }
        return checkOutbound(batch,profile,profile.outbound,resolver,timeoutMs);
    }

    private static Result checkOutbound(Batch batch, Profile profile, JSONObject outbound, Resolver resolver, int timeoutMs) {
        // Probe the first configured proxy. For a chain, follow its dialer to the physical first hop.
        Set<String> visited = new HashSet<>();
        while (true) {
            JSONObject transport = outbound.optJSONObject("streamSettings");
            JSONObject socket = transport == null ? null : transport.optJSONObject("sockopt");
            JSONObject chain = outbound.optJSONObject("proxySettings");
            String next = socket == null ? "" : socket.optString("dialerProxy");
            if (next.isEmpty() && chain != null) next = chain.optString("tag");
            if (next.isEmpty()) break;
            if (profile.xray == null || !visited.add(next)) return Result.of(Status.UNSUPPORTED);
            JSONArray routes = profile.xray.config.optJSONArray("outbounds");
            outbound = null;
            for (int i = 0; routes != null && i < routes.length(); i++) {
                JSONObject route = routes.optJSONObject(i);
                if (route != null && next.equals(route.optString("tag"))) { outbound = route; break; }
            }
            if (outbound == null) return Result.of(Status.UNSUPPORTED);
        }
        JSONObject stream = outbound.optJSONObject("streamSettings");
        String proto = outbound.optString("protocol");
        if ("wireguard".equals(proto) || "hysteria".equals(proto)) return Result.of(Status.UNSUPPORTED);
        if (stream != null) {
            String net = stream.optString("network", "tcp").toLowerCase(Locale.ROOT);
            switch (net) {
                case "tcp": case "raw": case "grpc": case "http": case "h2": case "httpupgrade":
                case "websocket": case "ws": case "xhttp": case "splithttp": break;
                default: return Result.of(Status.UNSUPPORTED);
            }
        }
        JSONObject endpoint = outbound.optJSONObject("settings");
        if (endpoint == null) return Result.of(Status.UNSUPPORTED);
        for (String key : new String[]{"vnext", "servers"}) if (endpoint.has(key)) {
            JSONArray entries = endpoint.optJSONArray(key);
            if (entries == null || entries.length() == 0) return Result.of(Status.UNSUPPORTED);
            endpoint = entries.optJSONObject(0);
            if (endpoint == null) return Result.of(Status.UNSUPPORTED);
            break;
        }
        Object rawHost = endpoint.opt("address");
        String host = rawHost instanceof String ? ((String)rawHost).trim() : "";
        if (host.startsWith("[") && host.endsWith("]")) host = host.substring(1, host.length()-1);
        int port = endpoint.optInt("port", -1);
        if (host.isEmpty() || port < 1 || port > 65535) return Result.of(Status.UNSUPPORTED);
        return probe(batch, host, port, resolver, timeoutMs);
    }
    private static Result probe(Batch batch, String host, int port, Resolver resolver, int timeoutMs) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
        InetAddress[] addresses;
        Future<InetAddress[]> dns;
        try { dns = DNS.submit(() -> resolver.resolve(host)); }
        catch (RejectedExecutionException busy) { return Result.of(Status.TIMEOUT); }
        try {
            addresses = dns.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException timeout) { return Result.of(Status.TIMEOUT); }
        catch (ExecutionException failed) { return Result.of(Status.FAILED); }
        catch (InterruptedException stopped) { Thread.currentThread().interrupt(); return Result.of(Status.FAILED); }
        finally {
            dns.cancel(true);
            DNS.remove((Runnable)dns);
        }
        boolean timedOut = false;
        for (int i = 0; i < addresses.length && !batch.cancelled; i++) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) return Result.of(Status.TIMEOUT);
            int budget = (int)Math.max(1L, TimeUnit.NANOSECONDS.toMillis(remaining));
            int attempt = Math.min(budget, Math.max(450, budget / (addresses.length-i)));
            try (Socket socket = new Socket(Proxy.NO_PROXY)) {
                if (!batch.track(socket)) break;
                try {
                    long start = System.nanoTime();
                    socket.connect(new InetSocketAddress(addresses[i], port), attempt);
                    long nanos = System.nanoTime() - start;
                    return new Result(Status.OK, (int)Math.max(1L, Math.round(nanos / 1e6)));
                } finally { batch.forget(socket); }
            } catch (SocketTimeoutException timeout) { timedOut = true; }
            catch (IOException | SecurityException unavailable) { /* Another resolved address may work. */ }
        }
        return Result.of(timedOut ? Status.TIMEOUT : Status.FAILED);
    }
}
