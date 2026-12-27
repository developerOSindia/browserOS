package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import in.devos.browser.extensions.api.ExtensionApiRegistry;
import in.devos.browser.extensions.api.ExtensionPermission;
import in.devos.browser.extensions.registry.ExtensionRegistry;
import in.devos.browser.extensions.runtime.ExtensionAuditLog;
import in.devos.browser.extensions.runtime.ExtensionManager;
import in.devos.browser.privacy.PrivacyEngine;
import java.util.*;

/**
 * browserOS Extensions management screen:
 * Search installed & built-in extensions, toggle enable/disable, inspect permissions,
 * allow/block on Private mode, rollback/uninstall, import local ZIP, and inspect API matrix.
 */
public final class ExtensionsScreen {
    public interface Listener {
        void onImportZip();
        void onOpenExtensionAction(String extensionId);
        void onExtensionsChanged();
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final boolean isPrivate;
    private final String currentUrl;
    private final ExtensionManager manager;
    private final Listener listener;
    private final Dialog dialog;
    private final LinearLayout rows;
    private String query = "";

    public ExtensionsScreen(Activity activity, Theme theme, boolean hindi, boolean isPrivate,
                            String currentUrl, Listener listener) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.isPrivate = isPrivate;
        this.currentUrl = currentUrl == null ? "" : currentUrl;
        this.manager = ExtensionManager.get(activity);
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
        top.addView(label(t("Extensions", "एक्सटेंशन"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        Button importBtn = btn(t("+ ZIP", "+ ZIP"), () -> {
            if (listener != null) listener.onImportZip();
        });
        importBtn.setTextColor(Color.WHITE);
        importBtn.setTextSize(13);
        importBtn.setBackground(theme.brandGradient(dp(14)));
        importBtn.setPadding(dp(14), 0, dp(14), 0);
        if (!isPrivate) top.addView(importBtn, -2, dp(38));
        root.addView(top, -1, dp(52));

        EditText search = new EditText(activity);
        search.setSingleLine();
        search.setHint(t("Search extensions…", "एक्सटेंशन खोजें…"));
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
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-1, dp(44));
        slp.setMargins(0, dp(4), 0, dp(10));
        root.addView(search, slp);

        LinearLayout utilRow = new LinearLayout(activity);
        utilRow.setPadding(0, 0, 0, dp(10));
        Button compatBtn = chipBtn(t("API Compatibility", "API संगतता"), this::showCompatibility);
        Button auditBtn = chipBtn(t("Audit Log", "ऑडिट लॉग"), this::showAuditLog);
        utilRow.addView(compatBtn, new LinearLayout.LayoutParams(0, dp(38), 1));
        Space gap = new Space(activity); utilRow.addView(gap, dp(8), 1);
        utilRow.addView(auditBtn, new LinearLayout.LayoutParams(0, dp(38), 1));
        root.addView(utilRow, -1, -2);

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

    public void refresh() {
        rows.removeAllViews();
        String host = PrivacyEngine.hostOf(currentUrl);
        int activeCount = manager.toolbar.activeStyleCount(currentUrl, isPrivate);
        if (!host.isEmpty()) {
            TextView siteInfo = label(t("Active styles on ", "सक्रिय स्टाइल: ") + host + ": " + activeCount, 12, true);
            siteInfo.setTextColor(Theme.BRAND_CYAN);
            siteInfo.setPadding(dp(4), 0, dp(4), dp(8));
            rows.addView(siteInfo);
        }
        for (ExtensionRegistry.Record rec : manager.registry.all()) {
            String hay = (rec.manifest.name + " " + rec.manifest.description + " " + rec.manifest.id).toLowerCase(Locale.ROOT);
            if (!query.isEmpty() && !hay.contains(query)) continue;
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(theme.round(theme.surface, dp(14)));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));

            LinearLayout head = new LinearLayout(activity);
            head.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout copy = new LinearLayout(activity);
            copy.setOrientation(LinearLayout.VERTICAL);
            TextView badge = label((rec.builtIn ? t("BUILT-IN", "बिल्ट-इन") : t("INSTALLED", "इंस्टॉल्ड")) +
                "  ·  v" + rec.manifest.version +
                (rec.manifest.contentStyles.isEmpty() ? "" : "  ·  CSS"), 10, true);
            badge.setTextColor(rec.builtIn ? Theme.BRAND_CYAN : Theme.BRAND_ORANGE);
            copy.addView(badge);
            copy.addView(label(rec.manifest.name, 16, true));
            TextView desc = label(rec.manifest.description, 12, false);
            desc.setTextColor(theme.textMuted);
            copy.addView(desc);
            head.addView(copy, new LinearLayout.LayoutParams(0, -2, 1));

            Switch sw = new Switch(activity);
            sw.setChecked(rec.enabled);
            sw.setOnCheckedChangeListener((b, on) -> {
                manager.setEnabled(rec.manifest.id, on);
                if (listener != null) listener.onExtensionsChanged();
            });
            head.addView(sw);
            card.addView(head);

            LinearLayout actions = new LinearLayout(activity);
            actions.setPadding(0, dp(8), 0, 0);
            Button openBtn = chipBtn(t("Open / Details", "खोलें / विवरण"), () -> showDetails(rec));
            actions.addView(openBtn, new LinearLayout.LayoutParams(0, dp(36), 1));
            if (listener != null && (rec.manifest.id.equals("browseros.privacy-shield") ||
                rec.manifest.id.equals("browseros.web-clipper") ||
                rec.manifest.id.equals("browseros.developer-tools"))) {
                Space g = new Space(activity); actions.addView(g, dp(8), 1);
                Button runBtn = btn(t("Run", "चलाएँ"), () -> {
                    dialog.dismiss();
                    listener.onOpenExtensionAction(rec.manifest.id);
                });
                runBtn.setTextColor(Color.WHITE);
                runBtn.setTextSize(12);
                runBtn.setBackground(theme.brandGradient(dp(10)));
                actions.addView(runBtn, new LinearLayout.LayoutParams(0, dp(36), 1));
            }
            card.addView(actions);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(10);
            rows.addView(card, lp);
        }
    }

