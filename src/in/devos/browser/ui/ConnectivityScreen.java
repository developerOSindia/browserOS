package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import in.devos.browser.connectivity.DeviceMeshRegistry;
import in.devos.browser.connectivity.WebDavSyncPlan;
import in.devos.browser.engine.BrowserProfile;

/**
 * Unified screen for v1.4 Connected Devices (browserOS Drop rules, WebDAV sync policy,
 * Device Mesh registry) and v2.0 Browser Profiles (with honest WebView isolation disclosure).
 */
public final class ConnectivityScreen {
    private static final DeviceMeshRegistry MESH = new DeviceMeshRegistry();

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Dialog dialog;

    public ConnectivityScreen(Activity activity, Theme theme, boolean hindi) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.dialog = new Dialog(activity, theme.isDark()
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);
        build();
    }

    public void show() { dialog.show(); }

    private void build() {
        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.setPadding(dp(14), dp(8), dp(14), dp(12));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(btn("‹", dialog::dismiss), dp(48), dp(48));
        top.addView(label(t("Devices, Sync & Profiles", "डिवाइस, सिंक व प्रोफ़ाइल"), 18, true, theme.text),
                new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        addCard(list, t("browserOS Drop (LAN Transfer)", "browserOS ड्रॉप"),
                t("LocalSend-inspired protocol model with explicit incoming approval, traversal-safe filenames, 6-digit PIN pairing, and SHA-256 verification. Live LAN socket server pending.",
                        "स्पष्ट अनुमति और SHA-256 जाँच वाला लोकल ट्रांसफर मॉडल।"),
                () -> info(t("browserOS Drop", "browserOS ड्रॉप"),
                        t("Status: Core protocol & safety gates implemented and JVM-tested (DropProtocol.java). Live mDNS/LAN HTTP server is not enabled yet.",
                                "स्थिति: प्रोटोकॉल नियम लागू व परीक्षित।")));

        StringBuilder syncPolicy = new StringBuilder();
        syncPolicy.append(t("Allowed scopes: ", "अनुमत स्कोप: "))
                .append("Bookmarks, Settings, Notes, Knowledge, Themes, Skills, Agents, Workflows, Extension Metadata\n")
                .append(t("Always excluded: ", "हमेशा बाहर: "))
                .append("API Keys, Private History, Session Cookies, Passwords");
        addCard(list, t("WebDAV Backup & Sync Policy", "WebDAV बैकअप व सिंक"),
                syncPolicy.toString(),
                () -> info(t("WebDAV Sync", "WebDAV सिंक"),
                        t("Status: Selective manifest planner & conflict detection implemented (WebDavSyncPlan.java). Secrets are never synced by default. Network WebDAV client pending.",
                                "स्थिति: सिंक नीति और कॉन्फ़्लिक्ट जाँच लागू। API कुंजियाँ कभी सिंक नहीं होतीं।")));

        addCard(list, t("Trusted Device Mesh (" + MESH.listTrusted().size() + ")", "विश्वसनीय डिवाइस मेश"),
                t("Manage user-owned phones, PCs, and Ollama/llama.cpp endpoints with instant trust revocation.",
                        "अपने फ़ोन, PC और लोकल AI सर्वर प्रबंधित करें।"),
                () -> info(t("Device Mesh", "डिवाइस मेश"),
                        MESH.listAll().isEmpty()
                                ? t("No devices paired yet. Connect your local Ollama or Termux llama-server from Run AI on Phone.",
                                    "कोई डिवाइस जोड़ा नहीं गया है।")
                                : t(MESH.listTrusted().size() + " trusted device(s) registered.",
                                    MESH.listTrusted().size() + " विश्वसनीय डिवाइस।")));

        StringBuilder profText = new StringBuilder();
        for (BrowserProfile p : BrowserProfile.defaults()) {
            profText.append("• ").append(p.displayName).append(" — ")
                    .append(p.isolationLevel == BrowserProfile.IsolationLevel.PROCESS_ISOLATED
                            ? "Process-isolated (:private)" : "Logical only (shared WebView cookies)")
                    .append('\n');
        }
        addCard(list, t("Browser Profiles & Isolation", "ब्राउज़र प्रोफ़ाइल व सुरक्षा"),
                profText.toString().trim(),
                () -> {
                    StringBuilder d = new StringBuilder();
                    for (BrowserProfile p : BrowserProfile.defaults()) {
                        d.append(p.displayName).append(":\n").append(p.isolationDisclosure()).append("\n\n");
                    }
                    info(t("Profile Isolation Disclosure", "प्रोफ़ाइल अलगाव विवरण"), d.toString().trim());
                });

        addCard(list, t("Optional Network Modules (VPN / Torrent)", "वैकल्पिक नेटवर्क मॉड्यूल"),
                t("Not bundled in core APK (~12 MB). WireGuard & libtorrent require separate opt-in evaluation, NDK build, and license review.",
                        "कोर APK को हल्का रखने के लिए बंडल नहीं किया गया है।"),
                () -> info(t("Optional Modules", "वैकल्पिक मॉड्यूल"),
                        t("browserOS does not claim a free VPN service and does not bundle BitTorrent or root certificates in the base APK.",
                                "बेस APK में कोई VPN या टॉरेंट बंडल नहीं है।")));

        dialog.setContentView(root);
    }

    private void addCard(LinearLayout parent, String title, String subtitle, Runnable action) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(theme.surface);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);
        card.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        card.addView(label(title, 15, true, theme.text));
        TextView sub = label(subtitle, 12, false, theme.textMuted);
        sub.setPadding(0, dp(4), 0, 0);
        card.addView(sub);
        parent.addView(card, lp);
    }

    private void info(String title, String message) {
        new AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(t("OK", "ठीक है"), null)
                .show();
    }

    private Button btn(String text, Runnable action) {
        Button b = new Button(activity);
        b.setText(text);
        b.setTextSize(22);
        b.setTextColor(theme.text);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setOnClickListener(v -> action.run());
        return b;
    }

    private TextView label(String text, int sp, boolean bold, int color) {
        TextView tv = new TextView(activity);
        tv.setText(text);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(Typeface.DEFAULT_BOLD);
        return tv;
    }

    private String t(String en, String hi) { return hindi ? hi : en; }
    private int dp(int v) { return Math.round(v * activity.getResources().getDisplayMetrics().density); }
}
