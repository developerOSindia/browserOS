package in.devos.browser.ui;

import android.app.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import in.devos.browser.ai.AiProvider;
import in.devos.browser.monetization.MonetizationManager;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.storage.DevOsDb;
import java.util.*;

/**
 * Searchable Settings screen covering Themes, Accent Color, Search Engine,
 * Privacy, AI Keys (Keystore), Storage/History, and Build/Monetization info.
 */
public final class SettingsScreen {
    public interface Listener {
        void onThemeChanged();
        void onClearBrowsingData();
    }

    private final Activity activity;
    private final boolean hindi;
    private final boolean guest;
    private final Listener listener;
    private final Theme theme;
    private final Dialog dialog;
    private final LinearLayout rows;
    private String query = "";

    public SettingsScreen(Activity activity, Theme theme, boolean hindi, boolean guest, Listener listener) {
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
        top.addView(label(t("Settings", "सेटिंग्स"), 19, true), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        EditText search = new EditText(activity);
        search.setSingleLine();
        search.setHint(t("Search settings…", "सेटिंग्स खोजें…"));
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.textMuted);
        search.setPadding(dp(14), 0, dp(14), 0);
        search.setBackground(theme.round(theme.surface, dp(12)));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                query = s.toString().trim().toLowerCase(Locale.ROOT);
                refresh();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(46));
        slp.setMargins(0, dp(6), 0, dp(10));
        root.addView(search, slp);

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
        SharedPreferences bp = activity.getSharedPreferences("devos_browser_prefs", Context.MODE_PRIVATE);
        int engineIdx = bp.getInt("search_engine", 0);
        String engineName = PrivacyEngine.SEARCH_ENGINES[Math.max(0, Math.min(PrivacyEngine.SEARCH_ENGINES.length - 1, engineIdx))][0];
        String[] themeNames = {t("Light", "लाइट"), t("Dark", "डार्क"), t("AMOLED Black", "AMOLED ब्लैक")};
        String[] accents = {t("Signal Red", "लाल"), t("Flame Orange", "नारंगी"), t("Electric Cyan", "सियान"), t("Privacy Green", "हरा")};
        boolean stripParams = bp.getBoolean("strip_tracking", true);
        boolean persistTabs = bp.getBoolean("persist_tabs", true);

        addItem(t("Theme", "थीम"), themeNames[theme.mode], () -> {
            new AlertDialog.Builder(activity).setTitle(t("Theme", "थीम"))
                .setSingleChoiceItems(themeNames, theme.mode, (d, i) -> {
                    d.dismiss();
                    Theme.save(activity, i, Theme.getAccentIndex(activity));
                    dialog.dismiss();
                    if (listener != null) listener.onThemeChanged();
                }).show();
        });

        addItem(t("Accent color", "मुख्य रंग"), accents[Theme.getAccentIndex(activity)], () -> {
            new AlertDialog.Builder(activity).setTitle(t("Accent color", "मुख्य रंग"))
                .setSingleChoiceItems(accents, Theme.getAccentIndex(activity), (d, i) -> {
                    d.dismiss();
                    Theme.save(activity, theme.mode, i);
                    dialog.dismiss();
                    if (listener != null) listener.onThemeChanged();
                }).show();
        });

        addItem(t("Search engine", "सर्च इंजन"), engineName, () -> {
            String[] names = new String[PrivacyEngine.SEARCH_ENGINES.length];
            for (int i = 0; i < names.length; i++) names[i] = PrivacyEngine.SEARCH_ENGINES[i][0];
            new AlertDialog.Builder(activity).setTitle(t("Search engine", "सर्च इंजन"))
                .setSingleChoiceItems(names, engineIdx, (d, i) -> {
                    d.dismiss();
                    bp.edit().putInt("search_engine", i).apply();
                    refresh();
                }).show();
        });

        addItem(t("Strip tracking parameters", "ट्रैकिंग पैरामीटर हटाएँ"),
            stripParams ? t("On (utm_*, fbclid, gclid…)", "चालू") : t("Off", "बंद"),
            () -> {
                bp.edit().putBoolean("strip_tracking", !stripParams).apply();
                refresh();
            });

        addItem(t("Restore tabs on startup", "स्टार्टअप पर टैब वापस लाएँ"),
            persistTabs ? t("On", "चालू") : t("Off", "बंद"),
            () -> {
                bp.edit().putBoolean("persist_tabs", !persistTabs).apply();
                refresh();
            });

        addItem(t("AI usage (this session)", "AI उपयोग (इस सत्र में)"),
            AiProvider.totalRequests.get() + t(" requests · ", " अनुरोध · ") + AiProvider.totalTokens.get() + " tokens",
            null);

        if (!guest) {
            addItem(t("Clear saved AI API keys", "सहेजी गई AI कुंजियाँ हटाएँ"),
                t("Removes all Keystore-encrypted API keys", "सभी एन्क्रिप्टेड कुंजियाँ हटाएँ"),
                () -> new AlertDialog.Builder(activity)
                    .setTitle(t("Clear AI API keys?", "AI कुंजियाँ हटाएँ?"))
                    .setNegativeButton(t("Cancel", "रद्द करें"), null)
                    .setPositiveButton(t("Clear", "हटाएँ"), (d, i) -> {
                        new AiProvider(activity, false).clearAllKeys();
                        Toast.makeText(activity, t("API keys cleared", "कुंजियाँ हटाई गईं"), Toast.LENGTH_SHORT).show();
                    }).show());

            addItem(t("Clear browsing data", "ब्राउज़िंग डेटा साफ़ करें"),
                t("History, saved tabs, and WebView cookies", "इतिहास, सहेजे टैब और कुकीज़"),
                () -> new AlertDialog.Builder(activity)
                    .setTitle(t("Clear browsing data?", "डेटा साफ़ करें?"))
                    .setNegativeButton(t("Cancel", "रद्द करें"), null)
                    .setPositiveButton(t("Clear", "साफ़ करें"), (d, i) -> {
                        DevOsDb.get(activity).clearAllBrowsingData();
                        if (listener != null) listener.onClearBrowsingData();
                        Toast.makeText(activity, t("Browsing data cleared", "डेटा साफ़ हो गया"), Toast.LENGTH_SHORT).show();
                    }).show());
        }

        addItem(t("Build & monetization", "बिल्ड व मोनेटाइज़ेशन"),
            MonetizationManager.statusSummary(activity, hindi), null);
    }

    private void addItem(String title, String subtitle, Runnable onClick) {
        if (!query.isEmpty() && !title.toLowerCase(Locale.ROOT).contains(query) &&
            !subtitle.toLowerCase(Locale.ROOT).contains(query)) return;
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(theme.round(theme.surface, dp(12)));
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.addView(label(title, 15, true));
        TextView sub = label(subtitle, 13, false);
        sub.setTextColor(theme.textMuted);
        sub.setPadding(0, dp(2), 0, 0);
        card.addView(sub);
        if (onClick != null) card.setOnClickListener(v -> onClick.run());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.bottomMargin = dp(8);
        rows.addView(card, clp);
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
