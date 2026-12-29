package com.runningstats.app;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.fragment.app.Fragment;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.runningstats.app.data.GarminCsvImporter;
import com.runningstats.app.data.GarminPersonalClient;
import com.runningstats.app.data.IntervalsClient;
import com.runningstats.app.data.PrefsManager;
import com.runningstats.app.data.RunDatabaseHelper;
import com.runningstats.app.data.WeatherClient;
import com.runningstats.app.notify.MorningReportNotifier;
import com.runningstats.app.notify.MorningReportScheduler;
import com.runningstats.app.ui.CoachFragment;
import com.runningstats.app.ui.DashboardFragment;
import com.runningstats.app.ui.GraphsFragment;
import com.runningstats.app.ui.RefreshableFragment;
import com.runningstats.app.ui.RunsFragment;
import com.runningstats.app.ui.SettingsFragment;
import com.runningstats.app.update.AppUpdater;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

public class MainActivity extends AppCompatActivity {

    public interface SyncCallback {
        void onProgress(String message);
        void onComplete(boolean success, String message);
    }

    private PrefsManager prefs;
    private RunDatabaseHelper db;
    private ExecutorService executor;
    private ExecutorService updateExecutor;
    private Handler mainHandler;

    private static final long AUTO_SYNC_INTERVAL_MS = 30L * 60L * 1000L; // 30 minutes
    private static final long AUTO_UPDATE_CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L; // 6 hours

