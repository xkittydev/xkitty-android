package com.xkitty.vpn;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public final class SubscriptionJob extends JobService {
    private Runnable completion;

    @Override public boolean onStartJob(JobParameters params) {
        completion = () -> {
            completion = null;
            jobFinished(params, false);
        };
        if (SubscriptionUpdates.backgroundRefresh(this, completion)) return true;
        completion = null;
        return false;
    }

    @Override public boolean onStopJob(JobParameters params) {
        if (completion != null) SubscriptionUpdates.stopJob(this, completion);
        completion = null;
        return true;
    }

    public static final class OnUpgrade extends BroadcastReceiver {
        @Override public void onReceive(Context context, Intent intent) {
            SubscriptionUpdates.schedule(context);
        }
    }
}
