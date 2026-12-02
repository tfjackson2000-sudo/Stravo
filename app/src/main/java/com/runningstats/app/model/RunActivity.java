package com.runningstats.app.model;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.YearMonth;
import java.time.ZoneId;

public class RunActivity {
    public static final double METERS_PER_KM = 1000.0;
    public static final double METERS_PER_MILE = 1609.344;
    public static final double NO_WEATHER = -999.0;

    public final long id;
    public final String name;
    public final String sportType;
    public final long startEpochSeconds;
    public final String startDateLocal;
    public final double distanceMeters;
    public final int movingTimeSeconds;
    public final int elapsedTimeSeconds;
    public final double elevationGainMeters;
    public final double averageHeartrate;
    public final double maxHeartrate;
    public final double averageCadence;
    public final double sufferScore;

    // Weather metrics (NO_WEATHER / -1 when unavailable)
    public final double tempC;
    public final double feelsLikeC;
    public final double windKmh;
    public final double humidityPct;
    public final double precipMm;

    public RunActivity(
            long id,
            String name,
            String sportType,
            long startEpochSeconds,
            String startDateLocal,
            double distanceMeters,
            int movingTimeSeconds,
            int elapsedTimeSeconds,
            double elevationGainMeters,
            double averageHeartrate,
            double maxHeartrate,
            double averageCadence,
            double sufferScore
    ) {
        this(id, name, sportType, startEpochSeconds, startDateLocal,
                distanceMeters, movingTimeSeconds, elapsedTimeSeconds, elevationGainMeters,
                averageHeartrate, maxHeartrate, averageCadence, sufferScore,
                NO_WEATHER, NO_WEATHER, -1.0, -1.0, -1.0);
    }

    public RunActivity(
            long id,
            String name,
            String sportType,
            long startEpochSeconds,
            String startDateLocal,
            double distanceMeters,
            int movingTimeSeconds,
            int elapsedTimeSeconds,
            double elevationGainMeters,
            double averageHeartrate,
            double maxHeartrate,
            double averageCadence,
            double sufferScore,
            double tempC,
            double feelsLikeC,
            double windKmh,
            double humidityPct,
            double precipMm
    ) {
        this.id = id;
        this.name = name != null ? name : "Run";
        this.sportType = sportType != null ? sportType : "Run";
        this.startEpochSeconds = startEpochSeconds;
        this.startDateLocal = startDateLocal != null ? startDateLocal : "";
        this.distanceMeters = Math.max(0.0, distanceMeters);
        this.movingTimeSeconds = Math.max(0, movingTimeSeconds);
        this.elapsedTimeSeconds = Math.max(0, elapsedTimeSeconds);
        this.elevationGainMeters = Math.max(0.0, elevationGainMeters);
        this.averageHeartrate = Math.max(0.0, averageHeartrate);
        this.maxHeartrate = Math.max(0.0, maxHeartrate);
        this.averageCadence = Math.max(0.0, averageCadence);
        this.sufferScore = Math.max(0.0, sufferScore);
        this.tempC = tempC;
        this.feelsLikeC = feelsLikeC;
        this.windKmh = windKmh;
        this.humidityPct = humidityPct;
        this.precipMm = precipMm;
    }

    public boolean hasWeather() {
        return tempC > -90.0 && tempC < 70.0;
    }

    public LocalDate getLocalDate() {
        if (startDateLocal != null && startDateLocal.length() >= 10) {
            try {
                return LocalDate.parse(startDateLocal.substring(0, 10));
            } catch (Exception ignored) {
            }
        }
        return Instant.ofEpochSecond(startEpochSeconds)
                .atZone(ZoneId.systemDefault())
                .toLocalDate();
    }

    public int getStartHourLocal() {
        if (startDateLocal != null && startDateLocal.length() >= 13) {
            try {
                String clean = startDateLocal.endsWith("Z")
                        ? startDateLocal.substring(0, startDateLocal.length() - 1)
                        : startDateLocal;
                return LocalDateTime.parse(clean).getHour();
            } catch (Exception ignored) {
                try {
                    return Integer.parseInt(startDateLocal.substring(11, 13));
                } catch (Exception ignored2) {
                }
            }
        }
        return Instant.ofEpochSecond(startEpochSeconds)
                .atZone(ZoneId.systemDefault())
                .getHour();
    }

    public int getYear() {
        return getLocalDate().getYear();
    }

    public YearMonth getYearMonth() {
        return YearMonth.from(getLocalDate());
    }

    public double getDistance(boolean useMiles) {
        return distanceMeters / (useMiles ? METERS_PER_MILE : METERS_PER_KM);
    }

    public double getPaceSeconds(boolean useMiles) {
        double dist = getDistance(useMiles);
        if (dist <= 0.01 || movingTimeSeconds <= 0) {
            return 0.0;
        }
        return movingTimeSeconds / dist;
    }

    public double getPaceMinutes(boolean useMiles) {
        return getPaceSeconds(useMiles) / 60.0;
    }

    public double getAerobicEfficiency() {
        if (averageHeartrate <= 40.0 || movingTimeSeconds <= 60 || distanceMeters <= 100.0) {
            return 0.0;
        }
        double totalBeats = averageHeartrate * (movingTimeSeconds / 60.0);
        return distanceMeters / totalBeats;
    }

    public double getStepsPerMinute() {
        if (averageCadence <= 0.0) {
            return 0.0;
        }
        return averageCadence < 120.0 ? averageCadence * 2.0 : averageCadence;
    }
}
