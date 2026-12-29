package com.runningstats.app.data;

import com.runningstats.app.model.WellnessEntry;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Official Garmin Connect Personal API client (https://personal.connectapi.garmin.com).
 * Used in Hybrid mode alongside Intervals.icu to enrich wellness with Garmin-exclusive metrics:
 * Body Battery (High / Low / Current), Avg Stress, Daily Steps, Sleep Stages (Deep / REM),
 * Sleep Score, Resting HR, and Overnight HRV.
 */
public class GarminPersonalClient {

    private static final String BASE_URL = "https://personal.connectapi.garmin.com";
    private static final String TOKEN_ENDPOINT =
            BASE_URL + "/personalapitoken-service/personal-api/personal-api-key/token";
    private static final long TOKEN_TTL_MS = 20L * 60L * 60L * 1000L; // Refresh safely before 24h expiry

    public interface SyncProgressListener {
        void onProgress(String message);
    }

    private static class DayAccumulator {
        final String date;
        double restingHr = 0.0;
        double hrv = 0.0;
        int sleepSecs = 0;
        double sleepScore = 0.0;
        int bodyBatteryHigh = 0;
        int bodyBatteryLow = 0;
        int bodyBatteryLatest = 0;
        int avgStress = 0;
        int steps = 0;
        int sleepDeepSecs = 0;
        int sleepRemSecs = 0;

        DayAccumulator(String date) {
            this.date = date;
        }

        WellnessEntry toWellnessEntry() {
            return new WellnessEntry(
                    date, 0.0, restingHr, hrv, sleepSecs, sleepScore, 0.0, false,
                    bodyBatteryHigh, bodyBatteryLow, bodyBatteryLatest,
                    avgStress, steps, sleepDeepSecs, sleepRemSecs
            );
        }
    }

    /**
     * Exchanges the user's Garmin Personal API key for a short-lived Bearer JWT token.
     */
    public static String obtainBearerToken(PrefsManager prefs, boolean forceRefresh) throws Exception {
        String apiKey = prefs.getGarminPersonalApiKey();
        if (apiKey.isEmpty()) {
            throw new IllegalStateException("Paste your Garmin Personal API Key in Settings first.");
        }
        if (!forceRefresh) {
            String cached = prefs.getGarminAccessToken();
            if (!cached.isEmpty() && System.currentTimeMillis() < prefs.getGarminTokenExpiryMs()) {
                return cached;
            }
        }

        HttpURLConnection conn = (HttpURLConnection) new URL(TOKEN_ENDPOINT).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(20000);
        conn.setRequestProperty("Authorization", "ApiKey " + apiKey);
        conn.setRequestProperty("Accept", "*/*");
        conn.setDoOutput(true);
        conn.setFixedLengthStreamingMode(0);

        try {
            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream()).trim();
            if (code == 401 || code == 403) {
                throw new IOException("Garmin Personal API key was rejected (HTTP " + code + "). Check or regenerate it in Garmin Connect Web → Account Settings → Personal API Key.");
            }
            if (code < 200 || code >= 300) {
                throw new IOException("Garmin token error (HTTP " + code + "): " + body);
            }

            String token = extractToken(body);
            if (token.isEmpty()) {
                throw new IOException("Garmin returned an empty access token.");
            }
            prefs.setGarminAccessToken(token, System.currentTimeMillis() + TOKEN_TTL_MS);
            return token;
        } finally {
            conn.disconnect();
        }
    }

    /**
     * Syncs Body Battery, Stress, Steps, Sleep Stages & HRV from Garmin Connect Personal API
     * in safe 28-day chunks and merges them losslessly into the local wellness database.
     */
    public static int syncHealth(
            PrefsManager prefs,
            RunDatabaseHelper db,
            int daysBack,
            SyncProgressListener listener
    ) throws Exception {
        if (!prefs.isGarminPersonalConnected()) {
            return 0;
        }
        if (listener != null) {
            listener.onProgress("Authenticating with Garmin Personal API...");
        }
        String token = obtainBearerToken(prefs, false);

        int clampedDays = Math.max(2, Math.min(180, daysBack));
        LocalDate today = LocalDate.now();
        LocalDate earliest = today.minusDays(clampedDays - 1);

        Map<String, DayAccumulator> days = new LinkedHashMap<>();

        // Query in 28-day windows to respect Garmin's per-request date-range limits
        LocalDate chunkEnd = today;
        while (!chunkEnd.isBefore(earliest)) {
            LocalDate chunkStart = chunkEnd.minusDays(27);
            if (chunkStart.isBefore(earliest)) {
                chunkStart = earliest;
            }
            String sStr = chunkStart.toString();
            String eStr = chunkEnd.toString();

            if (listener != null) {
                listener.onProgress("Syncing Garmin Body Battery, Stress & Sleep (" + sStr + " to " + eStr + ")...");
            }

            // 1) Daily summaries (Steps, Stress, Resting HR, Body Battery)
            token = fetchDailySummaries(prefs, token, sStr, eStr, days);

            // 2) Dedicated Body Battery daily reports (fills High/Low/Latest if missing in daily summary)
            token = fetchBodyBatteryReports(prefs, token, sStr, eStr, days);

            // 3) Sleep summaries (Total sleep, Deep, REM, Sleep Score)
            token = fetchSleepSummaries(prefs, token, sStr, eStr, days);

            // 4) HRV overnight summaries
            token = fetchHrvSummaries(prefs, token, sStr, eStr, days);

            chunkEnd = chunkStart.minusDays(1);
        }

        // Also pull today's & yesterday's single-day fallback if range endpoints missed today's live data
        token = fetchSingleDayFallbackIfMissing(prefs, token, today, days);
        fetchSingleDayFallbackIfMissing(prefs, token, today.minusDays(1), days);

        List<WellnessEntry> toSave = new ArrayList<>();
        for (DayAccumulator acc : days.values()) {
            WellnessEntry entry = acc.toWellnessEntry();
            if (entry.hasAnyData()) {
                toSave.add(entry);
            }
        }

        int saved = 0;
        if (!toSave.isEmpty()) {
            db.deleteSampleWellness();
            saved = db.upsertWellness(toSave);
        }
        prefs.setLastGarminHealthSyncMs(System.currentTimeMillis());
        return saved;
    }

    private static String fetchDailySummaries(
            PrefsManager prefs, String token, String startDate, String endDate, Map<String, DayAccumulator> days
    ) throws Exception {
        String url = BASE_URL + "/usersummary-service/v2/dailysummaries?startDate=" + startDate + "&endDate=" + endDate;
        HttpResult res = getWithAutoRefresh(prefs, token, url);
        if (res.statusCode >= 200 && res.statusCode < 300 && !res.body.isEmpty()) {
            parseDailySummariesJson(res.body, days);
        }
        return res.token;
    }

    private static String fetchBodyBatteryReports(
            PrefsManager prefs, String token, String startDate, String endDate, Map<String, DayAccumulator> days
    ) throws Exception {
        String url = BASE_URL + "/wellness-service/wellness/bodyBattery/reports/daily?startDate=" + startDate + "&endDate=" + endDate;
        HttpResult res = getWithAutoRefresh(prefs, token, url);
        if (res.statusCode >= 200 && res.statusCode < 300 && !res.body.isEmpty()) {
            parseBodyBatteryJson(res.body, days);
        }
        return res.token;
    }

    private static String fetchSleepSummaries(
            PrefsManager prefs, String token, String startDate, String endDate, Map<String, DayAccumulator> days
    ) throws Exception {
        String url = BASE_URL + "/sleep-service/sleep/dailySleepSummariesByDate?startDate=" + startDate + "&endDate=" + endDate;
        HttpResult res = getWithAutoRefresh(prefs, token, url);
        if (res.statusCode >= 200 && res.statusCode < 300 && !res.body.isEmpty()) {
            parseSleepJson(res.body, days);
        }
        return res.token;
    }

    private static String fetchHrvSummaries(
            PrefsManager prefs, String token, String startDate, String endDate, Map<String, DayAccumulator> days
    ) throws Exception {
        String url = BASE_URL + "/hrv-service/hrv/daily/" + startDate + "/" + endDate;
        HttpResult res = getWithAutoRefresh(prefs, token, url);
        if (res.statusCode >= 200 && res.statusCode < 300 && !res.body.isEmpty()) {
            parseHrvJson(res.body, days);
        }
        return res.token;
    }

    private static String fetchSingleDayFallbackIfMissing(
            PrefsManager prefs, String token, LocalDate date, Map<String, DayAccumulator> days
    ) throws Exception {
        String dStr = date.toString();
        DayAccumulator existing = days.get(dStr);
        if (existing == null || (existing.bodyBatteryLatest <= 0 && existing.bodyBatteryHigh <= 0 && existing.steps <= 0)) {
            HttpResult res = getWithAutoRefresh(prefs, token,
                    BASE_URL + "/usersummary-service/usersummary/daily?calendarDate=" + dStr);
            token = res.token;
            if (res.statusCode >= 200 && res.statusCode < 300 && !res.body.isEmpty()) {
                parseDailySummariesJson(res.body, days);
            }
        }
        existing = days.get(dStr);
        if (existing == null || existing.sleepSecs <= 0) {
            HttpResult res = getWithAutoRefresh(prefs, token,
                    BASE_URL + "/sleep-service/sleep/dailySleep?calendarDate=" + dStr);
            token = res.token;
            if (res.statusCode >= 200 && res.statusCode < 300 && !res.body.isEmpty()) {
                parseSleepJson(res.body, days);
            }
        }
        return token;
    }

    private static void parseDailySummariesJson(String raw, Map<String, DayAccumulator> days) {
        try {
            String trimmed = raw.trim();
            JSONArray arr = null;
            if (trimmed.startsWith("[")) {
                arr = new JSONArray(trimmed);
            } else if (trimmed.startsWith("{")) {
                JSONObject obj = new JSONObject(trimmed);
                if (obj.has("calendarDate") || obj.has("totalSteps") || obj.has("bodyBatteryHighestValue")) {
                    arr = new JSONArray().put(obj);
                } else {
                    arr = firstArray(obj, "dailySummaries", "summaries", "data", "values");
                }
            }
            if (arr == null) return;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String date = extractDate(item);
                if (date.isEmpty()) continue;
                DayAccumulator acc = getOrCreate(days, date);

                int bbHigh = optPosInt(item, "bodyBatteryHighestValue", "bodyBatteryHigh", "highestBodyBattery");
                int bbLow = optPosInt(item, "bodyBatteryLowestValue", "bodyBatteryLow", "lowestBodyBattery");
                int bbLatest = optPosInt(item, "bodyBatteryMostRecentValue", "bodyBatteryCurrentValue", "mostRecentBodyBattery");
                int stress = optPosInt(item, "averageStressLevel", "avgStressLevel", "stressQualifierAverage");
                int steps = optPosInt(item, "totalSteps", "steps");
                double rhr = optPosDouble(item, "restingHeartRate", "lastSevenDaysAvgRestingHeartRate", "minAvgHeartRate");

                if (bbHigh > 0) acc.bodyBatteryHigh = bbHigh;
                if (bbLow > 0) acc.bodyBatteryLow = bbLow;
                if (bbLatest > 0) acc.bodyBatteryLatest = bbLatest;
                if (stress > 0) acc.avgStress = stress;
                if (steps > 0) acc.steps = steps;
                if (rhr > 25.0) acc.restingHr = rhr;
            }
        } catch (Exception ignored) {
        }
    }

    private static void parseBodyBatteryJson(String raw, Map<String, DayAccumulator> days) {
        try {
            String trimmed = raw.trim();
            JSONArray arr = trimmed.startsWith("[") ? new JSONArray(trimmed)
                    : (trimmed.startsWith("{") ? new JSONArray().put(new JSONObject(trimmed)) : null);
            if (arr == null) return;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String date = extractDate(item);
                if (date.isEmpty()) continue;
                DayAccumulator acc = getOrCreate(days, date);

                JSONArray vals = item.optJSONArray("bodyBatteryValuesArray");
                if (vals != null && vals.length() > 0) {
                    int maxV = 0;
                    int minV = 101;
                    int lastV = 0;
                    for (int j = 0; j < vals.length(); j++) {
                        JSONArray pair = vals.optJSONArray(j);
                        if (pair != null && pair.length() >= 2 && !pair.isNull(1)) {
                            int v = pair.optInt(1, -1);
                            if (v > 0 && v <= 100) {
                                if (v > maxV) maxV = v;
                                if (v < minV) minV = v;
                                lastV = v;
                            }
                        }
                    }
                    if (maxV > 0 && acc.bodyBatteryHigh <= 0) acc.bodyBatteryHigh = maxV;
                    if (minV <= 100 && acc.bodyBatteryLow <= 0) acc.bodyBatteryLow = minV;
                    if (lastV > 0 && acc.bodyBatteryLatest <= 0) acc.bodyBatteryLatest = lastV;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static void parseSleepJson(String raw, Map<String, DayAccumulator> days) {
        try {
            String trimmed = raw.trim();
            JSONArray arr = null;
            if (trimmed.startsWith("[")) {
                arr = new JSONArray(trimmed);
            } else if (trimmed.startsWith("{")) {
                JSONObject obj = new JSONObject(trimmed);
                if (obj.has("dailySleepDTO")) {
                    arr = new JSONArray().put(obj.getJSONObject("dailySleepDTO"));
                } else {
                    arr = firstArray(obj, "sleepSummaries", "dailySleepDTOs", "data");
                    if (arr == null && (obj.has("calendarDate") || obj.has("sleepTimeSeconds"))) {
                        arr = new JSONArray().put(obj);
                    }
                }
            }
            if (arr == null) return;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                if (item.has("dailySleepDTO") && !item.isNull("dailySleepDTO")) {
                    item = item.optJSONObject("dailySleepDTO");
                    if (item == null) continue;
                }
                String date = extractDate(item);
                if (date.isEmpty()) continue;
                DayAccumulator acc = getOrCreate(days, date);

                int totalSecs = optPosInt(item, "sleepTimeSeconds", "durationInSeconds");
                int deepSecs = optPosInt(item, "deepSleepSeconds", "deepSleepDurationInSeconds");
                int remSecs = optPosInt(item, "remSleepSeconds", "remSleepInSeconds");
                double score = optPosDouble(item, "sleepScore", "overallSleepScore");
                if (score <= 0.0) {
                    JSONObject scores = item.optJSONObject("sleepScores");
                    if (scores != null) {
                        JSONObject overall = scores.optJSONObject("overall");
                        if (overall != null) {
                            score = optPosDouble(overall, "value", "score");
                        }
                    }
                }
                if (totalSecs > 1800) acc.sleepSecs = totalSecs;
                if (deepSecs > 0) acc.sleepDeepSecs = deepSecs;
                if (remSecs > 0) acc.sleepRemSecs = remSecs;
                if (score > 0.0) acc.sleepScore = score;
            }
        } catch (Exception ignored) {
        }
    }

    private static void parseHrvJson(String raw, Map<String, DayAccumulator> days) {
        try {
            String trimmed = raw.trim();
            JSONArray arr = null;
            if (trimmed.startsWith("[")) {
                arr = new JSONArray(trimmed);
            } else if (trimmed.startsWith("{")) {
                JSONObject obj = new JSONObject(trimmed);
                if (obj.has("hrvSummary") && !obj.isNull("hrvSummary")) {
                    arr = new JSONArray().put(obj.getJSONObject("hrvSummary"));
                } else {
                    arr = firstArray(obj, "hrvSummaries", "summaries", "data");
                    if (arr == null && obj.has("calendarDate")) {
                        arr = new JSONArray().put(obj);
                    }
                }
            }
            if (arr == null) return;

            for (int i = 0; i < arr.length(); i++) {
                JSONObject item = arr.optJSONObject(i);
                if (item == null) continue;
                String date = extractDate(item);
                if (date.isEmpty()) continue;
                double hrvVal = optPosDouble(item, "lastNightAvg", "lastNight5MinHigh", "weeklyAvg");
                if (hrvVal > 5.0) {
                    getOrCreate(days, date).hrv = hrvVal;
                }
            }
        } catch (Exception ignored) {
        }
    }

    private static class HttpResult {
        final int statusCode;
        final String body;
        final String token;

        HttpResult(int statusCode, String body, String token) {
            this.statusCode = statusCode;
            this.body = body;
            this.token = token;
        }
    }

    private static HttpResult getWithAutoRefresh(PrefsManager prefs, String token, String url) throws Exception {
        HttpResult res = executeGet(url, token);
        if (res.statusCode == 401) {
            String refreshed = obtainBearerToken(prefs, true);
            return executeGet(url, refreshed);
        }
        return res;
    }

    private static HttpResult executeGet(String urlString, String bearerToken) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(25000);
        conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            return new HttpResult(code, body, bearerToken);
        } finally {
            conn.disconnect();
        }
    }

    private static String extractToken(String body) {
        if (body == null || body.isEmpty()) return "";
        String clean = body.trim();
        if (clean.startsWith("\"") && clean.endsWith("\"") && clean.length() > 2) {
            clean = clean.substring(1, clean.length() - 1).trim();
        }
        if (clean.startsWith("{")) {
            try {
                JSONObject obj = new JSONObject(clean);
                for (String key : new String[]{"access_token", "accessToken", "token", "jwt"}) {
                    String val = obj.optString(key, "").trim();
                    if (!val.isEmpty()) return val;
                }
            } catch (Exception ignored) {
            }
        }
        return clean;
    }

    private static DayAccumulator getOrCreate(Map<String, DayAccumulator> map, String date) {
        DayAccumulator acc = map.get(date);
        if (acc == null) {
            acc = new DayAccumulator(date);
            map.put(date, acc);
        }
        return acc;
    }

    private static String extractDate(JSONObject obj) {
        for (String key : new String[]{"calendarDate", "date", "summaryDate"}) {
            String v = obj.optString(key, "").trim();
            if (v.length() >= 10 && v.charAt(4) == '-' && v.charAt(7) == '-') {
                return v.substring(0, 10);
            }
        }
        return "";
    }

    private static JSONArray firstArray(JSONObject obj, String... keys) {
        for (String k : keys) {
            JSONArray a = obj.optJSONArray(k);
            if (a != null) return a;
        }
        return null;
    }

    private static int optPosInt(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (obj.has(k) && !obj.isNull(k)) {
                int v = obj.optInt(k, 0);
                if (v > 0) return v;
            }
        }
        return 0;
    }

    private static double optPosDouble(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (obj.has(k) && !obj.isNull(k)) {
                double v = obj.optDouble(k, 0.0);
                if (!Double.isNaN(v) && !Double.isInfinite(v) && v > 0.0) return v;
            }
        }
        return 0.0;
    }

    private static String readStream(InputStream stream) throws IOException {
        if (stream == null) return "";
        StringBuilder sb = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }
}
