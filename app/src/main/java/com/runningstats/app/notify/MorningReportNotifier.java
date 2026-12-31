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

import com.runningstats.app.R;
import com.runningstats.app.ReportActivity;
import com.runningstats.app.data.GarminPersonalClient;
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
 * Shared engine for both the clickable Android Morning/Evening Report notifications
 * and the dedicated full-screen ReportActivity inside Stravo.
 */
public class MorningReportNotifier {
    public static final String CHANNEL_MORNING = "stravo_morning_report";
    public static final String CHANNEL_EVENING = "stravo_evening_report";
    private static final int NOTIF_ID_MORNING = 7201;
    private static final int NOTIF_ID_EVENING = 7202;

    public static class DailyReportData {
        public String athleteName = "Runner";
        public boolean useMiles;
        public String cityLabel = "";

        // Morning fields
        public String readinessBadge = "Morning Summary";
        public String sleepHeadline = "--";
        public String sleepDetail = "";
        public String hrvHeadline = "--";
        public String hrvDetail = "";
        public String rhrHeadline = "--";
        public String rhrDetail = "";
        public String vo2Headline = "--";
        public String loadDetail = "";
        public String bodyBatteryHeadline = "--";
        public String bodyBatteryDetail = "";
        public String stressStepsHeadline = "--";
        public String stressStepsDetail = "";
        public String todayWeatherHeadline = "--";
        public String todayWeatherDetail = "";
        public String todayWorkoutSuggestion = "";
        public String morningShortSummary = "";

        // Evening fields (Garmin Forerunner 570/970 style)
        public String eveningBadge = "Wind Down";
        public String todayRecapHeadline = "Rest Day";
        public String todayRecapDetail = "";
        public String sleepNeedHeadline = "8h 00m";
        public String sleepNeedDetail = "";
        public String suggestedBedtime = "";
        public String tomorrowWorkoutTitle = "";
        public String tomorrowWorkoutDetail = "";
        public String tomorrowWeatherHeadline = "--";
        public String tomorrowWeatherDetail = "";
        public String eveningShortSummary = "";
    }

    public static void ensureChannel(Context context) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel morning = new NotificationChannel(
                CHANNEL_MORNING,
                "Morning Report",
                NotificationManager.IMPORTANCE_DEFAULT
        );
        morning.setDescription("Daily Garmin sleep, HRV, resting HR, readiness, and running weather report.");
        nm.createNotificationChannel(morning);

