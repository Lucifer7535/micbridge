package dev.dedsec.micbridge;

import android.Manifest;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityManager;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;

/**
 * Remote-friendly picker for the apps that should receive the mic key.
 * Everything is built in code so the app needs no AppCompat or Leanback
 * library (the APK is built with build-tools only).
 */
public class SettingsActivity extends Activity {

    private static final int REQ_MIC = 2001;
    private static final int REQ_UNKNOWN_SOURCES = 2002;

    private static final String PREF_SETUP_SEEN = "setup_seen";
    private static final String PREF_OPENED_A11Y = "opened_a11y";

    private static final int BG = 0xFF0B0F14;
    private static final int CARD = 0xFF141A22;
    private static final int TEXT = 0xFFE6E8EB;
    private static final int MUTED = 0xFF9AA4B2;
    private static final int ACCENT = 0xFF7FB2FF;
    private static final int GREEN = 0xFF6EE7A8;
    private static final int AMBER = 0xFFF59E0B;

    private TextView summary;
    private TextView setupTitle;
    private TextView micState;
    private TextView a11yState;
    private TextView a11yHint;
    private Button micButton;
    private Button a11yButton;
    private View setupCardView;
    private LinearLayout micRow;
    private LinearLayout a11yRow;

    private LinearLayout modeAllRow;
    private LinearLayout modeSelRow;
    private LinearLayout chooseAppsRow;
    private CompoundButton modeAllCheck;
    private CompoundButton modeSelCheck;
    private CompoundButton commandsCheck;
    private CompoundButton anywhereCheck;
    private CompoundButton updateAuto;

    private TextView updateStatus;
    private TextView updateNowSub;
    private View updateNowRow;
    private View rebindNotice;
    private View dismissNotice;
    private UpdateChecker.UpdateInfo pendingUpdate;
    private boolean pendingInstallAfterGrant;
    private boolean micDenied;
    private View scroll;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawable(new ColorDrawable(BG));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        // TV safe area: 5% of a 1920x1080 screen.
        root.setPadding(dp(48), dp(20), dp(48), dp(28));

        TextView title = text("MicBridge", 26, TEXT);
        title.setTypeface(null, android.graphics.Typeface.BOLD);
        root.addView(title);

        root.addView(text("Voice input for sideloaded apps", 13, MUTED),
                lp(0, 0, 0, 10));

