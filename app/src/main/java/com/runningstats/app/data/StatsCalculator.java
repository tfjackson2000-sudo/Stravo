package com.runningstats.app.data;

import com.runningstats.app.model.RunActivity;
import com.runningstats.app.model.WellnessEntry;
import com.runningstats.app.util.FormatUtils;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.format.DateTimeFormatter;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

public class StatsCalculator {

    public static class SummaryStats {
        public int runCount;
        public double totalDistanceMeters;
        public long totalMovingSeconds;
        public double totalElevationMeters;
        public double avgHr;
        public int hrRunCount;
        public RunActivity longestRun;
        public RunActivity fastestRun; // >= 5km
        public RunActivity biggestClimbRun;

        public double getAvgPaceSeconds(boolean useMiles) {
            double dist = totalDistanceMeters / (useMiles ? RunActivity.METERS_PER_MILE : RunActivity.METERS_PER_KM);
            if (dist <= 0.01 || totalMovingSeconds <= 0) {
                return 0.0;
            }
            return totalMovingSeconds / dist;
        }
    }

    public static class TrainingInsights {
        public int currentWeekStreak;
        public int longestWeekStreak;
        public double last7DaysMeters;
        public double weeklyAvg28DaysMeters;
        public double acwr;
        public double recentEfficiency; // last 90d meters/beat
        public double priorEfficiency;  // 90-180d meters/beat
        public double efficiencyChangePct;
    }

    public static class BestEffort {
        public final String label;
        public final long estimatedSeconds;
        public final double paceSecPerKm;
        public final RunActivity sourceRun;

        public BestEffort(String label, long estimatedSeconds, double paceSecPerKm, RunActivity sourceRun) {
            this.label = label;
            this.estimatedSeconds = estimatedSeconds;
            this.paceSecPerKm = paceSecPerKm;
            this.sourceRun = sourceRun;
        }
    }

    public static class HrZonePaceRow {
        public final String label;
        public int recentCount;
        public double recentPaceSecPerKm;
        public int olderCount;
        public double olderPaceSecPerKm;

        public HrZonePaceRow(String label) {
            this.label = label;
        }
    }

    public static class WeatherBucketStat {
        public final String label;
        public final String shortLabel;
        public int runCount;
        public double avgPaceSecPerKm;
        public double avgHr;
        public double avgEfficiency;

        public WeatherBucketStat(String label, String shortLabel) {
            this.label = label;
            this.shortLabel = shortLabel;
        }
    }

    public static class WeatherAnalysis {
        public int weatherRunCount;
        public final List<WeatherBucketStat> tempBands = new ArrayList<>();
        public WeatherBucketStat calmStat;
        public WeatherBucketStat windyStat;
        public WeatherBucketStat dryStat;
        public WeatherBucketStat wetStat;
    }

    public static class WellnessSummary {
        public double latestVo2max;
        public double avgVo2max;
        public boolean vo2IsEstimated;
        public String latestVo2Date = "";
        public double latestRestingHr;
        public double avgRestingHr;
        public double latestHrv;
        public double avgHrv;
        public double latestSleepScore;
        public double avgSleepScore;
        public double avgSleepHours;
        public double latestWeight;
        public double avgBodyBatteryHigh;
        public int latestBodyBattery;
        public double avgStress;
        public double avgSteps;
        public int entryCount;
    }

    public static class MonthlyPoint {
        public final YearMonth yearMonth;
        public final String label;
        public double distanceMeters;
        public long movingSeconds;
        public double hrWeightedSum;
        public long hrSeconds;
        public double effWeightedSum;
        public long effSeconds;
        public int runCount;

        public MonthlyPoint(YearMonth ym, String label) {
            this.yearMonth = ym;
            this.label = label;
        }

        public double getDistance(boolean useMiles) {
            return distanceMeters / (useMiles ? RunActivity.METERS_PER_MILE : RunActivity.METERS_PER_KM);
        }

        public double getAvgPaceMinutes(boolean useMiles) {
            double dist = getDistance(useMiles);
            if (dist <= 0.01 || movingSeconds <= 0) {
                return 0.0;
            }
            return (movingSeconds / dist) / 60.0;
        }

        public double getAvgHr() {
            if (hrSeconds <= 0) return 0.0;
            return hrWeightedSum / hrSeconds;
        }

        public double getAvgEfficiency() {
            if (effSeconds <= 0) return 0.0;
            return effWeightedSum / effSeconds;
        }
    }

    public static class MonthlyWellnessPoint {
        public final YearMonth yearMonth;
        public final String label;
        public double vo2Sum;
        public int vo2Count;
        public double rhrSum;
        public int rhrCount;
        public double hrvSum;
        public int hrvCount;

        public MonthlyWellnessPoint(YearMonth ym, String label) {
            this.yearMonth = ym;
            this.label = label;
        }

        public double getAvgVo2() {
            return vo2Count > 0 ? vo2Sum / vo2Count : 0.0;
        }

        public double getAvgRhr() {
            return rhrCount > 0 ? rhrSum / rhrCount : 0.0;
        }

        public double getAvgHrv() {
            return hrvCount > 0 ? hrvSum / hrvCount : 0.0;
        }
    }

    public static SummaryStats computeSummary(List<RunActivity> runs) {
        SummaryStats s = new SummaryStats();
        if (runs == null) return s;
        double hrSum = 0.0;
        for (RunActivity r : runs) {
            s.runCount++;
            s.totalDistanceMeters += r.distanceMeters;
            s.totalMovingSeconds += r.movingTimeSeconds;
            s.totalElevationMeters += r.elevationGainMeters;

            if (r.averageHeartrate > 40.0) {
                hrSum += r.averageHeartrate;
                s.hrRunCount++;
            }
            if (s.longestRun == null || r.distanceMeters > s.longestRun.distanceMeters) {
                s.longestRun = r;
            }
            if (r.distanceMeters >= 4800.0 && r.movingTimeSeconds > 0) {
                if (s.fastestRun == null || r.getPaceSeconds(false) < s.fastestRun.getPaceSeconds(false)) {
                    s.fastestRun = r;
                }
            }
            if (s.biggestClimbRun == null || r.elevationGainMeters > s.biggestClimbRun.elevationGainMeters) {
                s.biggestClimbRun = r;
            }
        }
        if (s.hrRunCount > 0) {
            s.avgHr = hrSum / s.hrRunCount;
        }
        return s;
    }

    public static List<BestEffort> computePersonalBests(List<RunActivity> allRuns) {
        List<BestEffort> list = new ArrayList<>();
        if (allRuns == null || allRuns.isEmpty()) return list;

        addBestForDistance(list, allRuns, "5K", 4900.0, 5000.0);
        addBestForDistance(list, allRuns, "10K", 9800.0, 10000.0);
        addBestForDistance(list, allRuns, "Half Marathon", 20900.0, 21097.5);
        addBestForDistance(list, allRuns, "Marathon", 41800.0, 42195.0);
        return list;
    }

    private static void addBestForDistance(
            List<BestEffort> out,
            List<RunActivity> runs,
            String label,
            double minMeters,
            double exactTargetMeters
    ) {
        RunActivity best = null;
        double bestPaceSecPerKm = Double.MAX_VALUE;
        for (RunActivity r : runs) {
            if (r.distanceMeters >= minMeters && r.movingTimeSeconds > 60) {
                double pace = r.getPaceSeconds(false);
                if (pace > 150.0 && pace < bestPaceSecPerKm) {
                    bestPaceSecPerKm = pace;
                    best = r;
                }
            }
        }
        if (best != null) {
            long estSec = Math.round(bestPaceSecPerKm * (exactTargetMeters / 1000.0));
            out.add(new BestEffort(label, estSec, bestPaceSecPerKm, best));
        }
    }

