package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import in.devos.browser.storage.DevOsDb;
import java.text.DateFormat;
import java.util.*;

/**
 * Searchable browsing history screen backed by DevOsDb (SQLite).
 */
public final class HistoryScreen {
    public interface Listener {
        void onOpenUrl(String url);
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Listener listener;
    private final Dialog dialog;
    private final LinearLayout rows;
    private final TextView empty;
    private String query = "";

    public HistoryScreen(Activity activity, Theme theme, boolean hindi, Listener listener) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.listener = listener;
        this.dialog = new Dialog(activity, theme.isDark()
            ? android.R.style.Theme_Material_NoActionBar
            : android.R.style.Theme_Material_Light_NoActionBar);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.setPadding(dp(14), dp(8), dp(14), dp(12));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        Button back = btn("‹", dialog::dismiss);
        top.addView(back, dp(48), dp(48));
        TextView title = label(t("History", "इतिहास"), 19, true);
        top.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        Button clear = btn(t("Clear", "साफ़ करें"), this::confirmClear);
        clear.setTextSize(14);
        top.addView(clear, -2, dp(44));
        root.addView(top, -1, dp(52));

        EditText search = new EditText(activity);
        search.setSingleLine();
        search.setHint(t("Search history…", "इतिहास खोजें…"));
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.textMuted);
        search.setPadding(dp(14), 0, dp(14), 0);
        search.setBackground(theme.round(theme.surface, dp(12)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString().trim();
                refresh();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(46));
        slp.setMargins(0, dp(6), 0, dp(10));
        root.addView(search, slp);

        empty = label(t("No history yet", "अभी कोई इतिहास नहीं"), 14, false);
        empty.setTextColor(theme.textMuted);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(0, dp(32), 0, 0);
        root.addView(empty);

        ScrollView scroll = new ScrollView(activity);
        rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        dialog.setContentView(root);
    }

    public void show() {
        dialog.show();
        refresh();
    }

    private void refresh() {
        rows.removeAllViews();
        List<DevOsDb.HistoryEntry> list = DevOsDb.get(activity).searchHistory(query, 100);
        empty.setVisibility(list.isEmpty() ? View.VISIBLE : View.GONE);
        DateFormat df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT);
        for (DevOsDb.HistoryEntry entry : list) {
            LinearLayout card = new LinearLayout(activity);
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setBackground(theme.round(theme.surface, dp(12)));
            card.setPadding(dp(14), dp(10), dp(6), dp(10));
            LinearLayout copy = new LinearLayout(activity);
            copy.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = label(entry.title.isEmpty() ? entry.url : entry.title, 15, true);
            t1.setSingleLine();
            t1.setEllipsize(TextUtils.TruncateAt.END);
            copy.addView(t1);
            TextView t2 = label(entry.url, 12, false);
            t2.setTextColor(theme.textMuted);
            t2.setSingleLine();
            t2.setEllipsize(TextUtils.TruncateAt.END);
            copy.addView(t2);
            TextView t3 = label(df.format(new Date(entry.visitedAt)) + " · " + entry.visits + t(" visits", " बार"), 11, false);
            t3.setTextColor(theme.textMuted);
            copy.addView(t3);
            card.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
            card.setOnClickListener(v -> {
                dialog.dismiss();
                if (listener != null) listener.onOpenUrl(entry.url);
            });
            Button del = btn("×", () -> {
                DevOsDb.get(activity).deleteHistory(entry.id);
                refresh();
            });
            card.addView(del, dp(42), dp(42));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
            clp.bottomMargin = dp(8);
            rows.addView(card, clp);
        }
    }

    private void confirmClear() {
        new AlertDialog.Builder(activity)
            .setTitle(t("Clear browsing history?", "इतिहास साफ़ करें?"))
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Clear", "साफ़ करें"), (d, i) -> {
                DevOsDb.get(activity).clearHistory();
                refresh();
            }).show();
    }

    private TextView label(String s, int sp, boolean bold) {
        TextView v = new TextView(activity);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(theme.text);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private Button btn(String s, Runnable r) {
        Button b = new Button(activity);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(theme.text);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private String t(String en, String hi) { return hindi ? hi : en; }
    private int dp(int n) { return Math.round(n * activity.getResources().getDisplayMetrics().density); }
}
