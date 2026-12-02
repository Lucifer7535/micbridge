package dev.dedsec.micbridge;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * TV app picker for the "Only selected apps" mode. A single ListView fills
 * the screen: D-pad up/down scrolls, OK toggles, BACK returns to settings.
 * This screen is only reachable from Settings while that mode is selected.
 */
public class AppPickerActivity extends Activity {

    private static final int BG = 0xFF0B0F14;
    private static final int TEXT = 0xFFE6E8EB;
    private static final int MUTED = 0xFF9AA4B2;

    private ListView list;
    private AppListAdapter adapter;
    private TextView summary;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setBackgroundDrawable(new ColorDrawable(BG));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(48), dp(20), dp(48), dp(28));

        root.addView(text("Choose apps", 26, TEXT));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(text("Only these apps receive the mic key", 13, MUTED),
                new LinearLayout.LayoutParams(
                        0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        summary = text("", 13, MUTED);
        summary.setPadding(dp(16), 0, 0, 0);
        head.addView(summary);
        root.addView(head, lp(0, 2, 0, 10));

        adapter = new AppListAdapter(this);
        list = new ListView(this);
        AppListAdapter.styleList(list);
        list.setAdapter(adapter);
        list.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                toggle(position);
            }
        });
        root.addView(list, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        root.addView(text("UP/DOWN moves and scrolls \u00b7 OK toggles \u00b7 BACK returns",
                12, MUTED), lp(0, 10, 0, 0));

        setContentView(root);
        reload();
        list.requestFocus();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        adapter.setApps(Rules.apps(this));
        adapter.notifyDataSetChanged();
        summary.setText(adapter.enabledCount() + " of "
                + adapter.getCount() + " apps enabled");
    }

    private void toggle(int position) {
        Rules.App app = adapter.getItem(position);
        if (app == null) return;
        if (app.core) {
            Toast.makeText(this, app.label + " is a system app and is never used",
                    Toast.LENGTH_SHORT).show();
            return;
        }
        boolean on = !Rules.isEnabled(this, app.pkg);
        Rules.setEnabled(this, app.pkg, on);
        adapter.notifyDataSetChanged();
        reload();
        Toast.makeText(this, (on ? "Enabled " : "Disabled ") + app.label,
                Toast.LENGTH_SHORT).show();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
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
