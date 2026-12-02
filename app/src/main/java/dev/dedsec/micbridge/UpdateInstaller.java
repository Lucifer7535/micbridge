package dev.dedsec.micbridge;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.content.pm.Signature;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.Set;

/**
 * Downloads a newer MicBridge APK, verifies it, and hands it to the system
 * installer. No root, no external libraries.
 *
 * Safety before installing:
 *  - package name must equal this app's
 *  - versionCode must be strictly greater than the installed one
 *  - signing key must match the installed app's signature
 *  - SHA-256 must match GitHub's published digest when one is given
 *
 * Android then asks the user once on the system install screen; nothing is
 * installed silently. Without root we cannot grant ourselves
 * android.permission.INSTALL_PACKAGES, and on API 26+ the user must allow
 * "install unknown apps" for MicBridge once (see canInstall()).
 */
final class UpdateInstaller {

    /** Only requested/used when canInstall() is false. */
    static final String PERMISSION_INSTALL = "android.permission.REQUEST_INSTALL_PACKAGES";

    interface Listener {
        void onPhase(String phase);
        void onStaged();        // session committed; system UI takes over
        void onError(String error);
    }

    private static final int TIMEOUT_MS = 20000;
    private static final long MAX_APK_BYTES = 100L * 1024 * 1024;
    // PendingIntent.FLAG_MUTABLE (API 31); compiling against API 30.
    private static final int FLAG_MUTABLE = 0x02000000;

    private UpdateInstaller() {}

    // ---- permission ----------------------------------------------------

    /** True when we may commit an install session (system still asks the user). */
    static boolean canInstall(Context ctx) {
        if (Build.VERSION.SDK_INT < 26) return true;
        try {
            return ctx.getPackageManager().canRequestPackageInstalls();
        } catch (Throwable t) {
            return false;
        }
    }

