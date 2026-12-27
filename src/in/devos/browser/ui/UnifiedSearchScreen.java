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
import java.util.*;

/**
 * browserOS Search: unified local search across open tabs, bookmarks, browsing history,
 * and Knowledge Library (SQLite FTS4), plus direct web search fallback.
 */
public final class UnifiedSearchScreen {
    public interface Listener {
        void onOpenUrl(String url);
        void onSearchWeb(String query);
        List<String> getOpenTabUrls();
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final boolean guest;
    private final Listener listener;
    private final Dialog dialog;
    private final LinearLayout rows;
    private String query = "";

    public UnifiedSearchScreen(Activity activity, Theme theme, boolean hindi, boolean guest, Listener listener) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.guest = guest;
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
        top.addView(btn("‹", dialog::dismiss), dp(48), dp(48));
        EditText input = new EditText(activity);
        input.setSingleLine();
        input.setHint(t("Search tabs, history, notes, web…", "टैब, इतिहास, नोट्स या वेब खोजें…"));
        input.setTextColor(theme.text);
        input.setHintTextColor(theme.textMuted);
        input.setBackground(theme.round(theme.surface, dp(22)));
        input.setPadding(dp(16), 0, dp(16), 0);
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString().trim();
                refresh();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        top.addView(input, new LinearLayout.LayoutParams(0, dp(44), 1));
        root.addView(top, -1, dp(52));

        ScrollView scroll = new ScrollView(activity);
        rows = new LinearLayout(activity);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setPadding(0, dp(10), 0, 0);
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        dialog.setContentView(root);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE);
    }

    public void show() {
        dialog.show();
        refresh();
    }

    private void refresh() {
        rows.removeAllViews();
        String qLower = query.toLowerCase(Locale.ROOT);
        if (!query.isEmpty()) {
            addRow(t("WEB", "वेब"), t("Search web for \"", "वेब पर खोजें: \"") + query + "\"",
                t("Uses configured privacy search engine", "सक्रिय सर्च इंजन का उपयोग"),
                () -> { dialog.dismiss(); listener.onSearchWeb(query); });
        }

        for (String tabUrl : listener.getOpenTabUrls()) {
            if (tabUrl == null || tabUrl.isEmpty()) continue;
            if (!qLower.isEmpty() && !tabUrl.toLowerCase(Locale.ROOT).contains(qLower)) continue;
            addRow(t("TAB", "टैब"), tabUrl, t("Open tab", "खुला टैब"),
                () -> { dialog.dismiss(); listener.onOpenUrl(tabUrl); });
        }

        if (!guest) {
            DevOsDb db = DevOsDb.get(activity);
            for (DevOsDb.KnowledgeItem k : db.searchKnowledge(query, 8)) {
                addRow(k.kind.toUpperCase(Locale.ROOT), k.title,
                    k.url.isEmpty() ? k.body.replace('\n', ' ') : k.url,
                    () -> { if (!k.url.isEmpty()) { dialog.dismiss(); listener.onOpenUrl(k.url); } });
            }
            for (DevOsDb.HistoryEntry h : db.searchHistory(query, 8)) {
                addRow(t("HISTORY", "इतिहास"), h.title.isEmpty() ? h.url : h.title, h.url,
                    () -> { dialog.dismiss(); listener.onOpenUrl(h.url); });
            }
        }
    }

    private void addRow(String tag, String title, String sub, Runnable action) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(theme.round(theme.surface, dp(12)));
        card.setPadding(dp(14), dp(10), dp(14), dp(10));
        TextView badge = label(tag, 10, true);
        badge.setTextColor(Theme.BRAND_CYAN);
        card.addView(badge);
        TextView t1 = label(title, 14, true);
        t1.setSingleLine();
        t1.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(t1);
        if (sub != null && !sub.isEmpty()) {
            TextView t2 = label(sub, 12, false);
            t2.setTextColor(theme.textMuted);
            t2.setSingleLine();
            t2.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(t2);
        }
        card.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(8);
        rows.addView(card, lp);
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
