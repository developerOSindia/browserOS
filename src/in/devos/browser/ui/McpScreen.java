package in.devos.browser.ui;

import android.app.*;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import in.devos.browser.agent.McpClient;
import in.devos.browser.privacy.PrivacyEngine;
import in.devos.browser.security.KeyStoreVault;
import java.util.*;
import org.json.*;

/**
 * Opt-in remote Streamable HTTP MCP Server manager.
 * - Strictly requires public HTTPS URLs (SSRF guard).
 * - Stores bearer tokens encrypted via Android Keystore (AES-256-GCM).
 * - Discovers tools via tools/list without executing them automatically.
 */
public final class McpScreen {
    private static final String PREFS = "browseros_mcp_servers";

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final boolean guest;
    private final KeyStoreVault vault;
    private final Dialog dialog;
    private final LinearLayout rows;
    private final TextView empty;

    public McpScreen(Activity activity, Theme theme, boolean hindi, boolean guest) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.guest = guest;
        this.vault = guest ? null : new KeyStoreVault(activity);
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
        top.addView(label(t("MCP Servers", "MCP सर्वर"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        Button add = btn(t("+ Add", "+ जोड़ें"), this::addServerDialog);
        add.setTextColor(Color.WHITE);
        add.setBackground(theme.brandGradient(dp(14)));
        add.setPadding(dp(14), 0, dp(14), 0);
        if (!guest) top.addView(add, -2, dp(38));
        root.addView(top, -1, dp(52));

        TextView note = label(t(
            "Connect external HTTPS tool servers (opt-in only). Discovered tools are inspected first and never run without your permission.",
            "बाहरी HTTPS टूल सर्वर जोड़ें (केवल ऑप्ट-इन)। कोई भी टूल बिना अनुमति नहीं चलता।"), 12, false);
        note.setTextColor(theme.textMuted);
        note.setPadding(dp(8), 0, dp(8), dp(10));
        root.addView(note);

        empty = label(t("No MCP servers configured yet.", "अभी कोई MCP सर्वर नहीं जोड़ा गया।"), 14, false);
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
        SharedPreferences prefs = activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        Map<String, ?> all = prefs.getAll();
        empty.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        for (Map.Entry<String, ?> e : all.entrySet()) {
            String name = e.getKey();
            String url = String.valueOf(e.getValue());
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(theme.round(theme.surface, dp(14)));
            card.setPadding(dp(14), dp(12), dp(14), dp(12));
            card.addView(label(name, 16, true));
            TextView u = label(url, 12, false);
            u.setTextColor(Theme.BRAND_CYAN);
            card.addView(u);
            LinearLayout btns = new LinearLayout(activity);
            btns.setPadding(0, dp(10), 0, 0);
            Button test = btn(t("Test & List Tools", "जाँचें व टूल्स देखें"), () -> testServer(name, url));
            test.setTextColor(Color.WHITE);
            test.setTextSize(12);
            test.setBackground(theme.brandGradient(dp(10)));
            Button del = btn(t("Remove", "हटाएँ"), () -> {
                prefs.edit().remove(name).apply();
                if (vault != null) vault.remove("mcp_" + name);
                refresh();
            });
            del.setTextSize(12);
            del.setTextColor(theme.textMuted);
            del.setBackground(theme.round(theme.surfaceAlt, dp(10)));
            btns.addView(test, new LinearLayout.LayoutParams(0, dp(38), 2));
            Space gap = new Space(activity); btns.addView(gap, dp(8), 1);
            btns.addView(del, new LinearLayout.LayoutParams(0, dp(38), 1));
            card.addView(btns);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(10);
            rows.addView(card, lp);
        }
    }

    private void addServerDialog() {
        LinearLayout form = new LinearLayout(activity);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(dp(18), dp(8), dp(18), 0);
        EditText name = new EditText(activity);
        name.setSingleLine();
        name.setHint(t("Server name (e.g. GitHub Docs)", "सर्वर नाम"));
        EditText url = new EditText(activity);
        url.setSingleLine();
        url.setHint("https://mcp.example.com/rpc");
        EditText token = new EditText(activity);
        token.setInputType(129);
        token.setSaveEnabled(false);
        token.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        token.setHint(t("Optional Bearer token (Keystore encrypted)", "वैकल्पिक टोकन"));
        form.addView(name);
        form.addView(url);
        form.addView(token);
        AlertDialog d = new AlertDialog.Builder(activity)
            .setTitle(t("Add Remote MCP Server", "MCP सर्वर जोड़ें"))
            .setView(form)
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Save", "सहेजें"), null)
            .show();
        d.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String n = name.getText().toString().trim();
            String u = url.getText().toString().trim();
            String tok = token.getText().toString().trim();
            if (n.isEmpty()) { name.setError(t("Enter name", "नाम लिखें")); return; }
            if (!PrivacyEngine.isPublicHttpsUrl(u)) {
                url.setError(t("Public HTTPS URL required", "सार्वजनिक HTTPS URL आवश्यक है"));
                return;
            }
            activity.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(n, u).apply();
            if (vault != null) {
                if (!tok.isEmpty()) vault.putSecret("mcp_" + n, tok);
                else vault.remove("mcp_" + n);
            }
            d.dismiss();
            refresh();
        });
    }

    private void testServer(String name, String url) {
        String token = vault == null ? "" : vault.getSecret("mcp_" + name);
        Toast.makeText(activity, t("Connecting to ", "जोड़ रहे हैं: ") + name + "…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String title, message;
            try {
                JSONArray tools = McpClient.listTools(new McpClient.ServerConfig(name, url, token));
                StringBuilder sb = new StringBuilder();
                if (tools == null || tools.length() == 0) {
                    sb.append(t("Connected successfully. Server returned 0 tools.", "सफलतापूर्वक जुड़ा। 0 टूल्स मिले।"));
                } else {
                    sb.append(tools.length()).append(t(" tool(s) discovered:\n\n", " टूल्स मिले:\n\n"));
                    for (int i = 0; i < tools.length(); i++) {
                        JSONObject tool = tools.optJSONObject(i);
                        if (tool == null) continue;
                        sb.append("• ").append(tool.optString("name"))
                          .append("\n  ").append(tool.optString("description", "")).append("\n\n");
                    }
                }
                title = t("MCP Connected", "MCP जुड़ गया");
                message = sb.toString().trim();
            } catch (Exception e) {
                title = t("Connection Failed", "कनेक्शन विफल");
                message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
            }
            final String outTitle = title, outMessage = message;
            activity.runOnUiThread(() -> new AlertDialog.Builder(activity)
                .setTitle(outTitle).setMessage(outMessage)
                .setPositiveButton(t("OK", "ठीक है"), null).show());
        }).start();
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