    /**
     * Compares average pace in 4 heart-rate bands: Recent 90 days vs Prior history (older than 90 days).
     */
    public static List<HrZonePaceRow> computeHrZonePaceComparison(List<RunActivity> allRuns) {
        HrZonePaceRow[] rows = {
                new HrZonePaceRow("Easy (<135 bpm)"),
                new HrZonePaceRow("Steady (135–149 bpm)"),
                new HrZonePaceRow("Tempo (150–164 bpm)"),
                new HrZonePaceRow("Hard (165+ bpm)")
        };
        if (allRuns == null || allRuns.isEmpty()) {
            List<HrZonePaceRow> empty = new ArrayList<>();
            Collections.addAll(empty, rows);
            return empty;
        }

        LocalDate cutoff = LocalDate.now().minusDays(90);
        double[] recentDist = new double[4];
        long[] recentSec = new long[4];
        double[] olderDist = new double[4];
        long[] olderSec = new long[4];

        for (RunActivity r : allRuns) {
            if (r.averageHeartrate <= 40.0 || r.distanceMeters < 1500.0 || r.movingTimeSeconds <= 60) {
                continue;
            }
            int band;
            if (r.averageHeartrate < 135.0) {
                band = 0;
            } else if (r.averageHeartrate < 150.0) {
                band = 1;
            } else if (r.averageHeartrate < 165.0) {
                band = 2;
            } else {
                band = 3;
            }

            if (!r.getLocalDate().isBefore(cutoff)) {
                rows[band].recentCount++;
                recentDist[band] += r.distanceMeters;
                recentSec[band] += r.movingTimeSeconds;
            } else {
                rows[band].olderCount++;
                olderDist[band] += r.distanceMeters;
                olderSec[band] += r.movingTimeSeconds;
            }
        }

        List<HrZonePaceRow> result = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            if (recentDist[i] > 100.0) {
                rows[i].recentPaceSecPerKm = recentSec[i] / (recentDist[i] / 1000.0);
            }
            if (olderDist[i] > 100.0) {
                rows[i].olderPaceSecPerKm = olderSec[i] / (olderDist[i] / 1000.0);
            }
            if (rows[i].recentCount > 0 || rows[i].olderCount > 0) {
                result.add(rows[i]);
            }
        }
        return result;
    }

    public static WeatherAnalysis computeWeatherAnalysis(List<RunActivity> allRuns, boolean useMiles) {
        WeatherAnalysis wa = new WeatherAnalysis();
        if (allRuns == null || allRuns.isEmpty()) return wa;

        String[] labels = useMiles
                ? new String[]{"Cold (<46°F)", "Cool/Ideal (46–59°F)", "Mild (59–70°F)", "Warm (>70°F)"}
                : new String[]{"Cold (<8°C)", "Cool/Ideal (8–15°C)", "Mild (15–21°C)", "Warm (>21°C)"};
        String[] shortLabels = useMiles
                ? new String[]{"<46°F", "46–59°F", "59–70°F", ">70°F"}
                : new String[]{"<8°C", "8–15°C", "15–21°C", ">21°C"};

        List<RunActivity>[] tempGroups = new ArrayList[4];
        for (int i = 0; i < 4; i++) tempGroups[i] = new ArrayList<>();
        List<RunActivity> calmRuns = new ArrayList<>();
        List<RunActivity> windyRuns = new ArrayList<>();
        List<RunActivity> dryRuns = new ArrayList<>();
        List<RunActivity> wetRuns = new ArrayList<>();

        for (RunActivity r : allRuns) {
            if (!r.hasWeather() || r.distanceMeters < 1500.0 || r.movingTimeSeconds <= 60) continue;
            wa.weatherRunCount++;
            double t = r.tempC;
            if (t < 8.0) tempGroups[0].add(r);
            else if (t < 15.0) tempGroups[1].add(r);
            else if (t < 21.0) tempGroups[2].add(r);
            else tempGroups[3].add(r);

            if (r.windKmh >= 0.0) {
                if (r.windKmh >= 20.0) windyRuns.add(r);
                else calmRuns.add(r);
            }
            if (r.precipMm >= 0.0) {
                if (r.precipMm >= 0.3) wetRuns.add(r);
                else dryRuns.add(r);
            }
        }

        for (int i = 0; i < 4; i++) {
            wa.tempBands.add(summarizeWeatherBucket(labels[i], shortLabels[i], tempGroups[i]));
        }
        wa.calmStat = summarizeWeatherBucket(useMiles ? "Calm (<12 mph)" : "Calm (<20 km/h)", "Calm", calmRuns);
        wa.windyStat = summarizeWeatherBucket(useMiles ? "Windy (12+ mph)" : "Windy (20+ km/h)", "Windy", windyRuns);
        wa.dryStat = summarizeWeatherBucket("Dry", "Dry", dryRuns);
        wa.wetStat = summarizeWeatherBucket("Rainy", "Rain", wetRuns);
        return wa;
    }

    private static WeatherBucketStat summarizeWeatherBucket(String label, String shortLabel, List<RunActivity> runs) {
        WeatherBucketStat st = new WeatherBucketStat(label, shortLabel);
        if (runs == null || runs.isEmpty()) return st;
        double distMeters = 0.0;
        long movingSec = 0L;
        double hrSum = 0.0;
        long hrSec = 0L;
        double effSum = 0.0;
        long effSec = 0L;
        for (RunActivity r : runs) {
            st.runCount++;
            distMeters += r.distanceMeters;
            movingSec += r.movingTimeSeconds;
            if (r.averageHeartrate > 40.0) {
                hrSum += r.averageHeartrate * r.movingTimeSeconds;
                hrSec += r.movingTimeSeconds;
            }
            double eff = r.getAerobicEfficiency();
            if (eff > 0.0) {
                effSum += eff * r.movingTimeSeconds;
                effSec += r.movingTimeSeconds;
            }
        }
        if (distMeters > 100.0) st.avgPaceSecPerKm = movingSec / (distMeters / 1000.0);
        if (hrSec > 0) st.avgHr = hrSum / hrSec;
        if (effSec > 0) st.avgEfficiency = effSum / effSec;
        return st;
    }

    public static List<RunActivity> filterByPreviousPeriod(List<RunActivity> allRuns, int periodIndex) {
        // 0 = Last Week (prev Mon-Sun), 1 = Last Month, 2 = Last Year
        if (allRuns == null || allRuns.isEmpty() || periodIndex < 0 || periodIndex > 2) {
            return Collections.emptyList();
        }
        LocalDate today = LocalDate.now();
        LocalDate thisWeekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate prevWeekStart = thisWeekStart.minusWeeks(1);
        LocalDate prevWeekEnd = thisWeekStart.minusDays(1);
        YearMonth prevMonth = YearMonth.now().minusMonths(1);
        int prevYear = today.getYear() - 1;

        List<RunActivity> filtered = new ArrayList<>();
        for (RunActivity r : allRuns) {
            LocalDate d = r.getLocalDate();
            if (periodIndex == 0 && !d.isBefore(prevWeekStart) && !d.isAfter(prevWeekEnd)) {
                filtered.add(r);
            } else if (periodIndex == 1 && YearMonth.from(d).equals(prevMonth)) {
                filtered.add(r);
            } else if (periodIndex == 2 && d.getYear() == prevYear) {
                filtered.add(r);
            }
        }
        return filtered;
    }

    public static List<WellnessEntry> filterWellnessByPeriod(List<WellnessEntry> allWellness, int periodIndex) {
        // 0 = This Week, 1 = This Month, 2 = This Year, 3 = All Time
        if (allWellness == null || allWellness.isEmpty() || periodIndex == 3) {
            return allWellness != null ? allWellness : Collections.emptyList();
        }
        LocalDate today = LocalDate.now();
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<WellnessEntry> filtered = new ArrayList<>();
        for (WellnessEntry w : allWellness) {
            LocalDate d = w.getLocalDate();
            if (periodIndex == 0 && !d.isBefore(weekStart) && !d.isAfter(today)) {
                filtered.add(w);
            } else if (periodIndex == 1 && d.getYear() == today.getYear() && d.getMonthValue() == today.getMonthValue()) {
                filtered.add(w);
            } else if (periodIndex == 2 && d.getYear() == today.getYear()) {
                filtered.add(w);
            }
        }
        return filtered;
    }

    public static double estimateRunVo2Max(RunActivity r, double restingHr, double maxHr) {
        if (r == null || r.averageHeartrate < 95.0 || r.movingTimeSeconds < 720 || r.distanceMeters < 1500.0) {
            return 0.0;
        }
        double rhr = (restingHr >= 35.0 && restingHr <= 85.0) ? restingHr : 55.0;
        double mhr = (maxHr >= 155.0 && maxHr <= 215.0) ? maxHr : 188.0;
        if (mhr <= rhr + 40.0) return 0.0;

        double vMetersPerMin = r.distanceMeters / (r.movingTimeSeconds / 60.0);
        if (vMetersPerMin < 90.0 || vMetersPerMin > 420.0) return 0.0;

        // ACSM / Jack Daniels running oxygen cost formula
        double vo2AtSpeed = -4.60 + (0.182258 * vMetersPerMin) + (0.000104 * vMetersPerMin * vMetersPerMin);
        double pctHrr = (r.averageHeartrate - rhr) / (mhr - rhr);
        if (pctHrr < 0.40 || pctHrr > 1.02) return 0.0;
        double clampedPct = Math.max(0.45, Math.min(0.98, pctHrr));
        double est = vo2AtSpeed / clampedPct;
        return (est >= 25.0 && est <= 82.0) ? est : 0.0;
    }

    private static double inferBaselineRestingHr(List<WellnessEntry> allWellness) {
        if (allWellness == null) return 55.0;
        double sum = 0.0;
        int n = 0;
        for (WellnessEntry w : allWellness) {
            if (w.restingHr >= 35.0 && w.restingHr <= 85.0) {
                sum += w.restingHr;
                n++;
                if (n >= 60) break;
            }
        }
        return n > 0 ? (sum / n) : 55.0;
    }

    /**
     * Detects realistic Max HR from Garmin run data (uses 2nd-highest max HR when 10+ HR runs exist
     * to filter single optical-sensor cadence-lock spikes).
     */
    public static double detectMaxHrFromRuns(List<RunActivity> allRuns) {
        if (allRuns == null || allRuns.isEmpty()) return 0.0;
        List<Double> maxHrs = new ArrayList<>();
        for (RunActivity r : allRuns) {
            if (r.maxHeartrate >= 145.0 && r.maxHeartrate <= 215.0) {
                maxHrs.add(r.maxHeartrate);
            }
        }
        if (maxHrs.isEmpty()) return 0.0;
        maxHrs.sort(Comparator.reverseOrder());
        if (maxHrs.size() >= 10) {
            return maxHrs.get(1);
        }
        return maxHrs.get(0);
    }

    /**
     * Resolves effective Max HR in priority order:
     * 1) Manual user override in Settings
     * 2) Auto-detected from Garmin run history
     * 3) Tanaka age formula (208 - 0.7 * age)
     * 4) Default fallback (188 bpm)
     */
    public static double resolveEffectiveMaxHr(PrefsManager prefs, List<RunActivity> allRuns) {
        if (prefs != null && prefs.getProfileMaxHr() >= 140) {
            return prefs.getProfileMaxHr();
        }
        double detected = detectMaxHrFromRuns(allRuns);
        if (detected >= 155.0) {
            return detected;
        }
        if (prefs != null && prefs.getProfileAge() >= 12 && prefs.getProfileAge() <= 95) {
            return Math.round(208.0 - (0.7 * prefs.getProfileAge()));
        }
        return 188.0;
    }

    private static double inferMaxHr(List<RunActivity> allRuns) {
        double detected = detectMaxHrFromRuns(allRuns);
        return detected >= 155.0 ? detected : 188.0;
    }

    public static WellnessSummary computeWellnessSummary(
            List<WellnessEntry> periodEntries,
            List<RunActivity> periodRuns,
            List<RunActivity> allRuns,
            List<WellnessEntry> allWellness,
            PrefsManager prefs
    ) {
        WellnessSummary s = new WellnessSummary();
        double vo2Sum = 0.0;
        int vo2Count = 0;
        double rhrSum = 0.0;
        int rhrCount = 0;
        double hrvSum = 0.0;
        int hrvCount = 0;
        double sleepHrsSum = 0.0;
        int sleepHrsCount = 0;
        double sleepScoreSum = 0.0;
        int sleepScoreCount = 0;
        double bbHighSum = 0.0;
        int bbHighCount = 0;
        double stressSum = 0.0;
        int stressCount = 0;
        double stepsSum = 0.0;
        int stepsCount = 0;

        if (periodEntries != null) {
            for (WellnessEntry w : periodEntries) {
                s.entryCount++;
                if (w.vo2max > 15.0) {
                    if (s.latestVo2max <= 0.0) {
                        s.latestVo2max = w.vo2max;
                        s.latestVo2Date = w.date;
                    }
                    vo2Sum += w.vo2max;
                    vo2Count++;
                }
                if (w.restingHr > 25.0) {
                    if (s.latestRestingHr <= 0.0) s.latestRestingHr = w.restingHr;
                    rhrSum += w.restingHr;
                    rhrCount++;
                }
                if (w.hrv > 0.0) {
                    if (s.latestHrv <= 0.0) s.latestHrv = w.hrv;
                    hrvSum += w.hrv;
                    hrvCount++;
                }
                if (w.sleepScore > 0.0) {
                    if (s.latestSleepScore <= 0.0) s.latestSleepScore = w.sleepScore;
                    sleepScoreSum += w.sleepScore;
                    sleepScoreCount++;
                }
                if (w.sleepSecs > 3600) {
                    sleepHrsSum += w.getSleepHours();
                    sleepHrsCount++;
                }
                if (s.latestWeight <= 0.0 && w.weight > 20.0) {
                    s.latestWeight = w.weight;
                }
                int bb = w.getBestBodyBatteryMorning();
                if (bb > 0) {
                    if (s.latestBodyBattery <= 0) s.latestBodyBattery = w.getBestBodyBatteryCurrent() > 0 ? w.getBestBodyBatteryCurrent() : bb;
                    bbHighSum += bb;
                    bbHighCount++;
                }
                if (w.avgStress > 0) {
                    stressSum += w.avgStress;
                    stressCount++;
                }
                if (w.steps > 0) {
                    stepsSum += w.steps;
                    stepsCount++;
                }
            }
        }

        if (vo2Count > 0) {
            s.avgVo2max = vo2Sum / vo2Count;
        } else if (periodRuns != null && !periodRuns.isEmpty()) {
            double rhr = inferBaselineRestingHr(allWellness);
            double mhr = resolveEffectiveMaxHr(prefs, allRuns);
            double estSum = 0.0;
            int estN = 0;
            for (RunActivity r : periodRuns) {
                double est = estimateRunVo2Max(r, rhr, mhr);
                if (est > 0.0) {
                    if (s.latestVo2max <= 0.0) {
                        s.latestVo2max = est;
                        s.latestVo2Date = r.getLocalDate().toString();
                    }
                    estSum += est;
                    estN++;
                }
            }
            if (estN > 0) {
                s.avgVo2max = estSum / estN;
                s.vo2IsEstimated = true;
            }
        }

        if (rhrCount > 0) s.avgRestingHr = rhrSum / rhrCount;
        if (hrvCount > 0) s.avgHrv = hrvSum / hrvCount;
        if (sleepHrsCount > 0) s.avgSleepHours = sleepHrsSum / sleepHrsCount;
        if (sleepScoreCount > 0) s.avgSleepScore = sleepScoreSum / sleepScoreCount;
        if (bbHighCount > 0) s.avgBodyBatteryHigh = bbHighSum / bbHighCount;
        if (stressCount > 0) s.avgStress = stressSum / stressCount;
        if (stepsCount > 0) s.avgSteps = stepsSum / stepsCount;
        return s;
    }

    public static WellnessSummary computeWellnessSummary(
            List<WellnessEntry> periodEntries,
            List<RunActivity> periodRuns,
            List<RunActivity> allRuns,
            List<WellnessEntry> allWellness
    ) {
        return computeWellnessSummary(periodEntries, periodRuns, allRuns, allWellness, null);
    }

    public static WellnessSummary computeWellnessSummary(List<WellnessEntry> entries) {
        return computeWellnessSummary(entries, Collections.emptyList(), Collections.emptyList(), entries, null);
    }

    public static List<RunActivity> filterByPeriod(List<RunActivity> allRuns, int periodIndex) {
        // 0 = This Week (Mon-Sun), 1 = This Month, 2 = This Year, 3 = All Time
        if (allRuns == null || allRuns.isEmpty() || periodIndex == 3) {
            return allRuns != null ? allRuns : Collections.emptyList();
        }
        LocalDate today = LocalDate.now();
        LocalDate weekStart = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        List<RunActivity> filtered = new ArrayList<>();
        for (RunActivity r : allRuns) {
            LocalDate d = r.getLocalDate();
            if (periodIndex == 0 && !d.isBefore(weekStart) && !d.isAfter(today)) {
                filtered.add(r);
            } else if (periodIndex == 1 && d.getYear() == today.getYear() && d.getMonthValue() == today.getMonthValue()) {
                filtered.add(r);
            } else if (periodIndex == 2 && d.getYear() == today.getYear()) {
                filtered.add(r);
            }
        }
        return filtered;
    }

    public static TrainingInsights computeInsights(List<RunActivity> allRuns) {
        TrainingInsights insights = new TrainingInsights();
        if (allRuns == null || allRuns.isEmpty()) return insights;

        LocalDate today = LocalDate.now();
        LocalDate d7 = today.minusDays(6);
        LocalDate d28 = today.minusDays(27);
        LocalDate d90 = today.minusDays(90);
        LocalDate d180 = today.minusDays(180);

        Set<LocalDate> activeWeeks = new HashSet<>();
        double effRecentSum = 0.0;
        int effRecentCount = 0;
        double effPriorSum = 0.0;
        int effPriorCount = 0;

        for (RunActivity r : allRuns) {
            LocalDate d = r.getLocalDate();
            LocalDate monday = d.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            activeWeeks.add(monday);

            if (!d.isBefore(d7) && !d.isAfter(today)) {
                insights.last7DaysMeters += r.distanceMeters;
            }
            if (!d.isBefore(d28) && !d.isAfter(today)) {
                insights.weeklyAvg28DaysMeters += r.distanceMeters;
            }

            double eff = r.getAerobicEfficiency();
            if (eff > 0.0) {
                if (!d.isBefore(d90)) {
                    effRecentSum += eff;
                    effRecentCount++;
                } else if (!d.isBefore(d180)) {
                    effPriorSum += eff;
                    effPriorCount++;
                }
            }
        }

        insights.weeklyAvg28DaysMeters /= 4.0;
        if (insights.weeklyAvg28DaysMeters > 500.0) {
            insights.acwr = insights.last7DaysMeters / insights.weeklyAvg28DaysMeters;
        }

        if (effRecentCount > 0) insights.recentEfficiency = effRecentSum / effRecentCount;
        if (effPriorCount > 0) insights.priorEfficiency = effPriorSum / effPriorCount;
        if (insights.recentEfficiency > 0.0 && insights.priorEfficiency > 0.0) {
            insights.efficiencyChangePct = ((insights.recentEfficiency - insights.priorEfficiency) / insights.priorEfficiency) * 100.0;
        }

        List<LocalDate> sortedWeeks = new ArrayList<>(activeWeeks);
        Collections.sort(sortedWeeks);

        int longest = 0;
        int runStreak = 0;
        LocalDate prev = null;
        for (LocalDate wk : sortedWeeks) {
            if (prev != null && prev.plusWeeks(1).equals(wk)) {
                runStreak++;
            } else {
                runStreak = 1;
            }
            if (runStreak > longest) longest = runStreak;
            prev = wk;
        }
        insights.longestWeekStreak = longest;

        LocalDate thisMonday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate cursor = activeWeeks.contains(thisMonday) ? thisMonday : thisMonday.minusWeeks(1);
        int current = 0;
        while (activeWeeks.contains(cursor)) {
            current++;
            cursor = cursor.minusWeeks(1);
        }
        insights.currentWeekStreak = current;

        return insights;
    }

    public static TreeMap<Integer, Double> computeYearlyDistances(List<RunActivity> allRuns, boolean useMiles) {
        TreeMap<Integer, Double> map = new TreeMap<>();
        if (allRuns == null) return map;
        for (RunActivity r : allRuns) {
            int y = r.getYear();
            double prev = map.containsKey(y) ? map.get(y) : 0.0;
            map.put(y, prev + r.getDistance(useMiles));
        }
        return map;
    }

    public static LinkedHashMap<Integer, float[]> computeCumulativeByYear(List<RunActivity> allRuns, boolean useMiles, int maxYears) {
        LinkedHashMap<Integer, float[]> result = new LinkedHashMap<>();
        if (allRuns == null || allRuns.isEmpty()) return result;

        TreeMap<Integer, double[]> monthlyByYear = new TreeMap<>();
        for (RunActivity r : allRuns) {
            LocalDate d = r.getLocalDate();
            int year = d.getYear();
            int monthIdx = d.getMonthValue() - 1;
            double[] arr = monthlyByYear.get(year);
            if (arr == null) {
                arr = new double[12];
                monthlyByYear.put(year, arr);
            }
            arr[monthIdx] += r.getDistance(useMiles);
        }

        List<Integer> years = new ArrayList<>(monthlyByYear.keySet());
        int startIdx = Math.max(0, years.size() - maxYears);
        for (int i = startIdx; i < years.size(); i++) {
            int year = years.get(i);
            double[] monthly = monthlyByYear.get(year);
            float[] cumulative = new float[12];
            double running = 0.0;
            for (int m = 0; m < 12; m++) {
                running += monthly[m];
                cumulative[m] = (float) running;
            }
            result.put(year, cumulative);
        }
        return result;
    }

    /**
     * Computes monthly run stats (distance, pace, HR, aerobic efficiency).
     * Pass maxMonths = 12, 24, or 0 for All Years (up to 72 months).
     */
    public static List<MonthlyPoint> computeMonthlySeries(List<RunActivity> allRuns, int maxMonths) {
        YearMonth current = YearMonth.now();
        YearMonth startYm;
        if (maxMonths > 0) {
            startYm = current.minusMonths(maxMonths - 1);
        } else {
            startYm = current.minusMonths(11);
            if (allRuns != null && !allRuns.isEmpty()) {
                for (RunActivity r : allRuns) {
                    YearMonth ym = r.getYearMonth();
                    if (ym.isBefore(startYm)) {
                        startYm = ym;
                    }
                }
            }
            // Cap at 72 months so chart labels remain readable
            YearMonth cap = current.minusMonths(71);
            if (startYm.isBefore(cap)) {
                startYm = cap;
            }
        }

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM yy", Locale.US);
        Map<YearMonth, MonthlyPoint> map = new LinkedHashMap<>();
        YearMonth cursor = startYm;
        while (!cursor.isAfter(current)) {
            map.put(cursor, new MonthlyPoint(cursor, cursor.format(fmt)));
            cursor = cursor.plusMonths(1);
        }

        if (allRuns != null) {
            for (RunActivity r : allRuns) {
                YearMonth ym = r.getYearMonth();
                MonthlyPoint mp = map.get(ym);
                if (mp != null) {
                    mp.runCount++;
                    mp.distanceMeters += r.distanceMeters;
                    mp.movingSeconds += r.movingTimeSeconds;
                    if (r.averageHeartrate > 40.0 && r.movingTimeSeconds > 0) {
                        mp.hrWeightedSum += r.averageHeartrate * r.movingTimeSeconds;
                        mp.hrSeconds += r.movingTimeSeconds;
                    }
                    double eff = r.getAerobicEfficiency();
                    if (eff > 0.0 && r.movingTimeSeconds > 0) {
                        mp.effWeightedSum += eff * r.movingTimeSeconds;
                        mp.effSeconds += r.movingTimeSeconds;
                    }
                }
            }
        }
        return new ArrayList<>(map.values());
    }

    public static List<MonthlyWellnessPoint> computeMonthlyWellness(
            List<WellnessEntry> entries,
            List<RunActivity> allRuns,
            int maxMonths,
            PrefsManager prefs
    ) {
        YearMonth current = YearMonth.now();
        YearMonth startYm;
        if (maxMonths > 0) {
            startYm = current.minusMonths(maxMonths - 1);
        } else {
            startYm = current.minusMonths(11);
            if (entries != null) {
                for (WellnessEntry w : entries) {
                    YearMonth ym = w.getYearMonth();
                    if (ym.isBefore(startYm)) startYm = ym;
                }
            }
            if (allRuns != null) {
                for (RunActivity r : allRuns) {
                    YearMonth ym = r.getYearMonth();
                    if (ym.isBefore(startYm)) startYm = ym;
                }
            }
            YearMonth cap = current.minusMonths(71);
            if (startYm.isBefore(cap)) startYm = cap;
        }

        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("MMM yy", Locale.US);
        Map<YearMonth, MonthlyWellnessPoint> map = new LinkedHashMap<>();
        YearMonth cursor = startYm;
        while (!cursor.isAfter(current)) {
            map.put(cursor, new MonthlyWellnessPoint(cursor, cursor.format(fmt)));
            cursor = cursor.plusMonths(1);
        }

        boolean hasGarminVo2 = false;
        if (entries != null) {
            for (WellnessEntry w : entries) {
                MonthlyWellnessPoint mp = map.get(w.getYearMonth());
                if (mp != null) {
                    if (w.vo2max > 15.0) {
                        mp.vo2Sum += w.vo2max;
                        mp.vo2Count++;
                        hasGarminVo2 = true;
                    }
                    if (w.restingHr > 25.0) {
                        mp.rhrSum += w.restingHr;
                        mp.rhrCount++;
                    }
                    if (w.hrv > 0.0) {
                        mp.hrvSum += w.hrv;
                        mp.hrvCount++;
                    }
                }
            }
        }

        // If Garmin wellness had no vo2max values, populate monthly VO2 Max estimates from runs
        if (!hasGarminVo2 && allRuns != null && !allRuns.isEmpty()) {
            double rhr = inferBaselineRestingHr(entries);
            double mhr = resolveEffectiveMaxHr(prefs, allRuns);
            for (RunActivity r : allRuns) {
                MonthlyWellnessPoint mp = map.get(r.getYearMonth());
                if (mp != null) {
                    double est = estimateRunVo2Max(r, rhr, mhr);
                    if (est > 15.0) {
                        mp.vo2Sum += est;
                        mp.vo2Count++;
                    }
                }
            }
        }
        return new ArrayList<>(map.values());
    }

    public static List<MonthlyWellnessPoint> computeMonthlyWellness(List<WellnessEntry> entries, List<RunActivity> allRuns, int maxMonths) {
        return computeMonthlyWellness(entries, allRuns, maxMonths, null);
    }

    public static List<Integer> getAvailableYears(List<RunActivity> allRuns) {
        Set<Integer> set = new HashSet<>();
        if (allRuns != null) {
            for (RunActivity r : allRuns) {
                set.add(r.getYear());
            }
        }
        List<Integer> years = new ArrayList<>(set);
        years.sort(Comparator.reverseOrder());
        return years;
    }

    public static String buildAiCoachContext(List<RunActivity> allRuns, List<WellnessEntry> wellness, PrefsManager prefs) {
        boolean useMiles = prefs != null && prefs.useMiles();
        String unit = useMiles ? "mi" : "km";
        StringBuilder sb = new StringBuilder();
        sb.append("You are an experienced, supportive, evidence-based running coach analyzing the user's real Garmin running history & health metrics.\n");
        sb.append("Give concise, practical, personalized advice grounded directly in their numbers and profile below. Use ").append(unit).append(" and min/").append(unit).append(".\n");
        sb.append("Do not diagnose medical conditions; suggest seeing a professional if they mention sharp or persistent pain.\n\n");

        if (prefs != null) {
            StringBuilder prof = new StringBuilder();
            if (prefs.getProfileAge() > 0) prof.append("Age: ").append(prefs.getProfileAge()).append(" | ");
            if (!prefs.getProfileSex().isEmpty()) prof.append("Sex: ").append(prefs.getProfileSex()).append(" | ");
            double effMaxHr = resolveEffectiveMaxHr(prefs, allRuns);
            String maxHrSource = prefs.getProfileMaxHr() >= 140 ? "manual"
                    : (detectMaxHrFromRuns(allRuns) >= 155.0 ? "auto-detected from Garmin runs" : "estimated");
            prof.append(String.format(Locale.US, "Max HR: %.0f bpm (%s)", effMaxHr, maxHrSource));
            if (!prefs.getProfileGoal().isEmpty()) prof.append("\nGoal: ").append(prefs.getProfileGoal());
            if (!prefs.getProfileDaysPerWeek().isEmpty()) prof.append("\nWeekly availability: ").append(prefs.getProfileDaysPerWeek());
            if (!prefs.getProfileNotes().isEmpty()) prof.append("\nInjuries / Notes: ").append(prefs.getProfileNotes());

            sb.append("=== ATHLETE PROFILE & GOALS ===\n").append(prof).append("\n\n");
        }

        if (allRuns == null || allRuns.isEmpty()) {
            sb.append("ATHLETE DATA: No runs synced yet.\n");
            return sb.toString();
        }

        SummaryStats allTime = computeSummary(allRuns);
        TrainingInsights insights = computeInsights(allRuns);

        sb.append("=== ALL-TIME SUMMARY ===\n");
        sb.append(String.format(Locale.US, "Total Runs: %d | Distance: %s | Avg Pace: %s | Avg HR: %s | Elevation: %s\n",
                allTime.runCount,
                FormatUtils.formatDistance(allTime.totalDistanceMeters, useMiles),
                FormatUtils.formatPace(allTime.getAvgPaceSeconds(useMiles), useMiles),
                allTime.hrRunCount > 0 ? FormatUtils.formatHr(allTime.avgHr) : "N/A",
                FormatUtils.formatElevation(allTime.totalElevationMeters, useMiles)));

        List<BestEffort> prs = computePersonalBests(allRuns);
        if (!prs.isEmpty()) {
            sb.append("\n=== ESTIMATED PERSONAL BESTS ===\n");
            for (BestEffort pr : prs) {
                double paceUnit = useMiles ? pr.paceSecPerKm * 1.609344 : pr.paceSecPerKm;
                sb.append(String.format(Locale.US, "%s: %s (%s) on %s\n",
                        pr.label,
                        FormatUtils.formatDuration(pr.estimatedSeconds),
                        FormatUtils.formatPace(paceUnit, useMiles),
                        pr.sourceRun.getLocalDate()));
            }
        }

        sb.append("\n=== CURRENT TRAINING LOAD & HR-VS-PACE EFFICIENCY ===\n");
        sb.append(String.format(Locale.US, "Last 7 Days: %s | 28-Day Weekly Avg: %s | ACWR: %.2f\n",
                FormatUtils.formatDistance(insights.last7DaysMeters, useMiles),
                FormatUtils.formatDistance(insights.weeklyAvg28DaysMeters, useMiles),
                insights.acwr));
        sb.append(String.format(Locale.US, "Weekly Streak: %d weeks current (%d longest)\n",
                insights.currentWeekStreak, insights.longestWeekStreak));
        if (insights.recentEfficiency > 0) {
            sb.append(String.format(Locale.US, "Aerobic Efficiency (90d): %.2f m/beat (change vs prior 90d: %+.1f%%)\n",
                    insights.recentEfficiency, insights.efficiencyChangePct));
        }

        List<HrZonePaceRow> hrRows = computeHrZonePaceComparison(allRuns);
        if (!hrRows.isEmpty()) {
            sb.append("\n=== PACE BY HEART RATE ZONE (RECENT 90D VS PRIOR) ===\n");
            for (HrZonePaceRow row : hrRows) {
                double recPace = useMiles ? row.recentPaceSecPerKm * 1.609344 : row.recentPaceSecPerKm;
                double oldPace = useMiles ? row.olderPaceSecPerKm * 1.609344 : row.olderPaceSecPerKm;
                sb.append(String.format(Locale.US, "%s: Recent 90d %s (%d runs) vs Prior %s (%d runs)\n",
                        row.label,
                        row.recentCount > 0 ? FormatUtils.formatPace(recPace, useMiles) : "N/A",
                        row.recentCount,
                        row.olderCount > 0 ? FormatUtils.formatPace(oldPace, useMiles) : "N/A",
                        row.olderCount));
            }
        }

        WellnessSummary ws = computeWellnessSummary(wellness, allRuns, allRuns, wellness, prefs);
        if (ws.entryCount > 0 || ws.avgVo2max > 0) {
            sb.append("\n=== GARMIN HEALTH & WELLNESS ===\n");
            if (ws.avgVo2max > 0) {
                sb.append(String.format(Locale.US, "VO2 Max: %.1f%s (latest: %.1f)\n",
                        ws.avgVo2max, ws.vo2IsEstimated ? " (est. from pace/HR)" : "", ws.latestVo2max));
            }
            if (ws.latestRestingHr > 0) {
                sb.append(String.format(Locale.US, "Resting HR: %.0f bpm (avg: %.0f bpm)\n",
                        ws.latestRestingHr, ws.avgRestingHr > 0 ? ws.avgRestingHr : ws.latestRestingHr));
            }
            if (ws.latestHrv > 0) {
                sb.append(String.format(Locale.US, "HRV: %.0f ms (avg: %.0f ms)\n",
                        ws.latestHrv, ws.avgHrv > 0 ? ws.avgHrv : ws.latestHrv));
            }
            if (ws.avgSleepScore > 0 || ws.avgSleepHours > 0) {
                sb.append(String.format(Locale.US, "Sleep: avg score %.0f | avg %.1f hrs/night\n",
                        ws.avgSleepScore, ws.avgSleepHours));
            }
            if (ws.avgBodyBatteryHigh > 0 || ws.avgStress > 0 || ws.avgSteps > 0) {
                List<String> gBits = new ArrayList<>();
                if (ws.avgBodyBatteryHigh > 0) gBits.add(String.format(Locale.US, "Body Battery peak avg: %.0f/100", ws.avgBodyBatteryHigh));
                if (ws.avgStress > 0) gBits.add(String.format(Locale.US, "Avg Stress: %.0f/100", ws.avgStress));
                if (ws.avgSteps > 0) gBits.add(String.format(Locale.US, "Avg Steps: %,.0f/day", ws.avgSteps));
                sb.append(String.join(" | ", gBits)).append("\n");
            }
        }

        // Day-by-day recent Garmin wellness (last 14 days)
        if (wellness != null && !wellness.isEmpty()) {
            int wLimit = Math.min(14, wellness.size());
            sb.append("\n=== RECENT 14 DAYS DAILY GARMIN RECOVERY ===\n");
            for (int i = 0; i < wLimit; i++) {
                WellnessEntry w = wellness.get(i);
                List<String> bits = new ArrayList<>();
                if (w.sleepSecs > 3600) {
                    int h = w.sleepSecs / 3600;
                    int m = (w.sleepSecs % 3600) / 60;
                    String stages = "";
                    if (w.sleepDeepSecs > 0 || w.sleepRemSecs > 0) {
                        stages = String.format(Locale.US, " [Deep %dm, REM %dm]", w.sleepDeepSecs / 60, w.sleepRemSecs / 60);
                    }
                    bits.add(String.format(Locale.US, "Sleep %dh%02dm%s%s", h, m,
                            w.sleepScore > 0 ? String.format(Locale.US, " (score %.0f)", w.sleepScore) : "",
                            stages));
                } else if (w.sleepScore > 0) {
                    bits.add(String.format(Locale.US, "Sleep score %.0f", w.sleepScore));
                }
                if (w.hasBodyBattery()) {
                    bits.add(String.format(Locale.US, "BB %d/%d",
                            w.getBestBodyBatteryMorning(),
                            w.bodyBatteryLow > 0 ? w.bodyBatteryLow : w.getBestBodyBatteryCurrent()));
                }
                if (w.avgStress > 0) bits.add("Stress " + w.avgStress);
                if (w.steps > 0) bits.add(String.format(Locale.US, "%,d steps", w.steps));
                if (w.hrv > 0) bits.add(String.format(Locale.US, "HRV %.0f ms", w.hrv));
                if (w.restingHr > 25) bits.add(String.format(Locale.US, "RHR %.0f", w.restingHr));
                if (w.vo2max > 15) bits.add(String.format(Locale.US, "VO2 %.1f", w.vo2max));
                if (w.weight > 20) bits.add(String.format(Locale.US, "Wt %.1fkg", w.weight));
                if (!bits.isEmpty()) {
                    sb.append(w.date).append(": ").append(String.join(" | ", bits)).append("\n");
                }
            }
        }

        // Week-by-week training log (last 12 weeks)
        LocalDate today = LocalDate.now();
        LocalDate thisMon = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        sb.append("\n=== LAST 12 WEEKS WEEKLY TRAINING LOG ===\n");
        for (int w = 0; w < 12; w++) {
            LocalDate wkStart = thisMon.minusWeeks(w);
            LocalDate wkEnd = wkStart.plusDays(6);
            List<RunActivity> wkRuns = new ArrayList<>();
            double wkLoad = 0.0;
            for (RunActivity r : allRuns) {
                LocalDate d = r.getLocalDate();
                if (!d.isBefore(wkStart) && !d.isAfter(wkEnd)) {
                    wkRuns.add(r);
                    wkLoad += r.sufferScore;
                }
            }
            if (wkRuns.isEmpty()) {
                sb.append(wkStart).append(": 0 runs (Rest week)\n");
            } else {
                SummaryStats wsWk = computeSummary(wkRuns);
                sb.append(String.format(
                        Locale.US,
                        "%s: %d runs | %s | Time %s | Avg %s | HR %s | Elev +%s%s\n",
                        wkStart,
                        wsWk.runCount,
                        FormatUtils.formatDistance(wsWk.totalDistanceMeters, useMiles),
                        FormatUtils.formatDuration(wsWk.totalMovingSeconds),
                        FormatUtils.formatPace(wsWk.getAvgPaceSeconds(useMiles), useMiles),
                        wsWk.hrRunCount > 0 ? FormatUtils.formatHr(wsWk.avgHr) : "N/A",
                        FormatUtils.formatElevation(wsWk.totalElevationMeters, useMiles),
                        wkLoad > 0 ? String.format(Locale.US, " | Load %.0f", wkLoad) : ""
                ));
            }
        }

        sb.append("\n=== YEARLY BREAKDOWN ===\n");
        Map<Integer, List<RunActivity>> byYear = new TreeMap<>();
        for (RunActivity r : allRuns) {
            int y = r.getYear();
            if (!byYear.containsKey(y)) byYear.put(y, new ArrayList<>());
            byYear.get(y).add(r);
        }
        for (Map.Entry<Integer, List<RunActivity>> entry : byYear.entrySet()) {
            SummaryStats ys = computeSummary(entry.getValue());
            sb.append(String.format(Locale.US, "%d: %d runs, %s, avg pace %s, avg HR %s\n",
                    entry.getKey(),
                    ys.runCount,
                    FormatUtils.formatDistance(ys.totalDistanceMeters, useMiles),
                    FormatUtils.formatPace(ys.getAvgPaceSeconds(useMiles), useMiles),
                    ys.hrRunCount > 0 ? FormatUtils.formatHr(ys.avgHr) : "N/A"));
        }

        WeatherAnalysis wa = computeWeatherAnalysis(allRuns, useMiles);
        if (wa.weatherRunCount > 0) {
            double f = useMiles ? 1.609344 : 1.0;
            sb.append("\n=== WEATHER IMPACT ON PACE & HEART RATE (").append(wa.weatherRunCount).append(" runs) ===\n");
            for (WeatherBucketStat b : wa.tempBands) {
                if (b.runCount > 0) {
                    sb.append(String.format(Locale.US, "%s: %d runs, avg %s, HR %s, eff %.2f m/beat\n",
                            b.label, b.runCount,
                            FormatUtils.formatPace(b.avgPaceSecPerKm * f, useMiles),
                            b.avgHr > 40 ? FormatUtils.formatHr(b.avgHr) : "N/A",
                            b.avgEfficiency));
                }
            }
            if (wa.windyStat.runCount > 0 && wa.calmStat.runCount > 0) {
                sb.append(String.format(Locale.US, "Wind: %s (%s, HR %s) vs %s (%s, HR %s)\n",
                        wa.windyStat.label,
                        FormatUtils.formatPace(wa.windyStat.avgPaceSecPerKm * f, useMiles),
                        FormatUtils.formatHr(wa.windyStat.avgHr),
                        wa.calmStat.label,
                        FormatUtils.formatPace(wa.calmStat.avgPaceSecPerKm * f, useMiles),
                        FormatUtils.formatHr(wa.calmStat.avgHr)));
            }
            if (wa.wetStat.runCount > 0 && wa.dryStat.runCount > 0) {
                sb.append(String.format(Locale.US, "Rain: Wet %d runs (%s, HR %s) vs Dry %d runs (%s, HR %s)\n",
                        wa.wetStat.runCount,
                        FormatUtils.formatPace(wa.wetStat.avgPaceSecPerKm * f, useMiles),
                        FormatUtils.formatHr(wa.wetStat.avgHr),
                        wa.dryStat.runCount,
                        FormatUtils.formatPace(wa.dryStat.avgPaceSecPerKm * f, useMiles),
                        FormatUtils.formatHr(wa.dryStat.avgHr)));
            }
        }

        sb.append("\n=== MOST RECENT 35 RUNS (FULL DETAILS) ===\n");
        int limit = Math.min(35, allRuns.size());
        for (int i = 0; i < limit; i++) {
            RunActivity r = allRuns.get(i);
            sb.append(formatDetailedRunLine(r, useMiles)).append("\n");
        }

        return sb.toString();
    }

    private static String formatDetailedRunLine(RunActivity r, boolean useMiles) {
        StringBuilder line = new StringBuilder();
        line.append(r.getLocalDate())
                .append(" | ").append(r.name)
                .append(" | ").append(FormatUtils.formatDistance(r.distanceMeters, useMiles))
                .append(" | ").append(FormatUtils.formatDuration(r.movingTimeSeconds))
                .append(" | ").append(FormatUtils.formatPace(r.getPaceSeconds(useMiles), useMiles));
        if (r.elapsedTimeSeconds > r.movingTimeSeconds + 30) {
            line.append(" (elapsed ").append(FormatUtils.formatDuration(r.elapsedTimeSeconds)).append(")");
        }
        if (r.averageHeartrate > 40) {
            line.append(" | HR ").append(FormatUtils.formatHr(r.averageHeartrate));
            if (r.maxHeartrate > 40) {
                line.append(String.format(Locale.US, " (max %.0f)", r.maxHeartrate));
            }
        }
        if (r.getStepsPerMinute() > 0) {
            line.append(String.format(Locale.US, " | %.0f spm", r.getStepsPerMinute()));
        }
        if (r.elevationGainMeters >= 1.0) {
            line.append(" | Elev +").append(FormatUtils.formatElevation(r.elevationGainMeters, useMiles));
        }
        if (r.sufferScore > 0) {
            line.append(String.format(Locale.US, " | Load %.0f", r.sufferScore));
        }
        if (r.getAerobicEfficiency() > 0) {
            line.append(String.format(Locale.US, " | Eff %.2f", r.getAerobicEfficiency()));
        }
        if (r.hasWeather()) {
            line.append(" | Wx: ").append(FormatUtils.formatTemp(r.tempC, useMiles));
            if (r.windKmh >= 0) line.append(", ").append(FormatUtils.formatWind(r.windKmh, useMiles));
            if (r.humidityPct >= 0) line.append(String.format(Locale.US, ", %.0f%% RH", r.humidityPct));
            if (r.precipMm >= 0.3) line.append(String.format(Locale.US, ", %.1fmm rain", r.precipMm));
        }
        return line.toString();
    }

    /**
     * Builds a comprehensive single-run deep-dive prompt for Gemini Pro including
     * full run metrics, live Garmin/Intervals splits + HR zones + decoupling,
     * morning recovery metrics on run day, and surrounding training load.
     */
    public static String buildSingleRunCoachPrompt(
            RunActivity run,
            String deepTelemetry,
            List<RunActivity> allRuns,
            List<WellnessEntry> wellness,
            PrefsManager prefs
    ) {
        boolean useMiles = prefs != null && prefs.useMiles();
        String unit = useMiles ? "mi" : "km";
        double maxHr = resolveEffectiveMaxHr(prefs, allRuns);

        StringBuilder sb = new StringBuilder();
        sb.append("You are an elite, evidence-based running coach. Perform a deep, specific analysis of this exact Garmin run using the full telemetry, splits, HR zones, weather, and recovery context below. Use ")
                .append(unit).append(" and min/").append(unit).append(".\n\n");

        if (prefs != null) {
            sb.append("=== ATHLETE PROFILE ===\n");
            if (prefs.getProfileAge() > 0) sb.append("Age: ").append(prefs.getProfileAge()).append(" | ");
            if (!prefs.getProfileSex().isEmpty()) sb.append("Sex: ").append(prefs.getProfileSex()).append(" | ");
            sb.append(String.format(Locale.US, "Max HR: %.0f bpm\n", maxHr));
            if (!prefs.getProfileGoal().isEmpty()) sb.append("Goal: ").append(prefs.getProfileGoal()).append("\n");
            if (!prefs.getProfileNotes().isEmpty()) sb.append("Notes/Injuries: ").append(prefs.getProfileNotes()).append("\n");
            sb.append("\n");
        }

        sb.append("=== TARGET RUN SUMMARY ===\n");
        sb.append("Run: ").append(run.name).append(" (").append(run.sportType).append(")\n");
        sb.append("Date: ").append(run.getLocalDate()).append(" (start hour ~")
                .append(String.format(Locale.US, "%02d:00", run.getStartHourLocal())).append(")\n");
        sb.append("Distance: ").append(FormatUtils.formatDistance(run.distanceMeters, useMiles))
                .append(" | Avg Pace: ").append(FormatUtils.formatPace(run.getPaceSeconds(useMiles), useMiles)).append("\n");
        sb.append("Moving Time: ").append(FormatUtils.formatDuration(run.movingTimeSeconds))
                .append(" | Elapsed Time: ").append(FormatUtils.formatDuration(run.elapsedTimeSeconds));
        int pauseSec = Math.max(0, run.elapsedTimeSeconds - run.movingTimeSeconds);
        if (pauseSec >= 15) {
            sb.append(" (Paused: ").append(FormatUtils.formatDuration(pauseSec)).append(")");
        }
        sb.append("\n");
        if (run.averageHeartrate > 40) {
            double avgPct = (run.averageHeartrate / maxHr) * 100.0;
            sb.append(String.format(Locale.US, "Heart Rate: Avg %.0f bpm (%.0f%% Max HR)", run.averageHeartrate, avgPct));
            if (run.maxHeartrate > 40) {
                double peakPct = (run.maxHeartrate / maxHr) * 100.0;
                sb.append(String.format(Locale.US, " | Max %.0f bpm (%.0f%% Max HR)", run.maxHeartrate, peakPct));
            }
            sb.append("\n");
        }
        sb.append("Elevation Gain: +").append(FormatUtils.formatElevation(run.elevationGainMeters, useMiles));
        if (run.getStepsPerMinute() > 0) {
            sb.append(String.format(Locale.US, " | Cadence: %.0f spm", run.getStepsPerMinute()));
        }
        if (run.getAerobicEfficiency() > 0) {
            sb.append(String.format(Locale.US, " | Aerobic Efficiency: %.2f m/beat", run.getAerobicEfficiency()));
        }
        if (run.sufferScore > 0) {
            sb.append(String.format(Locale.US, " | Training Load: %.0f", run.sufferScore));
        }
        sb.append("\n");

        if (run.hasWeather()) {
            sb.append("Weather: ").append(FormatUtils.formatTemp(run.tempC, useMiles));
            if (run.feelsLikeC > -90.0) sb.append(" (Feels ").append(FormatUtils.formatTemp(run.feelsLikeC, useMiles)).append(")");
            if (run.windKmh >= 0) sb.append(" | Wind ").append(FormatUtils.formatWind(run.windKmh, useMiles));
            if (run.humidityPct >= 0) sb.append(String.format(Locale.US, " | Humidity %.0f%%", run.humidityPct));
            if (run.precipMm >= 0) sb.append(String.format(Locale.US, " | Rain %.1f mm", run.precipMm));
            sb.append("\n");
        }

        if (deepTelemetry != null && !deepTelemetry.trim().isEmpty()) {
            sb.append("\n=== DEEP TELEMETRY (SPLITS, HR ZONES, DRIFT & LAPS) ===\n");
            sb.append(deepTelemetry.trim()).append("\n");
        }

        // Morning recovery on the day of this run
        if (wellness != null && !wellness.isEmpty()) {
            String runDateStr = run.getLocalDate().toString();
            for (WellnessEntry w : wellness) {
                if (runDateStr.equals(w.date)) {
                    sb.append("\n=== GARMIN MORNING RECOVERY ON RUN DAY (").append(runDateStr).append(") ===\n");
                    if (w.sleepSecs > 3600) {
                        sb.append(String.format(Locale.US, "Sleep: %dh %02dm", w.sleepSecs / 3600, (w.sleepSecs % 3600) / 60));
                        if (w.sleepScore > 0) sb.append(String.format(Locale.US, " (Score %.0f/100)", w.sleepScore));
                        if (w.sleepDeepSecs > 0 || w.sleepRemSecs > 0) {
                            sb.append(String.format(Locale.US, " [Deep %dm, REM %dm]", w.sleepDeepSecs / 60, w.sleepRemSecs / 60));
                        }
                        sb.append("\n");
                    }
                    if (w.hasBodyBattery()) {
                        sb.append(String.format(Locale.US, "Body Battery: High %d / Low %d / Latest %d\n",
                                w.bodyBatteryHigh, w.bodyBatteryLow, w.bodyBatteryLatest));
                    }
                    if (w.avgStress > 0) sb.append("Avg Stress: ").append(w.avgStress).append("/100\n");
                    if (w.steps > 0) sb.append(String.format(Locale.US, "Daily Steps: %,d\n", w.steps));
                    if (w.hrv > 0) sb.append(String.format(Locale.US, "Overnight HRV: %.0f ms\n", w.hrv));
                    if (w.restingHr > 25) sb.append(String.format(Locale.US, "Resting HR: %.0f bpm\n", w.restingHr));
                    if (w.vo2max > 15) sb.append(String.format(Locale.US, "VO2 Max: %.1f\n", w.vo2max));
                    break;
                }
            }
        }

        // Surrounding training context (prior 5 runs + recent load)
        if (allRuns != null && !allRuns.isEmpty()) {
            TrainingInsights insights = computeInsights(allRuns);
            sb.append("\n=== SURROUNDING TRAINING CONTEXT ===\n");
            sb.append(String.format(Locale.US, "Recent 7d: %s | 28d Weekly Avg: %s | ACWR: %.2f\n",
                    FormatUtils.formatDistance(insights.last7DaysMeters, useMiles),
                    FormatUtils.formatDistance(insights.weeklyAvg28DaysMeters, useMiles),
                    insights.acwr));
            sb.append("5 Runs Leading Into This Run:\n");
            int added = 0;
            for (RunActivity other : allRuns) {
                if (other.id == run.id) continue;
                if (!other.getLocalDate().isAfter(run.getLocalDate())) {
                    sb.append("  ").append(formatDetailedRunLine(other, useMiles)).append("\n");
                    added++;
                    if (added >= 5) break;
                }
            }
        }

        sb.append("\n=== MY QUESTION ===\n");
        sb.append("Please break down this run in detail:\n");
        sb.append("1. Pacing execution & split consistency (how well did I pace the halves, hills, and finish?)\n");
        sb.append("2. Heart rate response, HR zone distribution, and cardiac drift / aerobic decoupling\n");
        sb.append("3. Impact of weather, elevation, cadence, and my morning recovery on how this run felt\n");
        sb.append("4. What this run says about my current fitness and what my next 1–2 runs should look like.");
        return sb.toString();
    }
}
