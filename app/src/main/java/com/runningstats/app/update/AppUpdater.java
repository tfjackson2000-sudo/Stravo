package com.runningstats.app.update;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.provider.Settings;

import androidx.core.content.FileProvider;

import com.runningstats.app.BuildConfig;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Checks GitHub Releases for newer Stravo APK builds, downloads the APK directly
 * into app-private cache storage, and launches Android's native package installer.
 */
public class AppUpdater {

    public static final String VERSION_JSON_URL =
            "https://github.com/tfjackson2000-sudo/Stravo/releases/latest/download/version.json";
    public static final String DEFAULT_APK_URL =
            "https://github.com/tfjackson2000-sudo/Stravo/releases/latest/download/Stravo.apk";
    private static final String GITHUB_RELEASE_API_URL =
            "https://api.github.com/repos/tfjackson2000-sudo/Stravo/releases/tags/latest";

    private static final int MAX_REDIRECTS = 6;
    private static final String UPDATES_DIR = "updates";
    private static final String APK_FILENAME = "Stravo-update.apk";

    public interface DownloadProgressListener {
        void onProgress(long bytesRead, long totalBytes, int percent);
    }

    public static class UpdateInfo {
        public final int versionCode;
        public final String versionName;
        public final String commit;
        public final String notes;
        public final String apkUrl;
        public final String publishedAt;

        public UpdateInfo(int versionCode, String versionName, String commit, String notes, String apkUrl, String publishedAt) {
            this.versionCode = versionCode;
            this.versionName = versionName != null ? versionName : "";
            this.commit = commit != null ? commit : "";
            this.notes = notes != null ? notes : "";
            this.apkUrl = (apkUrl != null && !apkUrl.isEmpty()) ? apkUrl : DEFAULT_APK_URL;
            this.publishedAt = publishedAt != null ? publishedAt : "";
        }

        public boolean isNewerThanInstalled() {
            return versionCode > BuildConfig.VERSION_CODE;
        }
    }

    /**
     * Fetches latest release metadata from version.json on GitHub Releases,
     * falling back to the GitHub Releases API if version.json is not yet present.
     */
    public static UpdateInfo checkForUpdate() throws Exception {
        try {
            String body = httpGetText(VERSION_JSON_URL);
            JSONObject obj = new JSONObject(body);
            int code = obj.optInt("versionCode", 0);
            String name = obj.optString("versionName", code > 0 ? ("1.0." + code) : "Latest");
            String commit = obj.optString("commit", "");
            String notes = obj.optString("notes", "");
            String apkUrl = obj.optString("apkUrl", DEFAULT_APK_URL);
            String publishedAt = obj.optString("publishedAt", "");
            return new UpdateInfo(code, name, commit, notes, apkUrl, publishedAt);
        } catch (Exception primaryErr) {
            // Fallback to GitHub Release API if version.json is unavailable
            String apiBody = httpGetText(GITHUB_RELEASE_API_URL);
            JSONObject rel = new JSONObject(apiBody);
            String title = rel.optString("name", "");
            String notes = rel.optString("body", "");
            String published = rel.optString("published_at", "");
            String apkUrl = DEFAULT_APK_URL;

            JSONArray assets = rel.optJSONArray("assets");
            if (assets != null) {
                for (int i = 0; i < assets.length(); i++) {
                    JSONObject asset = assets.optJSONObject(i);
                    if (asset != null && asset.optString("name", "").endsWith(".apk")) {
                        String dl = asset.optString("browser_download_url", "");
                        if (!dl.isEmpty()) {
                            apkUrl = dl;
                            break;
                        }
                    }
                }
            }

            int parsedCode = parseVersionCodeFromText(title + " " + notes);
            String vName = parsedCode > 0 ? ("1.0." + parsedCode) : "Latest";
            return new UpdateInfo(parsedCode, vName, "", notes, apkUrl, published);
        }
    }

    /**
     * Downloads the APK directly into app cache storage with live progress reporting.
     */
    public static File downloadApk(
            Context context,
            String apkUrl,
            DownloadProgressListener listener,
            AtomicBoolean cancelled
    ) throws Exception {
        String targetUrl = (apkUrl != null && !apkUrl.trim().isEmpty()) ? apkUrl.trim() : DEFAULT_APK_URL;
        File dir = new File(context.getCacheDir(), UPDATES_DIR);
        if (!dir.exists() && !dir.mkdirs()) {
            throw new IOException("Could not create updates cache folder.");
        }

        File tmpFile = new File(dir, APK_FILENAME + ".tmp");
        File outFile = new File(dir, APK_FILENAME);
        if (tmpFile.exists()) {
            //noinspection ResultOfMethodCallIgnored
            tmpFile.delete();
        }

        HttpURLConnection conn = openWithRedirects(targetUrl, 15000, 60000);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("Download failed (HTTP " + code + ").");
            }

