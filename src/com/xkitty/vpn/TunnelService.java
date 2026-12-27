package com.xkitty.vpn;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.ProxyInfo;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import libv2ray.CoreCallbackHandler;
import libv2ray.CoreController;
import libv2ray.Libv2ray;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class TunnelService extends VpnService {
    static final String START = "com.xkitty.vpn.CONNECT";
    static final String STOP = "com.xkitty.vpn.DISCONNECT";
    static final String PAUSE = "com.xkitty.vpn.PAUSE";
    static final String RESUME = "com.xkitty.vpn.RESUME";
    static final String CHANGED = "com.xkitty.vpn.TUNNEL_CHANGED";
    private static final int NOTIFICATION_ID = 101;
    private static final String CHANNEL = "vpn";
    private static final long TCP_INTERVAL_MS = 60_000L;
    private static final int CELLULAR_MTU = 1280;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static volatile State state = new State(Phase.OFF, "", "", "", 0);
    private static volatile TunnelService activeService;
    private static TrafficMeter sessionTraffic; // Main thread. The last session remains visible after disconnect.
    private final Handler main = new Handler(Looper.getMainLooper());
    private final String instance = UUID.randomUUID().toString();
    private final Runnable nextProbe = this::probe;
    private Profile activeProfile; // Main thread only.
    private Profile pausedProfile;
    private volatile Set<String> appliedBypass = Collections.emptySet();
    private volatile boolean appliedWebBypass;
    private volatile boolean appliedPreferTcp;
    private volatile Network appliedNetwork;
    private int appliedMtu; // Core worker only.
    private int appliedBrowserProxyPort; // Core worker only.
    private boolean networkWasLost;
    private boolean watchingNetwork;
    private volatile Network bestPhysicalNetwork;
    private final Runnable reconfigureRouting = this::applyRoutingIfChanged;
    private final ConnectivityManager.NetworkCallback networkChanges = new ConnectivityManager.NetworkCallback() {
        @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
            if (Build.VERSION.SDK_INT >= 31) bestPhysicalNetwork = network;
            scheduleReconfiguration();
        }

        @Override public void onLost(Network network) {
            main.post(() -> {
                if (network.equals(bestPhysicalNetwork)) bestPhysicalNetwork = null;
                if (network.equals(appliedNetwork)) networkWasLost = true;
                scheduleReconfiguration();
            });
        }
    };
    private final BroadcastReceiver packageChanges = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (intent.getData() != null && RoutingPreferences.known(context, intent.getData().getSchemeSpecificPart())) {
                routingChanged();
            }
        }
    };
    private TcpLatency.Batch probeBatch;
    private TcpLatency.Result lastLatency;
    private volatile int generation;
    private boolean destroyed;
    private ParcelFileDescriptor tun;
    private CoreController controller;
    private TrafficMeter coreTraffic; // Current core's meter, accessed by the serial worker.
    private long lastTrafficRequest = -1;
    private boolean readingTraffic;

    enum Phase { OFF, STARTING, ON, STOPPING, PAUSED, ERROR }

    static final class State {
        final Phase phase;
        final String profileId;
        final String name;
        final String error;
        final long started;
        final long elapsedAtPause;

        State(Phase phase, String profileId, String name, String error, long started) {
            this(phase, profileId, name, error, started, 0);
        }
        State(Phase phase, String profileId, String name, String error, long started, long elapsedAtPause) {
            this.phase = phase;
            this.profileId = profileId;
            this.name = name;
            this.error = error;
            this.started = started;
            this.elapsedAtPause = elapsedAtPause;
        }
    }

    static State state() { return state; }

    static String serverReachabilityNote() {
        TunnelService service = activeService;
        if (service == null || state.phase != Phase.ON) return "";
        TcpLatency.Result result = service.lastLatency;
        if (result != null && (result.status == TcpLatency.Status.TIMEOUT || result.status == TcpLatency.Status.FAILED)) {
            return "Сервер не ответил на TCP-проверку";
        }
        return "";
    }

    static Profile connectedProfile() {
        TunnelService service = activeService;
        if (service == null) return null;
        return state.phase == Phase.PAUSED ? service.pausedProfile : service.activeProfile;
    }

    static void subscriptionReplaced() {
        TunnelService service = activeService;
        State current = state;
        if (service != null && !current.profileId.isEmpty() &&
                Store.get(service).read().profiles.stream().noneMatch(p -> p.id.equals(current.profileId))) {
            service.stop(0, "");
        }
    }

    static void routingChanged() {
        TunnelService service = activeService;
        if (service != null) service.scheduleReconfiguration();
    }

    private void scheduleReconfiguration() {
        main.removeCallbacks(reconfigureRouting);
        main.postDelayed(reconfigureRouting, 350);
    }

    private Network physicalDefaultNetwork() {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        Network network = manager.getActiveNetwork();
        NetworkCapabilities capabilities = network == null ? null : manager.getNetworkCapabilities(network);
        if (capabilities != null && !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return network;
        Network best = bestPhysicalNetwork;
        if (best != null) return best;
        // The VPN owner can see the virtual network as its default even though its sockets use the system uplink.
        // Older Android versions do not have a callback for the best non-VPN network.
        if (Build.VERSION.SDK_INT >= 31) return null;
        int bestScore = -1;
        for (Network candidate : manager.getAllNetworks()) {
            NetworkCapabilities link = manager.getNetworkCapabilities(candidate);
            if (link == null || !link.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                    !link.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)) continue;
            int score = link.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ? 4 : 0;
            if (link.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) score += 3;
            else if (link.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) score += 2;
            else if (link.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) score++;
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return best;
    }

    private int profileMtu(Network physical) {
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        NetworkCapabilities capabilities = physical == null ? null : manager.getNetworkCapabilities(physical);
        return capabilities != null && capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
                ? CELLULAR_MTU : Profile.MTU;
    }

    private void applyRoutingIfChanged() {
        if (destroyed || state.phase != Phase.ON || activeProfile == null) return;
        Network physical = physicalDefaultNetwork();
        boolean uplinkChanged = physical != null && (networkWasLost || !Objects.equals(appliedNetwork, physical));
        if (uplinkChanged || appliedWebBypass != RoutingPreferences.russianDirect(this) ||
                appliedPreferTcp != RoutingPreferences.preferTcp(this) ||
                !appliedBypass.equals(RoutingPreferences.installed(this))) {
            long elapsed = SessionNotice.elapsed(state.started, SystemClock.elapsedRealtime());
            begin(0, state.profileId, state.name, activeProfile, elapsed, true, true);
        }
    }

    /** Called by the visible dashboard on its UI tick. No periodic task remains after the UI closes. */
    static TrafficMeter.Totals traffic() {
        TunnelService service = activeService;
        if (service != null && state.phase == Phase.ON) service.requestTraffic();
        return sessionTraffic == null || state.phase == Phase.STARTING ? null : sessionTraffic.totals();
    }

    @Override public void onCreate() {
        super.onCreate();
        activeService = this;
        IntentFilter filter = new IntentFilter();
        filter.addAction(Intent.ACTION_PACKAGE_ADDED);
        filter.addAction(Intent.ACTION_PACKAGE_FULLY_REMOVED);
        filter.addDataScheme("package");
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(packageChanges, filter, Context.RECEIVER_EXPORTED);
        else registerReceiver(packageChanges, filter);
        ConnectivityManager manager = getSystemService(ConnectivityManager.class);
        NetworkRequest request = new NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
                .build();
        if (Build.VERSION.SDK_INT >= 31) manager.registerBestMatchingNetworkCallback(request, networkChanges, main);
        else manager.registerNetworkCallback(request, networkChanges);
        watchingNetwork = true;
    }

    private void requestTraffic() {
        long now = SystemClock.elapsedRealtime();
        if (!readingTraffic && (lastTrafficRequest < 0 || now - lastTrafficRequest >= 850)) {
            final int request = generation;
            readingTraffic = true;
            lastTrafficRequest = now;
            worker.execute(() -> {
                if (generation == request) drainTraffic();
                main.post(() -> {
                    if (generation == request) readingTraffic = false;
                });
            });
        }
    }

    private void drainTraffic() {
        if (controller == null || coreTraffic == null) return;
        try {
            coreTraffic.add(controller.queryAllOutboundTrafficStats());
        } catch (RuntimeException | LinkageError ignored) {
            // A failed read leaves the existing session total intact.
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        final String action = intent == null ? "" : intent.getAction();
        // A notification action delivered late must not operate on a newer connection.
        if (intent != null && intent.getData() != null && !controlUri().equals(intent.getData())) {
            if (state.phase == Phase.OFF || state.phase == Phase.ERROR) stopSelf();
            return START_NOT_STICKY;
        }
        if (STOP.equals(action)) {
            stop(startId, "");
            return START_NOT_STICKY;
        }
        if (PAUSE.equals(action)) {
            if (state.phase == Phase.ON) pause();
            else if (state.phase == Phase.OFF || state.phase == Phase.ERROR) stopSelf();
            return START_NOT_STICKY;
        }
        if (RESUME.equals(action)) {
            if (state.phase == Phase.PAUSED) begin(startId, state.profileId, state.name);
            else if (state.phase == Phase.OFF || state.phase == Phase.ERROR) stopSelf();
            return START_NOT_STICKY;
        }
        if (START.equals(action)) {
            String id = intent.getStringExtra("profile");
            if (!(id != null && id.equals(state.profileId)
                    && (state.phase == Phase.ON || state.phase == Phase.STARTING))) {
                begin(startId, id, intent.getStringExtra("name"));
            }
        } else if (state.phase == Phase.OFF || state.phase == Phase.ERROR) stopSelf();
        return START_NOT_STICKY;
    }

    private void begin(int startId, String id, String name) {
        boolean resuming = state.phase == Phase.PAUSED && state.profileId.equals(id);
        begin(startId, id, name, resuming ? pausedProfile : null, resuming ? state.elapsedAtPause : 0, false, resuming);
    }

    private void begin(int startId, String id, String name, Profile saved, long previousActive,
                       boolean replaceTun, boolean keepTotals) {
        int request = ++generation;
        networkWasLost = false;
        pausedProfile = null;
        cancelProbes();
        if (!keepTotals || sessionTraffic == null) sessionTraffic = new TrafficMeter();
        TrafficMeter meter = sessionTraffic;
        update(Phase.STARTING, id, name, "", 0);
        startForeground(NOTIFICATION_ID, notification());
        worker.execute(() -> start(request, startId, id, saved, previousActive, replaceTun, meter));
    }

    private void start(int request, int startId, String id, Profile saved, long previousActive,
                       boolean replaceTun, TrafficMeter meter) {
        if (generation != request) return;
        stopController();
        Profile profile = saved;
        if (profile == null) for (Profile candidate : Store.get(this).read().profiles) {
            if (candidate.id.equals(id)) { profile = candidate; break; }
        }
        String error = "Не удалось запустить VPN. Проверь профиль или выбери другой сервер.";
        try {
            if (prepare(this) != null) {
                error = "Android не разрешил запуск VPN.";
                throw new IllegalStateException();
            }
            if (profile == null) {
                error = "Профиль удалён. Выбери сервер повторно.";
                throw new IllegalStateException();
            }
            boolean webBypass = RoutingPreferences.russianDirect(this);
            boolean preferTcp = RoutingPreferences.preferTcp(this);
            Network physical = physicalDefaultNetwork();
            int mtu = profileMtu(physical);
            int browserProxyPort = preferTcp && Build.VERSION.SDK_INT >= 29
                    ? reserveBrowserProxyPort() : 0;
            String config = profile.coreConfig(webBypass, preferTcp, mtu, browserProxyPort);
            meter.configure(new org.json.JSONObject(config).getJSONArray("outbounds"));
            prepareCoreAssets();
            Set<String> bypass = RoutingPreferences.installed(this);
            if (tun == null || replaceTun || appliedMtu != mtu || appliedBrowserProxyPort != browserProxyPort ||
                    !appliedBypass.equals(bypass)) {
                Builder builder = new Builder().setSession("xkitty VPN").setConfigureIntent(openApp()).setMtu(mtu)
                        .addAddress("172.29.170.1", 30).addAddress("fd71:6b69:7474::1", 64)
                        .addRoute("0.0.0.0", 0).addRoute("::", 0)
                        .addDnsServer("1.1.1.1").addDnsServer("1.0.0.1")
                        // Keep the core and subscription sockets on the underlying network.
                        .addDisallowedApplication(getPackageName());
                if (Build.VERSION.SDK_INT >= 29 && browserProxyPort != 0) {
                    builder.setHttpProxy(ProxyInfo.buildDirectProxy("127.0.0.1", browserProxyPort));
                }
                Set<String> configured = new HashSet<>();
                for (String name : bypass) {
                    try {
                        builder.addDisallowedApplication(name);
                        configured.add(name);
                    } catch (PackageManager.NameNotFoundException ignored) {
                        // The app can be uninstalled after detection.
                    }
                }
                ParcelFileDescriptor replacement = builder.establish();
                if (replacement == null) throw new IllegalStateException();
                if (tun != null) {
                    try { tun.close(); } catch (IOException ignored) {}
                }
                tun = replacement;
                appliedBypass = configured;
                appliedMtu = mtu;
                appliedBrowserProxyPort = browserProxyPort;
            }
            if (tun == null) throw new IllegalStateException();
            controller = Libv2ray.newCoreController(new CoreCallbackHandler() {
                @Override public long startup() { return 0; }
                @Override public long shutdown() { return 0; }
                @Override public long onEmitStatus(long status, String message) { return 0; }
            });
            controller.startLoop(config, tun.getFd());
            coreTraffic = meter;
            appliedWebBypass = webBypass;
            appliedPreferTcp = preferTcp;
            appliedNetwork = physical;
            Profile active = profile;
            main.post(() -> {
                if (generation != request || destroyed) return;
                activeProfile = active;
                update(Phase.ON, active.id, active.name, "",
                        SessionNotice.sessionBase(previousActive, SystemClock.elapsedRealtime()));
                publish();
                probe();
                routingChanged();
            });
        } catch (Exception | LinkageError failure) {
            if ((getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
                android.util.Log.w("xkitty", "Xray startup failed in the QA build", failure);
            }
            stopCore();
            String message = error;
            main.post(() -> {
                if (generation == request && !destroyed) finish(startId, message);
            });
        }
    }

    private int reserveBrowserProxyPort() throws IOException {
        if (appliedBrowserProxyPort != 0) return appliedBrowserProxyPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            return socket.getLocalPort();
        }
    }

    private void probe() {
        if (destroyed || state.phase != Phase.ON || activeProfile == null || probeBatch != null) return;
        final int request = generation;
        probeBatch = TcpLatency.run(Collections.singletonList(activeProfile), main::post, (id, value) -> {
            if (destroyed || request != generation || state.phase != Phase.ON || !id.equals(state.profileId)) return;
            probeBatch = null;
            String previousNote = serverReachabilityNote();
            lastLatency = value;
            publish();
            if (!previousNote.equals(serverReachabilityNote())) {
                sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
            }
            if (value.status != TcpLatency.Status.UNSUPPORTED)
                main.postDelayed(nextProbe, TCP_INTERVAL_MS);
        });
    }

    private void cancelProbes() {
        readingTraffic = false;
        lastTrafficRequest = -1;
        main.removeCallbacks(nextProbe);
        if (probeBatch != null) probeBatch.cancel();
        probeBatch = null;
        lastLatency = null;
        activeProfile = null;
    }

    private void pause() {
        final int request = ++generation;
        final State running = state;
        pausedProfile = activeProfile;
        cancelProbes();
        final long elapsed = SessionNotice.elapsed(running.started, SystemClock.elapsedRealtime());
        update(Phase.STOPPING, running.profileId, running.name, "", 0);
        publish();
        worker.execute(() -> {
            stopCore(); // A paused session owns no TUN and has no Xray/socket probes.
            main.post(() -> {
                if (destroyed || request != generation) return;
                state = new State(Phase.PAUSED, running.profileId, running.name, "", 0, elapsed);
                sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
                publish();
            });
        });
    }

    private void prepareCoreAssets() throws IOException {
        // Xray stats each GeoIP/GeoSite file before opening it.
        File directory = getDir("xray_26_12_2", MODE_PRIVATE);
        for (String name : new String[]{"geoip.dat", "geosite.dat", "geoip-only-cn-private.dat"}) {
            File target = new File(directory, name);
            if (target.isFile() && target.length() > 0) continue;
            android.util.AtomicFile file = new android.util.AtomicFile(target);
            try (InputStream input = getAssets().open(name)) {
                FileOutputStream output = file.startWrite();
                try {
                    byte[] buffer = new byte[65536];
                    for (int count; (count = input.read(buffer)) != -1;) output.write(buffer, 0, count);
                    file.finishWrite(output);
                } catch (IOException error) {
                    file.failWrite(output);
                    throw error;
                }
            }
        }
        Libv2ray.initCoreEnv(directory.getAbsolutePath(), "");
    }

    private void stop(int startId, String message) {
        int request = ++generation;
        pausedProfile = null;
        cancelProbes();
        State before = state;
        update(Phase.STOPPING, before.profileId, before.name, "", 0);
        if (before.phase != Phase.OFF && before.phase != Phase.ERROR) publish();
        worker.execute(() -> {
            stopCore();
            main.post(() -> {
                if (generation == request && !destroyed) finish(startId, message);
            });
        });
    }

    private void finish(int startId, String message) {
        update(message.isEmpty() ? Phase.OFF : Phase.ERROR, "", "", message, 0);
        stopForeground(STOP_FOREGROUND_REMOVE);
        // All callers already checked generation on the main thread. A stale, ignored
        // PendingIntent may have incremented the OS startId while the core was stopping.
        stopSelf();
    }

    private void stopCore() {
        stopController();
        if (tun != null) {
            try {
                tun.close();
            } catch (java.io.IOException ignored) {
                // The system can revoke the descriptor before the service is notified.
            }
            tun = null;
        }
    }

    private void stopController() {
        drainTraffic();
        coreTraffic = null;
        if (controller != null) {
            try {
                controller.stopLoop();
            } catch (Exception | LinkageError ignored) {
                // Still close the Android interface if the core has already stopped.
            }
            controller = null;
        }
    }

    private void update(Phase phase, String id, String name, String error, long started) {
        state = new State(phase, id == null ? "" : id, name == null ? "" : name, error, started);
        sendBroadcast(new Intent(CHANGED).setPackage(getPackageName()));
    }

    @Override public void onRevoke() {
        main.post(() -> {
            if (!destroyed) stop(0, "Android отключил VPN. Подключись снова, чтобы продолжить.");
        });
    }

    @Override public void onDestroy() {
        if (watchingNetwork) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(networkChanges);
        unregisterReceiver(packageChanges);
        main.removeCallbacks(reconfigureRouting);
        if (activeService == this) activeService = null;
        destroyed = true;
        generation++;
        cancelProbes();
        worker.execute(this::stopCore);
        if (state.phase != Phase.ERROR && state.phase != Phase.OFF) update(Phase.OFF, "", "", "", 0);
        super.onDestroy();
    }

    private Uri controlUri() {
        return Uri.parse("xkitty-control://session/" + instance + "/" + generation);
    }

    private PendingIntent openApp() {
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        return PendingIntent.getActivity(this, 1, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private Notification.Action action(String verb, String label, int code) {
        Intent intent = new Intent(this, TunnelService.class).setAction(verb).setData(controlUri());
        PendingIntent command = PendingIntent.getService(this, code, intent,
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return new Notification.Action.Builder(0, label, command).build();
    }

    private void publish() {
        getSystemService(NotificationManager.class).notify(NOTIFICATION_ID, notification());
    }

    private Notification notification() {
        NotificationManager manager = getSystemService(NotificationManager.class);
        Notification.Builder builder;
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(new NotificationChannel(CHANNEL, "Подключение VPN", NotificationManager.IMPORTANCE_LOW));
            builder = new Notification.Builder(this, CHANNEL);
        } else {
            builder = new Notification.Builder(this).setPriority(Notification.PRIORITY_LOW);
        }
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE);
        State snapshot = state;
        boolean on = snapshot.phase == Phase.ON, paused = snapshot.phase == Phase.PAUSED;
        String text = on ? "VPN подключён · " + SessionNotice.latency(lastLatency)
                : paused ? "На паузе · Трафик без VPN"
                : snapshot.phase == Phase.STOPPING ? "Останавливаем VPN…" : "Подключаем VPN…";
        builder.setContentTitle(snapshot.name.isEmpty() ? "xkitty VPN" : snapshot.name)
                .setContentText(text).setSmallIcon(R.drawable.ic_vpn).setOngoing(true)
                .setOnlyAlertOnce(true).setCategory(Notification.CATEGORY_SERVICE).setColor(0xff0099ff)
                .setShowWhen(on).setUsesChronometer(on)
                .setContentIntent(openApp()).setVisibility(Notification.VISIBILITY_SECRET);
        if (on) {
            builder.setWhen(SessionNotice.when(snapshot.started, SystemClock.elapsedRealtime(), System.currentTimeMillis()));
            builder.addAction(action(PAUSE, "Пауза", 3));
        } else if (paused) {
            builder.setSubText("Активно " + SessionNotice.duration(snapshot.elapsedAtPause));
            builder.addAction(action(RESUME, "Продолжить", 4));
        }
        return builder.addAction(action(STOP, "Отключить", 2)).build();
    }
}
