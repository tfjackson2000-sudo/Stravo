package com.runningstats.app.data;

import android.util.Base64;

import com.runningstats.app.model.RunActivity;
import com.runningstats.app.model.WellnessEntry;
import com.runningstats.app.util.FormatUtils;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Client for the free Intervals.icu personal REST API (https://intervals.icu).
 * Syncs both Garmin running activities AND Garmin wellness data (VO2 Max, Resting HR, HRV, Sleep, Weight).
 */
public class IntervalsClient {
    private static final String API_ROOT = "https://intervals.icu/api/v1";
    private static final String BASE_URL = API_ROOT + "/athlete/0";

    public interface SyncProgressListener {
        void onProgress(String message);
    }

    public static String verifyAndFetchAthleteName(PrefsManager prefs) throws Exception {
        String apiKey = prefs.getIntervalsApiKey();
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("Enter your Intervals.icu API key in Settings first.");
        }
        String body = getWithBasicAuth(BASE_URL, apiKey);
        JSONObject json = new JSONObject(body);
        String name = json.optString("name", "").trim();
        if (name.isEmpty()) {
            String first = json.optString("firstname", "").trim();
            String last = json.optString("lastname", "").trim();
            name = (first + " " + last).trim();
        }
        if (name.isEmpty()) {
            name = "Garmin Runner";
        }
        prefs.setAthleteName(name);

        // Auto-seed weather city from Intervals.icu profile if user hasn't configured one
        if (prefs.getWeatherCity().isEmpty()) {
            String city = json.optString("city", "").trim();
            String country = json.optString("country", "").trim();
            if (!city.isEmpty()) {
                prefs.setWeatherCity(country.isEmpty() ? city : (city + ", " + country));
            }
        }
        return name;
    }

    public static int syncRuns(
            PrefsManager prefs,
            RunDatabaseHelper db,
            boolean fullHistory,
            SyncProgressListener listener
    ) throws Exception {
        String apiKey = prefs.getIntervalsApiKey();
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("Add your free Intervals.icu API key in Settings first.");
        }

        if (prefs.getAthleteName().isEmpty()) {
            try {
                verifyAndFetchAthleteName(prefs);
            } catch (Exception ignored) {
            }
        }

        LocalDate today = LocalDate.now();
        int totalRunsSaved = 0;
        boolean clearedSample = false;

        if (!fullHistory) {
            long newestEpoch = db.getNewestRealRunEpochSeconds();
            if (newestEpoch > 0L) {
                LocalDate oldest = Instant.ofEpochSecond(newestEpoch)
                        .atZone(ZoneId.systemDefault())
                        .toLocalDate()
                        .minusDays(3);
                if (listener != null) {
                    listener.onProgress("Syncing runs since " + oldest + "...");
                }
                List<RunActivity> fetched = fetchRunsRange(apiKey, oldest, today, db);
                if (!fetched.isEmpty()) {
                    db.deleteSampleRuns();
                    totalRunsSaved += db.upsertRuns(fetched);
                }
                prefs.setLastSyncMs(System.currentTimeMillis());
                return totalRunsSaved;
            }
        }

        int startYear = 2012;
        int endYear = today.getYear();
        for (int yr = endYear; yr >= startYear; yr -= 2) {
            int chunkStart = Math.max(startYear, yr - 1);
            LocalDate oldest = LocalDate.of(chunkStart, 1, 1);
            LocalDate newest = (yr == endYear) ? today : LocalDate.of(yr, 12, 31);

            if (listener != null) {
                listener.onProgress("Syncing runs " + chunkStart + "–" + yr + " (" + totalRunsSaved + " saved)...");
            }

            List<RunActivity> chunk = fetchRunsRange(apiKey, oldest, newest, db);
            if (!chunk.isEmpty()) {
                if (!clearedSample) {
                    db.deleteSampleRuns();
                    clearedSample = true;
                }
                totalRunsSaved += db.upsertRuns(chunk);
            }
        }

        prefs.setLastSyncMs(System.currentTimeMillis());
        return totalRunsSaved;
    }

    /**
     * Syncs daily Garmin wellness entries (VO2 Max, Resting HR, HRV, Sleep, Weight) from Intervals.icu.
     */
    public static int syncWellness(
            PrefsManager prefs,
            RunDatabaseHelper db,
            boolean fullHistory,
            SyncProgressListener listener
    ) throws Exception {
        String apiKey = prefs.getIntervalsApiKey();
        if (apiKey.isEmpty()) {
            return 0;
        }

        LocalDate today = LocalDate.now();
        int totalSaved = 0;
        boolean clearedSample = false;

        if (!fullHistory) {
            String newestDateStr = db.getNewestRealWellnessDate();
            if (newestDateStr != null && !newestDateStr.isEmpty()) {
                try {
                    LocalDate oldest = LocalDate.parse(newestDateStr.substring(0, 10)).minusDays(7);
                    if (listener != null) {
                        listener.onProgress("Syncing Garmin health & VO2 Max...");
                    }
                    List<WellnessEntry> fetched = fetchWellnessRange(apiKey, oldest, today);
                    if (!fetched.isEmpty()) {
                        db.deleteSampleWellness();
                        totalSaved += db.upsertWellness(fetched);
                    }
                    return totalSaved;
                } catch (Exception ignored) {
                }
            }
        }

        int startYear = 2016;
        int endYear = today.getYear();
        for (int yr = endYear; yr >= startYear; yr -= 2) {
            int chunkStart = Math.max(startYear, yr - 1);
            LocalDate oldest = LocalDate.of(chunkStart, 1, 1);
            LocalDate newest = (yr == endYear) ? today : LocalDate.of(yr, 12, 31);

            if (listener != null) {
                listener.onProgress("Syncing Garmin wellness " + chunkStart + "–" + yr + "...");
            }

            List<WellnessEntry> chunk = fetchWellnessRange(apiKey, oldest, newest);
            if (!chunk.isEmpty()) {
                if (!clearedSample) {
                    db.deleteSampleWellness();
                    clearedSample = true;
                }
                totalSaved += db.upsertWellness(chunk);
            }
        }
        return totalSaved;
    }

    private static List<RunActivity> fetchRunsRange(String apiKey, LocalDate oldest, LocalDate newest, RunDatabaseHelper db) throws Exception {
        String url = BASE_URL + "/activities?oldest=" + oldest + "&newest=" + newest;
        String body = getWithBasicAuth(url, apiKey);
        JSONArray array = new JSONArray(body);

        List<RunActivity> runs = new ArrayList<>();
        java.util.Map<String, Double> activityVo2 = new java.util.HashMap<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);

            double distance = optDoubleSafe(item, "distance", 0.0);
            int movingTime = optIntSafe(item, "moving_time", 0);
            if (distance <= 10.0 && movingTime <= 10) {
                continue;
            }

            String type = item.optString("type", "");
            if (!isRunningType(type)) {
                continue;
            }

            String rawId = item.optString("id", "");
            long id = toPositiveLongId(rawId, item.optString("start_date_local", ""), distance);
            String name = item.optString("name", "").trim();
            if (name.isEmpty()) {
                name = type;
            }

            String startDateLocal = item.optString("start_date_local", "");
            String startDateUtc = item.optString("start_date", "");
            long startEpoch = parseEpochSeconds(startDateUtc, startDateLocal);

            int elapsedTime = optIntSafe(item, "elapsed_time", movingTime);
            double elevation = optDoubleSafe(item, "total_elevation_gain", 0.0);
            double avgHr = optDoubleSafe(item, "average_heartrate", 0.0);
            double maxHr = optDoubleSafe(item, "max_heartrate", 0.0);
            double avgCadence = optDoubleSafe(item, "average_cadence", 0.0);
            double trainingLoad = optDoubleSafe(item, "icu_training_load", 0.0);

            double actVo2 = optFirstDouble(item, "vo2max", "VO2MaxGarmin", "GarminVO2Max", "vo2Max", "VO2Max", "icu_vo2max");
            if (actVo2 > 15.0 && startDateLocal.length() >= 10) {
                activityVo2.put(startDateLocal.substring(0, 10), actVo2);
            }

            // Capture any weather fields Intervals.icu already provides
            double tempC = optSignedTemp(item, "average_weather_temp", "average_temp");
            double feelsC = optSignedTemp(item, "average_feels_like", "feels_like");
            if (feelsC <= -90.0 && tempC > -90.0) feelsC = tempC;
            double windMs = optDoubleSafe(item, "average_wind_speed", -1.0);
            double windKmh = windMs >= 0.0 ? windMs * 3.6 : -1.0;

            runs.add(new RunActivity(
                    id, name, type, startEpoch, startDateLocal,
                    distance, movingTime, elapsedTime, elevation,
                    avgHr, maxHr, avgCadence, trainingLoad,
                    tempC, feelsC, windKmh, -1.0, -1.0
            ));
        }
        if (!activityVo2.isEmpty() && db != null) {
            db.mergeActivityVo2Max(activityVo2);
        }
        return runs;
    }

    private static List<WellnessEntry> fetchWellnessRange(String apiKey, LocalDate oldest, LocalDate newest) throws Exception {
        String url = BASE_URL + "/wellness?oldest=" + oldest + "&newest=" + newest;
        String body = getWithBasicAuth(url, apiKey);
        JSONArray array = new JSONArray(body);

        List<WellnessEntry> list = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.getJSONObject(i);
            String idDate = item.optString("id", "").trim();
            if (idDate.length() < 10) continue;
            idDate = idDate.substring(0, 10);

            double vo2max = optFirstDouble(item, "vo2max", "vo2Max", "VO2Max", "vo2_max", "GarminVO2Max", "VO2MaxGarmin");
            double restingHr = optFirstDouble(item, "restingHR", "resting_hr", "restingHr");
            double hrv = optFirstDouble(item, "hrv", "hrvRMSSD", "hrvSDNN");
            int sleepSecs = optIntSafe(item, "sleepSecs", 0);
            double sleepScore = optFirstDouble(item, "sleepScore", "sleep_score");
            double weight = optDoubleSafe(item, "weight", 0.0);

            WellnessEntry entry = new WellnessEntry(
                    idDate, vo2max, restingHr, hrv, sleepSecs, sleepScore, weight, false
            );
            if (entry.hasAnyData()) {
                list.add(entry);
            }
        }
        return list;
    }

    private static double optFirstDouble(JSONObject obj, String... keys) {
        for (String key : keys) {
            double val = optDoubleSafe(obj, key, 0.0);
            if (val > 0.0) return val;
        }
        return 0.0;
    }

    private static double optSignedTemp(JSONObject obj, String... keys) {
        for (String key : keys) {
            if (obj.has(key) && !obj.isNull(key)) {
                double val = obj.optDouble(key, RunActivity.NO_WEATHER);
                if (!Double.isNaN(val) && !Double.isInfinite(val) && val > -60.0 && val < 65.0) {
                    return val;
                }
            }
        }
        return RunActivity.NO_WEATHER;
    }

    private static boolean isRunningType(String type) {
        if (type == null) return false;
        String n = type.trim().toLowerCase(Locale.US);
        return n.equals("run")
                || n.equals("trailrun")
                || n.equals("trail_run")
                || n.equals("virtualrun")
                || n.equals("virtual_run")
                || n.equals("treadmill")
                || n.contains("run");
    }

    private static long toPositiveLongId(String rawId, String dateLocal, double distance) {
        if (rawId != null && !rawId.isEmpty()) {
            String digits = rawId.replaceAll("[^0-9]", "");
            if (!digits.isEmpty() && digits.length() <= 18) {
                try {
                    long parsed = Long.parseLong(digits);
                    if (parsed > 0L) {
                        return parsed;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
        }
        String key = (rawId != null ? rawId : "") + "|" + dateLocal + "|" + Math.round(distance);
        long h = 1125899906842597L;
        for (int i = 0; i < key.length(); i++) {
            h = 31L * h + key.charAt(i);
        }
        return Math.abs(h == Long.MIN_VALUE ? 1L : h);
    }

    private static long parseEpochSeconds(String isoUtc, String isoLocal) {
        if (isoUtc != null && !isoUtc.isEmpty()) {
            try {
                return Instant.parse(isoUtc).getEpochSecond();
            } catch (Exception ignored) {
            }
        }
        if (isoLocal != null && !isoLocal.isEmpty()) {
            try {
                String clean = isoLocal.endsWith("Z") ? isoLocal.substring(0, isoLocal.length() - 1) : isoLocal;
                return LocalDateTime.parse(clean).atZone(ZoneId.systemDefault()).toEpochSecond();
            } catch (Exception ignored) {
            }
            if (isoLocal.length() >= 10) {
                try {
                    return LocalDate.parse(isoLocal.substring(0, 10))
                            .atStartOfDay(ZoneId.systemDefault())
                            .toEpochSecond();
                } catch (Exception ignored) {
                }
            }
        }
        return System.currentTimeMillis() / 1000L;
    }

    private static double optDoubleSafe(JSONObject obj, String key, double fallback) {
        if (!obj.has(key) || obj.isNull(key)) return fallback;
        double val = obj.optDouble(key, fallback);
        return (Double.isNaN(val) || Double.isInfinite(val)) ? fallback : val;
    }

    private static int optIntSafe(JSONObject obj, String key, int fallback) {
        if (!obj.has(key) || obj.isNull(key)) return fallback;
        return obj.optInt(key, fallback);
    }

    private static String getWithBasicAuth(String urlString, String apiKey) throws IOException {
        String credentials = "API_KEY:" + apiKey.trim();
        String basicAuth = "Basic " + Base64.encodeToString(
                credentials.getBytes(StandardCharsets.UTF_8),
                Base64.NO_WRAP
        );

        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(30000);
        conn.setRequestProperty("Authorization", basicAuth);
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            InputStream stream = (code >= 200 && code < 300) ? conn.getInputStream() : conn.getErrorStream();
            StringBuilder sb = new StringBuilder();
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        sb.append(line);
                    }
                }
            }
            if (code == 401 || code == 403) {
                throw new IOException("Invalid Intervals.icu API key (HTTP " + code + "). Check Settings → Developer Settings on intervals.icu.");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("Intervals.icu HTTP " + code + ": " + sb);
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    /**
     * Fetches deep Garmin/Intervals telemetry for a specific run:
     * HR zone times, aerobic decoupling, GAP, stride length, CTL/ATL, structured laps,
     * and per-km/per-mile splits + 1st-half vs 2nd-half cardiac drift computed from streams.
     * Returns an empty string if Intervals.icu is not connected or activity cannot be fetched.
     */
    public static String fetchActivityDeepSummary(PrefsManager prefs, RunActivity run, boolean useMiles) {
        if (prefs == null || run == null || !prefs.isIntervalsConnected()) {
            return "";
        }
        String apiKey = prefs.getIntervalsApiKey();
        try {
            String realId = resolveIntervalsActivityId(apiKey, run);
            if (realId == null || realId.isEmpty()) {
                return "";
            }

            StringBuilder out = new StringBuilder();
            String unit = useMiles ? "mi" : "km";
            double splitLenM = useMiles ? RunActivity.METERS_PER_MILE : RunActivity.METERS_PER_KM;

            // 1) Detailed activity object + structured intervals
            String actBody = getWithBasicAuth(API_ROOT + "/activity/" + realId + "?intervals=true", apiKey);
            JSONObject act = new JSONObject(actBody);

            List<String> metaBits = new ArrayList<>();
            double decoup = optDoubleSafe(act, "decoupling", Double.NaN);
            if (!Double.isNaN(decoup) && Math.abs(decoup) < 100.0) {
                metaBits.add(String.format(Locale.US, "Aerobic Decoupling: %.1f%%", decoup));
            }
            double gapMs = optDoubleSafe(act, "gap", 0.0);
            if (gapMs > 0.5 && gapMs < 10.0) {
                double gapSecPerUnit = splitLenM / gapMs;
                metaBits.add("GAP: " + FormatUtils.formatPace(gapSecPerUnit, useMiles));
            }
            double stride = optDoubleSafe(act, "average_stride", 0.0);
            if (stride > 0.3 && stride < 3.0) {
                metaBits.add(String.format(Locale.US, "Avg Stride: %.2f m", stride));
            }
            double intensity = optDoubleSafe(act, "icu_intensity", 0.0);
            if (intensity > 0.0) {
                metaBits.add(String.format(Locale.US, "Intensity: %.0f%%", intensity));
            }
            double trimp = optDoubleSafe(act, "trimp", 0.0);
            if (trimp > 0.0) {
                metaBits.add(String.format(Locale.US, "TRIMP: %.0f", trimp));
            }
            double cals = optDoubleSafe(act, "calories", 0.0);
            if (cals > 0.0) {
                metaBits.add(String.format(Locale.US, "Calories: %.0f kcal", cals));
            }
            double ctl = optDoubleSafe(act, "icu_ctl", 0.0);
            double atl = optDoubleSafe(act, "icu_atl", 0.0);
            if (ctl > 0.0 || atl > 0.0) {
                metaBits.add(String.format(Locale.US, "Fitness(CTL) %.0f / Fatigue(ATL) %.0f / Form %+.0f", ctl, atl, ctl - atl));
            }
            if (!metaBits.isEmpty()) {
                out.append("Advanced Metrics: ").append(String.join(" | ", metaBits)).append("\n");
            }

            String desc = act.optString("description", "").trim();
            if (!desc.isEmpty()) {
                out.append("Run Notes: ").append(desc.replace("\n", " ")).append("\n");
            }

            // HR Zone time distribution
            JSONArray hrZones = act.optJSONArray("icu_hr_zone_times");
            if (hrZones != null && hrZones.length() > 0) {
                long totalZoneSec = 0;
                for (int i = 0; i < hrZones.length(); i++) {
                    totalZoneSec += Math.max(0, hrZones.optLong(i, 0));
                }
                if (totalZoneSec > 30) {
                    List<String> zParts = new ArrayList<>();
                    for (int i = 0; i < hrZones.length(); i++) {
                        long sec = Math.max(0, hrZones.optLong(i, 0));
                        if (sec >= 15) {
                            int pct = (int) Math.round((sec * 100.0) / totalZoneSec);
                            zParts.add(String.format(Locale.US, "Z%d %s (%d%%)", i + 1, FormatUtils.formatDuration(sec), pct));
                        }
                    }
                    if (!zParts.isEmpty()) {
                        out.append("HR Zones: ").append(String.join(" | ", zParts)).append("\n");
                    }
                }
            }

            // Structured laps / work intervals detected by Garmin/Intervals
            JSONArray intervals = act.optJSONArray("icu_intervals");
            if (intervals != null && intervals.length() > 1) {
                int maxInt = Math.min(intervals.length(), 20);
                out.append("Detected Laps / Intervals (").append(intervals.length()).append("):\n");
                for (int i = 0; i < maxInt; i++) {
                    JSONObject iv = intervals.optJSONObject(i);
                    if (iv == null) continue;
                    String ivType = iv.optString("type", "LAP");
                    String label = iv.optString("label", "").trim();
                    double distM = optDoubleSafe(iv, "distance", 0.0);
                    int durSec = optIntSafe(iv, "moving_time", optIntSafe(iv, "elapsed_time", 0));
                    double avgHr = optDoubleSafe(iv, "average_heartrate", 0.0);
                    double maxHr = optDoubleSafe(iv, "max_heartrate", 0.0);
                    double cad = optDoubleSafe(iv, "average_cadence", 0.0);
                    if (cad > 0 && cad < 120) cad *= 2.0;
                    if (distM <= 20 && durSec <= 10) continue;
                    double paceSec = distM > 20 ? (durSec / (distM / splitLenM)) : 0.0;
                    String nameTag = label.isEmpty() ? ivType : (label + " [" + ivType + "]");
                    out.append(String.format(
                            Locale.US,
                            "  - %s: %s in %s (%s)%s%s\n",
                            nameTag,
                            FormatUtils.formatDistance(distM, useMiles),
                            FormatUtils.formatDuration(durSec),
                            FormatUtils.formatPace(paceSec, useMiles),
                            avgHr > 40 ? String.format(Locale.US, ", HR %.0f (max %.0f)", avgHr, maxHr) : "",
                            cad > 100 ? String.format(Locale.US, ", %.0f spm", cad) : ""
                    ));
                }
            }

            // 2) Time-series streams -> exact per-km / per-mile splits + 1st vs 2nd half drift
            try {
                String streamBody = getWithBasicAuth(
                        API_ROOT + "/activity/" + realId + "/streams.json?types=time,distance,heartrate,altitude,cadence",
                        apiKey
                );
                String splitsBlock = buildSplitsFromStreamsJson(streamBody, useMiles, unit, splitLenM);
                if (!splitsBlock.isEmpty()) {
                    out.append(splitsBlock);
                }
            } catch (Exception ignored) {
                // Streams optional; activity summary + intervals already captured
            }

            return out.toString().trim();
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String resolveIntervalsActivityId(String apiKey, RunActivity run) {
        LocalDate d = run.getLocalDate();
        try {
            String url = BASE_URL + "/activities?oldest=" + d.minusDays(1) + "&newest=" + d.plusDays(1);
            String body = getWithBasicAuth(url, apiKey);
            JSONArray arr = new JSONArray(body);
            String bestId = null;
            double bestDistDiff = Double.MAX_VALUE;
            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String rawId = item.optString("id", "").trim();
                if (rawId.isEmpty()) continue;
                double dist = optDoubleSafe(item, "distance", 0.0);
                String startLocal = item.optString("start_date_local", "");
                if (toPositiveLongId(rawId, startLocal, dist) == run.id) {
                    return rawId;
                }
                if (isRunningType(item.optString("type", ""))) {
                    double diff = Math.abs(dist - run.distanceMeters);
                    if (diff < bestDistDiff) {
                        bestDistDiff = diff;
                        bestId = rawId;
                    }
                }
            }
            if (bestId != null && bestDistDiff <= Math.max(250.0, run.distanceMeters * 0.05)) {
                return bestId;
            }
        } catch (Exception ignored) {
        }
        return run.id > 0 ? ("i" + run.id) : null;
    }

    private static String buildSplitsFromStreamsJson(String rawJson, boolean useMiles, String unit, double splitLenM) {
        if (rawJson == null || rawJson.trim().isEmpty()) return "";
        double[] time = null;
        double[] dist = null;
        double[] hr = null;
        double[] alt = null;
        double[] cad = null;

        try {
            String trimmed = rawJson.trim();
            if (trimmed.startsWith("[")) {
                JSONArray arr = new JSONArray(trimmed);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject s = arr.optJSONObject(i);
                    if (s == null) continue;
                    String type = s.optString("type", "");
                    JSONArray data = s.optJSONArray("data");
                    if (data == null) continue;
                    if ("time".equals(type)) time = toDoubleArray(data);
                    else if ("distance".equals(type)) dist = toDoubleArray(data);
                    else if ("heartrate".equals(type)) hr = toDoubleArray(data);
                    else if ("altitude".equals(type) || "fixed_altitude".equals(type)) {
                        if (alt == null) alt = toDoubleArray(data);
                    } else if ("cadence".equals(type)) cad = toDoubleArray(data);
                }
            } else if (trimmed.startsWith("{")) {
                JSONObject obj = new JSONObject(trimmed);
                time = toDoubleArray(obj.optJSONArray("time"));
                dist = toDoubleArray(obj.optJSONArray("distance"));
                hr = toDoubleArray(obj.optJSONArray("heartrate"));
                alt = toDoubleArray(obj.optJSONArray("altitude"));
                cad = toDoubleArray(obj.optJSONArray("cadence"));
            }
        } catch (Exception e) {
            return "";
        }

        if (time == null || dist == null || time.length < 10 || dist.length != time.length) {
            return "";
        }

        double totalDist = dist[dist.length - 1];
        if (totalDist < splitLenM * 0.5) return "";

        StringBuilder sb = new StringBuilder();
        sb.append("Per-").append(unit.toUpperCase(Locale.US)).append(" Splits:\n");

        int splitNum = 1;
        int startIdx = 0;
        double targetDist = splitLenM;

        double fastestPace = Double.MAX_VALUE;
        int fastestSplit = -1;
        double slowestPace = 0.0;
        int slowestSplit = -1;

        for (int i = 1; i < dist.length; i++) {
            boolean reached = dist[i] >= targetDist;
            boolean isEnd = (i == dist.length - 1);
            if (!reached && !isEnd) continue;

            double segDist = dist[i] - dist[startIdx];
            double segTime = time[i] - time[startIdx];
            if (segDist >= 120.0 && segTime >= 15.0) {
                double paceSec = segTime / (segDist / splitLenM);
                double hrSum = 0.0, hrMax = 0.0;
                int hrCount = 0;
                double cadSum = 0.0;
                int cadCount = 0;
                double gain = 0.0, loss = 0.0;

                for (int k = startIdx; k <= i; k++) {
                    if (hr != null && k < hr.length && hr[k] > 40.0) {
                        hrSum += hr[k];
                        if (hr[k] > hrMax) hrMax = hr[k];
                        hrCount++;
                    }
                    if (cad != null && k < cad.length && cad[k] > 30.0) {
                        double spm = cad[k] < 120.0 ? cad[k] * 2.0 : cad[k];
                        cadSum += spm;
                        cadCount++;
                    }
                    if (alt != null && k > startIdx && k < alt.length
                            && !Double.isNaN(alt[k]) && !Double.isNaN(alt[k - 1])) {
                        double diff = alt[k] - alt[k - 1];
                        if (diff > 0.4) gain += diff;
                        else if (diff < -0.4) loss += (-diff);
                    }
                }

                boolean isFullSplit = segDist >= splitLenM * 0.90;
                if (isFullSplit) {
                    if (paceSec < fastestPace) { fastestPace = paceSec; fastestSplit = splitNum; }
                    if (paceSec > slowestPace) { slowestPace = paceSec; slowestSplit = splitNum; }
                }

                String label = isFullSplit
                        ? (unit.toUpperCase(Locale.US) + " " + splitNum)
                        : String.format(Locale.US, "Final %.2f %s", segDist / splitLenM, unit);
                sb.append("  ").append(label).append(": ").append(FormatUtils.formatPace(paceSec, useMiles));
                if (hrCount > 0) {
                    sb.append(String.format(Locale.US, " | HR %.0f (max %.0f)", hrSum / hrCount, hrMax));
                }
                if (cadCount > 0) {
                    sb.append(String.format(Locale.US, " | %.0f spm", cadSum / cadCount));
                }
                if (alt != null && (gain >= 2.0 || loss >= 2.0)) {
                    sb.append(String.format(Locale.US, " | Elev +%.0fm/-%.0fm", gain, loss));
                }
                sb.append("\n");

                splitNum++;
                startIdx = i;
                targetDist += splitLenM;
                if (splitNum > 45) break; // Keep ultra-marathons compact
            }
        }

        // First Half vs Second Half pacing & cardiac drift
        double halfDist = totalDist / 2.0;
        int midIdx = -1;
        for (int i = 1; i < dist.length - 1; i++) {
            if (dist[i] >= halfDist) {
                midIdx = i;
                break;
            }
        }
        if (midIdx > 5 && midIdx < dist.length - 5) {
            double d1 = dist[midIdx] - dist[0];
            double t1 = time[midIdx] - time[0];
            double d2 = dist[dist.length - 1] - dist[midIdx];
            double t2 = time[time.length - 1] - time[midIdx];
            if (d1 > 200 && d2 > 200 && t1 > 30 && t2 > 30) {
                double p1 = t1 / (d1 / splitLenM);
                double p2 = t2 / (d2 / splitLenM);
                double hr1 = avgStreamSlice(hr, 0, midIdx, 40.0);
                double hr2 = avgStreamSlice(hr, midIdx, dist.length - 1, 40.0);
                double paceDelta = p2 - p1;
                String splitStyle = paceDelta < -3.0 ? "Negative split"
                        : (paceDelta > 3.0 ? "Positive split (slowed)" : "Even pacing");
                sb.append(String.format(
                        Locale.US,
                        "Half-by-Half: 1st Half %s%s vs 2nd Half %s%s (%s",
                        FormatUtils.formatPace(p1, useMiles),
                        hr1 > 40 ? String.format(Locale.US, " @ %.0f bpm", hr1) : "",
                        FormatUtils.formatPace(p2, useMiles),
                        hr2 > 40 ? String.format(Locale.US, " @ %.0f bpm", hr2) : "",
                        splitStyle
                ));
                if (hr1 > 40 && hr2 > 40) {
                    double hrDiff = hr2 - hr1;
                    double hrPct = (hrDiff / hr1) * 100.0;
                    sb.append(String.format(Locale.US, ", HR drift %+.0f bpm / %+.1f%%", hrDiff, hrPct));
                }
                sb.append(")\n");
            }
        }

        if (fastestSplit > 0 && slowestSplit > 0 && fastestSplit != slowestSplit) {
            sb.append(String.format(
                    Locale.US,
                    "Split Range: Fastest %s %d (%s) | Slowest %s %d (%s)\n",
                    unit.toUpperCase(Locale.US), fastestSplit, FormatUtils.formatPace(fastestPace, useMiles),
                    unit.toUpperCase(Locale.US), slowestSplit, FormatUtils.formatPace(slowestPace, useMiles)
            ));
        }

        return sb.toString();
    }

    private static double[] toDoubleArray(JSONArray arr) {
        if (arr == null) return null;
        double[] out = new double[arr.length()];
        for (int i = 0; i < arr.length(); i++) {
            out[i] = arr.isNull(i) ? Double.NaN : arr.optDouble(i, Double.NaN);
        }
        return out;
    }

    private static double avgStreamSlice(double[] arr, int from, int to, double minValid) {
        if (arr == null) return 0.0;
        double sum = 0.0;
        int n = 0;
        int end = Math.min(to, arr.length - 1);
        for (int i = Math.max(0, from); i <= end; i++) {
            if (!Double.isNaN(arr[i]) && arr[i] > minValid) {
                sum += arr[i];
                n++;
            }
        }
        return n > 0 ? (sum / n) : 0.0;
    }
}
