package com.runningstats.app.data;

import android.content.Context;
import android.content.SharedPreferences;

import com.runningstats.app.BuildConfig;

public class PrefsManager {
    private static final String PREFS_NAME = "runstats_prefs";

    private static final String KEY_USE_MILES = "use_miles";
    private static final String KEY_INTERVALS_API_KEY = "intervals_api_key";
    private static final String KEY_ATHLETE_NAME = "athlete_name";
    private static final String KEY_LAST_SYNC_MS = "last_sync_ms";
    private static final String KEY_GEMINI_API_KEY = "gemini_api_key";
    private static final String KEY_GEMINI_MODEL = "gemini_model_v2";
    private static final String KEY_USE_GEMINI_PRO_APP = "use_gemini_pro_app";

    // Optional Athlete Profile & Coaching Goals
    private static final String KEY_PROFILE_AGE = "profile_age";
    private static final String KEY_PROFILE_SEX = "profile_sex";
    private static final String KEY_PROFILE_MAX_HR = "profile_max_hr";
    private static final String KEY_PROFILE_GOAL = "profile_goal";
    private static final String KEY_PROFILE_DAYS_PER_WEEK = "profile_days_per_week";
    private static final String KEY_PROFILE_NOTES = "profile_notes";
    private static final String KEY_WEATHER_CITY = "weather_city";
    private static final String KEY_WEATHER_LAT = "weather_lat";
    private static final String KEY_WEATHER_LON = "weather_lon";

    // Morning & Evening Report daily notification settings
    private static final String KEY_MORNING_ENABLED = "morning_report_enabled";
    private static final String KEY_MORNING_HOUR = "morning_report_hour";
    private static final String KEY_MORNING_MINUTE = "morning_report_minute";
    private static final String KEY_EVENING_ENABLED = "evening_report_enabled";
    private static final String KEY_EVENING_HOUR = "evening_report_hour";
    private static final String KEY_EVENING_MINUTE = "evening_report_minute";

    // In-app APK update checker state
    private static final String KEY_LAST_UPDATE_CHECK_MS = "last_update_check_ms";
    private static final String KEY_SKIPPED_UPDATE_VERSION = "skipped_update_version";

    // Garmin Connect Personal API (optional hybrid health booster: Body Battery, Stress, Steps, Sleep Stages)
    private static final String KEY_GARMIN_PERSONAL_KEY = "garmin_personal_api_key";
    private static final String KEY_GARMIN_ACCESS_TOKEN = "garmin_personal_access_token";
    private static final String KEY_GARMIN_TOKEN_EXPIRY_MS = "garmin_personal_token_expiry_ms";
    private static final String KEY_LAST_GARMIN_HEALTH_SYNC_MS = "last_garmin_health_sync_ms";

    public static final String DEFAULT_GEMINI_MODEL = "gemini-pro-latest";

    private final SharedPreferences prefs;

