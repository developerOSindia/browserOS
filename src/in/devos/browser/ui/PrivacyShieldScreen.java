package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;

/**
 * Dedicated Privacy Shield Dashboard displaying real measured counters
 * (ads/trackers blocked, popups/redirects blocked), protection presets,
 * individual switches, and per-site exception toggle.
 */
public final class PrivacyShieldScreen {
    public interface Callback {
        void onApply(boolean shield, boolean popupBlock, boolean strict, boolean allowSiteAds);
        void onResetStats();
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Dialog dialog;
    private boolean shield, popupBlock, strict, allowSiteAds;

    public PrivacyShieldScreen(Activity activity, Theme theme, boolean hindi,
                               String currentHost, int adsBlocked, int popupsBlocked,
                               boolean shield, boolean popupBlock, boolean strict,
                               boolean allowSiteAds, boolean isPrivate, Callback callback) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.shield = shield;
        this.popupBlock = popupBlock;
        this.strict = strict;
        this.allowSiteAds = allowSiteAds;
        this.dialog = new Dialog(activity, theme.isDark()
            ? android.R.style.Theme_Material_NoActionBar
            : android.R.style.Theme_Material_Light_NoActionBar);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.setPadding(dp(16), dp(10), dp(16), dp(14));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(btn("‹", dialog::dismiss), dp(48), dp(48));
        top.addView(label(t("Privacy Shield", "प्राइवेसी शील्ड"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        // Live stats card
        LinearLayout statsRow = new LinearLayout(activity);
        statsRow.addView(statBox(String.valueOf(adsBlocked), t("Ads & Trackers", "विज्ञापन व ट्रैकर"), Theme.BRAND_RED),
            new LinearLayout.LayoutParams(0, -2, 1));
        Space gap = new Space(activity);
        statsRow.addView(gap, dp(10), 1);
        statsRow.addView(statBox(String.valueOf(popupsBlocked), t("Popups & Redirects", "पॉपअप व रीडायरेक्ट"), Theme.BRAND_CYAN),
            new LinearLayout.LayoutParams(0, -2, 1));
        LinearLayout.LayoutParams srlp = new LinearLayout.LayoutParams(-1, -2);
        srlp.bottomMargin = dp(12);
        body.addView(statsRow, srlp);

        LinearLayout filterInfo = card();
        TextView fi1 = label(t("Active Filter Lists", "सक्रिय फ़िल्टर सूची"), 14, true);
        filterInfo.addView(fi1);
        TextView fi2 = label(t(
            "• HaGeZi Multi LIGHT (100,899+ domains)\n• Built-in Popunder & Redirect Network List\n• Cosmetic Ad Container Hiding (CSS)\n• Tracking Link Cleaner (utm_*, fbclid, gclid)",
            "• HaGeZi Multi LIGHT (100,899+ डोमेन)\n• पॉपअंडर व रीडायरेक्ट सूची\n• विज्ञापन बॉक्स छुपाना (CSS)\n• ट्रैकिंग पैरामीटर सफ़ाई"), 12, false);
        fi2.setTextColor(theme.textMuted);
        fi2.setPadding(0, dp(4), 0, 0);
        filterInfo.addView(fi2);
        addCard(body, filterInfo);

        // Switches
        Switch sAds = addToggle(body, t("Ad & Tracker Blocking", "विज्ञापन व ट्रैकर रोकें"),
            t("Blocks known ad, analytics, and tracker requests", "विज्ञापन व ट्रैकर अनुरोध रोकता है"),
            this.shield, v -> this.shield = v);
        Switch sPop = addToggle(body, t("Popup & Redirect Protection", "पॉपअप व रीडायरेक्ट सुरक्षा"),
            t("Blocks unsolicited popups, window.open & ad redirects", "अनचाहे पॉपअप और रीडायरेक्ट रोकता है"),
            this.popupBlock, v -> this.popupBlock = v);
        Switch sJs = addToggle(body, t("Strict Script Blocking", "स्क्रिप्ट रोकथाम (सख्त)"),
            t("Disables JavaScript (maximum privacy, may break video)", "JavaScript बंद करता है"),
            this.strict, v -> this.strict = v);

        // Zero History Tracking toggle (ON by default)
        android.content.SharedPreferences bp = activity.getSharedPreferences("Browser", android.content.Context.MODE_PRIVATE);
        boolean noHistInit = bp.getBoolean("no_history_tracking", true);
        addToggle(body, t("No History Tracking (Zero Logs)", "इतिहास ट्रैकिंग बंद रखें"),
            t("Never save browsing history, closed tabs, or video watch positions",
              "ब्राउज़िंग इतिहास, बंद टैब या वीडियो वॉच हिस्ट्री कभी न सहेजें"),
            noHistInit, v -> {
                bp.edit().putBoolean("no_history_tracking", v).apply();
                if (v) {
                    in.devos.browser.storage.DevOsDb.get(activity).clearHistory();
                    in.devos.browser.storage.DevOsDb.get(activity).replaceTabs(java.util.Collections.emptyList());
                    activity.getSharedPreferences("player_positions", 0).edit().clear().apply();
                }
            });

        if (!isPrivate && currentHost != null && !currentHost.isEmpty()) {
            addToggle(body, t("Pause shield on ", "इस साइट पर रोकें: ") + currentHost,
                t("Temporarily allow ads on this website if it breaks", "यदि साइट न खुले तो अनुमति दें"),
                this.allowSiteAds, v -> this.allowSiteAds = v);
        }

        // Custom user blocklist button (persisted in SharedPreferences + synced to Policy)
        Button customBtn = btn(t("Manage Custom Blocked Domains (", "कस्टम ब्लॉक डोमेन (")
                + in.devos.browser.Policy.userBlockDomains().size() + ")", this::showCustomBlockDialog);
        customBtn.setBackground(theme.round(theme.surface, dp(10)));
        customBtn.setTextColor(Theme.BRAND_CYAN);
        customBtn.setTextSize(13);
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-1, dp(42));
        cblp.bottomMargin = dp(8);
        body.addView(customBtn, cblp);

        // Presets row
        LinearLayout presets = new LinearLayout(activity);
        presets.setPadding(0, dp(6), 0, dp(10));
        Button stdBtn = btn(t("Standard", "सामान्य"), () -> {
            sAds.setChecked(true); sPop.setChecked(true); sJs.setChecked(false);
        });
        stdBtn.setBackground(theme.round(theme.surface, dp(10)));
        stdBtn.setTextColor(theme.text);
        Button strictBtn = btn(t("Strict", "सख्त"), () -> {
            sAds.setChecked(true); sPop.setChecked(true); sJs.setChecked(true);
        });
        strictBtn.setBackground(theme.round(theme.surface, dp(10)));
        strictBtn.setTextColor(theme.text);
        Button resetBtn = btn(t("Reset Stats", "रीसेट"), () -> {
            callback.onResetStats();
            Toast.makeText(activity, t("Counters reset", "आँकड़े रीसेट हुए"), Toast.LENGTH_SHORT).show();
        });
        resetBtn.setBackground(theme.round(theme.surface, dp(10)));
        resetBtn.setTextColor(theme.textMuted);
        presets.addView(stdBtn, new LinearLayout.LayoutParams(0, dp(42), 1));
        Space g1 = new Space(activity); presets.addView(g1, dp(8), 1);
        presets.addView(strictBtn, new LinearLayout.LayoutParams(0, dp(42), 1));
        Space g2 = new Space(activity); presets.addView(g2, dp(8), 1);
        presets.addView(resetBtn, new LinearLayout.LayoutParams(0, dp(42), 1));
        body.addView(presets, -1, -2);

        Button apply = btn(t("Apply & Reload Tabs", "लागू करें व रीलोड करें"), () -> {
            callback.onApply(this.shield, this.popupBlock, this.strict, this.allowSiteAds);
            dialog.dismiss();
        });
        apply.setBackground(theme.brandGradient(dp(14)));
        apply.setTextColor(Color.WHITE);
        apply.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(apply, -1, dp(50));

        dialog.setContentView(root);
    }

    public void show() { dialog.show(); }

    private void showCustomBlockDialog() {
        final String PREFS = "devos_custom_blocklist";
        android.content.SharedPreferences sp = activity.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE);
        java.util.Set<String> saved = new java.util.LinkedHashSet<>(sp.getStringSet("domains", java.util.Collections.emptySet()));
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(18), dp(8), dp(18), dp(4));
        EditText input = new EditText(activity);
        input.setSingleLine();
        input.setHint(t("Domain to block (e.g. ads.example.com)", "डोमेन लिखें"));
        box.addView(input);
        TextView existing = label(saved.isEmpty()
                ? t("No custom domains blocked yet.", "कोई कस्टम डोमेन नहीं जोड़ा गया है।")
                : t("Blocked:\n• ", "ब्लॉक सूची:\n• ") + android.text.TextUtils.join("\n• ", saved), 12, false);
        existing.setTextColor(theme.textMuted);
        existing.setPadding(0, dp(8), 0, 0);
        box.addView(existing);
        new AlertDialog.Builder(activity)
            .setTitle(t("Custom Blocked Domains", "कस्टम ब्लॉक डोमेन"))
            .setView(box)
            .setNeutralButton(t("Clear All", "सभी हटाएँ"), (d, i) -> {
                sp.edit().remove("domains").apply();
                in.devos.browser.Policy.clearUserBlockDomains();
                Toast.makeText(activity, t("Custom blocklist cleared", "कस्टम सूची साफ़ हुई"), Toast.LENGTH_SHORT).show();
            })
            .setNegativeButton(t("Close", "बंद करें"), null)
            .setPositiveButton(t("Add Domain", "जोड़ें"), (d, i) -> {
                String dom = input.getText().toString().trim().toLowerCase(java.util.Locale.ROOT);
                if (!in.devos.browser.privacy.FilterSubscriptionManager.isValidDomain(dom)) {
                    Toast.makeText(activity, t("Enter a valid domain name", "सही डोमेन नाम लिखें"), Toast.LENGTH_SHORT).show();
                    return;
                }
                saved.add(dom);
                sp.edit().putStringSet("domains", saved).apply();
                in.devos.browser.Policy.addUserBlockDomain(dom);
                Toast.makeText(activity, t("Blocked ", "ब्लॉक किया: ") + dom, Toast.LENGTH_SHORT).show();
            }).show();
    }

