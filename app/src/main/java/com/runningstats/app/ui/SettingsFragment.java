package com.runningstats.app.ui;

import android.Manifest;
import android.app.TimePickerDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.textfield.TextInputEditText;
import com.runningstats.app.BuildConfig;
import com.runningstats.app.MainActivity;
import com.runningstats.app.R;
import com.runningstats.app.ReportActivity;
import com.runningstats.app.data.PrefsManager;
import com.runningstats.app.data.StatsCalculator;
import com.runningstats.app.model.RunActivity;
import com.runningstats.app.notify.MorningReportNotifier;
import com.runningstats.app.notify.MorningReportScheduler;
import com.runningstats.app.update.AppUpdater;
import com.runningstats.app.util.FormatUtils;

import java.util.List;
import java.util.Locale;

public class SettingsFragment extends Fragment implements RefreshableFragment {

    private MaterialSwitch switchUseMiles;
    private MaterialSwitch switchMorningReport;
    private MaterialButton btnMorningTime;
    private MaterialButton btnTestMorning;
    private TextView tvMorningStatus;

    private MaterialSwitch switchEveningReport;
    private MaterialButton btnEveningTime;
    private MaterialButton btnTestEvening;
    private TextView tvEveningStatus;
    private MaterialButton btnOpenReportPage;

    private TextView tvConnectionStatus;
    private TextInputEditText etIntervalsKey;
    private MaterialButton btnSaveAndSync;
    private MaterialButton btnSyncIncremental;
    private MaterialButton btnOpenIntervals;
    private TextView tvSyncProgress;

    private TextView tvGarminPersonalStatus;
    private TextInputEditText etGarminPersonalKey;
    private MaterialButton btnSaveGarminPersonal;
    private MaterialButton btnSyncGarminPersonal;
    private MaterialButton btnOpenGarminPersonal;
    private MaterialButton btnRemoveGarminPersonal;
    private TextView tvGarminPersonalProgress;

    private MaterialButton btnImportCsv;
    private TextView tvCsvStatus;

    private TextInputEditText etProfileAge;
    private TextInputEditText etProfileSex;
    private TextInputEditText etProfileMaxHr;
    private TextView tvDetectedMaxHr;
    private TextInputEditText etProfileGoal;
    private TextInputEditText etProfileDays;
    private TextInputEditText etProfileNotes;
    private TextInputEditText etWeatherCity;
    private MaterialButton btnSaveProfile;
    private MaterialButton btnFetchWeather;
    private TextView tvWeatherStatus;

    private TextInputEditText etGeminiKey;
    private TextInputEditText etGeminiModel;
    private MaterialButton btnSaveAi;

    private TextView tvAppVersion;
    private TextView tvUpdateStatus;
    private MaterialButton btnCheckUpdate;
    private MaterialButton btnDownloadLatestApk;

    private MaterialButton btnClearData;
    private MaterialButton btnDisconnect;

