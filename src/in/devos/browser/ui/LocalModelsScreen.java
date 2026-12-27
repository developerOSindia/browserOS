package in.devos.browser.ui;

import android.app.*;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import in.devos.browser.ai.*;
import java.io.File;
import java.util.*;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Guided, self-explanatory Local Models & On-Phone Setup Manager.
 * Helps users pick a compatible model (e.g. Qwen2.5 0.5B / 1.5B), download with pause/resume,
 * inspect/delete stored weights, copy the exact Termux/llama-server command, and test connection.
 */
public final class LocalModelsScreen {
    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final LocalModelManager manager;
    private final DeviceCapabilityManager.Profile device;
    private final Dialog dialog;
    private final LinearLayout body;
    private final TextView storageInfo;
    private final Map<String, AtomicBoolean> activeCancels = new HashMap<>();
    private final Map<String, String> liveStatus = new HashMap<>();

    public LocalModelsScreen(Activity activity, Theme theme, boolean hindi) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.manager = new LocalModelManager(activity);
        this.device = DeviceCapabilityManager.inspect(activity);
        this.dialog = new Dialog(activity, theme.isDark()
            ? android.R.style.Theme_Material_NoActionBar
            : android.R.style.Theme_Material_Light_NoActionBar);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        root.setPadding(dp(14), dp(8), dp(14), dp(12));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(btn("‹", () -> {
            for (AtomicBoolean flag : activeCancels.values()) flag.set(true);
            dialog.dismiss();
        }), dp(48), dp(48));
        top.addView(label(t("Run AI on Phone", "फ़ोन पर AI चलाएँ"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        storageInfo = label("", 12, false);
        storageInfo.setTextColor(theme.textMuted);
        storageInfo.setBackground(theme.round(theme.surface, dp(12)));
        storageInfo.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams silp = new LinearLayout.LayoutParams(-1, -2);
        silp.bottomMargin = dp(10);
        root.addView(storageInfo, silp);

        ScrollView scroll = new ScrollView(activity);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        dialog.setContentView(root);
    }

    public void show() {
        dialog.show();
        refresh();
    }

    private void refresh() {
        String used = Formatter.formatShortFileSize(activity, manager.totalUsedBytes());
        storageInfo.setText(
            t("Your phone: ", "आपका फ़ोन: ") + device.availRamMb + " / " + device.totalRamMb + " MB RAM  ·  " +
            device.cpuAbi + "  ·  " + manager.freeStorageMb() + t(" MB free", " MB खाली") + "\n" +
            t("Model storage used: ", "मॉडल स्टोरेज: ") + used + "  ·  " +
            t("Recommended: ", "सुझाव: ") + device.recommendedTier());

        body.removeAllViews();

        // Step-by-step Quick Setup Guide Card
        LinearLayout guide = card();
        TextView gTitle = label(t("3-Step Local AI Setup (Qwen / Llama / SmolLM)", "फ़ोन पर मॉडल चलाने के 3 चरण"), 15, true);
        gTitle.setTextColor(Theme.BRAND_CYAN);
        guide.addView(gTitle);
        TextView gBody = label(t(
            "1. Download a compatible GGUF model below (Qwen2.5 0.5B recommended first).\n" +
            "2. Run it locally using Termux llama-server (or Ollama / LM Studio on PC/LAN).\n" +
            "3. Tap 'Connect & Test Server' below — browserOS AI will use your phone offline!",
            "1. नीचे से छोटा GGUF मॉडल डाउनलोड करें (पहले Qwen2.5 0.5B चुनें)।\n" +
            "2. Termux में llama-server चलाएँ (या Ollama से जोड़ें)।\n" +
            "3. नीचे 'सर्वर जाँचें व जोड़ें' दबाएँ — browserOS ऑफ़लाइन चलेगा!"), 13, false);
        gBody.setTextColor(theme.textMuted);
        gBody.setPadding(0, dp(4), 0, dp(10));
        guide.addView(gBody);

        LinearLayout guideBtns = new LinearLayout(activity);
        Button copyCmd = accentBtn(t("Copy Command", "कमांड कॉपी"), () -> copyTermuxCmd("qwen2.5-0.5b-instruct-q4_k_m.gguf"));
        Button testSrv = outlineBtn(t("Connect & Test", "जाँचें व जोड़ें"), this::testAndConnect);
        guideBtns.addView(copyCmd, new LinearLayout.LayoutParams(0, dp(42), 1));
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(42), 1);
        tlp.leftMargin = dp(8);
        guideBtns.addView(testSrv, tlp);
        guide.addView(guideBtns, -1, -2);
        addCardView(guide);

        // Catalog header
        TextView hdr = label(t("Downloadable Open-Weight Models", "डाउनलोड करने योग्य मॉडल"), 14, true);
        hdr.setPadding(dp(4), dp(8), dp(4), dp(6));
        body.addView(hdr);

        for (LocalModelManager.DownloadableModel m : LocalModelManager.CATALOG) {
            boolean done = manager.isDownloaded(m);
            boolean fits = device.safeModelRamBudgetMb >= m.minRamBudgetMb && manager.freeStorageMb() >= (m.sizeMb + 300);
            long partial = manager.partialBytes(m);
            boolean active = activeCancels.containsKey(m.id);

            LinearLayout c = card();
            TextView badge = label(
                (done ? t("INSTALLED  ·  ", "इंस्टॉल्ड  ·  ") : (fits ? t("FITS YOUR PHONE  ·  ", "आपके फ़ोन के लिए सही  ·  ") : t("MAY BE HEAVY  ·  ", "भारी हो सकता है  ·  "))) +
                m.sizeMb + " MB  ·  " + m.license, 11, true);
            badge.setTextColor(done ? 0xff10b981 : (fits ? Theme.BRAND_CYAN : Theme.BRAND_ORANGE));
            c.addView(badge);

            c.addView(label(m.name, 16, true));
            TextView desc = label(m.description(hindi), 13, false);
            desc.setTextColor(theme.textMuted);
            desc.setPadding(0, dp(2), 0, dp(6));
            c.addView(desc);

            String status = liveStatus.get(m.id);
            if (status != null) {
                TextView st = label(status, 12, true);
                st.setTextColor(Theme.BRAND_ORANGE);
                st.setPadding(0, 0, 0, dp(6));
                c.addView(st);
            } else if (!done && partial > 0) {
                TextView st = label(t("Paused at ", "रुका हुआ: ") + Formatter.formatShortFileSize(activity, partial), 12, false);
                st.setTextColor(Theme.BRAND_ORANGE);
                st.setPadding(0, 0, 0, dp(6));
                c.addView(st);
            }

            LinearLayout actions = new LinearLayout(activity);
            if (done) {
                Button runCmd = accentBtn(t("Copy Run Command", "चलाने की कमांड"), () -> copyTermuxCmd(m.filename));
                Button verify = outlineBtn(t("Delete", "हटाएँ"), () -> confirmDelete(m));
                actions.addView(runCmd, new LinearLayout.LayoutParams(0, dp(40), 2));
                LinearLayout.LayoutParams vlp = new LinearLayout.LayoutParams(0, dp(40), 1);
                vlp.leftMargin = dp(8);
                actions.addView(verify, vlp);
            } else if (active) {
                Button pause = outlineBtn(t("Pause Download", "रोकें"), () -> {
                    AtomicBoolean flag = activeCancels.get(m.id);
                    if (flag != null) flag.set(true);
                });
                actions.addView(pause, -1, dp(40));
            } else {
                String dlLabel = partial > 0
                    ? t("Resume Download", "जारी रखें")
                    : t("Download (", "डाउनलोड (") + m.sizeMb + " MB)";
                Button dl = accentBtn(dlLabel, () -> startDownload(m));
                actions.addView(dl, -1, dp(40));
            }
            c.addView(actions, -1, -2);
            addCardView(c);
        }
    }

    private void startDownload(LocalModelManager.DownloadableModel model) {
        new AlertDialog.Builder(activity)
            .setTitle(t("Download model?", "मॉडल डाउनलोड करें?"))
            .setMessage(model.name + "\nSize: ~" + model.sizeMb + " MB\nLicense: " + model.license +
                "\n\n" + t("Tip: Use Wi-Fi for large model files. You can pause and resume anytime.",
                           "सुझाव: बड़े मॉडल के लिए Wi-Fi का उपयोग करें। आप कभी भी रोक कर जारी रख सकते हैं।"))
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Download", "डाउनलोड"), (d, i) -> {
                AtomicBoolean cancel = new AtomicBoolean(false);
                activeCancels.put(model.id, cancel);
                liveStatus.put(model.id, t("Starting download…", "डाउनलोड शुरू हो रहा है…"));
                refresh();
                manager.download(model, cancel, new LocalModelManager.ProgressListener() {
                    @Override public void onProgress(long downloadedBytes, long totalBytes, int percent) {
                        activity.runOnUiThread(() -> {
                            liveStatus.put(model.id, percent + "%  (" +
                                Formatter.formatShortFileSize(activity, downloadedBytes) + " / " +
                                Formatter.formatShortFileSize(activity, totalBytes) + ")");
                            refresh();
                        });
                    }
                    @Override public void onComplete(File file) {
                        activity.runOnUiThread(() -> {
                            activeCancels.remove(model.id);
                            liveStatus.put(model.id, t("Ready! Saved to app storage.", "तैयार! मॉडल सहेजा गया।"));
                            Toast.makeText(activity, model.name + " ready!", Toast.LENGTH_LONG).show();
                            refresh();
                        });
                    }
                    @Override public void onError(String message) {
                        activity.runOnUiThread(() -> {
                            activeCancels.remove(model.id);
                            liveStatus.put(model.id, message);
                            refresh();
                        });
                    }
                });
            }).show();
    }

    private void confirmDelete(LocalModelManager.DownloadableModel m) {
        new AlertDialog.Builder(activity)
            .setTitle(t("Delete model?", "मॉडल हटाएँ?"))
            .setMessage(m.name + " (" + m.sizeMb + " MB)")
            .setNegativeButton(t("Cancel", "रद्द करें"), null)
            .setPositiveButton(t("Delete", "हटाएँ"), (d, i) -> {
                manager.deleteModel(m.filename);
                liveStatus.remove(m.id);
                refresh();
            }).show();
    }

    private void copyTermuxCmd(String filename) {
        String cmd = "pkg install -y llama-cpp && llama-server -m ~/" + filename +
            " --host 127.0.0.1 --port 8080 -c 2048 -t 4";
        ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("llama-server", cmd));
        }
        new AlertDialog.Builder(activity)
            .setTitle(t("Setup Command Copied", "कमांड कॉपी हो गई"))
            .setMessage(t("Paste this in Termux to run your model on localhost (no internet needed after install):\n\n",
                          "मॉडल चलाने के लिए यह कमांड Termux में पेस्ट करें:\n\n") + cmd)
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private void testAndConnect() {
        Toast.makeText(activity, t("Checking 127.0.0.1:8080…", "127.0.0.1:8080 जाँच रहे हैं…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            String result = LocalModelManager.testLocalServer("http://127.0.0.1:8080");
            boolean ok = result.startsWith("ONLINE");
            if (ok) {
                AiProvider p = new AiProvider(activity, false);
                p.setSelectedKind(AiProvider.Kind.LOCAL);
                p.setEndpoint(AiProvider.Kind.LOCAL, "http://127.0.0.1:8080/v1/chat/completions");
            }
            activity.runOnUiThread(() -> new AlertDialog.Builder(activity)
                .setTitle(ok ? t("Connected to Local AI!", "लोकल AI जुड़ गया!") : t("Local Server Not Running", "लोकल सर्वर चालू नहीं है"))
                .setMessage(ok
                    ? t("http://127.0.0.1:8080 is online and selected as your default AI provider in browserOS.",
                        "http://127.0.0.1:8080 चालू है और browserOS में सेट हो गया है।")
                    : t("Status: " + result + "\n\nStart llama-server in Termux (tap 'Copy Setup Command') or run Ollama on port 11434, then tap Connect & Test again.",
                        "स्थिति: " + result + "\n\nTermux में llama-server चालू करें और फिर जाँचें।"))
                .setPositiveButton(t("OK", "ठीक है"), null)
                .show());
        }).start();
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(theme.round(theme.surface, dp(14)));
        c.setPadding(dp(15), dp(13), dp(15), dp(13));
        return c;
    }

    private void addCardView(LinearLayout c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        body.addView(c, lp);
    }

    private Button accentBtn(String s, Runnable r) {
        Button b = btn(s, r);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(theme.brandGradient(dp(12)));
        return b;
    }

    private Button outlineBtn(String s, Runnable r) {
        Button b = btn(s, r);
        b.setTextColor(theme.text);
        b.setTextSize(13);
        b.setBackground(theme.round(theme.surfaceAlt, dp(12)));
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