        // One full-width focus target per setting: UP/DOWN walks the rows,
        // OK activates. No horizontal panes, no nested lists.
        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setFocusable(false);
        sc.setVerticalScrollBarEnabled(true);
        sc.setScrollBarStyle(View.SCROLLBARS_INSIDE_INSET);
        sc.setClipToPadding(false);
        sc.setVerticalFadingEdgeEnabled(true);
        sc.setFadingEdgeLength(dp(16));
        scroll = sc;

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);

        setupCardView = setupCard();
        body.addView(setupCardView, fullLp(0, 10));

        body.addView(sectionLabel("USE THE MIC IN"));

        modeAllCheck = modeDot(false);
        modeAllRow = settingRow("All apps",
                text("Everything except Jio presets and the launcher", 12, MUTED),
                modeAllCheck, new View.OnClickListener() {
            @Override public void onClick(View v) { selectMode(false); }
        });
        body.addView(modeAllRow, fullLp(0, 2));

        modeSelCheck = modeDot(false);
        modeSelRow = settingRow("Only selected apps",
                text("Choose exactly which apps get the mic key", 12, MUTED),
                modeSelCheck, new View.OnClickListener() {
            @Override public void onClick(View v) { selectMode(true); }
        });
        body.addView(modeSelRow, fullLp(0, 2));

        chooseAppsRow = settingRow("Choose apps", summary = text("", 12, MUTED),
                text("\u203a", 22, ACCENT), new View.OnClickListener() {
            @Override public void onClick(View v) { openAppPicker(); }
        });
        chooseAppsRow.setVisibility(View.GONE);
        body.addView(chooseAppsRow, fullLp(0, 4));

        body.addView(sectionLabel("VOICE COMMANDS"));

        commandsCheck = toggle(Rules.commands(this));
        body.addView(settingRow("Open apps by voice",
                text("Say \u201copen SmartTube\u201d, \u201claunch Kodi\u201d", 12, MUTED),
                commandsCheck, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleCommands(); }
        }), fullLp(0, 2));

        anywhereCheck = toggle(Rules.commandsAnywhere(this));
        body.addView(settingRow("Listen in every app",
                text("Also in Jio presets, Settings and the launcher", 12, MUTED),
                anywhereCheck, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAnywhere(); }
        }), fullLp(0, 4));

        body.addView(sectionLabel("UPDATES"));

        updateAuto = toggle(UpdateChecker.autoCheck(this));
        body.addView(settingRow("Check for updates automatically",
                text("At most once a day; never installs by itself", 12, MUTED),
                updateAuto, new View.OnClickListener() {
            @Override public void onClick(View v) { toggleAutoCheck(); }
        }), fullLp(0, 2));

        updateStatus = text("Tap to check GitHub releases", 12, MUTED);
        body.addView(settingRow("Check for updates", updateStatus, null,
                new View.OnClickListener() {
            @Override public void onClick(View v) { userCheck(); }
        }), fullLp(0, 2));

        updateNowSub = text("", 12, ACCENT);
        updateNowRow = settingRow("Install update", updateNowSub, null,
                new View.OnClickListener() {
            @Override public void onClick(View v) { startUpdate(); }
        });
        updateNowRow.setVisibility(View.GONE);
        body.addView(updateNowRow, fullLp(0, 2));

        rebindNotice = text("Update installed. Turn Accessibility back on: "
                + "Device Preferences \u2192 Accessibility \u2192 MicBridge, then BACK.",
                12, AMBER);
        rebindNotice.setPadding(dp(16), dp(8), dp(16), dp(4));
        rebindNotice.setVisibility(View.GONE);
        body.addView(rebindNotice);

        Button ok = smallButton("OK");
        ok.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                clearJustInstalled();
                updateRebindNotice();
            }
        });
        ok.setVisibility(View.GONE);
        body.addView(ok, lp(16, 0, 0, 4));
        dismissNotice = ok;

        TextView version = text("MicBridge " + UpdateChecker.currentVersionName(this)
                + "  \u00b7  no root", 11, MUTED);
        version.setPadding(dp(16), dp(14), 0, 0);
        body.addView(version);

        sc.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(sc, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);

        refresh();
        firstRunSetup();
        maybeAutoCheck();
    }

    @Override
    protected void onResume() {
        super.onResume();
        updateSetup();
        updateRebindNotice();
        refresh();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_UNKNOWN_SOURCES) return;
        if (pendingInstallAfterGrant) {
            pendingInstallAfterGrant = false;
            if (UpdateInstaller.canInstall(this)) {
                // Only continue when the grant is actually present.
                beginDownload();
            } else {
                setUpdateStatus("Install permission not granted");
                if (updateNowRow != null) updateNowRow.setVisibility(View.VISIBLE);
            }
        }
    }

    // ---- rows -----------------------------------------------------------

    private TextView sectionLabel(String s) {
        TextView t = text(s, 12, MUTED);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setLetterSpacing(0.14f);
        t.setPadding(dp(16), dp(16), dp(16), dp(4));
        return t;
    }

    /**
     * A full-width, focusable TV row. OK on the remote fires the click;
     * UP/DOWN moves between rows. The right side is a non-focusable state
     * indicator so the row itself is the only focus stop.
     */
    private LinearLayout settingRow(String title, TextView subtitle, View right,
                                    View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setMinimumHeight(dp(54));
        row.setPadding(dp(16), dp(7), dp(16), dp(7));
        row.setFocusable(true);
        row.setClickable(true);
        row.setBackground(rowBackground());
        row.setOnClickListener(click);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView label = text(title, 16, TEXT);
        col.addView(label);
        if (subtitle != null) {
            subtitle.setPadding(0, dp(1), 0, 0);
            col.addView(subtitle);
        }
        row.addView(col, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (right != null) row.addView(right);
        return row;
    }

    private StateListDrawable rowBackground() {
        GradientDrawable focus = new GradientDrawable();
        focus.setColor(0xFF1E2A38);
        focus.setCornerRadius(dp(10));
        focus.setStroke(Math.max(2, dp(2)), 0xFF3B82F6);
        StateListDrawable d = new StateListDrawable();
        d.addState(new int[]{android.R.attr.state_focused}, focus);
        d.addState(new int[]{android.R.attr.state_pressed}, focus);
        d.addState(new int[]{android.R.attr.state_selected}, focus);
        d.addState(new int[]{}, new ColorDrawable(Color.TRANSPARENT));
        return d;
    }

    /** On/off switch for independent settings; the row is the focus target. */
    private CompoundButton toggle(boolean on) {
        Switch sw = new Switch(this);
        sw.setChecked(on);
        sw.setFocusable(false);
        sw.setClickable(false);
        sw.setShowText(false);
        int[][] states = new int[][]{
                new int[]{android.R.attr.state_checked},
                new int[]{}
        };
        sw.setThumbTintList(new ColorStateList(states,
                new int[]{ACCENT, 0xFF7C8794}));
        sw.setTrackTintList(new ColorStateList(states,
                new int[]{0xFF2F5C93, 0xFF2B3A4D}));
        return sw;
    }

    /** Single-choice marker for the two mic modes. */
    private CompoundButton modeDot(boolean on) {
        RadioButton r = new RadioButton(this);
        r.setChecked(on);
        r.setFocusable(false);
        r.setClickable(false);
        r.setButtonTintList(ColorStateList.valueOf(ACCENT));
        return r;
    }

    private void selectMode(boolean selected) {
        String mode = selected ? Rules.MODE_SELECTED : Rules.MODE_ALL;
        if (selected && !Rules.MODE_SELECTED.equals(Rules.mode(this))) {
            // Start the allowlist from what is active right now.
            Rules.seedSelectionFromAll(this);
        }
        Rules.setMode(this, mode);
        refresh();
    }

    private void openAppPicker() {
        startActivity(new Intent(this, AppPickerActivity.class));
    }

    private void toggleCommands() {
        boolean on = !Rules.commands(this);
        Rules.setCommands(this, on);
        commandsCheck.setChecked(on);
    }

    private void toggleAnywhere() {
        boolean on = !Rules.commandsAnywhere(this);
        Rules.setCommandsAnywhere(this, on);
        anywhereCheck.setChecked(on);
    }

    private void toggleAutoCheck() {
        boolean on = !UpdateChecker.autoCheck(this);
        UpdateChecker.setAutoCheck(this, on);
        updateAuto.setChecked(on);
    }

    private void refresh() {
        List<Rules.App> apps = Rules.apps(this);
        int on = 0;
        for (Rules.App app : apps) {
            if (!app.core && Rules.isEnabled(this, app.pkg)) on++;
        }
        boolean selected = Rules.MODE_SELECTED.equals(Rules.mode(this));
        if (modeAllCheck != null) modeAllCheck.setChecked(!selected);
        if (modeSelCheck != null) modeSelCheck.setChecked(selected);
        if (chooseAppsRow != null) {
            chooseAppsRow.setVisibility(selected ? View.VISIBLE : View.GONE);
        }
        if (summary != null) {
            summary.setText(on + " of " + apps.size() + " apps enabled");
        }
    }

    // ---- first-run setup -----------------------------------------------

    private View setupCard() {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(12), dp(16), dp(10));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(CARD);
        bg.setCornerRadius(dp(16));
        bg.setStroke(Math.max(1, dp(1)), 0xFF1E2630);
        card.setBackground(bg);

        setupTitle = text("SETUP", 12, MUTED);
        setupTitle.setTypeface(null, android.graphics.Typeface.BOLD);
        setupTitle.setLetterSpacing(0.14f);
        card.addView(setupTitle);

        micState = text("", 13, MUTED);
        micButton = smallButton("Grant");
        micButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                requestMicOrSettings();
            }
        });
        micRow = setupRow("Microphone", micState, micButton);
        card.addView(micRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        a11yState = text("", 13, MUTED);
        a11yButton = smallButton("Turn on");
        a11yButton.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                openAccessibilitySettings();
            }
        });
        a11yRow = setupRow("Accessibility", a11yState, a11yButton);
        card.addView(a11yRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Android TV settings has no direct accessibility page on this
        // firmware, so keep the path visible after the toast goes away.
        a11yHint = text("In Settings: Device Preferences \u2192 Accessibility", 12, AMBER);
        a11yHint.setPadding(0, dp(3), 0, 0);
        card.addView(a11yHint);

        card.addView(text("Both are needed. The mic dialog appears automatically; "
                + "accessibility needs its switch turned on once.",
                12, MUTED), lp(0, 7, 0, 0));
        return card;
    }

    // ---- updates (GitHub Releases self-update) -------------------------


    private void updateRebindNotice() {
        boolean show = getSharedPreferences(Rules.PREFS, MODE_PRIVATE)
                .getBoolean(UpdateChecker.PREF_JUST_INSTALLED, false)
                && !a11yEnabled();
        if (rebindNotice != null) rebindNotice.setVisibility(show ? View.VISIBLE : View.GONE);
        if (dismissNotice != null) dismissNotice.setVisibility(show ? View.VISIBLE : View.GONE);
        // If accessibility is already back on, no need to nag.
        if (getSharedPreferences(Rules.PREFS, MODE_PRIVATE)
                .getBoolean(UpdateChecker.PREF_JUST_INSTALLED, false) && a11yEnabled()) {
            clearJustInstalled();
        }
    }

    private void clearJustInstalled() {
        getSharedPreferences(Rules.PREFS, MODE_PRIVATE).edit()
                .remove(UpdateChecker.PREF_JUST_INSTALLED).apply();
    }

    // ---- update logic --------------------------------------------------

    private void maybeAutoCheck() {
        if (!UpdateChecker.autoCheck(this)) return;
        long last = getSharedPreferences(Rules.PREFS, MODE_PRIVATE)
                .getLong(UpdateChecker.PREF_LAST_CHECK, 0);
        if (System.currentTimeMillis() - last < UpdateChecker.CHECK_INTERVAL_MS) return;
        doCheck(true);
    }

    private void userCheck() { doCheck(false); }

    private void doCheck(final boolean silent) {
        getSharedPreferences(Rules.PREFS, MODE_PRIVATE).edit()
                .putLong(UpdateChecker.PREF_LAST_CHECK, System.currentTimeMillis()).apply();
        setUpdateStatus("Checking\u2026");
        if (updateNowRow != null) updateNowRow.setVisibility(View.GONE);
        pendingUpdate = null;

        UpdateChecker.checkAsync(this, new UpdateChecker.Callback() {
            @Override public void onResult(UpdateChecker.UpdateInfo info, String error) {
                if (error != null) {
                    // Silent background checks fail quietly.
                    setUpdateStatus(silent ? "" : "Couldn't check: " + error);
                    return;
                }
                if (info == null || info.upToDate) {
                    setUpdateStatus("Up to date");
                    return;
                }
                pendingUpdate = info;
                setUpdateStatus("v" + info.version + " is available");
                if (updateNowSub != null) {
                    updateNowSub.setText("Download and hand to Android (one confirmation)");
                }
                if (updateNowRow != null) updateNowRow.setVisibility(View.VISIBLE);
            }
        });
    }

    private void startUpdate() {
        if (pendingUpdate == null || pendingUpdate.downloadUrl == null) return;
        // Unknown-apps box only when the grant is not already present.
        if (!UpdateInstaller.canInstall(this)) {
            pendingInstallAfterGrant = true;
            UpdateInstaller.openUnknownSourcesSettings(this, REQ_UNKNOWN_SOURCES);
            return;
        }
        beginDownload();
    }

    private void beginDownload() {
        if (pendingUpdate == null) return;
        setUpdateStatus("Downloading\u2026");
        UpdateInstaller.updateFromUrl(this, pendingUpdate.downloadUrl,
                pendingUpdate.sha256, new UpdateInstaller.Listener() {
            @Override public void onPhase(String phase) { setUpdateStatus(phase); }
            @Override public void onStaged() { setUpdateStatus("Installing\u2026"); }
            @Override public void onError(String error) {
                setUpdateStatus("Update failed: " + error);
                if (updateNowRow != null) updateNowRow.setVisibility(View.VISIBLE);
            }
        });
    }

    private void setUpdateStatus(String s) {
        if (updateStatus != null) updateStatus.setText(s);
    }



    private LinearLayout setupRow(String name, TextView state, Button action) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(8), 0, 0);
        row.addView(text(name, 17, TEXT), new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(state, lp(12, 0, 12, 0));
        row.addView(action);
        return row;
    }

    private Button smallButton(String label) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        b.setMinWidth(dp(104));
        b.setPadding(dp(16), 0, dp(16), 0);
        return b;
    }

    /** On the very first open after install, start the setup automatically. */
    private void firstRunSetup() {
        if (getSharedPreferences(Rules.PREFS, MODE_PRIVATE)
                .getBoolean(PREF_SETUP_SEEN, false)) {
            return;
        }
        getSharedPreferences(Rules.PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_SETUP_SEEN, true).apply();
        scroll.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!hasMic()) {
                    requestMic();
                } else if (!a11yEnabled()) {
                    openA11yOnce();
                }
            }
        }, 600);
    }

    private void requestMicOrSettings() {
        if (hasMic()) return;
        if (micDenied && Build.VERSION.SDK_INT >= 23
                && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            openAppSettings();
            return;
        }
        requestMic();
    }

    private void requestMic() {
        if (Build.VERSION.SDK_INT < 23) {
            updateSetup();
            return;
        }
        try {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
        } catch (Throwable t) {
            Toast.makeText(this, "Could not request the microphone",
                    Toast.LENGTH_SHORT).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions,
                                           int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode != REQ_MIC) return;
        if (hasMic()) {
            micDenied = false;
            updateSetup();
            // Continue the guided setup without another tap.
            openA11yOnce();
        } else {
            micDenied = true;
            updateSetup();
            Toast.makeText(this, "Microphone access is required for the mic key",
                    Toast.LENGTH_LONG).show();
        }
    }

    private boolean hasMic() {
        if (Build.VERSION.SDK_INT < 23) return true;
        try {
            return checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                    == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    private void updateSetup() {
        boolean mic = hasMic();
        boolean a11y = a11yEnabled();

        if (micState != null) {
            micState.setText(mic ? "Granted" : "Not granted");
            micState.setTextColor(mic ? GREEN : AMBER);
        }
        if (a11yState != null) {
            a11yState.setText(a11y ? "On" : "Off");
            a11yState.setTextColor(a11y ? GREEN : AMBER);
        }
        if (a11yButton != null) {
            a11yButton.setText("Turn on");
        }

        // Permission box only when something is missing. Everything granted
        // -> no box at all; only the missing row(s) appear otherwise. Never
        // ask for (or show) a permission that is already granted.
        if (setupCardView != null) {
            setupCardView.setVisibility(mic && a11y ? View.GONE : View.VISIBLE);
        }
        if (micRow != null) micRow.setVisibility(mic ? View.GONE : View.VISIBLE);
        if (micButton != null) micButton.setVisibility(mic ? View.GONE : View.VISIBLE);
        if (a11yRow != null) a11yRow.setVisibility(a11y ? View.GONE : View.VISIBLE);
        if (a11yHint != null) a11yHint.setVisibility(a11y ? View.GONE : View.VISIBLE);
        if (setupTitle != null) setupTitle.setText("SETUP");
    }

    private boolean a11yEnabled() {
        // The master switch can be off while our component is still listed in
        // enabled_accessibility_services; that list alone is not proof.
        try {
            if (Settings.Secure.getInt(getContentResolver(),
                    Settings.Secure.ACCESSIBILITY_ENABLED, 0) != 1) {
                return false;
            }
        } catch (Throwable ignored) {
        }
        boolean managerWorked = false;
        try {
            AccessibilityManager am =
                    (AccessibilityManager) getSystemService(ACCESSIBILITY_SERVICE);
            if (am != null) {
                List<AccessibilityServiceInfo> infos =
                        am.getEnabledAccessibilityServiceList(
                                AccessibilityServiceInfo.FEEDBACK_ALL_MASK);
                if (infos != null) {
                    managerWorked = true;
                    for (AccessibilityServiceInfo i : infos) {
                        ResolveInfo ri = i == null ? null : i.getResolveInfo();
                        if (ri != null && ri.serviceInfo != null
                                && getPackageName().equals(ri.serviceInfo.packageName)) {
                            return true;
                        }
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        // Some vendor builds return nothing from the manager even when the
        // service is on; only then trust the secure list.
        if (managerWorked) return false;
        try {
            String s = Settings.Secure.getString(getContentResolver(),
                    Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
            return s != null && s.contains(getPackageName() + "/");
        } catch (Throwable t) {
            return false;
        }
    }

    /** Opens accessibility settings once, on the first guided run. */
    private void openA11yOnce() {
        if (a11yEnabled()) return;
        if (getSharedPreferences(Rules.PREFS, MODE_PRIVATE)
                .getBoolean(PREF_OPENED_A11Y, false)) {
            return;
        }
        getSharedPreferences(Rules.PREFS, MODE_PRIVATE).edit()
                .putBoolean(PREF_OPENED_A11Y, true).apply();
        openAccessibilitySettings();
    }

    private void openAccessibilitySettings() {
        String direct = "Turn on MicBridge, then press BACK";

        // AOSP Settings can open the service detail page directly.
        Intent details = new Intent("android.settings.ACCESSIBILITY_DETAILS_SETTINGS");
        details.putExtra("android.intent.extra.COMPONENT_NAME",
                new ComponentName(this, MicA11yService.class));
        if (startWithHint(details, direct)) {
            return;
        }

        if (startWithHint(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
                direct)) {
            return;
        }

        // Android TV settings is a single activity: Accessibility lives one
        // level down, under Device Preferences. The vendor settings app on
        // this firmware has no accessibility page at all, so name the AOSP
        // TV settings explicitly instead of letting ACTION_SETTINGS land in
        // the vendor app.
        Intent tv = new Intent();
        tv.setComponent(new ComponentName("com.android.tv.settings",
                "com.android.tv.settings.MainSettings"));
        if (startWithHint(tv,
                "Device Preferences \u2192 Accessibility: turn on MicBridge, then BACK")) {
            return;
        }

        // Older/other firmware may still expose a dedicated activity.
        Intent discovered = findAccessibilityActivity();
        if (discovered != null && startWithHint(discovered, direct)) {
            return;
        }

        if (startWithHint(new Intent(Settings.ACTION_SETTINGS),
                "Settings \u2192 Accessibility: turn on MicBridge, then BACK")) {
            return;
        }

        Toast.makeText(this, "No settings screen found", Toast.LENGTH_SHORT).show();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    /**
     * Shows the hint first: this firmware cancels a toast raised after the
     * activity leaves the foreground.
     */
    private boolean startWithHint(Intent i, String hint) {
        try {
            if (i.resolveActivity(getPackageManager()) == null) return false;
            if (hint != null) toast(hint);
            startActivity(i);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    private Intent findAccessibilityActivity() {
        // Only look at the AOSP settings packages. Resolving ACTION_SETTINGS
        // would pick the vendor app, which never has this page.
        String[] packages = {"com.android.tv.settings", "com.android.settings"};
        for (String pkg : packages) {
            try {
                PackageInfo pi = getPackageManager().getPackageInfo(
                        pkg, PackageManager.GET_ACTIVITIES);
                if (pi == null || pi.activities == null) continue;
                for (ActivityInfo ai : pi.activities) {
                    if (ai == null || ai.name == null) continue;
                    String n = ai.name.toLowerCase(java.util.Locale.US);
                    // The TV settings "oemlink" aliases finish themselves on
                    // this firmware's flavor, so they are not a destination.
                    if (n.contains("accessib") && !n.contains("oemlink")) {
                        Intent i = new Intent();
                        i.setComponent(new ComponentName(pkg, ai.name));
                        return i;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private void openAppSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            Toast.makeText(this, "Open Settings > Apps > MicBridge",
                    Toast.LENGTH_LONG).show();
        }
    }


    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private LinearLayout.LayoutParams fullLp(int top, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(0, dp(top), 0, dp(bottom));
        return p;
    }

    private LinearLayout.LayoutParams lp(int left, int top, int right, int bottom) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        p.setMargins(dp(left), dp(top), dp(right), dp(bottom));
        return p;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP,
                v, getResources().getDisplayMetrics()));
    }

}
