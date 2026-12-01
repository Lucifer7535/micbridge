package dev.dedsec.micbridge;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;

/**
 * Executes parsed voice commands, currently just "open &lt;app&gt;".
 *
 * An accessibility service is exempt from the Android 10+ background activity
 * launch restrictions, so a plain startActivity with NEW_TASK is enough; no
 * root, no special permission.
 */
final class CommandExecutor {

    private CommandExecutor() {}

    /** Brings the app's launcher activity to the front. False if it cannot. */
    static boolean launch(Context c, String pkg) {
        Intent i = launchIntent(c, pkg);
        if (i == null) {
            L.f(c, "command: no launch activity for " + pkg);
            return false;
        }
        try {
            c.startActivity(i);
            return true;
        } catch (Throwable t) {
            L.e("command: launch failed for " + pkg + ": " + t);
            return false;
        }
    }

    /**
     * TV-only apps often declare just CATEGORY_LEANBACK_LAUNCHER, which
     * getLaunchIntentForPackage() does not look at on this build, so resolve
     * both categories first.
     */
    private static Intent launchIntent(Context c, String pkg) {
        PackageManager pm = c.getPackageManager();
        String[] cats = {
                Intent.CATEGORY_LEANBACK_LAUNCHER,
                Intent.CATEGORY_LAUNCHER,
        };
        for (int k = 0; k < cats.length; k++) {
            try {
                Intent probe = new Intent(Intent.ACTION_MAIN)
                        .addCategory(cats[k])
                        .setPackage(pkg);
                ResolveInfo ri = pm.resolveActivity(probe, 0);
                if (ri != null && ri.activityInfo != null
                        && pkg.equals(ri.activityInfo.packageName)) {
                    Intent out = new Intent(Intent.ACTION_MAIN);
                    out.addCategory(cats[k]);
                    out.setComponent(new ComponentName(
                            ri.activityInfo.packageName, ri.activityInfo.name));
                    out.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    return out;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Intent fallback = pm.getLaunchIntentForPackage(pkg);
            if (fallback != null) fallback.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            return fallback;
        } catch (Throwable t) {
            return null;
        }
    }
}