    public PrefsManager(Context context) {
        this.prefs = context.getApplicationContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public boolean useMiles() {
        return prefs.getBoolean(KEY_USE_MILES, false);
    }

    public void setUseMiles(boolean useMiles) {
        prefs.edit().putBoolean(KEY_USE_MILES, useMiles).apply();
    }

    public String getIntervalsApiKey() {
        String saved = prefs.getString(KEY_INTERVALS_API_KEY, "");
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        return BuildConfig.DEFAULT_INTERVALS_API_KEY != null ? BuildConfig.DEFAULT_INTERVALS_API_KEY.trim() : "";
    }

    public void setIntervalsApiKey(String apiKey) {
        prefs.edit().putString(KEY_INTERVALS_API_KEY, apiKey != null ? apiKey.trim() : "").apply();
    }

    public boolean isIntervalsConnected() {
        return !getIntervalsApiKey().isEmpty();
    }

    public void clearIntervalsConnection() {
        prefs.edit()
                .remove(KEY_INTERVALS_API_KEY)
                .remove(KEY_ATHLETE_NAME)
                .apply();
    }

    public String getAthleteName() {
        return prefs.getString(KEY_ATHLETE_NAME, "");
    }

    public void setAthleteName(String athleteName) {
        prefs.edit().putString(KEY_ATHLETE_NAME, athleteName != null ? athleteName.trim() : "").apply();
    }

    public long getLastSyncMs() {
        return prefs.getLong(KEY_LAST_SYNC_MS, 0L);
    }

    public void setLastSyncMs(long timestampMs) {
        prefs.edit().putLong(KEY_LAST_SYNC_MS, timestampMs).apply();
    }

    public String getGeminiApiKey() {
        String saved = prefs.getString(KEY_GEMINI_API_KEY, "");
        if (saved != null && !saved.trim().isEmpty()) {
            return saved.trim();
        }
        return BuildConfig.DEFAULT_GEMINI_API_KEY != null ? BuildConfig.DEFAULT_GEMINI_API_KEY.trim() : "";
    }

    public void setGeminiApiKey(String apiKey) {
        prefs.edit().putString(KEY_GEMINI_API_KEY, apiKey != null ? apiKey.trim() : "").apply();
    }

    public boolean isGeminiConfigured() {
        return !getGeminiApiKey().isEmpty();
    }

    public String getGeminiModel() {
        String saved = prefs.getString(KEY_GEMINI_MODEL, DEFAULT_GEMINI_MODEL);
        if (saved == null || saved.trim().isEmpty()) {
            return DEFAULT_GEMINI_MODEL;
        }
        return saved.trim();
    }

    public void setGeminiModel(String model) {
        String clean = (model == null || model.trim().isEmpty()) ? DEFAULT_GEMINI_MODEL : model.trim();
        prefs.edit().putString(KEY_GEMINI_MODEL, clean).apply();
    }

    public boolean useGeminiProApp() {
        return prefs.getBoolean(KEY_USE_GEMINI_PRO_APP, true);
    }

    public void setUseGeminiProApp(boolean useProApp) {
        prefs.edit().putBoolean(KEY_USE_GEMINI_PRO_APP, useProApp).apply();
    }

    // ---------- Athlete Profile ----------

    public int getProfileAge() {
        return prefs.getInt(KEY_PROFILE_AGE, 0);
    }

    public void setProfileAge(int age) {
        prefs.edit().putInt(KEY_PROFILE_AGE, Math.max(0, Math.min(110, age))).apply();
    }

    public String getProfileSex() {
        return prefs.getString(KEY_PROFILE_SEX, "");
    }

    public void setProfileSex(String sex) {
        prefs.edit().putString(KEY_PROFILE_SEX, sex != null ? sex.trim() : "").apply();
    }

    public int getProfileMaxHr() {
        return prefs.getInt(KEY_PROFILE_MAX_HR, 0);
    }

    public void setProfileMaxHr(int maxHr) {
        prefs.edit().putInt(KEY_PROFILE_MAX_HR, (maxHr >= 140 && maxHr <= 220) ? maxHr : 0).apply();
    }

    public String getProfileGoal() {
        return prefs.getString(KEY_PROFILE_GOAL, "");
    }

    public void setProfileGoal(String goal) {
        prefs.edit().putString(KEY_PROFILE_GOAL, goal != null ? goal.trim() : "").apply();
    }

    public String getProfileDaysPerWeek() {
        return prefs.getString(KEY_PROFILE_DAYS_PER_WEEK, "");
    }

    public void setProfileDaysPerWeek(String days) {
        prefs.edit().putString(KEY_PROFILE_DAYS_PER_WEEK, days != null ? days.trim() : "").apply();
    }

    public String getProfileNotes() {
        return prefs.getString(KEY_PROFILE_NOTES, "");
    }

    public void setProfileNotes(String notes) {
        prefs.edit().putString(KEY_PROFILE_NOTES, notes != null ? notes.trim() : "").apply();
    }

    public String getWeatherCity() {
        return prefs.getString(KEY_WEATHER_CITY, "");
    }

    public void setWeatherCity(String city) {
        prefs.edit().putString(KEY_WEATHER_CITY, city != null ? city.trim() : "").apply();
    }

    public double getWeatherLat() {
        return Double.longBitsToDouble(prefs.getLong(KEY_WEATHER_LAT, Double.doubleToRawLongBits(Double.NaN)));
    }

    public double getWeatherLon() {
        return Double.longBitsToDouble(prefs.getLong(KEY_WEATHER_LON, Double.doubleToRawLongBits(Double.NaN)));
    }

    public boolean hasWeatherCoords() {
        double lat = getWeatherLat();
        double lon = getWeatherLon();
        return !Double.isNaN(lat) && !Double.isNaN(lon);
    }

    public void setWeatherCoords(double lat, double lon) {
        prefs.edit()
                .putLong(KEY_WEATHER_LAT, Double.doubleToRawLongBits(lat))
                .putLong(KEY_WEATHER_LON, Double.doubleToRawLongBits(lon))
                .apply();
    }

    public boolean isMorningReportEnabled() {
        return prefs.getBoolean(KEY_MORNING_ENABLED, false);
    }

    public void setMorningReportEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_MORNING_ENABLED, enabled).apply();
    }

    public int getMorningReportHour() {
        return prefs.getInt(KEY_MORNING_HOUR, 7);
    }

    public int getMorningReportMinute() {
        return prefs.getInt(KEY_MORNING_MINUTE, 30);
    }

    public void setMorningReportTime(int hour, int minute) {
        prefs.edit()
                .putInt(KEY_MORNING_HOUR, Math.max(0, Math.min(23, hour)))
                .putInt(KEY_MORNING_MINUTE, Math.max(0, Math.min(59, minute)))
                .apply();
    }

    public boolean isEveningReportEnabled() {
        return prefs.getBoolean(KEY_EVENING_ENABLED, false);
    }

    public void setEveningReportEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_EVENING_ENABLED, enabled).apply();
    }

    public int getEveningReportHour() {
        return prefs.getInt(KEY_EVENING_HOUR, 21);
    }

    public int getEveningReportMinute() {
        return prefs.getInt(KEY_EVENING_MINUTE, 0);
    }

    public void setEveningReportTime(int hour, int minute) {
        prefs.edit()
                .putInt(KEY_EVENING_HOUR, Math.max(0, Math.min(23, hour)))
                .putInt(KEY_EVENING_MINUTE, Math.max(0, Math.min(59, minute)))
                .apply();
    }

    public long getLastUpdateCheckMs() {
        return prefs.getLong(KEY_LAST_UPDATE_CHECK_MS, 0L);
    }

    public void setLastUpdateCheckMs(long timestampMs) {
        prefs.edit().putLong(KEY_LAST_UPDATE_CHECK_MS, timestampMs).apply();
    }

    public int getSkippedUpdateVersion() {
        return prefs.getInt(KEY_SKIPPED_UPDATE_VERSION, 0);
    }

    public void setSkippedUpdateVersion(int versionCode) {
        prefs.edit().putInt(KEY_SKIPPED_UPDATE_VERSION, versionCode).apply();
    }

    // ---------- Garmin Connect Personal API ----------

    public String getGarminPersonalApiKey() {
        String saved = prefs.getString(KEY_GARMIN_PERSONAL_KEY, "");
        return saved != null ? saved.trim() : "";
    }

    public void setGarminPersonalApiKey(String apiKey) {
        String clean = apiKey != null ? apiKey.trim() : "";
        prefs.edit()
                .putString(KEY_GARMIN_PERSONAL_KEY, clean)
                .remove(KEY_GARMIN_ACCESS_TOKEN)
                .remove(KEY_GARMIN_TOKEN_EXPIRY_MS)
                .apply();
    }

    public boolean isGarminPersonalConnected() {
        return !getGarminPersonalApiKey().isEmpty();
    }

    public void clearGarminPersonalKey() {
        prefs.edit()
                .remove(KEY_GARMIN_PERSONAL_KEY)
                .remove(KEY_GARMIN_ACCESS_TOKEN)
                .remove(KEY_GARMIN_TOKEN_EXPIRY_MS)
                .apply();
    }

    public String getGarminAccessToken() {
        return prefs.getString(KEY_GARMIN_ACCESS_TOKEN, "");
    }

    public long getGarminTokenExpiryMs() {
        return prefs.getLong(KEY_GARMIN_TOKEN_EXPIRY_MS, 0L);
    }

    public void setGarminAccessToken(String token, long expiryMs) {
        prefs.edit()
                .putString(KEY_GARMIN_ACCESS_TOKEN, token != null ? token.trim() : "")
                .putLong(KEY_GARMIN_TOKEN_EXPIRY_MS, expiryMs)
                .apply();
    }

    public long getLastGarminHealthSyncMs() {
        return prefs.getLong(KEY_LAST_GARMIN_HEALTH_SYNC_MS, 0L);
    }

    public void setLastGarminHealthSyncMs(long timestampMs) {
        prefs.edit().putLong(KEY_LAST_GARMIN_HEALTH_SYNC_MS, timestampMs).apply();
    }
}
