package dev.dedsec.micbridge;

import android.content.Context;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.CheckBox;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * Installed-app rows for the "Only selected apps" picker. Rows are not
 * individually focusable: the ListView is the single focus target, so the
 * D-pad scrolls the list and OK toggles the current row.
 */
final class AppListAdapter extends BaseAdapter {

    static void styleList(ListView list) {
        list.setBackgroundColor(0xFF0B0F14);
        list.setDivider(new ColorDrawable(0xFF1E2630));
        list.setDividerHeight(1);
        list.setItemsCanFocus(false);
        list.setFocusable(true);
        list.setFocusableInTouchMode(true);
        list.setDescendantFocusability(ViewGroup.FOCUS_BLOCK_DESCENDANTS);
        list.setCacheColorHint(0);
        list.setVerticalScrollBarEnabled(true);
        list.setSmoothScrollbarEnabled(true);
        list.setVerticalFadingEdgeEnabled(true);
        list.setFadingEdgeLength(20);

        StateListDrawable selector = new StateListDrawable();
        selector.addState(new int[]{android.R.attr.state_pressed},
                new ColorDrawable(0xFF1B2531));
        selector.addState(new int[]{android.R.attr.state_focused},
                new ColorDrawable(0xFF1B2531));
        selector.addState(new int[]{android.R.attr.state_selected},
                new ColorDrawable(0xFF1B2531));
        selector.addState(new int[]{}, new ColorDrawable(0x00000000));
        list.setSelector(selector);
    }

    private final Context ctx;
    private List<Rules.App> apps = new ArrayList<Rules.App>();

    AppListAdapter(Context ctx) {
        this.ctx = ctx;
    }

    void setApps(List<Rules.App> a) {
        apps = a == null ? new ArrayList<Rules.App>() : a;
    }

    List<Rules.App> getApps() {
        return apps;
    }

    int enabledCount() {
        int on = 0;
        for (Rules.App app : apps) {
            if (!app.core && Rules.isEnabled(ctx, app.pkg)) on++;
        }
        return on;
    }

    @Override public int getCount() { return apps.size(); }
    @Override public Rules.App getItem(int position) { return apps.get(position); }
    @Override public long getItemId(int position) { return position; }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        LinearLayout row;
        Holder hold;
        if (convertView instanceof LinearLayout && convertView.getTag() instanceof Holder) {
            row = (LinearLayout) convertView;
            hold = (Holder) convertView.getTag();
        } else {
            row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setMinimumHeight(dp(52));
            row.setPadding(dp(16), dp(7), dp(16), dp(7));

            ImageView icon = new ImageView(ctx);
            row.addView(icon, new LinearLayout.LayoutParams(dp(34), dp(34)));

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(18), 0, dp(16), 0);
            TextView label = new TextView(ctx);
            label.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17);
            label.setTextColor(0xFFE6E8EB);
            label.setSingleLine(true);
            label.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView pkg = new TextView(ctx);
            pkg.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 11);
            pkg.setTextColor(0xFF9AA4B2);
            pkg.setSingleLine(true);
            pkg.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(label);
            col.addView(pkg);
            row.addView(col, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            CheckBox check = new CheckBox(ctx);
            check.setFocusable(false);
            check.setClickable(false);
            row.addView(check);

            hold = new Holder();
            hold.icon = icon;
            hold.label = label;
            hold.pkg = pkg;
            hold.check = check;
            row.setTag(hold);
        }

        Rules.App app = apps.get(position);
        hold.label.setText(app.label);
        hold.pkg.setText(app.core ? app.pkg + "  \u00b7  system" : app.pkg);
        hold.label.setTextColor(app.core ? 0xFF9AA4B2 : 0xFFE6E8EB);
        hold.check.setChecked(!app.core && Rules.isEnabled(ctx, app.pkg));
        hold.check.setEnabled(!app.core);
        hold.icon.setImageDrawable(app.icon);
        return row;
    }

    private int dp(int v) {
        return Math.round(android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_DIP, v,
                ctx.getResources().getDisplayMetrics()));
    }

    private static final class Holder {
        ImageView icon;
        TextView label;
        TextView pkg;
        CheckBox check;
    }
}