    private LinearLayout statBox(String num, String caption, int accentColor) {
        LinearLayout b = card();
        b.setGravity(Gravity.CENTER);
        TextView n = label(num, 26, true);
        n.setTextColor(accentColor);
        b.addView(n);
        TextView c = label(caption, 11, false);
        c.setTextColor(theme.textMuted);
        b.addView(c);
        return b;
    }

    private Switch addToggle(LinearLayout parent, String title, String sub, boolean initial,
                             java.util.function.Consumer<Boolean> onChange) {
        LinearLayout c = card();
        LinearLayout row = new LinearLayout(activity);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout copy = new LinearLayout(activity);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.addView(label(title, 14, true));
        TextView sv = label(sub, 12, false);
        sv.setTextColor(theme.textMuted);
        copy.addView(sv);
        row.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));
        Switch sw = new Switch(activity);
        sw.setChecked(initial);
        sw.setOnCheckedChangeListener((b, v) -> onChange.accept(v));
        row.addView(sw);
        c.addView(row);
        addCard(parent, c);
        return sw;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(theme.round(theme.surface, dp(14)));
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        return c;
    }

    private void addCard(LinearLayout parent, View c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        parent.addView(c, lp);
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
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setTextColor(theme.text);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private String t(String en, String hi) { return hindi ? hi : en; }
    private int dp(int n) { return Math.round(n * activity.getResources().getDisplayMetrics().density); }
}