    /**
     * Sends the user to "Install unknown apps" for this app. Only call when
     * canInstall() is false. Handled with onActivityResult(requestCode).
     */
    static void openUnknownSourcesSettings(Activity activity, int requestCode) {
        String pkg = activity.getPackageName();
        Intent i = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:" + pkg));
        try {
            activity.startActivityForResult(i, requestCode);
            return;
        } catch (Throwable ignored) {
        }
        try {
            activity.startActivityForResult(
                    new Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS), requestCode);
        } catch (Throwable ignored) {
        }
    }

    // ---- download + install -------------------------------------------

    /** Downloads, verifies and stages the update; all off the main thread. */
    static void updateFromUrl(final Context ctx, final String url, final String expectedSha256,
                              final Listener listener) {
        final Context app = ctx.getApplicationContext();
        final Handler main = new Handler(Looper.getMainLooper());
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    post(main, listener, "Downloading…", null, false);
                    File apk = download(app, url, expectedSha256);
                    post(main, listener, "Verifying…", null, false);
                    String err = verifyApk(app, apk);
                    if (err != null) {
                        delete(apk);
                        post(main, listener, null, err, false);
                        return;
                    }
                    post(main, listener, "Installing…", null, false);
                    installApk(app, apk);
                    post(main, listener, null, null, true);
                } catch (Throwable t) {
                    String m = t.getMessage();
                    post(main, listener, null,
                            t.getClass().getSimpleName() + (m == null || m.isEmpty() ? "" : ": " + m),
                            false);
                }
            }
        }, "MicBridge-UpdateInstall").start();
    }

    /** Streams the APK into app-private cache, then checks SHA-256. */
    static File download(Context ctx, String url, String expectedSha256) throws IOException {
        File outFile = new File(ctx.getCacheDir(), "micbridge-update.apk");
        delete(outFile);

        HttpURLConnection conn = null;
        long total = 0;
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setConnectTimeout(TIMEOUT_MS);
            conn.setReadTimeout(TIMEOUT_MS);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent", "MicBridge");
            conn.setRequestProperty("Accept", "application/vnd.android.package-archive,*/*");
            int code = conn.getResponseCode();
            if (code >= 400) throw new IOException("download failed: HTTP " + code);
            long declared = conn.getContentLength();
            if (declared > MAX_APK_BYTES) throw new IOException("APK too large");
            InputStream in = conn.getInputStream();
            OutputStream out = new FileOutputStream(outFile);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) {
                    total += n;
                    if (total > MAX_APK_BYTES) throw new IOException("APK too large");
                    out.write(buf, 0, n);
                }
                out.flush();
            } finally {
                out.close();
                in.close();
            }
        } finally {
            if (conn != null) conn.disconnect();
        }
        if (total <= 0) throw new IOException("empty download");

        if (expectedSha256 != null && !expectedSha256.isEmpty()) {
            String actual = sha256(outFile);
            if (!actual.equalsIgnoreCase(expectedSha256.trim())) {
                delete(outFile);
                throw new IOException("SHA-256 mismatch");
            }
        }
        return outFile;
    }

    /** null when the APK is a strictly newer, same-key build of this app. */
    static String verifyApk(Context ctx, File apk) {
        PackageManager pm = ctx.getPackageManager();
        PackageInfo archive;
        try {
            archive = pm.getPackageArchiveInfo(apk.getAbsolutePath(),
                    PackageManager.GET_SIGNATURES);
        } catch (Throwable t) {
            return "could not read downloaded APK";
        }
        if (archive == null) return "could not read downloaded APK";
        if (!ctx.getPackageName().equals(archive.packageName)) {
            return "wrong package: " + archive.packageName;
        }

        int installedCode = UpdateChecker.currentVersionCode(ctx);
        if (installedCode >= 0 && archive.versionCode <= installedCode) {
            return "not a newer version (versionCode " + archive.versionCode
                    + " <= " + installedCode + ")";
        }

        Set<String> installedSigs = signatures(pm, ctx.getPackageName());
        Set<String> archiveSigs = signatureSet(archive.signatures);
        if (installedSigs.isEmpty() || archiveSigs.isEmpty()
                || !installedSigs.equals(archiveSigs)) {
            return "signing key mismatch";
        }
        return null;
    }

    /** Commits a PackageInstaller session; the system asks the user to confirm. */
    static void installApk(Context ctx, File apk) throws IOException {
        PackageManager pm = ctx.getPackageManager();
        PackageInstaller pi = pm.getPackageInstaller();
        PackageInstaller.SessionParams params =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        try {
            params.setAppPackageName(ctx.getPackageName());
        } catch (Throwable ignored) {
        }
        int sessionId = pi.createSession(params);
        PackageInstaller.Session session = null;
        try {
            session = pi.openSession(sessionId);
            long size = apk.length();
            InputStream in = new FileInputStream(apk);
            OutputStream out = session.openWrite("micbridge", 0, size);
            try {
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                session.fsync(out);
            } finally {
                out.close();
                in.close();
            }

            Intent status = new Intent(InstallReceiver.ACTION);
            status.setClass(ctx, InstallReceiver.class);
            int flags = PendingIntent.FLAG_UPDATE_CURRENT;
            if (Build.VERSION.SDK_INT >= 31) flags |= FLAG_MUTABLE;
            PendingIntent pending = PendingIntent.getBroadcast(ctx, sessionId, status, flags);
            session.commit(pending.getIntentSender());
            session.close();
            session = null;
        } finally {
            if (session != null) {
                try { session.abandon(); } catch (Throwable ignored) {}
                try { session.close(); } catch (Throwable ignored) {}
            }
        }
    }

    // ---- helpers -------------------------------------------------------

    private static Set<String> signatures(PackageManager pm, String pkg) {
        try {
            PackageInfo p = pm.getPackageInfo(pkg, PackageManager.GET_SIGNATURES);
            return signatureSet(p.signatures);
        } catch (Throwable t) {
            return new HashSet<String>();
        }
    }

    private static Set<String> signatureSet(Signature[] sigs) {
        Set<String> out = new HashSet<String>();
        if (sigs == null) return out;
        for (int i = 0; i < sigs.length; i++) {
            if (sigs[i] == null) continue;
            out.add(hex(sha256(sigs[i].toByteArray())));
        }
        return out;
    }

    static String sha256(File f) throws IOException {
        MessageDigest md = digest();
        InputStream in = new FileInputStream(f);
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) != -1) md.update(buf, 0, n);
        in.close();
        return hex(md.digest());
    }

    private static byte[] sha256(byte[] b) {
        return digest().digest(b);
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (Throwable t) {
            throw new IllegalStateException("SHA-256 unavailable");
        }
    }

    private static String hex(byte[] b) {
        StringBuilder sb = new StringBuilder(b.length * 2);
        for (int i = 0; i < b.length; i++) {
            int v = b[i] & 0xff;
            if (v < 16) sb.append('0');
            sb.append(Integer.toHexString(v));
        }
        return sb.toString();
    }

    private static void delete(File f) {
        try { if (f != null && f.exists()) f.delete(); } catch (Throwable ignored) {}
    }

    private static void post(Handler main, final Listener l, final String phase,
                             final String error, final boolean staged) {
        main.post(new Runnable() {
            @Override public void run() {
                if (error != null) { l.onError(error); return; }
                if (staged) { l.onStaged(); return; }
                if (phase != null) l.onPhase(phase);
            }
        });
    }
}
