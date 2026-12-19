package com.runningstats.app.notify;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;

import com.runningstats.app.data.PrefsManager;

import java.util.Calendar;

/**
 * Schedules or cancels the daily Garmin Morning & Evening Report alarms cleanly using AlarmManager.
 */
public class MorningReportScheduler {
    private static final int REQUEST_CODE_MORNING = 7101;
    private static final int REQUEST_CODE_EVENING = 7102;

    public static void scheduleAll(Context context) {
        scheduleNext(context);
        scheduleNextEvening(context);
    }

    public static void scheduleNext(Context context) {
        PrefsManager prefs = new PrefsManager(context);
        if (!prefs.isMorningReportEnabled()) {
            cancel(context);
            return;
        }
        scheduleDaily(context, prefs.getMorningReportHour(), prefs.getMorningReportMinute(),
                MorningReportReceiver.class, REQUEST_CODE_MORNING);
    }

    public static void cancel(Context context) {
        cancelAlarm(context, MorningReportReceiver.class, REQUEST_CODE_MORNING);
    }

    public static void scheduleNextEvening(Context context) {
        PrefsManager prefs = new PrefsManager(context);
        if (!prefs.isEveningReportEnabled()) {
            cancelEvening(context);
            return;
        }
        scheduleDaily(context, prefs.getEveningReportHour(), prefs.getEveningReportMinute(),
                EveningReportReceiver.class, REQUEST_CODE_EVENING);
    }

    public static void cancelEvening(Context context) {
        cancelAlarm(context, EveningReportReceiver.class, REQUEST_CODE_EVENING);
    }

    private static void scheduleDaily(Context context, int hour, int minute, Class<?> receiverClass, int requestCode) {
        Calendar next = Calendar.getInstance();
        next.set(Calendar.HOUR_OF_DAY, hour);
        next.set(Calendar.MINUTE, minute);
        next.set(Calendar.SECOND, 0);
        next.set(Calendar.MILLISECOND, 0);

        if (next.getTimeInMillis() <= System.currentTimeMillis() + 30_000L) {
            next.add(Calendar.DAY_OF_YEAR, 1);
        }

        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return;

        PendingIntent pi = buildPendingIntent(context, receiverClass, requestCode);
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next.getTimeInMillis(), pi);
    }

    private static void cancelAlarm(Context context, Class<?> receiverClass, int requestCode) {
        AlarmManager alarmManager = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarmManager == null) return;
        alarmManager.cancel(buildPendingIntent(context, receiverClass, requestCode));
    }

    private static PendingIntent buildPendingIntent(Context context, Class<?> receiverClass, int requestCode) {
        Intent intent = new Intent(context.getApplicationContext(), receiverClass);
        return PendingIntent.getBroadcast(
                context.getApplicationContext(),
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );
    }
}
