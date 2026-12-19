package com.runningstats.app.notify;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

import java.util.concurrent.Executors;

public class EveningReportReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        PendingResult pendingResult = goAsync();
        Context appCtx = context.getApplicationContext();
        Executors.newSingleThreadExecutor().execute(() -> {
            try {
                MorningReportNotifier.syncAndPostEvening(appCtx);
                MorningReportScheduler.scheduleNextEvening(appCtx);
            } finally {
                pendingResult.finish();
            }
        });
    }
}
