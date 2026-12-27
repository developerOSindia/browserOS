package in.devos.browser.ui;

import android.app.*;
import android.content.Intent;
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
 * Local-first Knowledge Library backed by SQLite FTS4.
 * Stores saved articles, notes, research reports, and transcripts.
 */
public final class KnowledgeScreen {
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

    public KnowledgeScreen(Activity activity, Theme theme, boolean hindi, Listener listener) {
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
        top.addView(btn("‹", dialog::dismiss), dp(48), dp(48));
        top.addView(label(t("Knowledge", "नॉलेज"), 19, true), new LinearLayout.LayoutParams(0, -2, 1));
        Button add = btn(t("+ Note", "+ नोट"), this::newNote);
        add.setTextColor(Color.WHITE);
        add.setBackground(theme.round(theme.accent, dp(16)));
        add.setPadding(dp(14), 0, dp(14), 0);
        top.addView(add, -2, dp(38));
        root.addView(top, -1, dp(52));

        EditText search = new EditText(activity);
        search.setSingleLine();
        search.setHint(t("Search saved articles, notes, reports…", "सहेजे गए लेख, नोट्स, रिपोर्ट खोजें…"));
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

        empty = label(t("Save articles, notes, or research reports here.", "यहाँ लेख, नोट्स या शोध रिपोर्ट सहेजें।"), 14, false);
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
        List<DevOsDb.KnowledgeItem> items = DevOsDb.get(activity).searchKnowledge(query, 80);
        empty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        for (DevOsDb.KnowledgeItem item : items) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(theme.round(theme.surface, dp(14)));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            TextView badge = label(item.kind.toUpperCase(Locale.ROOT) + (item.tags.isEmpty() ? "" : " · " + item.tags), 11, true);
            badge.setTextColor(theme.accent);
            card.addView(badge);
            TextView title = label(item.title, 16, true);
            title.setMaxLines(2);
            title.setEllipsize(TextUtils.TruncateAt.END);
            card.addView(title);
            TextView snippet = label(item.body.replace('\n', ' '), 13, false);
            snippet.setTextColor(theme.textMuted);
            snippet.setMaxLines(3);
            snippet.setEllipsize(TextUtils.TruncateAt.END);
            snippet.setPadding(0, dp(4), 0, 0);
            card.addView(snippet);
            card.setOnClickListener(v -> viewItem(item));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
            clp.bottomMargin = dp(10);
            rows.addView(card, clp);
        }
    }

    private void viewItem(DevOsDb.KnowledgeItem item) {
        ScrollView sv = new ScrollView(activity);
        TextView body = label(item.body + (item.url.isEmpty() ? "" : "\n\nSource: " + item.url), 14, false);
        body.setTextIsSelectable(true);
        body.setPadding(dp(20), dp(12), dp(20), dp(12));
        sv.addView(body);
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
            .setTitle(item.title)
            .setView(sv)
            .setPositiveButton(t("Share", "शेयर करें"), (d, i) -> {
                Intent share = new Intent(Intent.ACTION_SEND)
                    .setType("text/plain")
                    .putExtra(Intent.EXTRA_SUBJECT, item.title)
                    .putExtra(Intent.EXTRA_TEXT, item.title + "\n\n" + item.body);
                activity.startActivity(Intent.createChooser(share, t("Share note", "नोट शेयर करें")));
            })
            .setNegativeButton(t("Delete", "मिटाएँ"), (d, i) -> {
                DevOsDb.get(activity).deleteKnowledge(item.id);
                refresh();
            });
        if (!item.url.isEmpty() && listener != null) {
            b.setNeutralButton(t("Open URL", "लिंक खोलें"), (d, i) -> {
                dialog.dismiss();
                listener.onOpenUrl(item.url);
            });
        }
        b.show();
    }

    private void newNote() {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(8), dp(18), 0);
        EditText title = new EditText(activity);
        title.setSingleLine();
        title.setHint(t("Title", "शीर्षक"));
        EditText tags = new EditText(activity);
        tags.setSingleLine();
        tags.setHint(t("Tags (comma separated)", "टैग"));
        EditText body = new EditText(activity);
        body.setHint(t("Write your note…", "नोट लिखें…"));
        body.setMinLines(4);
        form.addView(title);
        form.addView(tags);
        form.addView(body);
        new AlertDialog.Builder(activity)
            .setTitle(t("New note", "नया नोट"))
            .setView(form)
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Save", "सहेजें"), (d, i) -> {
                DevOsDb.get(activity).addKnowledge("note",
                    title.getText().toString(), "", body.getText().toString(), tags.getText().toString());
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
