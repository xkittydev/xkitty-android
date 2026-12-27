package com.xkitty.vpn;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Coordinates import, manual refresh and the periodic job on the main thread. */
final class SubscriptionUpdates {
    static final String CHANGED = "com.xkitty.vpn.IMPORT_CHANGED";
    static final int JOB_ID = 102;
    private static final long HOUR = 60 * 60 * 1000L;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor();
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static Request current;
    private static String message = "";
    private static boolean error;

    private static final class Request {
        final String source;
        final boolean refresh;
        Runnable jobFinished;
        boolean interactive;

        Request(String source, boolean refresh, boolean interactive, Runnable jobFinished) {
            this.source = source;
            this.refresh = refresh;
            this.interactive = interactive;
            this.jobFinished = jobFinished;
        }
    }

    private SubscriptionUpdates() {}

    static boolean busy() { return current != null; }
    static String message() { return message; }
    static boolean hasError() { return error; }

    static void schedule(Context context) {
        JobScheduler scheduler = context.getSystemService(JobScheduler.class);
        if (Store.get(context).read().url.isEmpty()) {
            scheduler.cancel(JOB_ID);
            return;
        }
        if (scheduler.getPendingJob(JOB_ID) != null) return;
        scheduler.schedule(new JobInfo.Builder(JOB_ID, new ComponentName(context, SubscriptionJob.class))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPeriodic(HOUR, 5 * 60 * 1000L)
                .setPersisted(true)
                .build());
    }

    static void importProfiles(Context context, String source) {
        start(context, new Request(source, false, true, null));
    }

    static void refresh(Context context) {
        String source = Store.get(context).read().url;
        if (source.isEmpty()) return;
        if (current != null) {
            if (current.refresh && current.source.equals(source)) {
                current.interactive = true;
                changed(context);
            }
            return;
        }
        start(context, new Request(source, true, true, null));
    }

    static boolean backgroundRefresh(Context context, Runnable finished) {
        String source = Store.get(context).read().url;
        if (source.isEmpty() || current != null) return false;
        start(context, new Request(source, true, false, finished));
        return true;
    }

    static void stopJob(Context context, Runnable finished) {
        if (current == null || current.jobFinished != finished) return;
        current.jobFinished = null;
        if (!current.interactive) {
            current = null;
            changed(context);
        }
    }

    static void remove(Context context) {
        Request request = current;
        current = null;
        message = "";
        error = false;
        Store.get(context).clear();
        if (request != null && request.jobFinished != null) request.jobFinished.run();
        schedule(context);
        changed(context);
    }

    private static void start(Context context, Request request) {
        if (current != null) return;
        Context app = context.getApplicationContext();
        current = request;
        message = "";
        error = false;
        changed(app);
        worker.execute(() -> {
            boolean remote = !request.source.contains("\n") && Profile.isSubscription(request.source);
            try {
                Subscription.Download download = remote ? Subscription.fetch(request.source, Store.get(app).deviceId()) :
                        new Subscription.Download(request.source, SubscriptionExpiry.UNKNOWN, "");
                Profile.Import result = Profile.parse(download.payload);
                if (result.profiles.isEmpty()) throw new Subscription.Failure(
                        "Не удалось импортировать. Подписка пуста или формат серверов не поддерживается.");
                String url = remote ? request.source : "";
                main.post(() -> complete(app, request, url, result, download, ""));
            } catch (Subscription.Failure failure) {
                main.post(() -> complete(app, request, "", null, null, failure.getMessage()));
            } catch (IOException failure) {
                main.post(() -> complete(app, request, "", null, null,
                        "Не удалось загрузить подписку. Проверь интернет и попробуй снова."));
            } catch (Exception failure) {
                main.post(() -> complete(app, request, "", null, null, "Не удалось прочитать подписку."));
            }
        });
    }

    private static void complete(Context app, Request request, String url, Profile.Import result, Subscription.Download download,
                                 String failure) {
        if (current != request) return;
        Store store = Store.get(app);
        boolean inputStillCurrent = !request.refresh || request.source.equals(store.read().url);
        if (result != null && inputStillCurrent) {
            try {
                store.replace(url, result.profiles, download);
                if (!request.refresh) TunnelService.subscriptionReplaced();
                message = result.skipped > 0
                        ? "Загружено: " + result.profiles.size() + " · Пропущено: " + result.skipped
                        : request.interactive && request.refresh ? "Подписка обновлена" : "";
                schedule(app);
            } catch (Exception saveFailure) {
                failure = "Не удалось сохранить профили на этом устройстве.";
            }
        }
        if (!failure.isEmpty() && request.interactive) {
            message = failure;
            error = true;
        }
        current = null;
        if (request.jobFinished != null) request.jobFinished.run();
        changed(app);
    }

    private static void changed(Context context) {
        context.sendBroadcast(new Intent(CHANGED).setPackage(context.getPackageName()));
    }
}
