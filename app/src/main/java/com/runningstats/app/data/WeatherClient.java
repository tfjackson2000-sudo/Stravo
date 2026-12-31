package com.runningstats.app.data;

import com.runningstats.app.model.RunActivity;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * Fetches 100% free historical hourly weather (no API key required) from Open-Meteo
 * and matches each run's local date + start hour to temperature, feels-like, wind, humidity, and rain.
 */
public class WeatherClient {

    public interface ProgressListener {
        void onProgress(String message);
    }

    public static class TodayForecast {
        public final double currentTempC;
        public final double minTempC;
        public final double maxTempC;
        public final double windKmh;
        public final double gustKmh;
        public final int rainChancePct;

        public TodayForecast(double currentTempC, double minTempC, double maxTempC, double windKmh, double gustKmh, int rainChancePct) {
            this.currentTempC = currentTempC;
            this.minTempC = minTempC;
            this.maxTempC = maxTempC;
            this.windKmh = windKmh;
            this.gustKmh = gustKmh;
            this.rainChancePct = rainChancePct;
        }
    }

    public static class TwoDayForecast {
        public final TodayForecast today;
        public final TodayForecast tomorrow;

        public TwoDayForecast(TodayForecast today, TodayForecast tomorrow) {
            this.today = today;
            this.tomorrow = tomorrow;
        }
    }

    public static TwoDayForecast fetchTwoDayForecast(PrefsManager prefs) {
        try {
            if (!prefs.hasWeatherCoords()) {
                String city = prefs.getWeatherCity();
                if (city.isEmpty()) return null;
                geocodeAndSaveCity(prefs, city);
            }
            double lat = prefs.getWeatherLat();
            double lon = prefs.getWeatherLon();
            String url = String.format(
                    Locale.US,
                    "https://api.open-meteo.com/v1/forecast?latitude=%.4f&longitude=%.4f"
                            + "&current=temperature_2m,wind_speed_10m,wind_gusts_10m"
                            + "&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,wind_speed_10m_max,wind_gusts_10m_max"
                            + "&wind_speed_unit=kmh&timezone=auto&forecast_days=2",
                    lat, lon
            );
            String body = httpGet(url);
            JSONObject root = new JSONObject(body);
            JSONObject current = root.optJSONObject("current");
            JSONObject daily = root.optJSONObject("daily");
            if (daily == null) return null;

            JSONArray maxArr = daily.optJSONArray("temperature_2m_max");
            JSONArray minArr = daily.optJSONArray("temperature_2m_min");
            JSONArray rainArr = daily.optJSONArray("precipitation_probability_max");
            JSONArray windMaxArr = daily.optJSONArray("wind_speed_10m_max");
            JSONArray gustMaxArr = daily.optJSONArray("wind_gusts_10m_max");

            double curTemp = current != null ? current.optDouble("temperature_2m", RunActivity.NO_WEATHER) : RunActivity.NO_WEATHER;
            double curWind = current != null ? current.optDouble("wind_speed_10m", -1.0) : -1.0;
            double curGust = current != null ? current.optDouble("wind_gusts_10m", -1.0) : -1.0;

            double t0Max = optDoubleAt(maxArr, 0, curTemp);
            double t0Min = optDoubleAt(minArr, 0, curTemp);
            double t0Cur = curTemp > -90.0 ? curTemp : (t0Max + t0Min) / 2.0;
            double t0Wind = curWind >= 0 ? curWind : optDoubleAt(windMaxArr, 0, -1.0);
            double t0Gust = curGust >= 0 ? curGust : optDoubleAt(gustMaxArr, 0, -1.0);
            int t0Rain = (rainArr != null && rainArr.length() > 0 && !rainArr.isNull(0)) ? rainArr.optInt(0, -1) : -1;
            TodayForecast todayFc = t0Cur > -90.0 ? new TodayForecast(t0Cur, t0Min, t0Max, t0Wind, t0Gust, t0Rain) : null;

            TodayForecast tomorrowFc = null;
            if (maxArr != null && maxArr.length() > 1 && minArr != null && minArr.length() > 1) {
                double t1Max = optDoubleAt(maxArr, 1, RunActivity.NO_WEATHER);
                double t1Min = optDoubleAt(minArr, 1, RunActivity.NO_WEATHER);
                if (t1Max > -90.0 && t1Min > -90.0) {
                    double t1Mid = (t1Max + t1Min) / 2.0;
                    double t1Wind = optDoubleAt(windMaxArr, 1, -1.0);
                    double t1Gust = optDoubleAt(gustMaxArr, 1, -1.0);
                    int t1Rain = (rainArr != null && rainArr.length() > 1 && !rainArr.isNull(1)) ? rainArr.optInt(1, -1) : -1;
                    tomorrowFc = new TodayForecast(t1Mid, t1Min, t1Max, t1Wind, t1Gust, t1Rain);
                }
            }
            return new TwoDayForecast(todayFc, tomorrowFc);
        } catch (Exception ignored) {
            return null;
        }
    }

    public static TodayForecast fetchTodayForecast(PrefsManager prefs) {
        TwoDayForecast fc = fetchTwoDayForecast(prefs);
        return fc != null ? fc.today : null;
    }

