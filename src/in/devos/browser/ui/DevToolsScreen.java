package in.devos.browser.ui;

import android.app.*;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.Base64;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Offline, isolated DevOS Developer Tools:
 * JSON formatter, Base64 encode/decode, SHA-256 hash generator, Regex tester, and URL encoder.
 */
public final class DevToolsScreen {
    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Dialog dialog;

    public DevToolsScreen(Activity activity, Theme theme, boolean hindi) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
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
        top.addView(label(t("Developer Tools", "डेवलपर टूल्स"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        EditText input = new EditText(activity);
        input.setHint(t("Paste text, JSON, or URL…", "टेक्स्ट, JSON या URL पेस्ट करें…"));
        input.setTextColor(theme.text);
        input.setHintTextColor(theme.textMuted);
        input.setMinLines(4);
        input.setBackground(theme.round(theme.surface, dp(12)));
        input.setPadding(dp(12), dp(10), dp(12), dp(10));
        list.addView(input, -1, -2);

        TextView output = label("", 13, false);
        output.setTextIsSelectable(true);
        output.setTypeface(Typeface.MONOSPACE);
        output.setBackground(theme.round(theme.surface, dp(12)));
        output.setPadding(dp(12), dp(12), dp(12), dp(12));

        LinearLayout row1 = row(list);
        row1.addView(actionBtn("JSON", () -> output.setText(formatJson(input.getText().toString()))),
            new LinearLayout.LayoutParams(0, dp(42), 1));
        row1.addView(actionBtn("SHA-256", () -> output.setText(sha256(input.getText().toString()))),
            new LinearLayout.LayoutParams(0, dp(42), 1));
        row1.addView(actionBtn("B64 +", () -> output.setText(
            Base64.encodeToString(input.getText().toString().getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP))),
            new LinearLayout.LayoutParams(0, dp(42), 1));

        LinearLayout row2 = row(list);
        row2.addView(actionBtn("B64 −", () -> output.setText(decodeBase64(input.getText().toString()))),
            new LinearLayout.LayoutParams(0, dp(42), 1));
        row2.addView(actionBtn("Regex", () -> openRegex(input.getText().toString(), output)),
            new LinearLayout.LayoutParams(0, dp(42), 1));
        row2.addView(actionBtn(t("Copy", "कॉपी"), () -> {
            ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("browserOS", output.getText()));
                Toast.makeText(activity, t("Copied", "कॉपी हुआ"), Toast.LENGTH_SHORT).show();
            }
        }), new LinearLayout.LayoutParams(0, dp(42), 1));

        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-1, -2);
        olp.topMargin = dp(10);
        list.addView(output, olp);

        dialog.setContentView(root);
    }

    public void show() { dialog.show(); }

    private void openRegex(String sample, TextView output) {
        EditText pattern = new EditText(activity);
        pattern.setSingleLine();
        pattern.setHint(t("Regex pattern", "Regex पैटर्न"));
        new AlertDialog.Builder(activity).setTitle(t("Regex Tester", "Regex टेस्टर"))
            .setView(pattern)
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Test", "जाँचें"), (d, i) -> {
                try {
                    Matcher m = Pattern.compile(pattern.getText().toString()).matcher(sample);
                    StringBuilder sb = new StringBuilder();
                    int count = 0;
                    while (m.find() && count < 50) {
                        sb.append(++count).append(": ").append(m.group()).append('\n');
                    }
                    output.setText(count == 0 ? t("No matches", "कोई मिलान नहीं") : count + " match(es):\n" + sb);
                } catch (Exception e) {
                    output.setText("Invalid regex: " + e.getMessage());
                }
            }).show();
    }

    private static String formatJson(String raw) {
        try {
            String s = raw.trim();
            if (s.startsWith("[")) return new JSONArray(s).toString(2);
            return new JSONObject(s).toString(2);
        } catch (Exception e) {
            return "Invalid JSON: " + e.getMessage();
        }
    }

    private static String decodeBase64(String raw) {
        try {
            byte[] decoded = Base64.decode(raw.trim(), Base64.DEFAULT);
            return new String(decoded, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "Invalid Base64: " + e.getMessage();
        }
    }

    private static String sha256(String raw) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder(hash.length * 2);
            for (byte b : hash) sb.append(String.format(Locale.ROOT, "%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return e.getMessage();
        }
    }

    private LinearLayout row(LinearLayout parent) {
        LinearLayout r = new LinearLayout(activity);
        r.setPadding(0, dp(8), 0, 0);
        parent.addView(r, -1, -2);
        return r;
    }

    private Button actionBtn(String s, Runnable r) {
        Button b = btn(s, r);
        b.setTextSize(13);
        b.setTextColor(Color.WHITE);
        b.setBackground(theme.round(theme.accent, dp(10)));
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
