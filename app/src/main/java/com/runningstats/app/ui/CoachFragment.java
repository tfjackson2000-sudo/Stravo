package com.runningstats.app.ui;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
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
import com.runningstats.app.data.StatsCalculator;
import com.runningstats.app.model.ChatMessage;
import com.runningstats.app.model.RunActivity;
import com.runningstats.app.model.WellnessEntry;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CoachFragment extends Fragment implements RefreshableFragment {

    private static final String GEMINI_APP_PACKAGE = "com.google.android.apps.bard";
    private static final String GEMINI_WEB_URL = "https://gemini.google.com/app";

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

        bindQuickChip(view.findViewById(R.id.chipPromptHrPace),
                "Analyze my heart rate compared to pace over time, my aerobic efficiency, and my Garmin VO2 Max / resting HR / HRV. Am I getting aerobically fitter?");
        bindQuickChip(view.findViewById(R.id.chipPromptWeather),
                "How do temperature, humidity, wind, and rain affect my running pace and heart rate, and how should I adjust my pacing in tough weather?");
        bindQuickChip(view.findViewById(R.id.chipPromptMonth),
                "Review my running over the last 4 weeks. What looks strong and what should I adjust?");
        bindQuickChip(view.findViewById(R.id.chipPromptYears),
                "How has my running volume, pace, and aerobic efficiency trended across the years?");
        bindQuickChip(view.findViewById(R.id.chipPromptInjury),
                "Look at my recent weekly mileage ramp and ACWR. Am I increasing volume safely?");
        bindQuickChip(view.findViewById(R.id.chipPromptNextWeek),
                "Based on my recent runs, suggest a balanced 4-run schedule for next week.");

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
                        + "Tap any quick prompt above or type your own question — Stravo will bundle your full Garmin stats, HR-vs-pace trends, health & weather data, copy it to your clipboard, and open your Google AI Pro Gemini app directly!";
            } else if (!host.getPrefs().isGeminiConfigured()) {
                welcome = "In-App API mode (" + count + " runs loaded).\n\n"
                        + "Paste a Gemini API key in You → Settings, or switch back to 'Gemini Pro App' above to use your Google AI Pro subscription directly.";
            } else {
                welcome = "In-App API mode (" + count + " runs loaded). Ask me about your pace & heart-rate trends, mileage ramp, race readiness, or next week's training!";
            }
            messages.add(new ChatMessage(false, welcome, System.currentTimeMillis()));
            adapter.notifyItemInserted(messages.size() - 1);
        }
    }

    private void copyStatsDossierOnly() {
        MainActivity host = getHostActivity();
        if (host == null || !isAdded()) return;
        btnCopyDossier.setEnabled(false);

        executor.execute(() -> {
            List<RunActivity> allRuns = host.getDb().getAllRuns();
            List<WellnessEntry> allWellness = host.getDb().getAllWellness();
            String dossier = StatsCalculator.buildAiCoachContext(allRuns, allWellness, host.getPrefs());
            mainHandler.post(() -> {
                if (!isAdded()) return;
                btnCopyDossier.setEnabled(true);
                copyToClipboard("Stravo Running Dossier", dossier);
                Toast.makeText(requireContext(), "Full running & Garmin health dossier copied (" + allRuns.size() + " runs)!", Toast.LENGTH_LONG).show();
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

        if (!host.getPrefs().isGeminiConfigured()) {
            Toast.makeText(requireContext(), "Add a Gemini API key in Settings, or switch to 'Gemini Pro App' mode.", Toast.LENGTH_LONG).show();
            host.navigateToTab(R.id.nav_settings);
            return;
        }

        messages.add(new ChatMessage(true, question, System.currentTimeMillis()));
        adapter.notifyItemInserted(messages.size() - 1);
        rvChat.scrollToPosition(messages.size() - 1);

        isSending = true;
        progressCoach.setVisibility(View.VISIBLE);
        tvCoachStatus.setVisibility(View.VISIBLE);
        tvCoachStatus.setText("Preparing your running stats...");
        btnSendCoach.setEnabled(false);

        List<ChatMessage> snapshot = new ArrayList<>(messages);

        executor.execute(() -> {
            try {
                List<RunActivity> allRuns = host.getDb().getAllRuns();
                List<WellnessEntry> allWellness = host.getDb().getAllWellness();
                String context = StatsCalculator.buildAiCoachContext(allRuns, allWellness, host.getPrefs());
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
        tvCoachStatus.setText("Bundling your Garmin stats & weather for Gemini Pro...");
        btnSendCoach.setEnabled(false);

        messages.add(new ChatMessage(true, question, System.currentTimeMillis()));
        adapter.notifyItemInserted(messages.size() - 1);
        rvChat.scrollToPosition(messages.size() - 1);

        executor.execute(() -> {
            List<RunActivity> allRuns = host.getDb().getAllRuns();
            List<WellnessEntry> allWellness = host.getDb().getAllWellness();
            String dossier = StatsCalculator.buildAiCoachContext(allRuns, allWellness, host.getPrefs());
            String fullPrompt = dossier + "\n=== MY QUESTION ===\n" + question;

            mainHandler.post(() -> {
                if (!isAdded()) return;
                isSending = false;
                progressCoach.setVisibility(View.GONE);
                tvCoachStatus.setVisibility(View.GONE);
                btnSendCoach.setEnabled(true);

                copyToClipboard("Stravo Gemini Pro Coach", fullPrompt);
                String launchedTarget = launchGeminiPro(fullPrompt);

                messages.add(new ChatMessage(
                        false,
                        "Opened " + launchedTarget + " with your full running dossier (" + allRuns.size()
                                + " runs) & question copied to your clipboard. If the prompt box isn't pre-filled, just tap Paste and send!",
                        System.currentTimeMillis()
                ));
                adapter.notifyItemInserted(messages.size() - 1);
                rvChat.scrollToPosition(messages.size() - 1);
            });
        });
    }

    private String launchGeminiPro(String fullPrompt) {
        Context ctx = requireContext();
        PackageManager pm = ctx.getPackageManager();

        // 1) Try sharing directly into the official Google Gemini app (prefills prompt on supported versions)
        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType("text/plain");
        sendIntent.putExtra(Intent.EXTRA_TEXT, fullPrompt);
        sendIntent.setPackage(GEMINI_APP_PACKAGE);
        if (sendIntent.resolveActivity(pm) != null) {
            Toast.makeText(ctx, "Stats & question copied — opening Gemini Pro!", Toast.LENGTH_LONG).show();
            startActivity(sendIntent);
            return "Gemini Pro app";
        }

        // 2) Otherwise launch the Gemini app directly (prompt is already on clipboard to paste)
        Intent launchIntent = pm.getLaunchIntentForPackage(GEMINI_APP_PACKAGE);
        if (launchIntent != null) {
            Toast.makeText(ctx, "Stats & question copied — paste into Gemini Pro!", Toast.LENGTH_LONG).show();
            startActivity(launchIntent);
            return "Gemini Pro app";
        }

        // 3) Fallback: open gemini.google.com in browser (prompt is on clipboard)
        Toast.makeText(ctx, "Stats & question copied — paste into gemini.google.com!", Toast.LENGTH_LONG).show();
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GEMINI_WEB_URL)));
        return "gemini.google.com";
    }

    private void copyToClipboard(String label, String text) {
        ClipboardManager cm = (ClipboardManager) requireContext().getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    private MainActivity getHostActivity() {
        return (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null;
    }
}
