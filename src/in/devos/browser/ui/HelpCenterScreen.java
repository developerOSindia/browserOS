package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;

/**
 * Offline Help Center with plain-language guides for every major browserOS feature.
 */
public final class HelpCenterScreen {
    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Dialog dialog;

    public HelpCenterScreen(Activity activity, Theme theme, boolean hindi, Runnable onShowOnboarding) {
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
        top.addView(label(t("Help & Getting Started", "सहायता व गाइड"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        ScrollView scroll = new ScrollView(activity);
        LinearLayout body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        addTopic(body, t("1. Run AI on Your Phone (Qwen / Llama)", "1. फ़ोन पर AI चलाएँ"),
            t("Open Home → Local AI. Download a small model (Qwen2.5 0.5B recommended first), tap Copy Command to run it in Termux llama-server on 127.0.0.1:8080, then tap Connect & Test.",
              "होम → लोकल AI खोलें। Qwen2.5 0.5B डाउनलोड करें, Termux में चलाएँ, फिर जाँचें व जोड़ें दबाएँ।"));
        addTopic(body, t("2. Connect Your Own AI Key", "2. अपनी AI कुंजी जोड़ें"),
            t("Open AI Workspace → Agent → tap provider at top-right. Choose Grok, Gemini, OpenAI, Claude, Groq, OpenRouter, or Cloudflare. Keys are encrypted via Android Keystore (never saved in Private mode).",
              "एजेंट में ऊपर दाईं ओर प्रदाता चुनें और कुंजी डालें। कुंजियाँ Keystore से सुरक्षित रहती हैं।"));
        addTopic(body, t("3. Block Ads & Popups", "3. विज्ञापन व पॉपअप रोकें"),
            t("Tap the shield icon on the top-left of any page or Home to open Privacy Shield. Choose Standard or Strict mode, inspect blocked counts, or temporarily allow a site that breaks.",
              "ऊपर बाईं ओर शील्ड दबाकर विज्ञापन व पॉपअप सुरक्षा बदलें।"));
        addTopic(body, t("4. Video Player & Offline Downloads", "4. वीडियो प्लेयर व डाउनलोड"),
            t("When browsing a page with an HTML5 video, tap the floating ▶ Player button. Swipe horizontally to seek, left vertical for brightness, right vertical for system volume, double-tap ±10s, hold for 2× speed. Tap ↓ Save to download for offline viewing.",
              "वीडियो चलने पर ▶ प्लेयर दबाएँ — स्क्रब, चमक, आवाज़ और ऑफ़लाइन सहेजने के लिए।"));
        addTopic(body, t("5. AI That Completes Tasks (Agent)", "5. स्वायत्त AI एजेंट"),
            t("Assistant answers questions only. Copilot asks permission before every tool. Research automatically runs safe read-only tools and always asks before downloading, filling forms, or deleting files.",
              "सहायक केवल उत्तर देता है। कोपायलट हर कदम पर पूछता है। रिसर्च पढ़ने वाले कार्य स्वतः करता है।"));
        addTopic(body, t("6. Private Mode vs Spaces", "6. निजी मोड बनाम स्पेसेज़"),
            t("Spaces organize your work logically (Personal/Work/Study/Research). For true cookie & process isolation plus screenshot blocking, open Private Browsing.",
              "स्पेसेज़ केवल लॉजिकल समूह हैं। पूरी गोपनीयता के लिए निजी ब्राउज़िंग चुनें।"));

        if (onShowOnboarding != null) {
            Button tour = btn(t("Replay Welcome Guide", "स्वागत गाइड फिर देखें"), () -> {
                dialog.dismiss();
                onShowOnboarding.run();
            });
            tour.setBackground(theme.brandGradient(dp(14)));
            tour.setTextColor(Color.WHITE);
            tour.setTypeface(Typeface.DEFAULT_BOLD);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(-1, dp(48));
            tlp.topMargin = dp(8);
            body.addView(tour, tlp);
        }

        dialog.setContentView(root);
    }

    public void show() { dialog.show(); }

    private void addTopic(LinearLayout parent, String title, String content) {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(theme.round(theme.surface, dp(14)));
        c.setPadding(dp(15), dp(13), dp(15), dp(13));
        c.addView(label(title, 15, true));
        TextView b = label(content, 13, false);
        b.setTextColor(theme.textMuted);
        b.setPadding(0, dp(4), 0, 0);
        c.addView(b);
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