    private MaterialToolbar toolbar;
    private BottomNavigationView bottomNav;
    private boolean isSyncing = false;
    private boolean isDownloadingUpdate = false;
    private File pendingInstallApk = null;
    private ActivityResultLauncher<Intent> installPermissionLauncher;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new PrefsManager(this);
        db = new RunDatabaseHelper(this);
        executor = Executors.newSingleThreadExecutor();
        updateExecutor = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());

        installPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.StartActivityForResult(),
                result -> {
                    File apk = pendingInstallApk != null ? pendingInstallApk : AppUpdater.getCachedApkIfValid(this);
                    if (apk != null && apk.exists()) {
                        if (AppUpdater.canInstallPackages(this)) {
                            pendingInstallApk = null;
                            AppUpdater.launchApkInstaller(this, apk);
                        } else {
                            Toast.makeText(this, "Install permission not granted. Enable 'Allow from this source' to install updates.", Toast.LENGTH_LONG).show();
                        }
                    }
                }
        );

        toolbar = findViewById(R.id.topToolbar);
        bottomNav = findViewById(R.id.bottomNav);

        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_dashboard) {
                showFragment(new DashboardFragment(), "STRAVO");
                return true;
            } else if (id == R.id.nav_graphs) {
                showFragment(new GraphsFragment(), "Charts");
                return true;
            } else if (id == R.id.nav_runs) {
                showFragment(new RunsFragment(), "Feed");
                return true;
            } else if (id == R.id.nav_coach) {
                showFragment(new CoachFragment(), "AI Coach");
                return true;
            } else if (id == R.id.nav_settings) {
                showFragment(new SettingsFragment(), "You & Settings");
                return true;
            }
            return false;
        });

        if (savedInstanceState == null) {
            bottomNav.setSelectedItemId(R.id.nav_dashboard);
        }

        MorningReportNotifier.ensureChannel(this);
        MorningReportScheduler.scheduleAll(this);
        maybeAutoCheckUpdate();
    }

    @Override
    protected void onResume() {
        super.onResume();
        maybeAutoSync();
    }

    private void maybeAutoSync() {
        if (isSyncing || !prefs.isIntervalsConnected()) {
            return;
        }
        long elapsed = System.currentTimeMillis() - prefs.getLastSyncMs();
        if (elapsed >= AUTO_SYNC_INTERVAL_MS) {
            // Silently sync latest runs & Garmin wellness when opening the app
            syncIntervals(false, new SyncCallback() {
                @Override
                public void onProgress(String message) {
                    // Quiet background sync
                }

                @Override
                public void onComplete(boolean success, String message) {
                    if (success) {
                        notifyDataChanged();
                    }
                }
            });
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (executor != null) {
            executor.shutdownNow();
        }
        if (updateExecutor != null) {
            updateExecutor.shutdownNow();
        }
    }

    private void showFragment(Fragment fragment, String title) {
        if (toolbar != null) {
            toolbar.setTitle(title);
        }
        getSupportFragmentManager()
                .beginTransaction()
                .replace(R.id.fragmentContainer, fragment)
                .commit();
    }

    public PrefsManager getPrefs() {
        return prefs;
    }

    public RunDatabaseHelper getDb() {
        return db;
    }

    public void navigateToTab(int menuItemId) {
        if (bottomNav != null) {
            bottomNav.setSelectedItemId(menuItemId);
        }
    }

    public void notifyDataChanged() {
        Fragment current = getSupportFragmentManager().findFragmentById(R.id.fragmentContainer);
        if (current instanceof RefreshableFragment) {
            ((RefreshableFragment) current).refreshData();
        }
    }

    public void syncIntervals(boolean fullHistory, SyncCallback callback) {
        if (isSyncing) {
            if (callback != null) {
                callback.onComplete(false, "Sync already in progress...");
            }
            return;
        }
        if (!prefs.isIntervalsConnected()) {
            if (callback != null) {
                callback.onComplete(false, "Add your free Intervals.icu API key in Settings first.");
            } else {
                Toast.makeText(this, "Add your free Intervals.icu API key in Settings first.", Toast.LENGTH_SHORT).show();
            }
            return;
        }

        isSyncing = true;
        executor.execute(() -> {
            try {
                if (callback != null) {
                    mainHandler.post(() -> callback.onProgress("Connecting to Intervals.icu..."));
                }
                IntervalsClient.verifyAndFetchAthleteName(prefs);
                int synced = IntervalsClient.syncRuns(prefs, db, fullHistory, msg ->
                        mainHandler.post(() -> {
                            if (callback != null) {
                                callback.onProgress(msg);
                            }
                        })
                );
                int wellnessSynced = 0;
                try {
                    wellnessSynced = IntervalsClient.syncWellness(prefs, db, fullHistory, msg ->
                            mainHandler.post(() -> {
                                if (callback != null) {
                                    callback.onProgress(msg);
                                }
                            })
                    );
                } catch (Exception ignored) {
                }
                int garminPersonalDays = 0;
                try {
                    if (prefs.isGarminPersonalConnected()) {
                        garminPersonalDays = GarminPersonalClient.syncHealth(
                                prefs, db, fullHistory ? 90 : 14, msg ->
                                        mainHandler.post(() -> {
                                            if (callback != null) {
                                                callback.onProgress(msg);
                                            }
                                        })
                        );
                    }
                } catch (Exception ignored) {
                }
                int weatherEnriched = 0;
                try {
                    if (prefs.hasWeatherCoords() || !prefs.getWeatherCity().isEmpty()) {
                        weatherEnriched = WeatherClient.enrichMissingWeather(prefs, db, msg ->
                                mainHandler.post(() -> {
                                    if (callback != null) {
                                        callback.onProgress(msg);
                                    }
                                })
                        );
                    }
                } catch (Exception ignored) {
                }
                int totalHealthDays = Math.max(wellnessSynced, garminPersonalDays);
                String doneMsg = "Synced " + synced + " run" + (synced == 1 ? "" : "s")
                        + (totalHealthDays > 0 ? ", " + totalHealthDays + " health days" : "")
                        + (garminPersonalDays > 0 ? " (incl. Body Battery/Stress)" : "")
                        + (weatherEnriched > 0 ? ", " + weatherEnriched + " weather matched" : "")
                        + ".";
                mainHandler.post(() -> {
                    isSyncing = false;
                    notifyDataChanged();
                    if (callback != null) {
                        callback.onComplete(true, doneMsg);
                    } else {
                        Toast.makeText(MainActivity.this, doneMsg, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                String err = "Sync failed: " + e.getMessage();
                mainHandler.post(() -> {
                    isSyncing = false;
                    if (callback != null) {
                        callback.onComplete(false, err);
                    } else {
                        Toast.makeText(MainActivity.this, err, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    public void syncGarminPersonalHealth(int daysBack, SyncCallback callback) {
        if (isSyncing) {
            if (callback != null) callback.onComplete(false, "Another sync is already running...");
            return;
        }
        if (!prefs.isGarminPersonalConnected()) {
            if (callback != null) callback.onComplete(false, "Paste your Garmin Personal API Key first.");
            return;
        }
        isSyncing = true;
        executor.execute(() -> {
            try {
                int days = GarminPersonalClient.syncHealth(prefs, db, daysBack, msg ->
                        mainHandler.post(() -> {
                            if (callback != null) callback.onProgress(msg);
                        })
                );
                String doneMsg = days > 0
                        ? "Synced " + days + " days of Garmin Body Battery, Stress, Steps & Sleep!"
                        : "Connected to Garmin Personal API (no new health days returned yet).";
                mainHandler.post(() -> {
                    isSyncing = false;
                    notifyDataChanged();
                    if (callback != null) callback.onComplete(true, doneMsg);
                    else Toast.makeText(MainActivity.this, doneMsg, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                String err = "Garmin Personal API sync failed: " + e.getMessage();
                mainHandler.post(() -> {
                    isSyncing = false;
                    if (callback != null) callback.onComplete(false, err);
                    else Toast.makeText(MainActivity.this, err, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    public void fetchWeatherForRuns(String cityInput, SyncCallback callback) {
        if (isSyncing) {
            if (callback != null) callback.onComplete(false, "Another sync is already running...");
            return;
        }
        isSyncing = true;
        executor.execute(() -> {
            try {
                if (cityInput != null && !cityInput.trim().isEmpty()) {
                    if (callback != null) {
                        mainHandler.post(() -> callback.onProgress("Finding " + cityInput.trim() + "..."));
                    }
                    WeatherClient.geocodeAndSaveCity(prefs, cityInput.trim());
                }
                int count = WeatherClient.enrichMissingWeather(prefs, db, msg ->
                        mainHandler.post(() -> {
                            if (callback != null) callback.onProgress(msg);
                        })
                );
                String doneMsg = count > 0
                        ? "Matched weather for " + count + " runs (" + prefs.getWeatherCity() + ")!"
                        : "Weather is already up to date for all runs (" + prefs.getWeatherCity() + ").";
                mainHandler.post(() -> {
                    isSyncing = false;
                    notifyDataChanged();
                    if (callback != null) callback.onComplete(true, doneMsg);
                    else Toast.makeText(MainActivity.this, doneMsg, Toast.LENGTH_LONG).show();
                });
            } catch (Exception e) {
                String err = "Weather fetch failed: " + e.getMessage();
                mainHandler.post(() -> {
                    isSyncing = false;
                    if (callback != null) callback.onComplete(false, err);
                    else Toast.makeText(MainActivity.this, err, Toast.LENGTH_LONG).show();
                });
            }
        });
    }

    public void sendTestMorningReport(SyncCallback callback) {
        executor.execute(() -> {
            try {
                if (callback != null) {
                    mainHandler.post(() -> callback.onProgress("Syncing latest Garmin morning data & forecast..."));
                }
                MorningReportNotifier.syncAndPost(MainActivity.this);
                mainHandler.post(() -> {
                    notifyDataChanged();
                    if (callback != null) callback.onComplete(true, "Morning Report notification sent! Tap it to view the full page.");
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (callback != null) callback.onComplete(false, "Could not send Morning Report: " + e.getMessage());
                });
            }
        });
    }

    public void sendTestEveningReport(SyncCallback callback) {
        executor.execute(() -> {
            try {
                if (callback != null) {
                    mainHandler.post(() -> callback.onProgress("Building Evening Report & tomorrow's forecast..."));
                }
                MorningReportNotifier.syncAndPostEvening(MainActivity.this);
                mainHandler.post(() -> {
                    notifyDataChanged();
                    if (callback != null) callback.onComplete(true, "Evening Report notification sent! Tap it to view the full page.");
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (callback != null) callback.onComplete(false, "Could not send Evening Report: " + e.getMessage());
                });
            }
        });
    }

    public void importGarminCsv(Uri csvUri, boolean csvInMiles, SyncCallback callback) {
        if (isSyncing) {
            if (callback != null) {
                callback.onComplete(false, "Another sync/import is already running...");
            }
            return;
        }
        isSyncing = true;
        executor.execute(() -> {
            try {
                if (callback != null) {
                    mainHandler.post(() -> callback.onProgress("Reading Garmin CSV..."));
                }
                int imported = GarminCsvImporter.importFromUri(MainActivity.this, csvUri, db, csvInMiles);
                prefs.setLastSyncMs(System.currentTimeMillis());
                String doneMsg = imported > 0
                        ? "Imported " + imported + " runs from Garmin CSV!"
                        : "No running activities found in that CSV file.";
                mainHandler.post(() -> {
                    isSyncing = false;
                    notifyDataChanged();
                    if (callback != null) {
                        callback.onComplete(imported > 0, doneMsg);
                    } else {
                        Toast.makeText(MainActivity.this, doneMsg, Toast.LENGTH_LONG).show();
                    }
                });
            } catch (Exception e) {
                String err = "CSV import failed: " + e.getMessage();
                mainHandler.post(() -> {
                    isSyncing = false;
                    if (callback != null) {
                        callback.onComplete(false, err);
                    } else {
                        Toast.makeText(MainActivity.this, err, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    // ---------- In-App APK Update Checker & Direct Installer ----------

    private void maybeAutoCheckUpdate() {
        long elapsed = System.currentTimeMillis() - prefs.getLastUpdateCheckMs();
        if (elapsed < AUTO_UPDATE_CHECK_INTERVAL_MS) {
            return;
        }
        checkForAppUpdate(false, null);
    }

    public void checkForAppUpdate(boolean manual, SyncCallback callback) {
        updateExecutor.execute(() -> {
            try {
                if (manual && callback != null) {
                    mainHandler.post(() -> callback.onProgress("Checking GitHub Releases for latest Stravo APK..."));
                }
                AppUpdater.UpdateInfo info = AppUpdater.checkForUpdate();
                prefs.setLastUpdateCheckMs(System.currentTimeMillis());

                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;

                    if (info.isNewerThanInstalled()) {
                        String foundMsg = "Update available: Stravo v" + info.versionName;
                        if (callback != null) callback.onComplete(true, foundMsg);
                        if (manual || info.versionCode != prefs.getSkippedUpdateVersion()) {
                            showUpdateAvailableDialog(info, manual);
                        }
                    } else {
                        String upToDateMsg = "You're on the latest version (Stravo v" + BuildConfig.VERSION_NAME + ").";
                        if (callback != null) {
                            callback.onComplete(true, upToDateMsg);
                        } else if (manual) {
                            Toast.makeText(MainActivity.this, upToDateMsg, Toast.LENGTH_SHORT).show();
                        }
                    }
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    if (manual) {
                        String err = "Could not check for updates: " + e.getMessage();
                        if (callback != null) callback.onComplete(false, err);
                        else Toast.makeText(MainActivity.this, err, Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void showUpdateAvailableDialog(AppUpdater.UpdateInfo info, boolean manual) {
        StringBuilder msg = new StringBuilder();
        msg.append("Installed: v").append(BuildConfig.VERSION_NAME)
                .append(" (Build ").append(BuildConfig.VERSION_CODE).append(")\n");
        msg.append("Available: v").append(info.versionName);
        if (info.versionCode > 0) {
            msg.append(" (Build ").append(info.versionCode).append(")");
        }
        if (!info.notes.isEmpty()) {
            msg.append("\n\nWhat's new:\n").append(info.notes);
        }
        msg.append("\n\nDownloads and installs directly in-place — your API keys, runs, and settings stay intact.");

        new MaterialAlertDialogBuilder(this)
                .setTitle("Stravo Update Available")
                .setMessage(msg.toString())
                .setPositiveButton("Download & Install", (d, w) ->
                        downloadAndInstallUpdate(info.apkUrl, "v" + info.versionName))
                .setNegativeButton("Later", (d, w) -> {
                    if (!manual && info.versionCode > 0) {
                        prefs.setSkippedUpdateVersion(info.versionCode);
                    }
                })
                .show();
    }

    public void downloadAndInstallUpdate(String apkUrl, String versionLabel) {
        if (isDownloadingUpdate) {
            Toast.makeText(this, "Update download already in progress...", Toast.LENGTH_SHORT).show();
            return;
        }
        isDownloadingUpdate = true;

        View dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_update_progress, null);
        TextView tvMsg = dialogView.findViewById(R.id.tvUpdateProgressMsg);
        ProgressBar pb = dialogView.findViewById(R.id.progressUpdateDownload);
        TextView tvBytes = dialogView.findViewById(R.id.tvUpdateProgressBytes);

        String label = (versionLabel != null && !versionLabel.isEmpty()) ? ("Stravo " + versionLabel) : "latest Stravo APK";
        tvMsg.setText("Downloading " + label + "...");

        AtomicBoolean cancelled = new AtomicBoolean(false);
        AlertDialog progressDialog = new MaterialAlertDialogBuilder(this)
                .setTitle("Downloading Update")
                .setView(dialogView)
                .setCancelable(false)
                .setNegativeButton("Cancel", (d, w) -> cancelled.set(true))
                .show();

        updateExecutor.execute(() -> {
            try {
                File apkFile = AppUpdater.downloadApk(
                        MainActivity.this,
                        apkUrl,
                        (bytesRead, totalBytes, percent) -> mainHandler.post(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            if (percent >= 0 && totalBytes > 0) {
                                pb.setIndeterminate(false);
                                pb.setProgress(percent);
                                tvBytes.setText(String.format(
                                        Locale.US,
                                        "%.1f MB / %.1f MB (%d%%)",
                                        bytesRead / (1024.0 * 1024.0),
                                        totalBytes / (1024.0 * 1024.0),
                                        percent
                                ));
                            } else {
                                pb.setIndeterminate(true);
                                tvBytes.setText(String.format(
                                        Locale.US,
                                        "%.1f MB downloaded...",
                                        bytesRead / (1024.0 * 1024.0)
                                ));
                            }
                        }),
                        cancelled
                );

                mainHandler.post(() -> {
                    isDownloadingUpdate = false;
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    if (isFinishing() || isDestroyed()) return;
                    installDownloadedApk(apkFile);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    isDownloadingUpdate = false;
                    if (progressDialog.isShowing()) progressDialog.dismiss();
                    if (isFinishing() || isDestroyed()) return;
                    if (cancelled.get()) {
                        Toast.makeText(MainActivity.this, "Update download cancelled.", Toast.LENGTH_SHORT).show();
                    } else {
                        Toast.makeText(MainActivity.this, "Update failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                });
            }
        });
    }

    private void installDownloadedApk(File apkFile) {
        if (AppUpdater.canInstallPackages(this)) {
            AppUpdater.launchApkInstaller(this, apkFile);
        } else {
            pendingInstallApk = apkFile;
            new MaterialAlertDialogBuilder(this)
                    .setTitle("One-Time Install Permission")
                    .setMessage("Stravo has downloaded the update APK.\n\nAndroid requires a one-time permission to let Stravo install updates. Tap 'Open Settings', switch 'Allow from this source' ON, then press Back to install automatically.")
                    .setPositiveButton("Open Settings", (d, w) ->
                            installPermissionLauncher.launch(AppUpdater.buildInstallPermissionIntent(this)))
                    .setNegativeButton("Cancel", null)
                    .show();
        }
    }
}