    private void showDetails(ExtensionRegistry.Record rec) {
        StringBuilder sb = new StringBuilder();
        sb.append("ID: ").append(rec.manifest.id).append("\n")
          .append("Version: ").append(rec.manifest.version).append("\n")
          .append("Author: ").append(rec.manifest.author).append("  ·  ").append(rec.manifest.license).append("\n")
          .append("Private browsing: ").append(rec.manifest.privateBrowsing ? "Allowed if opted in" : "Disabled").append("\n");
        if (!rec.sha256.isEmpty()) {
            sb.append("SHA-256: ").append(rec.sha256.substring(0, Math.min(16, rec.sha256.length()))).append("…\n");
        }
        sb.append("\nPermissions:\n");
        if (rec.manifest.permissions.isEmpty()) sb.append("• None\n");
        for (String p : rec.manifest.permissions) {
            ExtensionPermission ep = ExtensionPermission.fromId(p);
            sb.append("• ").append(p).append(ep == null ? "" : " — " + ep.description(hindi)).append("\n");
        }
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
            .setTitle(rec.manifest.name)
            .setMessage(sb.toString().trim())
            .setPositiveButton(t("Close", "बंद करें"), null);
        if (rec.manifest.privateBrowsing) {
            boolean allowed = manager.permissions.isPrivateBrowsingAllowed(rec.manifest.id);
            b.setNeutralButton(allowed ? t("Disable in Private", "निजी मोड में बंद") : t("Allow in Private", "निजी मोड में अनुमति"), (d, i) -> {
                manager.permissions.setPrivateBrowsingAllowed(rec.manifest.id, !allowed);
                manager.audit.record(rec.manifest.id, "PRIVATE_TOGGLE", String.valueOf(!allowed));
                refresh();
            });
        }
        if (!rec.builtIn) {
            b.setNegativeButton(t("Uninstall", "हटाएँ"), (d, i) -> {
                manager.uninstall(rec.manifest.id);
                if (listener != null) listener.onExtensionsChanged();
                refresh();
            });
        }
        b.show();
    }

    private void showCompatibility() {
        StringBuilder sb = new StringBuilder();
        for (ExtensionApiRegistry.ApiEntry e : ExtensionApiRegistry.APIS) {
            sb.append("[").append(e.status).append("] ").append(e.name).append("\n  ").append(e.notes).append("\n\n");
        }
        new AlertDialog.Builder(activity)
            .setTitle(t("WebExtensions Compatibility Matrix", "API संगतता सूची"))
            .setMessage(sb.toString().trim())
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private void showAuditLog() {
        List<ExtensionAuditLog.Entry> entries = manager.audit.list();
        StringBuilder sb = new StringBuilder();
        if (entries.isEmpty()) sb.append(t("No extension events recorded yet.", "अभी कोई घटना दर्ज नहीं है।"));
        int max = Math.min(25, entries.size());
        for (int i = 0; i < max; i++) {
            ExtensionAuditLog.Entry e = entries.get(i);
            sb.append("• [").append(e.event).append("] ").append(e.extensionId)
              .append(e.detail.isEmpty() ? "" : " — " + e.detail).append("\n");
        }
        new AlertDialog.Builder(activity)
            .setTitle(t("Extension Audit Log", "एक्सटेंशन ऑडिट लॉग"))
            .setMessage(sb.toString().trim())
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private Button chipBtn(String s, Runnable r) {
        Button b = btn(s, r);
        b.setTextSize(12);
        b.setTextColor(theme.text);
        b.setBackground(theme.round(theme.surfaceAlt, dp(10)));
        return b;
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
