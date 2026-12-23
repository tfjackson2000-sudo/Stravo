package com.runningstats.app.ui;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.google.android.material.button.MaterialButton;
import com.google.android.material.chip.Chip;
import com.google.android.material.chip.ChipGroup;
import com.google.android.material.textfield.TextInputEditText;
import com.runningstats.app.MainActivity;
import com.runningstats.app.R;
import com.runningstats.app.data.GeminiClient;
import com.runningstats.app.data.IntervalsClient;
import com.runningstats.app.data.StatsCalculator;
import com.runningstats.app.model.ChatMessage;
import com.runningstats.app.model.RunActivity;
import com.runningstats.app.model.WellnessEntry;
import com.runningstats.app.util.CoachPromptHelper;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CoachFragment extends Fragment implements RefreshableFragment {

    private final List<ChatMessage> messages = new ArrayList<>();
    private ChatAdapter adapter;
    private RecyclerView rvChat;
    private ChipGroup chipGroupCoachMode;
    private Chip chipCoachProApp;
    private Chip chipCoachInAppApi;
    private MaterialButton btnCopyDossier;
    private TextInputEditText etCoachMessage;
    private MaterialButton btnSendCoach;
    private ProgressBar progressCoach;
    private TextView tvCoachStatus;

    private ExecutorService executor;
    private Handler mainHandler;
    private boolean isSending = false;
    private boolean useProAppMode = true;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_coach, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);

        executor = Executors.newSingleThreadExecutor();
        mainHandler = new Handler(Looper.getMainLooper());

        chipGroupCoachMode = view.findViewById(R.id.chipGroupCoachMode);
        chipCoachProApp = view.findViewById(R.id.chipCoachProApp);
        chipCoachInAppApi = view.findViewById(R.id.chipCoachInAppApi);
        btnCopyDossier = view.findViewById(R.id.btnCopyDossier);
        rvChat = view.findViewById(R.id.rvChat);
        etCoachMessage = view.findViewById(R.id.etCoachMessage);
        btnSendCoach = view.findViewById(R.id.btnSendCoach);
        progressCoach = view.findViewById(R.id.progressCoach);
        tvCoachStatus = view.findViewById(R.id.tvCoachStatus);

        adapter = new ChatAdapter(messages);
        LinearLayoutManager lm = new LinearLayoutManager(requireContext());
        lm.setStackFromEnd(true);
        rvChat.setLayoutManager(lm);
        rvChat.setAdapter(adapter);

        MainActivity host = getHostActivity();
        useProAppMode = host == null || host.getPrefs().useGeminiProApp();
        chipCoachProApp.setChecked(useProAppMode);
        chipCoachInAppApi.setChecked(!useProAppMode);
        updateModeUi();

        chipGroupCoachMode.setOnCheckedStateChangeListener((group, checkedIds) -> {
            if (checkedIds.isEmpty()) return;
            useProAppMode = (checkedIds.get(0) == R.id.chipCoachProApp);
            MainActivity h = getHostActivity();
            if (h != null) {
                h.getPrefs().setUseGeminiProApp(useProAppMode);
            }
            updateModeUi();
            if (messages.size() == 1 && !messages.get(0).isUser) {
                messages.clear();
                adapter.notifyDataSetChanged();
                refreshData();
            }
        });

        btnCopyDossier.setOnClickListener(v -> copyStatsDossierOnly());

        view.findViewById(R.id.chipPromptLatestRun).setOnClickListener(v -> deepDiveLatestRun());
        bindQuickChip(view.findViewById(R.id.chipPromptHrPace),
                "Analyze my heart rate compared to pace over time, my aerobic efficiency, and my Garmin VO2 Max / resting HR / HRV. Am I getting aerobically fitter?");
        bindQuickChip(view.findViewById(R.id.chipPromptWeather),
                "How do temperature, humidity, wind, and rain affect my running pace and heart rate, and how should I adjust my pacing in tough weather?");
        bindQuickChip(view.findViewById(R.id.chipPromptMonth),
                "Review my running over the last 4 weeks including weekly volume, pacing, HR, and daily recovery. What looks strong and what should I adjust?");
        bindQuickChip(view.findViewById(R.id.chipPromptYears),
                "How has my running volume, pace, and aerobic efficiency trended across the years?");
        bindQuickChip(view.findViewById(R.id.chipPromptInjury),
                "Look at my last 12 weeks of mileage, recent runs, daily HRV/sleep, and ACWR. Am I increasing volume safely?");
        bindQuickChip(view.findViewById(R.id.chipPromptNextWeek),
                "Based on my recent runs, splits, and daily recovery, suggest a balanced schedule for next week with target paces and HR ranges.");

        btnSendCoach.setOnClickListener(v -> {
            String text = etCoachMessage.getText() != null ? etCoachMessage.getText().toString().trim() : "";
            if (!text.isEmpty()) {
                etCoachMessage.setText("");
                sendQuestion(text);
            }
        });

        refreshData();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (executor != null) {
            executor.shutdownNow();
        }
    }

    private void updateModeUi() {
        btnSendCoach.setText(useProAppMode ? "Ask Pro" : "Ask");
    }

    private void bindQuickChip(Chip chip, String prompt) {
        chip.setOnClickListener(v -> sendQuestion(prompt));
    }

    @Override
    public void refreshData() {
        MainActivity host = getHostActivity();
        if (host == null || !isAdded()) return;

        if (messages.isEmpty()) {
            int count = host.getDb().getRunCount();
            String welcome;
            if (useProAppMode) {
                welcome = "Gemini Pro App mode (" + count + " runs loaded).\n\n"
                        + "Tap 'Deep-dive latest run' (or any run in the Feed tab!) to pull live per-km/mile splits, HR zones, cardiac drift & recovery directly into your Google AI Pro Gemini app.\n\n"
                        + "Any question here also bundles your last 12 weeks, 35 full-detail runs, 14-day Garmin recovery, weather & latest run splits!";
            } else if (!host.getPrefs().isGeminiConfigured()) {
                welcome = "In-App API mode (" + count + " runs loaded).\n\n"
                        + "Paste a Gemini API key in You → Settings, or switch back to 'Gemini Pro App' above to use your Google AI Pro subscription directly.";
            } else {
                welcome = "In-App API mode (" + count + " runs loaded). Ask me about your pace & heart-rate trends, splits, mileage ramp, or next week's training!";
            }
            messages.add(new ChatMessage(false, welcome, System.currentTimeMillis()));
            adapter.notifyItemInserted(messages.size() - 1);
        }
    }

    private void deepDiveLatestRun() {
        if (isSending || !isAdded()) return;
        MainActivity host = getHostActivity();
        if (host == null) return;

        List<RunActivity> runs = host.getDb().getAllRuns();
        if (runs.isEmpty()) {
            Toast.makeText(requireContext(), "Sync your Garmin runs first!", Toast.LENGTH_SHORT).show();
            return;
        }
        RunActivity latest = runs.get(0);

        isSending = true;
        progressCoach.setVisibility(View.VISIBLE);
        tvCoachStatus.setVisibility(View.VISIBLE);
        tvCoachStatus.setText("Pulling splits, HR zones & cardiac drift for " + latest.name + "...");
        btnSendCoach.setEnabled(false);

        messages.add(new ChatMessage(true, "Deep-dive my latest run: " + latest.name + " (" + latest.getLocalDate() + ")", System.currentTimeMillis()));
        adapter.notifyItemInserted(messages.size() - 1);
        rvChat.scrollToPosition(messages.size() - 1);

        executor.execute(() -> {
            List<RunActivity> allRuns = host.getDb().getAllRuns();
            List<WellnessEntry> allWellness = host.getDb().getAllWellness();
            boolean useMiles = host.getPrefs().useMiles();
            String deepTelemetry = IntervalsClient.fetchActivityDeepSummary(host.getPrefs(), latest, useMiles);
            String fullPrompt = StatsCalculator.buildSingleRunCoachPrompt(latest, deepTelemetry, allRuns, allWellness, host.getPrefs());

            mainHandler.post(() -> {
                if (!isAdded()) return;
                isSending = false;
                progressCoach.setVisibility(View.GONE);
                tvCoachStatus.setVisibility(View.GONE);
                btnSendCoach.setEnabled(true);

                if (useProAppMode) {
                    String target = CoachPromptHelper.copyAndLaunchGeminiPro(requireContext(), "Stravo Run Deep-Dive", fullPrompt);
                    String extra = deepTelemetry.isEmpty()
                            ? "full run metrics, weather & recovery"
                            : "exact splits, HR zones, cardiac drift, weather & recovery";
                    messages.add(new ChatMessage(
                            false,
                            "Opened " + target + " with " + extra + " for '" + latest.name + "'. If not pre-filled, tap Paste and send!",
                            System.currentTimeMillis()
                    ));
                    adapter.notifyItemInserted(messages.size() - 1);
                    rvChat.scrollToPosition(messages.size() - 1);
                } else {
                    sendInAppApiQuestion(host, fullPrompt, false);
                }
            });
        });
    }

    private void copyStatsDossierOnly() {
        MainActivity host = getHostActivity();
        if (host == null || !isAdded()) return;
        btnCopyDossier.setEnabled(false);
        progressCoach.setVisibility(View.VISIBLE);
        tvCoachStatus.setVisibility(View.VISIBLE);
        tvCoachStatus.setText("Fetching latest run splits & full dossier...");

        executor.execute(() -> {
            String dossier = buildEnrichedCoachDossier(host);
            mainHandler.post(() -> {
                if (!isAdded()) return;
                btnCopyDossier.setEnabled(true);
                progressCoach.setVisibility(View.GONE);
                tvCoachStatus.setVisibility(View.GONE);
                CoachPromptHelper.copyToClipboard(requireContext(), "Stravo Running Dossier", dossier);
                Toast.makeText(requireContext(), "Full running dossier + latest run splits copied!", Toast.LENGTH_LONG).show();
            });
        });
    }

    private void sendQuestion(String question) {
        if (isSending || !isAdded()) return;
        MainActivity host = getHostActivity();
        if (host == null) return;

        if (useProAppMode) {
            sendToGeminiProApp(host, question);
            return;
        }
        sendInAppApiQuestion(host, question, true);
    }

    private void sendInAppApiQuestion(MainActivity host, String question, boolean appendUserBubble) {
        if (!host.getPrefs().isGeminiConfigured()) {
            Toast.makeText(requireContext(), "Add a Gemini API key in Settings, or switch to 'Gemini Pro App' mode.", Toast.LENGTH_LONG).show();
            host.navigateToTab(R.id.nav_settings);
            return;
        }

        if (appendUserBubble) {
            messages.add(new ChatMessage(true, question, System.currentTimeMillis()));
            adapter.notifyItemInserted(messages.size() - 1);
            rvChat.scrollToPosition(messages.size() - 1);
        }

        isSending = true;
        progressCoach.setVisibility(View.VISIBLE);
        tvCoachStatus.setVisibility(View.VISIBLE);
        tvCoachStatus.setText("Preparing your full running stats & splits...");
        btnSendCoach.setEnabled(false);

        List<ChatMessage> snapshot = new ArrayList<>(messages);

        executor.execute(() -> {
            try {
                String context = buildEnrichedCoachDossier(host);
                String reply = GeminiClient.askCoach(host.getPrefs(), context, snapshot, statusMsg ->
                        mainHandler.post(() -> {
                            if (isAdded()) {
                                tvCoachStatus.setText(statusMsg);
                            }
                        })
                );

                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    isSending = false;
                    progressCoach.setVisibility(View.GONE);
                    tvCoachStatus.setVisibility(View.GONE);
                    btnSendCoach.setEnabled(true);
                    messages.add(new ChatMessage(false, reply, System.currentTimeMillis()));
                    adapter.notifyItemInserted(messages.size() - 1);
                    rvChat.scrollToPosition(messages.size() - 1);
                });
            } catch (Exception e) {
                mainHandler.post(() -> {
                    if (!isAdded()) return;
                    isSending = false;
                    progressCoach.setVisibility(View.GONE);
                    tvCoachStatus.setVisibility(View.GONE);
                    btnSendCoach.setEnabled(true);
                    messages.add(new ChatMessage(false, "Could not reach Gemini: " + e.getMessage(), System.currentTimeMillis()));
                    adapter.notifyItemInserted(messages.size() - 1);
                    rvChat.scrollToPosition(messages.size() - 1);
                });
            }
        });
    }

    private void sendToGeminiProApp(MainActivity host, String question) {
        isSending = true;
        progressCoach.setVisibility(View.VISIBLE);
        tvCoachStatus.setVisibility(View.VISIBLE);
        tvCoachStatus.setText("Fetching latest run splits, HR zones & full dossier...");
        btnSendCoach.setEnabled(false);

        messages.add(new ChatMessage(true, question, System.currentTimeMillis()));
        adapter.notifyItemInserted(messages.size() - 1);
        rvChat.scrollToPosition(messages.size() - 1);

        executor.execute(() -> {
            String dossier = buildEnrichedCoachDossier(host);
            String fullPrompt = dossier + "\n=== MY QUESTION ===\n" + question;

            mainHandler.post(() -> {
                if (!isAdded()) return;
                isSending = false;
                progressCoach.setVisibility(View.GONE);
                tvCoachStatus.setVisibility(View.GONE);
                btnSendCoach.setEnabled(true);

                String launchedTarget = CoachPromptHelper.copyAndLaunchGeminiPro(requireContext(), "Stravo Gemini Pro Coach", fullPrompt);

                messages.add(new ChatMessage(
                        false,
                        "Opened " + launchedTarget + " with your 12-week log, 35 detailed runs, 14-day Garmin recovery & latest run splits copied to clipboard. If not pre-filled, tap Paste and send!",
                        System.currentTimeMillis()
                ));
                adapter.notifyItemInserted(messages.size() - 1);
                rvChat.scrollToPosition(messages.size() - 1);
            });
        });
    }

    private String buildEnrichedCoachDossier(MainActivity host) {
        List<RunActivity> allRuns = host.getDb().getAllRuns();
        List<WellnessEntry> allWellness = host.getDb().getAllWellness();
        String base = StatsCalculator.buildAiCoachContext(allRuns, allWellness, host.getPrefs());
        if (allRuns.isEmpty() || !host.getPrefs().isIntervalsConnected()) {
            return base;
        }
        RunActivity latest = allRuns.get(0);
        String deep = IntervalsClient.fetchActivityDeepSummary(host.getPrefs(), latest, host.getPrefs().useMiles());
        if (deep.isEmpty()) {
            return base;
        }
        return base + "\n=== LATEST RUN DEEP TELEMETRY (" + latest.getLocalDate() + " — " + latest.name + ") ===\n" + deep + "\n";
    }

    private MainActivity getHostActivity() {
        return (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null;
    }
}
