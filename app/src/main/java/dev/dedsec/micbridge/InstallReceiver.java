package dev.dedsec.micbridge;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageInstaller;

/**
 * Receives PackageInstaller session status. PENDING_USER_ACTION forwards the
 * system confirmation; success is recorded so the next launch can remind the
 * user to re-enable accessibility (installing an app drops its binding on
 * this firmware, and no app can re-enable itself).
 */
public class InstallReceiver extends BroadcastReceiver {

    static final String ACTION = "dev.dedsec.micbridge.INSTALL_STATUS";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                PackageInstaller.STATUS_FAILURE);
        String message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        SharedPreferences prefs =
                context.getSharedPreferences(Rules.PREFS, Context.MODE_PRIVATE);

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirmation = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            if (confirmation != null) {
                confirmation.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    context.startActivity(confirmation);
                } catch (Throwable t) {
                    L.f(context, "could not open install confirmation: " + t);
                }
            }
            return;
        }

        if (status == PackageInstaller.STATUS_SUCCESS) {
            prefs.edit()
                    .putBoolean(UpdateChecker.PREF_JUST_INSTALLED, true)
                    .remove(UpdateChecker.PREF_UPDATE_ERROR)
                    .apply();
            L.f(context, "update installed");
            return;
        }

        // Any failure status.
        prefs.edit()
                .putString(UpdateChecker.PREF_UPDATE_ERROR,
                        message == null || message.isEmpty()
                                ? ("install failed (status " + status + ")")
                                : message)
                .apply();
        L.f(context, "update install failed status=" + status
                + (message == null ? "" : " msg=" + message));
    }
}
