package dev.dedsec.micbridge;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/**
 * Checks GitHub Releases for a newer MicBridge version.
 *
 * Reads https://api.github.com/repos/Lucifer7535/micbridge/releases/latest
 * (framework HTTP + org.json, no external libraries), finds the
 * "micbridge.apk" asset, and compares semver against the installed
 * versionName. The authoritative check happens later on the downloaded
 * file (package name, versionCode, signature) in {@link UpdateInstaller}.
 *
 * A hidden preference can point the check at any other endpoint serving the
 * same JSON shape (used to test against a local server without pushing a
 * release): adb shell am broadcast -a dev.dedsec.micbridge.TEST
 *   --es updateurl http://192.168.x.x:8000/latest.json
 */
final class UpdateChecker {

    static final String RELEASES_REPO = "Lucifer7535/micbridge";
    static final String ASSET_NAME = "micbridge.apk";
    static final String API_LATEST =
            "https://api.github.com/repos/" + RELEASES_REPO + "/releases/latest";
    static final String LATEST_DOWNLOAD =
            "https://github.com/" + RELEASES_REPO + "/releases/latest/download/" + ASSET_NAME;

    /** App-private preference storage (shares Rules.PREFS). */
    static final String PREF_AUTO_CHECK = "update_auto_check";
    static final String PREF_LAST_CHECK = "update_last_check";
    static final String PREF_URL_OVERRIDE = "update_url_override";
    static final String PREF_JUST_INSTALLED = "update_just_installed";
    static final String PREF_UPDATE_ERROR = "update_error";
    static final long CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L;

    private static final int TIMEOUT_MS = 10000;
    private static final int MAX_JSON_BYTES = 1024 * 1024;
    private static final String USER_AGENT = "MicBridge";

    interface Callback {
        /** info != null with upToDate=true when no newer release; error on failure. */
        void onResult(UpdateInfo info, String error);
    }

    static final class UpdateInfo {
        String version;       // release version, leading "v" stripped
        String currentVersion;
        String downloadUrl;   // nullable when the release has no APK asset
        long size;
        String sha256;        // lowercase hex, nullable
        String htmlUrl;       // release page, for display
        boolean upToDate;
    }

    private UpdateChecker() {}

    // ---- public API ----------------------------------------------------

