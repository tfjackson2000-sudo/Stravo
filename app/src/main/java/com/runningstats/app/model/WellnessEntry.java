package com.runningstats.app.model;

import java.time.LocalDate;
import java.time.YearMonth;

public class WellnessEntry {
    public final String date; // YYYY-MM-DD
    public final double vo2max;
    public final double restingHr;
    public final double hrv;
    public final int sleepSecs;
    public final double sleepScore;
    public final double weight;
    public final boolean isSample;

    // Garmin Personal API enrichment fields (0 when unavailable)
    public final int bodyBatteryHigh;
    public final int bodyBatteryLow;
    public final int bodyBatteryLatest;
    public final int avgStress;
    public final int steps;
    public final int sleepDeepSecs;
    public final int sleepRemSecs;

    public WellnessEntry(
            String date,
            double vo2max,
            double restingHr,
            double hrv,
            int sleepSecs,
            double sleepScore,
            double weight,
            boolean isSample
    ) {
        this(date, vo2max, restingHr, hrv, sleepSecs, sleepScore, weight, isSample,
                0, 0, 0, 0, 0, 0, 0);
    }

    public WellnessEntry(
            String date,
            double vo2max,
            double restingHr,
            double hrv,
            int sleepSecs,
            double sleepScore,
            double weight,
            boolean isSample,
            int bodyBatteryHigh,
            int bodyBatteryLow,
            int bodyBatteryLatest,
            int avgStress,
            int steps,
            int sleepDeepSecs,
            int sleepRemSecs
    ) {
        this.date = date != null ? date : "";
        this.vo2max = Math.max(0.0, vo2max);
        this.restingHr = Math.max(0.0, restingHr);
        this.hrv = Math.max(0.0, hrv);
        this.sleepSecs = Math.max(0, sleepSecs);
        this.sleepScore = Math.max(0.0, sleepScore);
        this.weight = Math.max(0.0, weight);
        this.isSample = isSample;
        this.bodyBatteryHigh = Math.max(0, Math.min(100, bodyBatteryHigh));
        this.bodyBatteryLow = Math.max(0, Math.min(100, bodyBatteryLow));
        this.bodyBatteryLatest = Math.max(0, Math.min(100, bodyBatteryLatest));
        this.avgStress = Math.max(0, Math.min(100, avgStress));
        this.steps = Math.max(0, steps);
        this.sleepDeepSecs = Math.max(0, sleepDeepSecs);
        this.sleepRemSecs = Math.max(0, sleepRemSecs);
    }

    public boolean hasAnyData() {
        return vo2max > 0.0 || restingHr > 0.0 || hrv > 0.0 || sleepSecs > 0
                || sleepScore > 0.0 || weight > 0.0
                || bodyBatteryHigh > 0 || bodyBatteryLatest > 0
                || avgStress > 0 || steps > 0
                || sleepDeepSecs > 0 || sleepRemSecs > 0;
    }

    public boolean hasBodyBattery() {
        return bodyBatteryHigh > 0 || bodyBatteryLatest > 0;
    }

    public int getBestBodyBatteryMorning() {
        return bodyBatteryHigh > 0 ? bodyBatteryHigh : bodyBatteryLatest;
    }

    public int getBestBodyBatteryCurrent() {
        return bodyBatteryLatest > 0 ? bodyBatteryLatest : bodyBatteryLow;
    }

    public LocalDate getLocalDate() {
        try {
            return LocalDate.parse(date.substring(0, 10));
        } catch (Exception e) {
            return LocalDate.now();
        }
    }

    public YearMonth getYearMonth() {
        return YearMonth.from(getLocalDate());
    }

    public double getSleepHours() {
        return sleepSecs > 0 ? sleepSecs / 3600.0 : 0.0;
    }
}