        NotificationChannel evening = new NotificationChannel(
                CHANNEL_EVENING,
                "Evening Report",
                NotificationManager.IMPORTANCE_DEFAULT
        );
        evening.setDescription("Evening wind-down with today's run recap, sleep need, bedtime, and tomorrow's outlook.");
        nm.createNotificationChannel(evening);
    }

    public static boolean hasNotificationPermission(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            return true;
        }
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                == PackageManager.PERMISSION_GRANTED;
    }

    public static DailyReportData buildReportData(Context context, boolean syncFresh) {
        Context appCtx = context.getApplicationContext();
        PrefsManager prefs = new PrefsManager(appCtx);
        RunDatabaseHelper db = new RunDatabaseHelper(appCtx);

        if (syncFresh && prefs.isIntervalsConnected()) {
            try {
                IntervalsClient.syncWellness(prefs, db, false, null);
            } catch (Exception ignored) {
            }
            try {
                IntervalsClient.syncRuns(prefs, db, false, null);
            } catch (Exception ignored) {
            }
        }
        if (syncFresh && prefs.isGarminPersonalConnected()) {
            try {
                GarminPersonalClient.syncHealth(prefs, db, 7, null);
            } catch (Exception ignored) {
            }
        }

        WeatherClient.TwoDayForecast forecast = WeatherClient.fetchTwoDayForecast(prefs);

        List<WellnessEntry> allWellness = db.getAllWellness();
        List<RunActivity> allRuns = db.getAllRuns();
        boolean useMiles = prefs.useMiles();

        DailyReportData data = new DailyReportData();
        String name = prefs.getAthleteName();
        data.athleteName = name.isEmpty() ? "Runner" : name.split("\\s+")[0];
        data.useMiles = useMiles;
        data.cityLabel = prefs.getWeatherCity();

        WellnessEntry latest = findLatestMorningEntry(allWellness);
        LocalDate today = LocalDate.now();
        LocalDate cutoff30 = today.minusDays(30);
        List<WellnessEntry> last30 = new ArrayList<>();
        for (WellnessEntry w : allWellness) {
            if (!w.getLocalDate().isBefore(cutoff30)) {
                last30.add(w);
            }
        }
        StatsCalculator.WellnessSummary avg30 = StatsCalculator.computeWellnessSummary(last30, allRuns, allRuns, allWellness, prefs);
        StatsCalculator.TrainingInsights load = StatsCalculator.computeInsights(allRuns);

        // ---------- MORNING REPORT METRICS ----------
        int score = 0;
        int signals = 0;
        boolean lowSleepDebt = false;
        boolean lowHrvFlag = false;

        if (latest != null && (latest.sleepSecs > 3600 || latest.sleepScore > 0)) {
            if (latest.sleepSecs > 3600) {
                int h = latest.sleepSecs / 3600;
                int m = (latest.sleepSecs % 3600) / 60;
                data.sleepHeadline = String.format(Locale.US, "%dh %02dm", h, m);
                if (latest.sleepSecs < 7 * 3600) lowSleepDebt = true;
            }
            if (latest.sleepScore > 0) {
                if (data.sleepHeadline.equals("--")) {
                    data.sleepHeadline = String.format(Locale.US, "Score %.0f", latest.sleepScore);
                } else {
                    data.sleepDetail = String.format(Locale.US, "Sleep Score: %.0f / 100", latest.sleepScore);
                }
                signals++;
                if (latest.sleepScore >= 80) score += 2;
                else if (latest.sleepScore >= 65) score += 1;
                else lowSleepDebt = true;
            } else if (latest.sleepSecs >= 7 * 3600) {
                signals++;
                score += 2;
                data.sleepDetail = "Solid duration";
            } else if (latest.sleepSecs >= 6 * 3600) {
                signals++;
                score += 1;
                data.sleepDetail = "Slightly short";
            }
            if (avg30.avgSleepHours > 0) {
                String avgStr = String.format(Locale.US, "30d avg: %.1fh", avg30.avgSleepHours);
                data.sleepDetail = data.sleepDetail.isEmpty() ? avgStr : (data.sleepDetail + " • " + avgStr);
            }
            if (latest.sleepDeepSecs > 0 || latest.sleepRemSecs > 0) {
                data.sleepDetail += String.format(Locale.US, "\nDeep %dm • REM %dm",
                        latest.sleepDeepSecs / 60, latest.sleepRemSecs / 60);
            }
        } else {
            data.sleepDetail = "Sync watch to Garmin Connect";
        }

        if (latest != null && latest.hrv > 0) {
            data.hrvHeadline = String.format(Locale.US, "%.0f ms", latest.hrv);
            if (avg30.avgHrv > 0) {
                double ratio = latest.hrv / avg30.avgHrv;
                signals++;
                String status;
                if (ratio >= 0.95) {
                    status = "Balanced";
                    score += 2;
                } else if (ratio >= 0.85) {
                    status = "Slightly low";
                    score += 1;
                } else {
                    status = "Low";
                    lowHrvFlag = true;
                }
                data.hrvDetail = String.format(Locale.US, "%s • 30d avg %.0f ms", status, avg30.avgHrv);
            } else {
                data.hrvDetail = "Overnight rMSSD";
            }
        } else {
            data.hrvDetail = "No recent HRV";
        }

        if (latest != null && latest.restingHr > 25) {
            data.rhrHeadline = String.format(Locale.US, "%.0f bpm", latest.restingHr);
            if (avg30.avgRestingHr > 25) {
                double diff = latest.restingHr - avg30.avgRestingHr;
                signals++;
                if (diff <= 1.5) score += 2;
                else if (diff <= 4.0) score += 1;
                data.rhrDetail = String.format(Locale.US, "30d avg %.0f bpm (%+.0f)", avg30.avgRestingHr, diff);
            } else {
                data.rhrDetail = "Morning resting HR";
            }
        } else {
            data.rhrDetail = "No recent RHR";
        }

        if (avg30.avgVo2max > 0) {
            data.vo2Headline = String.format(Locale.US, "%.1f%s", avg30.avgVo2max, avg30.vo2IsEstimated ? " (est)" : "");
        }
        data.loadDetail = String.format(
                Locale.US,
                "7d: %s • ACWR %.2f • Streak: %dw",
                FormatUtils.formatDistance(load.last7DaysMeters, useMiles),
                load.acwr,
                load.currentWeekStreak
        );

        // Garmin Personal API Body Battery, Stress & Steps
        boolean highStressFlag = false;
        boolean lowBodyBatteryFlag = false;
        if (latest != null && latest.hasBodyBattery()) {
            int morningBb = latest.getBestBodyBatteryMorning();
            int currentBb = latest.getBestBodyBatteryCurrent();
            data.bodyBatteryHeadline = morningBb + " / 100";
            if (currentBb > 0 && currentBb != morningBb) {
                data.bodyBatteryDetail = String.format(Locale.US, "Current/Low: %d • Peak: %d", currentBb, morningBb);
            } else {
                data.bodyBatteryDetail = "Garmin morning charge";
            }
            signals++;
            if (morningBb >= 75) score += 2;
            else if (morningBb >= 50) score += 1;
            else lowBodyBatteryFlag = true;
            if (currentBb > 0 && currentBb <= 20) lowBodyBatteryFlag = true;
        } else {
            data.bodyBatteryDetail = prefs.isGarminPersonalConnected()
                    ? "Sync Garmin watch for Body Battery"
                    : "Add Garmin Personal API key in Settings";
        }

        if (latest != null && (latest.avgStress > 0 || latest.steps > 0)) {
            if (latest.avgStress > 0) {
                String sLabel = latest.avgStress <= 25 ? "Rest"
                        : (latest.avgStress <= 40 ? "Low"
                        : (latest.avgStress <= 60 ? "Moderate" : "High"));
                data.stressStepsHeadline = latest.avgStress + " (" + sLabel + ")";
                if (latest.avgStress >= 42) highStressFlag = true;
            } else {
                data.stressStepsHeadline = String.format(Locale.US, "%,d steps", latest.steps);
            }
            List<String> sBits = new ArrayList<>();
            if (latest.steps > 0) sBits.add(String.format(Locale.US, "%,d steps today", latest.steps));
            if (avg30.avgStress > 0) sBits.add(String.format(Locale.US, "30d avg stress %.0f", avg30.avgStress));
            data.stressStepsDetail = sBits.isEmpty() ? "Garmin all-day tracking" : String.join(" • ", sBits);
        } else {
            data.stressStepsDetail = prefs.isGarminPersonalConnected()
                    ? "Sync Garmin watch for Stress & Steps"
                    : "Add Garmin Personal API key in Settings";
        }

        if (signals == 0) {
            data.readinessBadge = "Morning Summary";
            data.todayWorkoutSuggestion = "Sync your Garmin watch to Garmin Connect, then pull down to refresh for your personalized readiness & run guidance.";
        } else {
            double pct = score / (signals * 2.0);
            if (load.acwr > 1.45) {
                data.readinessBadge = "High Load — Recover";
                data.todayWorkoutSuggestion = String.format(
                        Locale.US,
                        "Your 7-day volume is spiking (ACWR %.2f). Protect your legs with a rest day or a short, very easy 30-min shakeout.",
                        load.acwr
                );
            } else if (pct >= 0.80) {
                data.readinessBadge = "Ready to Go";
                data.todayWorkoutSuggestion = "Recovery signals (sleep, HRV, resting HR) look strong today! Great green light for a tempo run, intervals, or a confident aerobic session.";
            } else if (pct >= 0.50) {
                data.readinessBadge = "Moderate Readiness";
                data.todayWorkoutSuggestion = "Good steady baseline today. Aim for an easy conversational aerobic run (keep HR comfortable) and save hard efforts for peak recovery days.";
            } else {
                data.readinessBadge = "Take It Easy";
                data.todayWorkoutSuggestion = "Sleep or HRV dipped below your 30-day baseline. Keep today gentle (short easy jog, walk, or full rest) and prioritize tonight's sleep.";
            }
        }

        if (forecast != null && forecast.today != null) {
            WeatherClient.TodayForecast tf = forecast.today;
            data.todayWeatherHeadline = FormatUtils.formatTemp(tf.currentTempC, useMiles)
                    + " (" + FormatUtils.formatTemp(tf.minTempC, useMiles) + "–" + FormatUtils.formatTemp(tf.maxTempC, useMiles) + ")";
            StringBuilder wx = new StringBuilder();
            if (tf.windKmh >= 0) {
                wx.append("Wind ").append(FormatUtils.formatWind(tf.windKmh, useMiles));
                if (tf.gustKmh >= 0) {
                    wx.append(" (gusts ").append(FormatUtils.formatWind(tf.gustKmh, useMiles)).append(")");
                }
            }
            if (tf.rainChancePct >= 0) {
                if (wx.length() > 0) wx.append(" • ");
                wx.append("Rain ").append(tf.rainChancePct).append("%");
            }
            wx.append("\n").append(buildGearTip(tf));
            data.todayWeatherDetail = wx.toString();
        } else {
            data.todayWeatherDetail = "Set your Home City in You → Settings for daily running forecasts.";
        }

        List<String> mBits = new ArrayList<>();
        if (!data.bodyBatteryHeadline.equals("--")) mBits.add("BB " + data.bodyBatteryHeadline);
        if (!data.sleepHeadline.equals("--")) mBits.add("Sleep " + data.sleepHeadline);
        if (!data.hrvHeadline.equals("--")) mBits.add("HRV " + data.hrvHeadline);
        if (!data.rhrHeadline.equals("--")) mBits.add("RHR " + data.rhrHeadline);
        if (forecast != null && forecast.today != null) mBits.add(FormatUtils.formatTemp(forecast.today.currentTempC, useMiles));
        data.morningShortSummary = mBits.isEmpty() ? data.todayWorkoutSuggestion : String.join(" • ", mBits);

        // ---------- EVENING REPORT METRICS (Garmin Forerunner 570/970 style) ----------
        List<RunActivity> todaysRuns = new ArrayList<>();
        double todayDistM = 0.0;
        int todayMovingSec = 0;
        for (RunActivity r : allRuns) {
            if (today.equals(r.getLocalDate())) {
                todaysRuns.add(r);
                todayDistM += r.distanceMeters;
                todayMovingSec += r.movingTimeSeconds;
            }
        }

        StatsCalculator.SummaryStats wkSum = StatsCalculator.computeSummary(StatsCalculator.filterByPeriod(allRuns, 0));
        StatsCalculator.SummaryStats prevWkSum = StatsCalculator.computeSummary(StatsCalculator.filterByPreviousPeriod(allRuns, 0));

        if (!todaysRuns.isEmpty()) {
            RunActivity mainRun = todaysRuns.get(0);
            data.eveningBadge = todayMovingSec >= 4500 ? "Big Effort Day" : "Run Complete";
            data.todayRecapHeadline = FormatUtils.formatDistance(todayDistM, useMiles) + " • " + FormatUtils.formatDuration(todayMovingSec);
            StringBuilder rec = new StringBuilder();
            rec.append(mainRun.name).append(" — avg pace ").append(FormatUtils.formatPace(mainRun.getPaceSeconds(useMiles), useMiles));
            if (mainRun.averageHeartrate > 40) {
                rec.append(", avg HR ").append(FormatUtils.formatHr(mainRun.averageHeartrate));
            }
            rec.append(String.format(
                    Locale.US,
                    "\nThis week: %s (%d runs) vs Last week: %s",
                    FormatUtils.formatDistance(wkSum.totalDistanceMeters, useMiles),
                    wkSum.runCount,
                    FormatUtils.formatDistance(prevWkSum.totalDistanceMeters, useMiles)
            ));
            data.todayRecapDetail = rec.toString();
        } else {
            data.eveningBadge = "Recovery Day";
            data.todayRecapHeadline = "Rest / Cross-Training Day";
            data.todayRecapDetail = String.format(
                    Locale.US,
                    "No run logged today — recovery is where fitness adapts.\nThis week: %s (%d runs) vs Last week: %s",
                    FormatUtils.formatDistance(wkSum.totalDistanceMeters, useMiles),
                    wkSum.runCount,
                    FormatUtils.formatDistance(prevWkSum.totalDistanceMeters, useMiles)
            );
        }
        if (latest != null && (latest.hasBodyBattery() || latest.avgStress > 0 || latest.steps > 0)) {
            List<String> evGarmin = new ArrayList<>();
            if (latest.hasBodyBattery()) {
                int cur = latest.getBestBodyBatteryCurrent();
                evGarmin.add("Body Battery: " + (cur > 0 ? cur : latest.getBestBodyBatteryMorning()) + "/100");
            }
            if (latest.avgStress > 0) evGarmin.add("Avg Stress: " + latest.avgStress);
            if (latest.steps > 0) evGarmin.add(String.format(Locale.US, "%,d steps", latest.steps));
            data.todayRecapDetail += "\n" + String.join(" • ", evGarmin);
        }

        // Sleep Coach: compute tonight's recommended sleep need (minutes)
        int sleepNeedMin = 465; // 7h 45m baseline for active runners
        List<String> sleepReasons = new ArrayList<>();
        if (todayMovingSec >= 4500) {
            sleepNeedMin += 35;
            sleepReasons.add("long run strain");
        } else if (todayMovingSec >= 2400) {
            sleepNeedMin += 20;
            sleepReasons.add("today's run");
        }
        if (lowSleepDebt) {
            sleepNeedMin += 25;
            sleepReasons.add("recent sleep debt");
        }
        if (lowHrvFlag || load.acwr > 1.30) {
            sleepNeedMin += 20;
            sleepReasons.add("elevated training load");
        }
        if (highStressFlag || lowBodyBatteryFlag) {
            sleepNeedMin += 20;
            sleepReasons.add("high stress / drained Body Battery");
        }
        sleepNeedMin = Math.max(450, Math.min(555, sleepNeedMin)); // 7h30m to 9h15m
        // Round to nearest 15 mins for a clean Garmin-style target
        sleepNeedMin = ((sleepNeedMin + 7) / 15) * 15;

        int needH = sleepNeedMin / 60;
        int needM = sleepNeedMin % 60;
        data.sleepNeedHeadline = String.format(Locale.US, "%dh %02dm", needH, needM);

        // Suggested bedtime based on user's Morning Report wake time minus sleep need
        int wakeTotalMin = prefs.getMorningReportHour() * 60 + prefs.getMorningReportMinute();
        int bedTotalMin = ((wakeTotalMin - sleepNeedMin) % 1440 + 1440) % 1440;
        data.suggestedBedtime = String.format(Locale.US, "%02d:%02d", bedTotalMin / 60, bedTotalMin % 60);

        String reasonText = sleepReasons.isEmpty()
                ? "standard aerobic recovery baseline"
                : String.join(" + ", sleepReasons);
        data.sleepNeedDetail = String.format(
                Locale.US,
                "Target bedtime around %s (for %02d:%02d wake-up)\nAdjusted for %s.",
                data.suggestedBedtime,
                prefs.getMorningReportHour(),
                prefs.getMorningReportMinute(),
                reasonText
        );

        // Tomorrow's Workout Preview
        int consecutiveDays = countConsecutiveRunDays(allRuns, today);
        if (load.acwr > 1.40 || consecutiveDays >= 4) {
            data.tomorrowWorkoutTitle = "Recovery or Rest Day";
            data.tomorrowWorkoutDetail = consecutiveDays >= 4
                    ? "You've run " + consecutiveDays + " days in a row — take a rest day or short 25-min recovery jog tomorrow."
                    : "Weekly load is elevated — keep tomorrow light and easy to absorb your recent training.";
        } else if (todayMovingSec >= 4200) {
            data.tomorrowWorkoutTitle = "Easy Recovery Run (30–40 min)";
            data.tomorrowWorkoutDetail = "After today's longer effort, keep tomorrow's pace relaxed and conversational (low HR zone) or take a rest day.";
        } else if (todaysRuns.isEmpty()) {
            data.tomorrowWorkoutTitle = "Steady Aerobic or Quality Session";
            data.tomorrowWorkoutDetail = "With fresh legs from today's rest, tomorrow is a great window for a steady 45–60 min run or structured tempo/strides.";
        } else {
            data.tomorrowWorkoutTitle = "Easy Aerobic Builder (40–55 min)";
            data.tomorrowWorkoutDetail = "Stack another consistent easy aerobic run tomorrow—focus on smooth cadence and relaxed heart rate.";
        }

        // Tomorrow's Weather Outlook
        if (forecast != null && forecast.tomorrow != null) {
            WeatherClient.TodayForecast tm = forecast.tomorrow;
            data.tomorrowWeatherHeadline = FormatUtils.formatTemp(tm.minTempC, useMiles)
                    + " – " + FormatUtils.formatTemp(tm.maxTempC, useMiles);
            StringBuilder twx = new StringBuilder();
            if (tm.windKmh >= 0) {
                twx.append("Wind ").append(FormatUtils.formatWind(tm.windKmh, useMiles));
                if (tm.gustKmh >= 0) {
                    twx.append(" (gusts ").append(FormatUtils.formatWind(tm.gustKmh, useMiles)).append(")");
                }
            }
            if (tm.rainChancePct >= 0) {
                if (twx.length() > 0) twx.append(" • ");
                twx.append("Rain chance ").append(tm.rainChancePct).append("%");
            }
            twx.append("\n").append(buildGearTip(tm));
            data.tomorrowWeatherDetail = twx.toString();
        } else {
            data.tomorrowWeatherDetail = "Set your Home City in You → Settings for tomorrow's forecast.";
        }

        data.eveningShortSummary = "Sleep need: " + data.sleepNeedHeadline
                + " (bed ~" + data.suggestedBedtime + ") • Tomorrow: " + data.tomorrowWorkoutTitle;

        return data;
    }

    public static void syncAndPost(Context context) {
        Context appCtx = context.getApplicationContext();
        ensureChannel(appCtx);
        if (!hasNotificationPermission(appCtx)) return;

        DailyReportData d = buildReportData(appCtx, true);

        StringBuilder body = new StringBuilder();
        if (!d.bodyBatteryHeadline.equals("--")) {
            body.append("Body Battery: ").append(d.bodyBatteryHeadline);
            if (!d.stressStepsHeadline.equals("--")) body.append(" • Stress: ").append(d.stressStepsHeadline);
            body.append("\n");
        }
        body.append("Sleep: ").append(d.sleepHeadline);
        if (!d.sleepDetail.isEmpty()) body.append(" (").append(d.sleepDetail).append(")");
        body.append("\nHRV: ").append(d.hrvHeadline);
        if (!d.hrvDetail.isEmpty()) body.append(" • ").append(d.hrvDetail);
        body.append("\nResting HR: ").append(d.rhrHeadline);
        if (!d.vo2Headline.equals("--")) body.append(" • VO2 Max: ").append(d.vo2Headline);
        if (!d.todayWeatherHeadline.equals("--")) {
            body.append("\nWeather: ").append(d.todayWeatherHeadline);
        }
        body.append("\nTap to open your full Morning Report.");

        Intent openIntent = new Intent(appCtx, ReportActivity.class);
        openIntent.putExtra(ReportActivity.EXTRA_MODE, ReportActivity.MODE_MORNING);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                appCtx,
                NOTIF_ID_MORNING,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, CHANNEL_MORNING)
                .setSmallIcon(R.drawable.ic_runs)
                .setColor(ContextCompat.getColor(appCtx, R.color.brand_blue_primary))
                .setContentTitle("Morning Report • " + d.readinessBadge)
                .setContentText(d.morningShortSummary)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body.toString()))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(contentIntent)
                .setAutoCancel(true);

        NotificationManagerCompat.from(appCtx).notify(NOTIF_ID_MORNING, builder.build());
    }

    public static void syncAndPostEvening(Context context) {
        Context appCtx = context.getApplicationContext();
        ensureChannel(appCtx);
        if (!hasNotificationPermission(appCtx)) return;

        DailyReportData d = buildReportData(appCtx, true);

        StringBuilder body = new StringBuilder();
        body.append("Today: ").append(d.todayRecapHeadline).append("\n");
        body.append("Sleep Need: ").append(d.sleepNeedHeadline)
                .append(" (bedtime ~").append(d.suggestedBedtime).append(")\n");
        body.append("Tomorrow's Run: ").append(d.tomorrowWorkoutTitle).append("\n");
        if (!d.tomorrowWeatherHeadline.equals("--")) {
            body.append("Tomorrow's Weather: ").append(d.tomorrowWeatherHeadline).append("\n");
        }
        body.append("Tap to open your full Evening Report.");

        Intent openIntent = new Intent(appCtx, ReportActivity.class);
        openIntent.putExtra(ReportActivity.EXTRA_MODE, ReportActivity.MODE_EVENING);
        openIntent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent contentIntent = PendingIntent.getActivity(
                appCtx,
                NOTIF_ID_EVENING,
                openIntent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE
        );

        NotificationCompat.Builder builder = new NotificationCompat.Builder(appCtx, CHANNEL_EVENING)
                .setSmallIcon(R.drawable.ic_runs)
                .setColor(ContextCompat.getColor(appCtx, R.color.brand_indigo))
                .setContentTitle("Evening Report • " + d.eveningBadge)
                .setContentText(d.eveningShortSummary)
                .setStyle(new NotificationCompat.BigTextStyle().bigText(body.toString()))
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .setContentIntent(contentIntent)
                .setAutoCancel(true);

        NotificationManagerCompat.from(appCtx).notify(NOTIF_ID_EVENING, builder.build());
    }

    private static int countConsecutiveRunDays(List<RunActivity> runs, LocalDate today) {
        if (runs == null || runs.isEmpty()) return 0;
        java.util.Set<LocalDate> dates = new java.util.HashSet<>();
        for (RunActivity r : runs) dates.add(r.getLocalDate());
        int streak = 0;
        LocalDate cursor = today;
        while (dates.contains(cursor)) {
            streak++;
            cursor = cursor.minusDays(1);
        }
        return streak;
    }

    private static String buildGearTip(WeatherClient.TodayForecast fc) {
        if (fc.rainChancePct >= 55) {
            return "Kit tip: High chance of rain — cap and light water-resistant layer.";
        }
        if (fc.windKmh >= 24 || fc.gustKmh >= 40) {
            return "Kit tip: Breezy / gusty conditions — windbreaker helpful, expect slightly higher HR into headwinds.";
        }
        if (fc.currentTempC < 6.0) {
            return "Kit tip: Cold air — long sleeves, gloves, and warm-up slowly.";
        }
        if (fc.currentTempC < 14.0) {
            return "Kit tip: Crisp ideal running conditions — light tee or thin long sleeve.";
        }
        if (fc.currentTempC < 21.0) {
            return "Kit tip: Mild — shorts and singlet/t-shirt.";
        }
        return "Kit tip: Warm — hydrate early and expect HR to drift higher.";
    }

    private static WellnessEntry findLatestMorningEntry(List<WellnessEntry> allWellness) {
        if (allWellness == null || allWellness.isEmpty()) return null;
        LocalDate twoDaysAgo = LocalDate.now().minusDays(2);
        for (WellnessEntry w : allWellness) {
            if (!w.getLocalDate().isBefore(twoDaysAgo)
                    && (w.sleepSecs > 3600 || w.sleepScore > 0 || w.hrv > 0 || w.restingHr > 25 || w.hasBodyBattery() || w.avgStress > 0)) {
                return w;
            }
        }
        return allWellness.get(0);
    }
}