    private ActivityResultLauncher<String[]> csvPickerLauncher;
    private ActivityResultLauncher<String> notifPermissionLauncher;
    // 0 = enable morning, 1 = test morning, 2 = enable evening, 3 = test evening
    private int pendingNotifAction = 0;

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        csvPickerLauncher = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(),
                uri -> {
                    if (uri != null) {
                        promptCsvUnitsAndImport(uri);
                    }
                }
        );
        notifPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                granted -> {
                    MainActivity host = getHostActivity();
                    if (host == null || !isAdded()) return;
                    if (granted) {
                        if (pendingNotifAction == 1) {
                            triggerTestMorningReport();
                        } else if (pendingNotifAction == 2) {
                            host.getPrefs().setEveningReportEnabled(true);
                            MorningReportScheduler.scheduleNextEvening(requireContext());
                            Toast.makeText(requireContext(), "Daily Evening Report enabled!", Toast.LENGTH_SHORT).show();
                            refreshData();
                        } else if (pendingNotifAction == 3) {
                            triggerTestEveningReport();
                        } else {
                            host.getPrefs().setMorningReportEnabled(true);
                            MorningReportScheduler.scheduleNext(requireContext());
                            Toast.makeText(requireContext(), "Daily Morning Report enabled!", Toast.LENGTH_SHORT).show();
                            refreshData();
                        }
                    } else {
                        if (pendingNotifAction == 2) {
                            host.getPrefs().setEveningReportEnabled(false);
                            switchEveningReport.setChecked(false);
                        } else if (pendingNotifAction == 0) {
                            host.getPrefs().setMorningReportEnabled(false);
                            switchMorningReport.setChecked(false);
                        }
                        Toast.makeText(requireContext(), "Allow notifications in Android settings to receive Daily Reports.", Toast.LENGTH_LONG).show();
                        refreshData();
                    }
                }
        );
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_settings, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        switchUseMiles = view.findViewById(R.id.switchUseMiles);
        switchMorningReport = view.findViewById(R.id.switchMorningReport);
        btnMorningTime = view.findViewById(R.id.btnMorningTime);
        btnTestMorning = view.findViewById(R.id.btnTestMorning);
        tvMorningStatus = view.findViewById(R.id.tvMorningStatus);
        switchEveningReport = view.findViewById(R.id.switchEveningReport);
        btnEveningTime = view.findViewById(R.id.btnEveningTime);
        btnTestEvening = view.findViewById(R.id.btnTestEvening);
        tvEveningStatus = view.findViewById(R.id.tvEveningStatus);
        btnOpenReportPage = view.findViewById(R.id.btnOpenReportPage);
        tvConnectionStatus = view.findViewById(R.id.tvConnectionStatus);
        etIntervalsKey = view.findViewById(R.id.etIntervalsKey);
        btnSaveAndSync = view.findViewById(R.id.btnSaveAndSync);
        btnSyncIncremental = view.findViewById(R.id.btnSyncIncremental);
        btnOpenIntervals = view.findViewById(R.id.btnOpenIntervals);
        tvSyncProgress = view.findViewById(R.id.tvSyncProgress);

        tvGarminPersonalStatus = view.findViewById(R.id.tvGarminPersonalStatus);
        etGarminPersonalKey = view.findViewById(R.id.etGarminPersonalKey);
        btnSaveGarminPersonal = view.findViewById(R.id.btnSaveGarminPersonal);
        btnSyncGarminPersonal = view.findViewById(R.id.btnSyncGarminPersonal);
        btnOpenGarminPersonal = view.findViewById(R.id.btnOpenGarminPersonal);
        btnRemoveGarminPersonal = view.findViewById(R.id.btnRemoveGarminPersonal);
        tvGarminPersonalProgress = view.findViewById(R.id.tvGarminPersonalProgress);

        btnImportCsv = view.findViewById(R.id.btnImportCsv);
        tvCsvStatus = view.findViewById(R.id.tvCsvStatus);

        etProfileAge = view.findViewById(R.id.etProfileAge);
        etProfileSex = view.findViewById(R.id.etProfileSex);
        etProfileMaxHr = view.findViewById(R.id.etProfileMaxHr);
        tvDetectedMaxHr = view.findViewById(R.id.tvDetectedMaxHr);
        etProfileGoal = view.findViewById(R.id.etProfileGoal);
        etProfileDays = view.findViewById(R.id.etProfileDays);
        etProfileNotes = view.findViewById(R.id.etProfileNotes);
        etWeatherCity = view.findViewById(R.id.etWeatherCity);
        btnSaveProfile = view.findViewById(R.id.btnSaveProfile);
        btnFetchWeather = view.findViewById(R.id.btnFetchWeather);
        tvWeatherStatus = view.findViewById(R.id.tvWeatherStatus);

        etGeminiKey = view.findViewById(R.id.etGeminiKey);
        etGeminiModel = view.findViewById(R.id.etGeminiModel);
        btnSaveAi = view.findViewById(R.id.btnSaveAi);

        tvAppVersion = view.findViewById(R.id.tvAppVersion);
        tvUpdateStatus = view.findViewById(R.id.tvUpdateStatus);
        btnCheckUpdate = view.findViewById(R.id.btnCheckUpdate);
        btnDownloadLatestApk = view.findViewById(R.id.btnDownloadLatestApk);

        btnClearData = view.findViewById(R.id.btnClearData);
        btnDisconnect = view.findViewById(R.id.btnDisconnect);

        loadFields();

        switchUseMiles.setOnCheckedChangeListener((buttonView, isChecked) -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            host.getPrefs().setUseMiles(isChecked);
            Toast.makeText(requireContext(), isChecked ? "Switched to Miles (mi)" : "Switched to Kilometers (km)", Toast.LENGTH_SHORT).show();
        });

        switchMorningReport.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!buttonView.isPressed()) return;
            MainActivity host = getHostActivity();
            if (host == null) return;
            if (isChecked) {
                if (!MorningReportNotifier.hasNotificationPermission(requireContext())
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pendingNotifAction = 0;
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                } else {
                    host.getPrefs().setMorningReportEnabled(true);
                    MorningReportScheduler.scheduleNext(requireContext());
                    Toast.makeText(requireContext(), "Daily Morning Report enabled!", Toast.LENGTH_SHORT).show();
                    refreshData();
                }
            } else {
                host.getPrefs().setMorningReportEnabled(false);
                MorningReportScheduler.cancel(requireContext());
                Toast.makeText(requireContext(), "Daily Morning Report turned off.", Toast.LENGTH_SHORT).show();
                refreshData();
            }
        });

        btnMorningTime.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            int curH = host.getPrefs().getMorningReportHour();
            int curM = host.getPrefs().getMorningReportMinute();
            new TimePickerDialog(requireContext(), (tp, hourOfDay, minute) -> {
                host.getPrefs().setMorningReportTime(hourOfDay, minute);
                if (host.getPrefs().isMorningReportEnabled()) {
                    MorningReportScheduler.scheduleNext(requireContext());
                }
                refreshData();
                Toast.makeText(requireContext(), String.format(Locale.US, "Morning Report time set to %02d:%02d", hourOfDay, minute), Toast.LENGTH_SHORT).show();
            }, curH, curM, true).show();
        });

        btnTestMorning.setOnClickListener(v -> {
            if (!MorningReportNotifier.hasNotificationPermission(requireContext())
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pendingNotifAction = 1;
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            } else {
                triggerTestMorningReport();
            }
        });

        switchEveningReport.setOnCheckedChangeListener((buttonView, isChecked) -> {
            if (!buttonView.isPressed()) return;
            MainActivity host = getHostActivity();
            if (host == null) return;
            if (isChecked) {
                if (!MorningReportNotifier.hasNotificationPermission(requireContext())
                        && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    pendingNotifAction = 2;
                    notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
                } else {
                    host.getPrefs().setEveningReportEnabled(true);
                    MorningReportScheduler.scheduleNextEvening(requireContext());
                    Toast.makeText(requireContext(), "Daily Evening Report enabled!", Toast.LENGTH_SHORT).show();
                    refreshData();
                }
            } else {
                host.getPrefs().setEveningReportEnabled(false);
                MorningReportScheduler.cancelEvening(requireContext());
                Toast.makeText(requireContext(), "Daily Evening Report turned off.", Toast.LENGTH_SHORT).show();
                refreshData();
            }
        });

        btnEveningTime.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            int curH = host.getPrefs().getEveningReportHour();
            int curM = host.getPrefs().getEveningReportMinute();
            new TimePickerDialog(requireContext(), (tp, hourOfDay, minute) -> {
                host.getPrefs().setEveningReportTime(hourOfDay, minute);
                if (host.getPrefs().isEveningReportEnabled()) {
                    MorningReportScheduler.scheduleNextEvening(requireContext());
                }
                refreshData();
                Toast.makeText(requireContext(), String.format(Locale.US, "Evening Report time set to %02d:%02d", hourOfDay, minute), Toast.LENGTH_SHORT).show();
            }, curH, curM, true).show();
        });

        btnTestEvening.setOnClickListener(v -> {
            if (!MorningReportNotifier.hasNotificationPermission(requireContext())
                    && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pendingNotifAction = 3;
                notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            } else {
                triggerTestEveningReport();
            }
        });

        btnOpenReportPage.setOnClickListener(v -> {
            Intent intent = new Intent(requireContext(), ReportActivity.class);
            startActivity(intent);
        });

        btnSaveAndSync.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            String key = getText(etIntervalsKey);
            if (key.isEmpty()) {
                Toast.makeText(requireContext(), "Paste your free Intervals.icu API key first.", Toast.LENGTH_LONG).show();
                return;
            }
            host.getPrefs().setIntervalsApiKey(key);
            runIntervalsSync(true);
        });

        btnSyncIncremental.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            String key = getText(etIntervalsKey);
            if (!key.isEmpty()) {
                host.getPrefs().setIntervalsApiKey(key);
            }
            runIntervalsSync(false);
        });

        btnOpenIntervals.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://intervals.icu/settings"));
            startActivity(intent);
        });

        btnSaveGarminPersonal.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            String key = getText(etGarminPersonalKey);
            if (key.isEmpty()) {
                Toast.makeText(requireContext(), "Paste your Garmin Personal API Key first.", Toast.LENGTH_LONG).show();
                return;
            }
            host.getPrefs().setGarminPersonalApiKey(key);
            runGarminPersonalSync(90);
        });

        btnSyncGarminPersonal.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            String typed = getText(etGarminPersonalKey);
            if (!typed.isEmpty()) {
                host.getPrefs().setGarminPersonalApiKey(typed);
            }
            runGarminPersonalSync(14);
        });

        btnOpenGarminPersonal.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://connect.garmin.com/modern/settings"));
            startActivity(intent);
        });

        btnRemoveGarminPersonal.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            host.getPrefs().clearGarminPersonalKey();
            etGarminPersonalKey.setText("");
            Toast.makeText(requireContext(), "Removed Garmin Personal API key.", Toast.LENGTH_SHORT).show();
            refreshData();
        });

        btnImportCsv.setOnClickListener(v -> csvPickerLauncher.launch(new String[]{"text/*", "application/octet-stream", "*/*"}));

        btnSaveProfile.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            PrefsManager prefs = host.getPrefs();
            prefs.setProfileAge(parseIntSafe(getText(etProfileAge)));
            prefs.setProfileSex(getText(etProfileSex));
            prefs.setProfileMaxHr(parseIntSafe(getText(etProfileMaxHr)));
            prefs.setProfileGoal(getText(etProfileGoal));
            prefs.setProfileDaysPerWeek(getText(etProfileDays));
            prefs.setProfileNotes(getText(etProfileNotes));
            prefs.setWeatherCity(getText(etWeatherCity));
            Toast.makeText(requireContext(), "Athlete profile saved!", Toast.LENGTH_SHORT).show();
            refreshData();
        });

        btnFetchWeather.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            String city = getText(etWeatherCity);
            if (city.isEmpty() && !host.getPrefs().hasWeatherCoords()) {
                Toast.makeText(requireContext(), "Enter your Home City (e.g. Swansea, UK) first.", Toast.LENGTH_LONG).show();
                return;
            }
            tvWeatherStatus.setVisibility(View.VISIBLE);
            tvWeatherStatus.setText("Fetching historical weather...");
            btnFetchWeather.setEnabled(false);
            host.fetchWeatherForRuns(city, new MainActivity.SyncCallback() {
                @Override
                public void onProgress(String message) {
                    if (isAdded()) tvWeatherStatus.setText(message);
                }

                @Override
                public void onComplete(boolean success, String message) {
                    if (!isAdded()) return;
                    btnFetchWeather.setEnabled(true);
                    tvWeatherStatus.setText(message);
                    Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                    etWeatherCity.setText(host.getPrefs().getWeatherCity());
                }
            });
        });

        btnSaveAi.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            host.getPrefs().setGeminiApiKey(getText(etGeminiKey));
            host.getPrefs().setGeminiModel(getText(etGeminiModel));
            Toast.makeText(requireContext(), "AI Coach settings saved!", Toast.LENGTH_SHORT).show();
        });

        btnClearData.setOnClickListener(v -> new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Clear Local Runs?")
                .setMessage("This removes all cached runs from your phone. You can re-sync or re-import anytime.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear", (dialog, which) -> {
                    MainActivity host = getHostActivity();
                    if (host == null) return;
                    host.getDb().clearAllRuns();
                    Toast.makeText(requireContext(), "Local runs cleared.", Toast.LENGTH_SHORT).show();
                    refreshData();
                })
                .show());

        btnCheckUpdate.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            btnCheckUpdate.setEnabled(false);
            tvUpdateStatus.setText("Checking GitHub Releases for updates...");
            host.checkForAppUpdate(true, new MainActivity.SyncCallback() {
                @Override
                public void onProgress(String message) {
                    if (isAdded()) tvUpdateStatus.setText(message);
                }

                @Override
                public void onComplete(boolean success, String message) {
                    if (!isAdded()) return;
                    btnCheckUpdate.setEnabled(true);
                    tvUpdateStatus.setText(message);
                    if (!message.startsWith("Update available")) {
                        Toast.makeText(requireContext(), message, Toast.LENGTH_SHORT).show();
                    }
                }
            });
        });

        btnDownloadLatestApk.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            host.downloadAndInstallUpdate(AppUpdater.DEFAULT_APK_URL, "Latest");
        });

        btnDisconnect.setOnClickListener(v -> {
            MainActivity host = getHostActivity();
            if (host == null) return;
            host.getPrefs().clearIntervalsConnection();
            etIntervalsKey.setText("");
            Toast.makeText(requireContext(), "Cleared Intervals.icu API key.", Toast.LENGTH_SHORT).show();
            refreshData();
        });
    }

    private void loadFields() {
        MainActivity host = getHostActivity();
        if (host == null) return;
        PrefsManager prefs = host.getPrefs();
        switchUseMiles.setChecked(prefs.useMiles());
        switchMorningReport.setChecked(prefs.isMorningReportEnabled());
        switchEveningReport.setChecked(prefs.isEveningReportEnabled());
        etIntervalsKey.setText(prefs.getIntervalsApiKey());
        etGarminPersonalKey.setText(prefs.getGarminPersonalApiKey());

        etProfileAge.setText(prefs.getProfileAge() > 0 ? String.valueOf(prefs.getProfileAge()) : "");
        etProfileSex.setText(prefs.getProfileSex());
        etProfileMaxHr.setText(prefs.getProfileMaxHr() > 0 ? String.valueOf(prefs.getProfileMaxHr()) : "");
        etProfileGoal.setText(prefs.getProfileGoal());
        etProfileDays.setText(prefs.getProfileDaysPerWeek());
        etProfileNotes.setText(prefs.getProfileNotes());
        etWeatherCity.setText(prefs.getWeatherCity());

        etGeminiKey.setText(prefs.getGeminiApiKey());
        etGeminiModel.setText(prefs.getGeminiModel());
        refreshData();
    }

    @Override
    public void refreshData() {
        MainActivity host = getHostActivity();
        if (host == null || !isAdded()) return;
        PrefsManager prefs = host.getPrefs();
        List<RunActivity> allRuns = host.getDb().getAllRuns();
        int runCount = allRuns.size();

        if (prefs.isIntervalsConnected()) {
            String name = prefs.getAthleteName();
            String label = name.isEmpty() ? "API Key Saved" : "Connected as " + name;
            tvConnectionStatus.setText("Status: " + label + " • " + runCount + " runs (Last sync: "
                    + FormatUtils.formatTimestamp(prefs.getLastSyncMs()) + ")");
        } else {
            tvConnectionStatus.setText("Status: Not connected • " + runCount + " runs stored locally");
        }

        if (prefs.isGarminPersonalConnected()) {
            tvGarminPersonalStatus.setText("Status: Connected (Body Battery, Stress, Steps & Sleep Stages • Last sync: "
                    + FormatUtils.formatTimestamp(prefs.getLastGarminHealthSyncMs()) + ")");
        } else {
            tvGarminPersonalStatus.setText("Status: Not connected (Optional — adds Body Battery, Stress, Steps & Sleep Stages)");
        }

        String timeStr = String.format(Locale.US, "%02d:%02d", prefs.getMorningReportHour(), prefs.getMorningReportMinute());
        btnMorningTime.setText("Time: " + timeStr);
        switchMorningReport.setChecked(prefs.isMorningReportEnabled());
        if (prefs.isMorningReportEnabled()) {
            tvMorningStatus.setText("Scheduled daily around " + timeStr + " (syncs fresh Garmin wellness & weather).");
        } else {
            tvMorningStatus.setText("Off — toggle on to receive your Garmin summary every morning.");
        }

        String evTimeStr = String.format(Locale.US, "%02d:%02d", prefs.getEveningReportHour(), prefs.getEveningReportMinute());
        btnEveningTime.setText("Time: " + evTimeStr);
        switchEveningReport.setChecked(prefs.isEveningReportEnabled());
        if (prefs.isEveningReportEnabled()) {
            tvEveningStatus.setText("Scheduled daily around " + evTimeStr + " (recap, sleep need & tomorrow's outlook).");
        } else {
            tvEveningStatus.setText("Off — toggle on for your evening wind-down & sleep coach.");
        }

        double detected = StatsCalculator.detectMaxHrFromRuns(allRuns);
        double effective = StatsCalculator.resolveEffectiveMaxHr(prefs, allRuns);
        if (prefs.getProfileMaxHr() >= 140) {
            tvDetectedMaxHr.setText(String.format(
                    Locale.US,
                    "Using manual Max HR: %d bpm%s",
                    prefs.getProfileMaxHr(),
                    detected >= 155.0 ? String.format(Locale.US, " (detected from runs: %.0f bpm)", detected) : ""
            ));
        } else if (detected >= 155.0) {
            tvDetectedMaxHr.setText(String.format(Locale.US, "Auto-detected from your Garmin runs: %.0f bpm", detected));
        } else if (prefs.getProfileAge() >= 12) {
            tvDetectedMaxHr.setText(String.format(Locale.US, "Estimated from age (Tanaka): %.0f bpm", effective));
        } else {
            tvDetectedMaxHr.setText("Will auto-detect from Garmin runs once synced (or enter manually).");
        }
        tvAppVersion.setText(String.format(
                Locale.US,
                "Installed: Stravo v%s (Build %d)",
                BuildConfig.VERSION_NAME,
                BuildConfig.VERSION_CODE
        ));
    }

    private void triggerTestMorningReport() {
        MainActivity host = getHostActivity();
        if (host == null) return;
        btnTestMorning.setEnabled(false);
        tvMorningStatus.setText("Syncing Garmin morning data & sending notification...");
        host.sendTestMorningReport(new MainActivity.SyncCallback() {
            @Override
            public void onProgress(String message) {
                if (isAdded()) tvMorningStatus.setText(message);
            }

            @Override
            public void onComplete(boolean success, String message) {
                if (!isAdded()) return;
                btnTestMorning.setEnabled(true);
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                refreshData();
            }
        });
    }

    private void triggerTestEveningReport() {
        MainActivity host = getHostActivity();
        if (host == null) return;
        btnTestEvening.setEnabled(false);
        tvEveningStatus.setText("Building Evening Report & tomorrow's forecast...");
        host.sendTestEveningReport(new MainActivity.SyncCallback() {
            @Override
            public void onProgress(String message) {
                if (isAdded()) tvEveningStatus.setText(message);
            }

            @Override
            public void onComplete(boolean success, String message) {
                if (!isAdded()) return;
                btnTestEvening.setEnabled(true);
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                refreshData();
            }
        });
    }

    private void runGarminPersonalSync(int daysBack) {
        MainActivity host = getHostActivity();
        if (host == null) return;

        tvGarminPersonalProgress.setVisibility(View.VISIBLE);
        tvGarminPersonalProgress.setText("Connecting to Garmin Connect Personal API...");
        btnSaveGarminPersonal.setEnabled(false);
        btnSyncGarminPersonal.setEnabled(false);

        host.syncGarminPersonalHealth(daysBack, new MainActivity.SyncCallback() {
            @Override
            public void onProgress(String message) {
                if (isAdded()) {
                    tvGarminPersonalProgress.setText(message);
                }
            }

            @Override
            public void onComplete(boolean success, String message) {
                if (!isAdded()) return;
                btnSaveGarminPersonal.setEnabled(true);
                btnSyncGarminPersonal.setEnabled(true);
                tvGarminPersonalProgress.setText(message);
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                refreshData();
            }
        });
    }

    private void runIntervalsSync(boolean fullHistory) {
        MainActivity host = getHostActivity();
        if (host == null) return;

        tvSyncProgress.setVisibility(View.VISIBLE);
        tvSyncProgress.setText(fullHistory ? "Starting full Garmin/Intervals history sync..." : "Checking for new runs...");
        btnSaveAndSync.setEnabled(false);
        btnSyncIncremental.setEnabled(false);

        host.syncIntervals(fullHistory, new MainActivity.SyncCallback() {
            @Override
            public void onProgress(String message) {
                if (isAdded()) {
                    tvSyncProgress.setText(message);
                }
            }

            @Override
            public void onComplete(boolean success, String message) {
                if (!isAdded()) return;
                btnSaveAndSync.setEnabled(true);
                btnSyncIncremental.setEnabled(true);
                tvSyncProgress.setText(message);
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                refreshData();
            }
        });
    }

    private void promptCsvUnitsAndImport(Uri csvUri) {
        MainActivity host = getHostActivity();
        if (host == null) return;

        new MaterialAlertDialogBuilder(requireContext())
                .setTitle("Garmin CSV Distance Units")
                .setMessage("Were distances in this Garmin Connect CSV exported in Kilometers or Miles?")
                .setPositiveButton("Kilometers (km)", (d, w) -> startCsvImport(csvUri, false))
                .setNegativeButton("Miles (mi)", (d, w) -> startCsvImport(csvUri, true))
                .setNeutralButton("Cancel", null)
                .show();
    }

    private void startCsvImport(Uri csvUri, boolean csvInMiles) {
        MainActivity host = getHostActivity();
        if (host == null) return;

        tvCsvStatus.setVisibility(View.VISIBLE);
        tvCsvStatus.setText("Importing Garmin CSV...");
        btnImportCsv.setEnabled(false);

        host.importGarminCsv(csvUri, csvInMiles, new MainActivity.SyncCallback() {
            @Override
            public void onProgress(String message) {
                if (isAdded()) tvCsvStatus.setText(message);
            }

            @Override
            public void onComplete(boolean success, String message) {
                if (!isAdded()) return;
                btnImportCsv.setEnabled(true);
                tvCsvStatus.setText(message);
                Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show();
                refreshData();
            }
        });
    }

    private int parseIntSafe(String raw) {
        if (raw == null || raw.isEmpty()) return 0;
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private String getText(TextInputEditText et) {
        return et.getText() != null ? et.getText().toString().trim() : "";
    }

    private MainActivity getHostActivity() {
        return (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null;
    }
}
