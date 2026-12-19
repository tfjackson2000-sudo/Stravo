package com.runningstats.app.notify;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import com.runningstats.app.data.PrefsManager;

import java.util.Calendar;

/**
 * Schedules or cancels the daily Garmin Morning Report alarm cleanly using AlarmManager.
 */
public class MorningReportScheduler {
    private static final int REQUEST_CODE = 7101;

    public static void scheduleNext(Context context) {
        PrefsManager prefs = new PrefsManager(context);
        if (!prefs.isMorningReportEnabled()) {
            cancel(context);
            return;
        }

        int hour = prefs.getMorningReportHour();
        int minute = prefs.getMorningReportMinute();

        Calendar next = Calendar.getInstance();
        next.set(Calendar.HOUR_OF_DAY, hour);
        next.set(Calendar.MINUTE, minute);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);

        // If today's time has already passed (or is within 30 seconds), schedule for tomorrow
        if (next.getTimeInMillis() <= System.currentTimeMillis() + 30_000L) {
            next.add(Calendar.DAY_OF_YEAR, 1);
        }

        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return;

        PendingIntent pi = buildPendingIntent(context);
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
    }

    public static void cancel(Context context) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return;
        alarmManager.cancel(buildPendingIntent(context));
    }

    private static PendingIntent buildPendingIntent(Context context) {
        Intent intent = new Intent(context.getApplicationContext(), MorningReportReceiver.class);
        return PendingIntent.getBroadcast(
                context.getApplicationContext(),
                REQUEST_CODE,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }
}
