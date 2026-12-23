package com.runningstats.app.util;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.widget.Toast;

/**
 * Shared helper for copying a rich Stravo running prompt and opening the user's
 * Google AI Pro Gemini app (or gemini.google.com fallback).
 */
public class CoachPromptHelper {
    public static final String GEMINI_APP_PACKAGE = "com.google.android.apps.bard";
    public static final String GEMINI_WEB_URL = "https://gemini.google.com/app";

    public static void copyToClipboard(Context context, String label, String text) {
        ClipboardManager cm = (ClipboardManager) context.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText(label, text));
        }
    }

    public static String copyAndLaunchGeminiPro(Context context, String label, String fullPrompt) {
        copyToClipboard(context, label, fullPrompt);
        PackageManager pm = context.getPackageManager();

        // 1) Try ACTION_SEND directly into the official Google Gemini app
        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType("text/plain");
        sendIntent.putExtra(Intent.EXTRA_TEXT, fullPrompt);
        sendIntent.setPackage(GEMINI_APP_PACKAGE);
        if (sendIntent.resolveActivity(pm) != null) {
            Toast.makeText(context, "Detailed run data copied — opening Gemini Pro!", Toast.LENGTH_LONG).show();
            context.startActivity(sendIntent);
            return "Gemini Pro app";
        }

        // 2) Otherwise launch Gemini app directly (prompt already on clipboard)
        Intent launchIntent = pm.getLaunchIntentForPackage(GEMINI_APP_PACKAGE);
        if (launchIntent != null) {
            Toast.makeText(context, "Detailed run data copied — paste into Gemini Pro!", Toast.LENGTH_LONG).show();
            context.startActivity(launchIntent);
            return "Gemini Pro app";
        }

        // 3) Fallback to gemini.google.com in browser
        Toast.makeText(context, "Detailed run data copied — paste into gemini.google.com!", Toast.LENGTH_LONG).show();
        context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(GEMINI_WEB_URL)));
        return "gemini.google.com";
    }
}
