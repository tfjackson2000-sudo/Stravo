package com.runningstats.app.notify;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.core.app.NotificationCompat;
import androidx.core.app.NotificationManagerCompat;
import androidx.core.content.ContextCompat;

import com.runningstats.app.MainActivity;
import com.runningstats.app.R;
import com.runningstats.app.data.IntervalsClient;
import com.runningstats.app.data.PrefsManager;
import com.runningstats.app.data.RunDatabaseHelper;
import com.runningstats.app.data.StatsCalculator;
import com.runningstats.app.data.WeatherClient;
import com.runningstats.app.model.RunActivity;
import com.runningstats.app.model.WellnessEntry;
import com.runningstats.app.util.FormatUtils;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Syncs latest Garmin morning wellness from Intervals.icu, fetches today's local running weather,
 * computes a readiness summary, and posts an expandable Android notification.
 */
public class MorningReportNotifier {
    public static final String CHANNEL_ID = "stravo_morning_report";
    private static final int NOTIFICATION_ID = 7201;

    public static void ensureChannel(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID,
                "Morning Report",
                NotificationManager.IMPORTANCE_DEFAULT
        );
        channel.setDescription("Daily Garmin sleep, HRV, resting HR, readiness, and running weather report.");
        nm.createNotificationChannel(channel);
    }

    public static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    /**
     * Runs on a background thread: refreshes latest wellness/runs, builds the Morning Report, and posts it.
     */
    public static void syncAndPost(Context context) {
        Context appCtx = context.getApplicationContext();
        ensureChannel(appCtx);
        if (!hasNotificationPermission(appCtx)) {
            return;
        }

        PrefsManager prefs = new PrefsManager(appCtx);
        RunDatabaseHelper db = new RunDatabaseHelper(appCtx);

        // 1. Fresh incremental sync from Intervals.icu (pulls last night's Garmin sleep/HRV/RHR)
        if (prefs.isIntervalsConnected()) {
            try {
                IntervalsClient.syncWellness(prefs, db, false, null);
            } catch (Exception ignored) {
            }
            try {
                IntervalsClient.syncRuns(prefs, db, false, null);
            } catch (Exception ignored) {
            }
        }

        // 2. Fetch today's weather forecast if Home City is set
        WeatherClient.TodayForecast forecast = WeatherClient.fetchTodayForecast(prefs);

        // 3. Gather local Garmin wellness & running load data
        List<WellnessEntry> allWellness = db.getAllWellness();
        List<RunActivity> allRuns = db.getAllRuns();
        boolean useMiles = prefs.useMiles();

        WellnessEntry latest = findLatestMorningEntry(allWellness);
        LocalDate cutoff30 = LocalDate.now().minusDays(30);
        List<WellnessEntry> last30 = new ArrayList<>();
        for (WellnessEntry w : allWellness) {
            if (!w.getLocalDate().isBefore(cutoff30)) {
                last30.add(w);
            }
        }
        StatsCalculator.WellnessSummary avg30 = StatsCalculator.computeWellnessSummary(last30, allRuns, allRuns, allWellness, prefs);
        StatsCalculator.TrainingInsights load = StatsCalculator.computeInsights(allRuns);

        // 4. Score readiness from Sleep, HRV vs baseline, Resting HR vs baseline, and ACWR
        int score = 0;
        int signals = 0;

        String sleepLine = null;
        if (latest != null && (latest.sleepSecs > 3600 || latest.sleepScore > 0)) {
            StringBuilder sb = new StringBuilder("Sleep: ");
            if (latest.sleepSecs > 3600) {
                int h = latest.sleepSecs / 3600;
                int m = (latest.sleepSecs % 3600) / 60;
                sb.append(String.format(Locale.US, "%dh %02dm", h, m));
            }
            if (latest.sleepScore > 0) {
                if (latest.sleepSecs > 3600) sb.append(" ");
                sb.append(String.format(Locale.US, "(Score %.0f)", latest.sleepScore));
                signals++;
                if (latest.sleepScore >= 80) score += 2;
                else if (latest.sleepScore >= 65) score += 1;
            } else if (latest.sleepSecs >= 7 * 3600) {
                signals++;
                score += 2;
            } else if (latest.sleepSecs >= 6 * 3600) {
                signals++;
                score += 1;
            }
            sleepLine = sb.toString();
        }

        String hrvLine = null;
        if (latest != null && latest.hrv > 0) {
            String status = "";
            if (avg30.avgHrv > 0) {
                double ratio = latest.hrv / avg30.avgHrv;
                signals++;
                if (ratio >= 0.95) {
                    status = " • Balanced";
                    score += 2;
                } else if (ratio >= 0.85) {
                    status = " • Slightly low";
                    score += 1;
                } else {
                    status = " • Low";
                }
                hrvLine = String.format(Locale.US, "HRV: %.0f ms (30d avg %.0f)%s", latest.hrv, avg30.avgHrv, status);
            } else {
                hrvLine = String.format(Locale.US, "HRV: %.0f ms", latest.hrv);
            }
        }

        String rhrLine = null;
        if (latest != null && latest.restingHr > 25) {
            if (avg30.avgRestingHr > 25) {
                double diff = latest.restingHr - avg30.avgRestingHr;
                signals++;
                if (diff <= 1.5) score += 2;
                else if (diff <= 4.0) score += 1;
                rhrLine = String.format(Locale.US, "Resting HR: %.0f bpm (30d avg %.0f)", latest.restingHr, avg30.avgRestingHr);
            } else {
                rhrLine = String.format(Locale.US, "Resting HR: %.0f bpm", latest.restingHr);
            }
        }

        String readinessLabel;
        String tip;
        if (signals == 0) {
            readinessLabel = "Morning Summary";
            tip = "Open Garmin Connect to sync your watch, then pull down in Stravo.";
        } else {
            double pct = score / (signals * 2.0);
            if (load.acwr > 1.45) {
                readinessLabel = "High Load — Recover";
                tip = "Weekly volume spike (ACWR " + String.format(Locale.US, "%.2f", load.acwr) + ") — stick to an easy jog or rest day.";
            } else if (pct >= 0.80) {
                readinessLabel = "Ready to Go";
                tip = "Great recovery metrics today — good green light for quality pace or steady miles.";
            } else if (pct >= 0.50) {
                readinessLabel = "Moderate";
                tip = "Solid baseline — an easy aerobic run fits well today.";
            } else {
                readinessLabel = "Take It Easy";
                tip = "Sleep/HRV dipped below baseline — keep today light or take a recovery day.";
            }
        }

        // Build compact 1-line preview + expanded BigText body
        List<String> summaryBits = new ArrayList<>();
        if (latest != null && latest.sleepScore > 0) {
            summaryBits.add(String.format(Locale.US, "Sleep %.0f", latest.sleepScore));
        }
        if (latest != null && latest.hrv > 0) {
            summaryBits.add(String.format(Locale.US, "HRV %.0f", latest.hrv));
        }
        if (latest != null && latest.restingHr > 25) {
            summaryBits.add(String.format(Locale.US, "RHR %.0f", latest.restingHr));
        }
        if (forecast != null) {
            summaryBits.add(FormatUtils.formatTemp(forecast.currentTempC, useMiles));
        }
        String shortText = summaryBits.isEmpty() ? tip : String.join(" • ", summaryBits);

        StringBuilder body = new StringBuilder();
        if (sleepLine != null) body.append(sleepLine).append("\n");
        if (hrvLine != null) body.append(hrvLine).append("\n");
        if (rhrLine != null) body.append(rhrLine).append("\n");

        if (avg30.avgVo2max > 0 || load.last7DaysMeters > 0) {
            StringBuilder fitLine = new StringBuilder();
            if (avg30.avgVo2max > 0) {
                fitLine.append(String.format(Locale.US, "VO2 Max: %.1f%s", avg30.avgVo2max, avg30.vo2IsEstimated ? " (est)" : ""));
            }
            if (load.last7DaysMeters > 0) {
                if (fitLine.length() > 0) fitLine.append(" • ");
                fitLine.append("7d: ").append(FormatUtils.formatDistance(load.last7DaysMeters, useMiles));
                if (load.acwr > 0) {
                    fitLine.append(String.format(Locale.US, " (ACWR %.2f)", load.acwr));
                }
            }
            body.append(fitLine).append("\n");
        }

        if (forecast != null) {
            String city = prefs.getWeatherCity();
            String cityTag = city.isEmpty() ? "Weather" : city.split(",")[0];
            StringBuilder wx = new StringBuilder();
            wx.append(cityTag).append(": ")
                    .append(FormatUtils.formatTemp(forecast.currentTempC, useMiles))
                    .append(" (")
                    .append(FormatUtils.formatTemp(forecast.minTempC, useMiles))
                    .append("–")
                    .append(FormatUtils.formatTemp(forecast.maxTempC, useMiles))
                    .append(")");
            if (forecast.windKmh >= 0) {
                wx.append(" • Wind ").append(FormatUtils.formatWind(forecast.windKmh, useMiles));
            }
            if (forecast.rainChancePct >= 0) {
                wx.append(" • Rain ").append(forecast.rainChancePct).append("%");
            }
            body.append(wx).append("\n");
        }
        body.append(tip);

        Intent openIntent = new Intent(appCtx, MainActivity.class);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                appCtx,
                0,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_runs)
                .setColor(ContextCompat.getColor(appCtx, R.color.brand_blue_primary))
                .setContentTitle("Morning Report • " + readinessLabel)
                .setContentText(shortText)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body.toString().trim()))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(contentIntent)
                .setAutoCancel(true);

        NotificationManagerCompat.from(appCtx).notify(NOTIFICATION_ID, builder.build());
    }

    private static WellnessEntry findLatestMorningEntry(List<WellnessEntry> allWellness) {
        if (allWellness == null || allWellness.isEmpty()) return null;
        // Prefer today or yesterday's entry with sleep/HRV/RHR, otherwise most recent entry
        LocalDate twoDaysAgo = LocalDate.now().minusDays(2);
        for (WellnessEntry w : allWellness) {
            if (!w.getLocalDate().isBefore(twoDaysAgo)
                    && (w.sleepSecs > 3600 || w.sleepScore > 0 || w.hrv > 0 || w.restingHr > 25)) {
                return w;
            }
        }
        return allWellness.get(0);
    }
}