    static void checkAsync(final Context ctx, final Callback cb) {
        final Context app = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                UpdateInfo info = null;
                String error = null;
                try {
                    info = check(app);
                } catch (Throwable t) {
                    error = message(t);
                    L.f(app, "update check failed: " + error);
                }
                final UpdateInfo fInfo = info;
                final String fError = error;
                main.post(new Runnable() {
                    @Override public void run() { cb.onResult(fInfo, fError); }
                });
            }
        }, "MicBridge-UpdateCheck").start();
    }

    /** Blocking check; call off the main thread. */
    static UpdateInfo check(Context ctx) throws IOException {
        SharedPreferences prefs =
                ctx.getSharedPreferences(Rules.PREFS, Context.MODE_PRIVATE);
        String override = prefs.getString(PREF_URL_OVERRIDE, null);
        if (override == null || override.trim().isEmpty()) override = null;

        String current = currentVersionName(ctx);

        String endpoint = override != null ? override : API_LATEST;
        String body = httpGet(endpoint, MAX_JSON_BYTES);

        JSONObject root;
        try {
            root = new JSONObject(body);
        } catch (Throwable t) {
            throw new IOException("unexpected response from update server");
        }

        UpdateInfo info = new UpdateInfo();
        info.currentVersion = current;
        info.htmlUrl = root.optString("html_url", null);
        String tag = root.optString("tag_name", null);
        info.version = stripV(tag == null ? "" : tag);
        if (info.version.isEmpty()) throw new IOException("release has no tag");

        JSONArray assets = root.optJSONArray("assets");
        if (assets != null) {
            for (int i = 0; i < assets.length(); i++) {
                JSONObject a = assets.optJSONObject(i);
                if (a == null) continue;
                if (!ASSET_NAME.equals(a.optString("name"))) continue;
                info.downloadUrl = a.optString("browser_download_url", null);
                info.size = a.optLong("size", 0);
                String digest = a.optString("digest", null); // "sha256:<hex>"
                if (digest != null && digest.startsWith("sha256:")) {
                    info.sha256 = digest.substring("sha256:".length()).trim().toLowerCase();
                }
                break;
            }
        }

        boolean newerVersionName = compareVersions(info.version, current) > 0;
        // versionCode isn't in the GitHub metadata; it is checked on the
        // downloaded APK before installing.
        info.upToDate = !newerVersionName;
        if (info.upToDate) return info;

        // A downloadable update needs the APK asset; otherwise fall back to
        // the stable "latest/download" URL. The verified install step still
        // rejects anything that isn't a strictly newer, same-key build.
        if (info.downloadUrl == null || info.downloadUrl.isEmpty()) {
            info.downloadUrl = LATEST_DOWNLOAD;
        }
        L.f(ctx, "update available: v" + info.version
                + " (current v" + current + ") url=" + info.downloadUrl);
        return info;
    }

    static String currentVersionName(Context ctx) {
        try {
            PackageInfo p = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return p.versionName == null ? "" : p.versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /** -1 when unknown. */
    static int currentVersionCode(Context ctx) {
        try {
            PackageInfo p = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0);
            return p.versionCode;
        } catch (PackageManager.NameNotFoundException e) {
            return -1;
        }
    }

    static boolean autoCheck(Context ctx) {
        return ctx.getSharedPreferences(Rules.PREFS, Context.MODE_PRIVATE)
                .getBoolean(PREF_AUTO_CHECK, true);
    }

    static void setAutoCheck(Context ctx, boolean on) {
        ctx.getSharedPreferences(Rules.PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(PREF_AUTO_CHECK, on).apply();
    }

    // ---- version compare ----------------------------------------------

    /** "1.10.0" > "1.9.9"; leading v/V and pre-release suffixes ignored. */
    static int compareVersions(String a, String b) {
        int[] x = parts(stripV(a));
        int[] y = parts(stripV(b));
        int n = Math.max(x.length, y.length);
        for (int i = 0; i < n; i++) {
            int ai = i < x.length ? x[i] : 0;
            int bi = i < y.length ? y[i] : 0;
            if (ai != bi) return ai < bi ? -1 : 1;
        }
        return 0;
    }

    private static String stripV(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.startsWith("v") || t.startsWith("V")) t = t.substring(1);
        return t;
    }

    private static int[] parts(String v) {
        if (v == null || v.isEmpty()) return new int[0];
        String[] raw = v.split("[.\\-_ ]");
        int[] out = new int[raw.length];
        int count = 0;
        for (int i = 0; i < raw.length; i++) {
            int num = leadingInt(raw[i]);
            out[count++] = num;
        }
        int[] trimmed = new int[count];
        System.arraycopy(out, 0, trimmed, 0, count);
        return trimmed;
    }

    /** Digits at the start; non-numeric suffixes count as 0. */
    private static int leadingInt(String s) {
        int n = 0, i = 0, len = s.length();
        while (i < len && Character.isDigit(s.charAt(i))) i++;
        if (i == 0) return 0;
        try {
            n = Integer.parseInt(s.substring(0, i));
        } catch (NumberFormatException e) {
            return 0;
        }
        return n;
    }

    // ---- http ----------------------------------------------------------

    private static String httpGet(String url, int maxBytes) throws IOException {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/vnd.github+json");
            int code = conn.getResponseCode();
            InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            String body = readFully(in, maxBytes);
            if (code == 403) throw new IOException("GitHub rate limit; try again later");
            if (code == 404) throw new IOException("no release found (HTTP 404)");
            if (code >= 400) throw new IOException("HTTP " + code
                    + (body.isEmpty() ? "" : ": " + trim(body, 160)));
            return body;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    static String readFully(InputStream in, int maxBytes) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n, total = 0;
        while ((n = in.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) throw new IOException("response too large");
            out.write(buf, 0, n);
        }
        in.close();
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String trim(String s, int max) {
        return s.length() <= max ? s : s.substring(0, max);
    }

    private static String message(Throwable t) {
        String m = t.getMessage();
        return t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m);
    }
}