    public static String geocodeAndSaveCity(PrefsManager prefs, String cityQuery) throws Exception {
        if (cityQuery == null || cityQuery.trim().isEmpty()) {
            throw new IllegalArgumentException("Enter a city name (e.g. Swansea, UK).");
        }
        String url = "https://geocoding-api.open-meteo.com/v1/search?name="
                + URLEncoder.encode(cityQuery.trim(), "UTF-8")
                + "&count=1&language=en&format=json";
        String body = httpGet(url);
        JSONObject root = new JSONObject(body);
        JSONArray results = root.optJSONArray("results");
        if (results == null || results.length() == 0) {
            throw new IOException("Could not find location: " + cityQuery);
        }
        JSONObject hit = results.getJSONObject(0);
        double lat = hit.getDouble("latitude");
        double lon = hit.getDouble("longitude");
        String name = hit.optString("name", cityQuery.trim());
        String country = hit.optString("country", "");
        String label = country.isEmpty() ? name : (name + ", " + country);

        prefs.setWeatherCity(label);
        prefs.setWeatherCoords(lat, lon);
        return label;
    }

    /**
     * Enriches all runs missing weather data using Open-Meteo's free historical archive API,
     * batching requests by year so years of runs enrich in just a few fast requests.
     */
    public static int enrichMissingWeather(
            PrefsManager prefs,
            RunDatabaseHelper db,
            ProgressListener listener
    ) throws Exception {
        if (!prefs.hasWeatherCoords()) {
            String city = prefs.getWeatherCity();
            if (city.isEmpty()) {
                return 0;
            }
            if (listener != null) {
                listener.onProgress("Locating " + city + " for weather...");
            }
            geocodeAndSaveCity(prefs, city);
        }

        double lat = prefs.getWeatherLat();
        double lon = prefs.getWeatherLon();
        List<RunActivity> allRuns = db.getAllRuns();

        // Group runs needing weather by year
        TreeMap<Integer, List<RunActivity>> missingByYear = new TreeMap<>();
        LocalDate maxArchiveDate = LocalDate.now().minusDays(1);
        for (RunActivity r : allRuns) {
            if (r.hasWeather()) continue;
            LocalDate d = r.getLocalDate();
            if (d.isAfter(maxArchiveDate)) continue;
            int y = d.getYear();
            if (!missingByYear.containsKey(y)) {
                missingByYear.put(y, new ArrayList<>());
            }
            missingByYear.get(y).add(r);
        }

        if (missingByYear.isEmpty()) {
            return 0;
        }

        int enriched = 0;
        for (Map.Entry<Integer, List<RunActivity>> entry : missingByYear.entrySet()) {
            int year = entry.getKey();
            List<RunActivity> yearRuns = entry.getValue();

            LocalDate minDate = null;
            LocalDate maxDate = null;
            for (RunActivity r : yearRuns) {
                LocalDate d = r.getLocalDate();
                if (minDate == null || d.isBefore(minDate)) minDate = d;
                if (maxDate == null || d.isAfter(maxDate)) maxDate = d;
            }
            if (minDate == null || maxDate == null) continue;

            if (listener != null) {
                listener.onProgress("Fetching " + year + " weather (" + enriched + " runs updated)...");
            }

            String url = String.format(
                    Locale.US,
                    "https://archive-api.open-meteo.com/v1/archive?latitude=%.4f&longitude=%.4f&start_date=%s&end_date=%s"
                            + "&hourly=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,precipitation"
                            + "&wind_speed_unit=kmh&timezone=auto",
                    lat, lon, minDate.toString(), maxDate.toString()
            );

            String body = httpGet(url);
            JSONObject root = new JSONObject(body);
            JSONObject hourly = root.optJSONObject("hourly");
            if (hourly == null) continue;

            JSONArray times = hourly.optJSONArray("time");
            JSONArray temps = hourly.optJSONArray("temperature_2m");
            JSONArray feels = hourly.optJSONArray("apparent_temperature");
            JSONArray hums = hourly.optJSONArray("relative_humidity_2m");
            JSONArray winds = hourly.optJSONArray("wind_speed_10m");
            JSONArray precips = hourly.optJSONArray("precipitation");
            if (times == null || temps == null) continue;

            // Index "YYYY-MM-DDTHH" -> array index for O(1) lookup
            Map<String, Integer> hourIndex = new HashMap<>(times.length());
            for (int i = 0; i < times.length(); i++) {
                String t = times.optString(i, "");
                if (t.length() >= 13) {
                    hourIndex.put(t.substring(0, 13), i);
                }
            }

            for (RunActivity r : yearRuns) {
                String key = String.format(Locale.US, "%sT%02d", r.getLocalDate().toString(), r.getStartHourLocal());
                Integer idx = hourIndex.get(key);
                if (idx == null) continue;

                double tempC = optDoubleAt(temps, idx, RunActivity.NO_WEATHER);
                if (tempC <= -90.0) continue;
                double feelsC = optDoubleAt(feels, idx, tempC);
                double hum = optDoubleAt(hums, idx, -1.0);
                double wind = optDoubleAt(winds, idx, -1.0);
                double precip = optDoubleAt(precips, idx, -1.0);

                db.updateRunWeather(r.id, tempC, feelsC, wind, hum, precip);
                enriched++;
            }
        }
        return enriched;
    }

    private static double optDoubleAt(JSONArray arr, int idx, double fallback) {
        if (arr == null || idx < 0 || idx >= arr.length() || arr.isNull(idx)) return fallback;
        double v = arr.optDouble(idx, fallback);
        return (Double.isNaN(v) || Double.isInfinite(v)) ? fallback : v;
    }

    private static String httpGet(String urlString) throws IOException {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlString).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(12000);
        conn.setReadTimeout(25000);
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
            if (code < 200 || code >= 300) {
                throw new IOException("Weather API HTTP " + code);
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }
}
