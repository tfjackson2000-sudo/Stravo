package com.runningstats.app;

import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.runningstats.app.notify.MorningReportNotifier;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class ReportActivity extends AppCompatActivity {
    public static final String EXTRA_MODE = "extra_report_mode";
    public static final String MODE_MORNING = "morning";
    public static final String MODE_EVENING = "evening";

    private MaterialToolbar toolbar;
    private ChipGroup chipGroupMode;
    private Chip chipMorning;
    private Chip chipEvening;
    private ProgressBar progressBar;

    private TextView tvReportDate;
    private TextView tvReportGreeting;
    private TextView tvReportBadge;

    private LinearLayout sectionMorning;
    private LinearLayout sectionEvening;

    private TextView tvRepSleep, tvRepSleepDetail;
    private TextView tvRepHrv, tvRepHrvDetail;
    private TextView tvRepRhr, tvRepRhrDetail;
    private TextView tvRepVo2, tvRepLoadDetail;
    private TextView tvRepBodyBattery, tvRepBodyBatteryDetail;
    private TextView tvRepStressSteps, tvRepStressStepsDetail;
    private TextView tvRepTodayWxTitle, tvRepTodayWxHeadline, tvRepTodayWxDetail;
    private TextView tvRepMorningSuggestion;

    private TextView tvRepTodayRecapHeadline, tvRepTodayRecapDetail;
    private TextView tvRepSleepNeedHeadline, tvRepSleepNeedDetail;
    private TextView tvRepTomorrowWorkoutTitle, tvRepTomorrowWorkoutDetail;
    private TextView tvRepTomorrowWxTitle, tvRepTomorrowWxHeadline, tvRepTomorrowWxDetail;

    private MaterialButton btnReportRefresh;
    private MaterialButton btnReportOpenApp;

    private ExecutorService executor;
    private Handler mainHandler;
    private boolean isEveningMode = false;
    private MorningReportNotifier.DailyReportData latestData;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_report);

        executor = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());

        toolbar = findViewById(R.id.reportToolbar);
        setSupportActionBar(toolbar);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
        }
        toolbar.setNavigationOnClickListener(v -> {
            if (isTaskRoot()) {
                Intent intent = new Intent(this, MainActivity.class);
                intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
                startActivity(intent);
            }
            finish();
        });
        chipGroupMode = findViewById(R.id.chipGroupReportMode);
        chipMorning = findViewById(R.id.chipModeMorning);
        chipEvening = findViewById(R.id.chipModeEvening);
        progressBar = findViewById(R.id.progressReport);

        tvReportDate = findViewById(R.id.tvReportDate);
        tvReportGreeting = findViewById(R.id.tvReportGreeting);
        tvReportBadge = findViewById(R.id.tvReportBadge);

        sectionMorning = findViewById(R.id.sectionMorning);
        sectionEvening = findViewById(R.id.sectionEvening);

        tvRepSleep = findViewById(R.id.tvRepSleep);
        tvRepSleepDetail = findViewById(R.id.tvRepSleepDetail);
        tvRepHrv = findViewById(R.id.tvRepHrv);
        tvRepHrvDetail = findViewById(R.id.tvRepHrvDetail);
        tvRepRhr = findViewById(R.id.tvRepRhr);
        tvRepRhrDetail = findViewById(R.id.tvRepRhrDetail);
        tvRepVo2 = findViewById(R.id.tvRepVo2);
        tvRepLoadDetail = findViewById(R.id.tvRepLoadDetail);
        tvRepBodyBattery = findViewById(R.id.tvRepBodyBattery);
        tvRepBodyBatteryDetail = findViewById(R.id.tvRepBodyBatteryDetail);
        tvRepStressSteps = findViewById(R.id.tvRepStressSteps);
        tvRepStressStepsDetail = findViewById(R.id.tvRepStressStepsDetail);
        tvRepTodayWxTitle = findViewById(R.id.tvRepTodayWxTitle);
        tvRepTodayWxHeadline = findViewById(R.id.tvRepTodayWxHeadline);
        tvRepTodayWxDetail = findViewById(R.id.tvRepTodayWxDetail);
        tvRepMorningSuggestion = findViewById(R.id.tvRepMorningSuggestion);

        tvRepTodayRecapHeadline = findViewById(R.id.tvRepTodayRecapHeadline);
        tvRepTodayRecapDetail = findViewById(R.id.tvRepTodayRecapDetail);
        tvRepSleepNeedHeadline = findViewById(R.id.tvRepSleepNeedHeadline);
        tvRepSleepNeedDetail = findViewById(R.id.tvRepSleepNeedDetail);
        tvRepTomorrowWorkoutTitle = findViewById(R.id.tvRepTomorrowWorkoutTitle);
        tvRepTomorrowWorkoutDetail = findViewById(R.id.tvRepTomorrowWorkoutDetail);
        tvRepTomorrowWxTitle = findViewById(R.id.tvRepTomorrowWxTitle);
        tvRepTomorrowWxHeadline = findViewById(R.id.tvRepTomorrowWxHeadline);
        tvRepTomorrowWxDetail = findViewById(R.id.tvRepTomorrowWxDetail);

        btnReportRefresh = findViewById(R.id.btnReportRefresh);
        btnReportOpenApp = findViewById(R.id.btnReportOpenApp);

        applyModeFromIntent(getIntent());
        renderMode();

        chipGroupMode.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            isEveningMode = (checkedIds.get(0) == R.id.chipModeEvening);
            renderMode();
        });

        btnReportRefresh.setOnClickListener(v -> loadReport(true));
        btnReportOpenApp.setOnClickListener(v -> {
            Intent intent = new Intent(this, MainActivity.class);
            intent.setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(intent);
            finish();
        });

        // Show local data immediately, then refresh forecast + latest Garmin data
        loadReport(true);
    }

    @Override
    protected void onNewIntent(@NonNull Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyModeFromIntent(intent);
        loadReport(true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executor != null) executor.shutdownNow();
    }

    private void applyModeFromIntent(Intent intent) {
        String mode = intent != null ? intent.getStringExtra(EXTRA_MODE) : null;
        if (MODE_EVENING.equals(mode)) {
            isEveningMode = true;
        } else if (MODE_MORNING.equals(mode)) {
            isEveningMode = false;
        } else {
            // Auto-pick Evening after 17:00 if opened manually from Dashboard
            isEveningMode = LocalTime.now().getHour() >= 17;
        }
        chipMorning.setChecked(!isEveningMode);
        chipEvening.setChecked(isEveningMode);
    }

    private void loadReport(boolean syncFresh) {
        progressBar.setVisibility(View.VISIBLE);
        btnReportRefresh.setEnabled(false);

        executor.execute(() -> {
            MorningReportNotifier.DailyReportData data = MorningReportNotifier.buildReportData(this, syncFresh);
            mainHandler.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                progressBar.setVisibility(View.GONE);
                btnReportRefresh.setEnabled(true);
                latestData = data;
                renderMode();
            });
        });
    }

    private void renderMode() {
        DateTimeFormatter fmt = DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.US);
        tvReportDate.setText(LocalDate.now().format(fmt).toUpperCase(Locale.US));

        String pageTitle = isEveningMode ? "Evening Report" : "Morning Report";
        toolbar.setTitle(pageTitle);
        if (getSupportActionBar() != null) {
            getSupportActionBar().setTitle(pageTitle);
        }
        sectionMorning.setVisibility(isEveningMode ? View.GONE : View.VISIBLE);
        sectionEvening.setVisibility(isEveningMode ? View.VISIBLE : View.GONE);

        if (latestData == null) return;

        String cityShort = latestData.cityLabel.isEmpty() ? "" : " (" + latestData.cityLabel.split(",")[0] + ")";

        if (!isEveningMode) {
            tvReportGreeting.setText("Good Morning, " + latestData.athleteName);
            tvReportBadge.setText(latestData.readinessBadge);
        } else {
            tvReportGreeting.setText("Good Evening, " + latestData.athleteName);
            tvReportBadge.setText(latestData.eveningBadge);
        }

        // Morning fields
        tvRepSleep.setText(latestData.sleepHeadline);
        tvRepSleepDetail.setText(latestData.sleepDetail);
        tvRepHrv.setText(latestData.hrvHeadline);
        tvRepHrvDetail.setText(latestData.hrvDetail);
        tvRepRhr.setText(latestData.rhrHeadline);
        tvRepRhrDetail.setText(latestData.rhrDetail);
        tvRepVo2.setText(latestData.vo2Headline);
        tvRepLoadDetail.setText(latestData.loadDetail);
        tvRepBodyBattery.setText(latestData.bodyBatteryHeadline);
        tvRepBodyBatteryDetail.setText(latestData.bodyBatteryDetail);
        tvRepStressSteps.setText(latestData.stressStepsHeadline);
        tvRepStressStepsDetail.setText(latestData.stressStepsDetail);
        tvRepTodayWxTitle.setText("Today's Running Weather" + cityShort);
        tvRepTodayWxHeadline.setText(latestData.todayWeatherHeadline);
        tvRepTodayWxDetail.setText(latestData.todayWeatherDetail);
        tvRepMorningSuggestion.setText(latestData.todayWorkoutSuggestion);

        // Evening fields
        tvRepTodayRecapHeadline.setText(latestData.todayRecapHeadline);
        tvRepTodayRecapDetail.setText(latestData.todayRecapDetail);
        tvRepSleepNeedHeadline.setText(latestData.sleepNeedHeadline);
        tvRepSleepNeedDetail.setText(latestData.sleepNeedDetail);
        tvRepTomorrowWorkoutTitle.setText(latestData.tomorrowWorkoutTitle);
        tvRepTomorrowWorkoutDetail.setText(latestData.tomorrowWorkoutDetail);
        tvRepTomorrowWxTitle.setText("Tomorrow's Running Weather" + cityShort);
        tvRepTomorrowWxHeadline.setText(latestData.tomorrowWeatherHeadline);
        tvRepTomorrowWxDetail.setText(latestData.tomorrowWeatherDetail);
    }
}