            long totalBytes = conn.getContentLengthLong();
            long bytesRead = 0L;
            int lastPercent = -1;

            try (InputStream in = new BufferedInputStream(conn.getInputStream());
                 FileOutputStream out = new FileOutputStream(tmpFile)) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) != -1) {
                    if (cancelled != null && cancelled.get()) {
                        throw new IOException("Download cancelled.");
                    }
                    out.write(buf, 0, n);
                    bytesRead += n;
                    if (listener != null) {
                        int pct = totalBytes > 0 ? (int) Math.min(100, (bytesRead * 100L) / totalBytes) : -1;
                        if (pct != lastPercent || bytesRead % (128 * 1024) < 16384) {
                            lastPercent = pct;
                            listener.onProgress(bytesRead, totalBytes, pct);
                        }
                    }
                }
                out.flush();
            }

            if (!isValidApkFile(tmpFile)) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
                throw new IOException("Downloaded file is not a valid Android APK.");
            }

            if (outFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                outFile.delete();
            }
            if (!tmpFile.renameTo(outFile)) {
                throw new IOException("Could not finalize downloaded APK.");
            }

            if (listener != null) {
                listener.onProgress(outFile.length(), outFile.length(), 100);
            }
            return outFile;
        } catch (Exception e) {
            if (tmpFile.exists()) {
                //noinspection ResultOfMethodCallIgnored
                tmpFile.delete();
            }
            throw e;
        } finally {
            conn.disconnect();
        }
    }

    public static File getCachedApkIfValid(Context context) {
        File outFile = new File(new File(context.getCacheDir(), UPDATES_DIR), APK_FILENAME);
        return isValidApkFile(outFile) ? outFile : null;
    }

    public static boolean canInstallPackages(Context context) {
        return context.getPackageManager().canRequestPackageInstalls();
    }

    public static Intent buildInstallPermissionIntent(Context context) {
        return new Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + context.getPackageName())
        );
    }

    public static void launchApkInstaller(Context context, File apkFile) {
        Uri apkUri = FileProvider.getUriForFile(
                context,
                context.getPackageName() + ".fileprovider",
                apkFile
        );
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(apkUri, "application/vnd.android.package-archive");
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        context.startActivity(intent);
    }

    private static boolean isValidApkFile(File file) {
        if (file == null || !file.exists() || file.length() < 100_000L) {
            return false;
        }
        try (FileInputStream fis = new FileInputStream(file)) {
            int b0 = fis.read();
            int b1 = fis.read();
            return b0 == 'P' && b1 == 'K';
        } catch (IOException e) {
            return false;
        }
    }

    private static int parseVersionCodeFromText(String text) {
        if (text == null) return 0;
        Matcher m = Pattern.compile("1\\.0\\.(\\d+)").matcher(text);
        if (m.find()) {
            try {
                return Integer.parseInt(m.group(1));
            } catch (NumberFormatException ignored) {
            }
        }
        return 0;
    }

    private static String httpGetText(String urlStr) throws IOException {
        HttpURLConnection conn = openWithRedirects(urlStr, 10000, 15000);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            StringBuilder sb = new StringBuilder();
            try (BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    sb.append(line).append('\n');
                }
            }
            return sb.toString();
        } finally {
            conn.disconnect();
        }
    }

    private static HttpURLConnection openWithRedirects(String urlStr, int connectTimeoutMs, int readTimeoutMs) throws IOException {
        String currentUrl = urlStr;
        for (int hops = 0; hops < MAX_REDIRECTS; hops++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(currentUrl).openConnection();
            conn.setRequestMethod("GET");
            conn.setInstanceFollowRedirects(false);
            conn.setUseCaches(false);
            conn.setConnectTimeout(connectTimeoutMs);
            conn.setReadTimeout(readTimeoutMs);
            conn.setRequestProperty("User-Agent", "Stravo-Android/" + BuildConfig.VERSION_NAME);
            conn.setRequestProperty("Cache-Control", "no-cache");

            int status = conn.getResponseCode();
            if (status == HttpURLConnection.HTTP_MOVED_PERM
                    || status == HttpURLConnection.HTTP_MOVED_TEMP
                    || status == HttpURLConnection.HTTP_SEE_OTHER
                    || status == 307
                    || status == 308) {
                String location = conn.getHeaderField("Location");
                conn.disconnect();
                if (location == null || location.isEmpty()) {
                    throw new IOException("Redirect without Location header.");
                }
                currentUrl = new URL(new URL(currentUrl), location).toString();
            } else {
                return conn;
            }
        }
        throw new IOException("Too many redirects while downloading update.");
    }
}
