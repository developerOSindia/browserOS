package in.devos.browser.ui;

import android.app.*;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import in.devos.browser.ai.*;
import java.util.*;

/**
 * Redesigned Local AI Models manager:
 * - True background downloads via ModelDownloadService (keep going when minimized/closed)
 * - Live per-card horizontal progress bar, speed, Pause/Resume, and "Download All"
 * - Single-click "Use Model" (activates model, sets LOCAL provider, copies command, opens chat if online)
 * - Light, Dark, and AMOLED developerOS design tokens
 */
public final class LocalModelsScreen {
    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Runnable onOpenChat;
    private final LocalModelManager manager;
    private final DeviceCapabilityManager.Profile device;
    private final Dialog dialog;
    private final LinearLayout body;
    private final TextView ramChip, diskChip, activeChip, bgBanner;
    private final Button downloadAllBtn;
    private Map<String, ModelDownloadService.Status> liveStates = new LinkedHashMap<>();
    private int filterMode = 0; // 0=All, 1=Ready, 2=Fast, 3=Balanced, 4=Code/Reason

    private final ModelDownloadService.Listener serviceListener;

    public LocalModelsScreen(Activity activity, Theme theme, boolean hindi) {
        this(activity, theme, hindi, null);
    }

    public LocalModelsScreen(Activity activity, Theme theme, boolean hindi, Runnable onOpenChat) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.onOpenChat = onOpenChat;
        this.manager = new LocalModelManager(activity);
        this.device = DeviceCapabilityManager.inspect(activity);
        this.dialog = new Dialog(activity, theme.isDark()
                ? android.R.style.Theme_Material_NoActionBar
                : android.R.style.Theme_Material_Light_NoActionBar);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackground(SpatialEffects.ambientBackdrop(theme.bg, theme.isDark(), false));
        root.setPadding(dp(14), dp(8), dp(14), dp(10));

        // Compact honest header
        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.addView(iconBtn("‹", dialog::dismiss), dp(44), dp(44));
        LinearLayout titleWrap = new LinearLayout(activity);
        titleWrap.setOrientation(LinearLayout.VERTICAL);
        titleWrap.addView(label(t("Local AI Models", "लोकल AI मॉडल"), 19, true, theme.text));
        TextView sub = label(t("Offline on-device · Background downloads", "ऑफ़लाइन · बैकग्राउंड डाउनलोड"), 11, false, theme.textMuted);
        sub.setSingleLine();
        titleWrap.addView(sub);
        top.addView(titleWrap, new LinearLayout.LayoutParams(0, -2, 1));
        downloadAllBtn = ghostPill(t("Download All", "सभी डाउनलोड"), this::downloadAllMissing);
        top.addView(downloadAllBtn, new LinearLayout.LayoutParams(-2, dp(36)));
        root.addView(top, -1, dp(56));

        // Compact 3-chip device stats row
        LinearLayout stats = new LinearLayout(activity);
        stats.setPadding(0, dp(6), 0, dp(8));
        ramChip = statChip(t("RAM", "RAM"), "—", Theme.BRAND_CYAN);
        diskChip = statChip(t("FREE", "खाली"), "—", Theme.BRAND_ORANGE);
        activeChip = statChip(t("ACTIVE", "सक्रिय"), "—", 0xff10b981);
        stats.addView(wrapChip(ramChip, t("Free RAM", "खाली RAM")), new LinearLayout.LayoutParams(0, -2, 1));
        stats.addView(spacer(8));
        stats.addView(wrapChip(diskChip, t("Storage", "स्टोरेज")), new LinearLayout.LayoutParams(0, -2, 1));
        stats.addView(spacer(8));
        stats.addView(wrapChip(activeChip, t("Active", "सक्रिय")), new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(stats, -1, -2);

        // Live background download status banner (shown only when active)
        bgBanner = label("", 12, true, Color.WHITE);
        bgBanner.setGravity(Gravity.CENTER_VERTICAL);
        bgBanner.setPadding(dp(12), dp(8), dp(12), dp(8));
        bgBanner.setBackground(theme.round(0xff0f3d2e, dp(10)));
        bgBanner.setVisibility(View.GONE);
        LinearLayout.LayoutParams bblp = new LinearLayout.LayoutParams(-1, -2);
        bblp.bottomMargin = dp(8);
        root.addView(bgBanner, bblp);

        ScrollView scroll = new ScrollView(activity);
        body = new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(2), 0, dp(12));
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        dialog.setContentView(root);
        this.serviceListener = snap -> {
            this.liveStates = snap;
            if (dialog.isShowing()) refresh();
        };
        dialog.setOnDismissListener(d -> ModelDownloadService.removeListener(serviceListener));
    }

    public void show() {
        dialog.show();
        ModelDownloadService.addListener(serviceListener);
        refresh();
    }

    private void refresh() {
        ramChip.setText(device.availRamMb + " MB");
        diskChip.setText(manager.freeStorageMb() + " MB");
        LocalModelManager.DownloadableModel activeModel = manager.getActiveModel();
        activeChip.setText(activeModel == null ? t("None", "कोई नहीं") : shortName(activeModel.name));

        int activeDownloads = ModelDownloadService.activeCount();
        if (activeDownloads > 0) {
            bgBanner.setVisibility(View.VISIBLE);
            bgBanner.setText(t("⬇ " + activeDownloads + " download(s) running in background — safe to minimize browserOS",
                    "⬇ " + activeDownloads + " डाउनलोड बैकग्राउंड में चल रहे हैं — ऐप बंद होने पर भी जारी रहेंगे"));
            downloadAllBtn.setText(t("Pause All", "सभी रोकें"));
            downloadAllBtn.setOnClickListener(v -> ModelDownloadService.pauseAll(activity));
        } else {
            bgBanner.setVisibility(View.GONE);
            downloadAllBtn.setText(t("Download All", "सभी डाउनलोड"));
            downloadAllBtn.setOnClickListener(v -> downloadAllMissing());
        }

        body.removeAllViews();

        // Active model quick-launch card
        if (activeModel != null) {
            LinearLayout activeCard = card(0xff0b2920, 0xff10b981);
            activeCard.addView(label(t("READY TO USE · ACTIVE MODEL", "उपयोग के लिए तैयार"), 10, true, 0xff6ee7b7));
            LinearLayout aRow = new LinearLayout(activity);
            aRow.setGravity(Gravity.CENTER_VERTICAL);
            aRow.setPadding(0, dp(4), 0, 0);
            TextView aName = label(activeModel.name, 15, true, Color.WHITE);
            aRow.addView(aName, new LinearLayout.LayoutParams(0, -2, 1));
            Button useNow = pill(t("▶ Use Now", "▶ खोलें"), 0xff10b981, Color.BLACK, () -> useModelOneClick(activeModel));
            aRow.addView(useNow, new LinearLayout.LayoutParams(-2, dp(36)));
            activeCard.addView(aRow);
            addCard(activeCard);
        }

        // Filter chips bar
        HorizontalScrollView filterScroll = new HorizontalScrollView(activity);
        filterScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout filterRow = new LinearLayout(activity);
        filterRow.setPadding(0, dp(2), 0, dp(10));
        String[] filters = {
            t("All (" + LocalModelManager.CATALOG.size() + ")", "सभी (" + LocalModelManager.CATALOG.size() + ")"),
            t("Ready / Saved", "तैयार / सहेजे"),
            t("Fast <1GB", "तेज़ <1GB"),
            t("Balanced", "संतुलित"),
            t("Code / Reason", "कोड / तर्क")
        };
        for (int i = 0; i < filters.length; i++) {
            final int idx = i;
            boolean sel = filterMode == idx;
            TextView chip = new TextView(activity);
            chip.setText(filters[i]);
            chip.setTextSize(12);
            chip.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            chip.setTextColor(sel ? Color.WHITE : theme.textMuted);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setBackground(sel
                ? theme.brandGradient(DesignTokens.dp(activity, DesignTokens.RADIUS_PILL))
                : SpatialEffects.glassCard(theme.surface, theme.border, DesignTokens.dp(activity, DesignTokens.RADIUS_PILL), dp(1)));
            chip.setOnClickListener(v -> { filterMode = idx; refresh(); });
            LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(-2, -2);
            flp.rightMargin = dp(8);
            filterRow.addView(chip, flp);
        }
        filterScroll.addView(filterRow);
        body.addView(filterScroll);

        // Filtered model cards
        int shown = 0;
        for (LocalModelManager.DownloadableModel m : LocalModelManager.CATALOG) {
            if (!matchesFilter(m)) continue;
            addModelCard(m, activeModel != null && activeModel.id.equals(m.id));
            shown++;
        }
        if (shown == 0) {
            LinearLayout empty = DesignTokens.glassSection(activity, theme, DesignTokens.RADIUS_LG);
            TextView et = label(t("No models in this filter yet.", "इस फ़िल्टर में अभी कोई मॉडल नहीं है।"), 14, true, theme.text);
            et.setGravity(Gravity.CENTER);
            empty.addView(et);
            TextView es = label(t("Tap 'All' to browse and download offline GGUF models.", "ऑफ़लाइन मॉडल देखने के लिए 'सभी' दबाएँ।"), 12, false, theme.textMuted);
            es.setGravity(Gravity.CENTER);
            es.setPadding(0, dp(4), 0, 0);
            empty.addView(es);
            addCard(empty);
        }

        // Honest footer explaining plug-and-play + optional external server
        TextView foot = label(t(
                "Plug & Play: Tap '▶ Use Model' after downloading to load the GGUF directly inside browserOS (zero Termux, zero server, works in airplane mode). Powered by embedded llama.cpp (Apache-2.0, ARM64).",
                "प्लग एंड प्ले: डाउनलोड के बाद '▶ मॉडल उपयोग करें' दबाएँ — मॉडल सीधे ऐप में लोड होगा (बिना Termux या सर्वर के, एयरप्लेन मोड में भी चलेगा)।"),
                11, false, theme.textMuted);
        foot.setPadding(dp(4), dp(6), dp(4), dp(6));
        body.addView(foot);

        Button extSrv = ghostPill(t("Optional: Connect External Ollama / Termux Server", "वैकल्पिक: Ollama / Termux सर्वर जोड़ें"), () -> {
            String cmd = copyTermuxCmdSilent("qwen2.5-0.5b-instruct-q4_k_m.gguf");
            new AlertDialog.Builder(activity)
                .setTitle(t("External Server (Optional)", "बाहरी सर्वर (वैकल्पिक)"))
                .setMessage(t("You only need this if you prefer running models outside browserOS.\nCommand copied:\n\n",
                    "यदि आप बाहर सर्वर चलाना चाहें तो यह कमांड कॉपी हो गई है:\n\n") + cmd)
                .setPositiveButton(t("OK", "ठीक है"), null)
                .show();
        });
        body.addView(extSrv, -1, dp(38));
    }

    private boolean matchesFilter(LocalModelManager.DownloadableModel m) {
        if (filterMode == 1) return manager.isDownloaded(m) || manager.partialBytes(m) > 0;
        if (filterMode == 2) return m.sizeMb < 1000;
        if (filterMode == 3) return m.sizeMb >= 1000 && m.sizeMb <= 1700;
        if (filterMode == 4) {
            return m.id.contains("coder") || m.id.contains("deepseek")
                || m.id.contains("phi") || m.id.contains("3b");
        }
        return true;
    }

    private void addModelCard(LocalModelManager.DownloadableModel m, boolean isActive) {
        boolean done = manager.isDownloaded(m);
        boolean fits = device.availRamMb >= (m.sizeMb + 400L) && manager.freeStorageMb() >= (m.sizeMb + 250L);
        long partial = manager.partialBytes(m);
        ModelDownloadService.Status st = liveStates.get(m.id);
        boolean running = st != null && (st.state == ModelDownloadService.State.DOWNLOADING || st.state == ModelDownloadService.State.QUEUED);

        int stroke = isActive ? 0xaa10b981 : (running ? 0xaaFF914D : (theme.isDark() ? 0x1affffff : 0x14000000));
        LinearLayout c = card(theme.isDark() ? 0xff141822 : theme.surface, stroke);

        // Clean single-line badge row (Obsidian Calm 80/15/5)
        LinearLayout badgeRow = new LinearLayout(activity);
        badgeRow.setGravity(Gravity.CENTER_VERTICAL);
        String badgeText;
        int badgeColor;
        if (isActive) {
            badgeText = t("ACTIVE", "सक्रिय");
            badgeColor = 0xff10b981;
        } else if (done) {
            badgeText = t("READY", "तैयार");
            badgeColor = 0xff10b981;
        } else if (st != null && st.state == ModelDownloadService.State.DOWNLOADING) {
            badgeText = t("DOWNLOADING · ", "डाउनलोड · ") + st.percent + "%";
            badgeColor = Theme.BRAND_ORANGE;
        } else if (st != null && st.state == ModelDownloadService.State.QUEUED) {
            badgeText = t("QUEUED", "कतार में");
            badgeColor = Theme.BRAND_CYAN;
        } else if (partial > 0) {
            badgeText = t("PAUSED", "रुका हुआ");
            badgeColor = Theme.BRAND_ORANGE;
        } else if (m.sizeMb <= 500) {
            badgeText = t("LIGHT · FAST", "हल्का · तेज़");
            badgeColor = 0xff10b981;
        } else if (m.sizeMb <= 1200) {
            badgeText = t("BALANCED", "संतुलित");
            badgeColor = Theme.BRAND_CYAN;
        } else if (m.sizeMb <= 1800) {
            badgeText = t("PRO", "प्रो");
            badgeColor = Theme.BRAND_ORANGE;
        } else {
            badgeText = t("FLAGSHIP", "फ़्लैगशिप");
            badgeColor = 0xffa78bfa;
        }
        badgeRow.addView(chipBadge(badgeText, badgeColor));
        View fill = new View(activity);
        badgeRow.addView(fill, new LinearLayout.LayoutParams(0, 1, 1));
        badgeRow.addView(label(m.sizeMb + " MB" + (fits ? "" : " · Low RAM"), 11, false, fits ? theme.textMuted : Theme.BRAND_ORANGE));
        c.addView(badgeRow);

        TextView name = label(m.name, 15, true, theme.text);
        name.setPadding(0, dp(8), 0, 0);
        c.addView(name);
        TextView desc = label(m.description(hindi), 12, false, theme.textMuted);
        desc.setPadding(0, dp(3), 0, dp(4));
        c.addView(desc);
        TextView meta = label(m.license + " · Needs ~" + m.minRamBudgetMb + " MB RAM", 11, false, theme.isDark() ? 0xff7c879e : 0xff64748b);
        meta.setPadding(0, 0, 0, dp(10));
        c.addView(meta);

        // Live horizontal progress bar when downloading, queued, or partially downloaded
        if (!done && (running || partial > 0)) {
            int pct = running ? st.percent : (int) Math.min(99, (partial * 100L) / Math.max(1L, m.sizeMb * 1024L * 1024L));
            ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(100);
            bar.setProgress(pct);
            bar.setProgressTintList(ColorStateList.valueOf(running ? Theme.BRAND_ORANGE : Theme.BRAND_CYAN));
            bar.setProgressBackgroundTintList(ColorStateList.valueOf(theme.surfaceAlt));
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, dp(6));
            blp.bottomMargin = dp(4);
            c.addView(bar, blp);

            String detail;
            if (st != null && st.state == ModelDownloadService.State.DOWNLOADING) {
                detail = Formatter.formatShortFileSize(activity, st.downloadedBytes) + " / "
                        + Formatter.formatShortFileSize(activity, st.totalBytes)
                        + (st.bytesPerSec > 0 ? " · " + Formatter.formatShortFileSize(activity, st.bytesPerSec) + "/s" : "");
            } else if (st != null && st.state == ModelDownloadService.State.QUEUED) {
                detail = t("Waiting in background queue…", "बैकग्राउंड कतार में…");
            } else {
                detail = t("Saved ", "सहेजा गया: ") + Formatter.formatShortFileSize(activity, partial) + " / ~" + m.sizeMb + " MB";
            }
            TextView dt = label(detail, 11, false, theme.textMuted);
            dt.setPadding(0, 0, 0, dp(8));
            c.addView(dt);
        } else if (st != null && st.state == ModelDownloadService.State.ERROR && !st.message.isEmpty()) {
            TextView err = label("⚠ " + st.message, 11, false, Theme.BRAND_RED);
            err.setPadding(0, 0, 0, dp(8));
            c.addView(err);
        }

        // Action row
        LinearLayout actions = new LinearLayout(activity);
        if (done) {
            Button useBtn = isActive
                    ? pill(t("✓ Active · Open Chat", "✓ सक्रिय · चैट खोलें"), 0xff10b981, Color.BLACK, () -> useModelOneClick(m))
                    : accentPill(t("▶ Use Model", "▶ मॉडल उपयोग करें"), () -> useModelOneClick(m));
            Button delBtn = ghostPill(t("Delete", "हटाएँ"), () -> confirmDelete(m));
            actions.addView(useBtn, new LinearLayout.LayoutParams(0, dp(42), 2.3f));
            actions.addView(spacer(8));
            actions.addView(delBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        } else if (running) {
            Button pauseBtn = ghostPill(t("Pause", "रोकें"), () -> ModelDownloadService.pause(activity, m.id));
            actions.addView(pauseBtn, -1, dp(40));
        } else if (partial > 0) {
            Button resumeBtn = accentPill(t("▶ Resume in Background", "▶ बैकग्राउंड में जारी रखें"), () -> startSingle(m));
            Button clearBtn = ghostPill(t("Clear", "हटाएँ"), () -> confirmDelete(m));
            actions.addView(resumeBtn, new LinearLayout.LayoutParams(0, dp(42), 2.3f));
            actions.addView(spacer(8));
            actions.addView(clearBtn, new LinearLayout.LayoutParams(0, dp(42), 1f));
        } else {
            Button dlBtn = pill(
                t("⬇ Download (" + m.sizeMb + " MB)", "⬇ डाउनलोड (" + m.sizeMb + " MB)"),
                theme.isDark() ? 0xff232836 : 0xffeef2f6,
                theme.text,
                () -> startSingle(m));
            actions.addView(dlBtn, -1, dp(42));
        }
        c.addView(actions, -1, -2);
        SpatialEffects.attach3DTilt(c, 3.0f);
        addCard(c);
    }

    private void requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33
                && activity.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 4202);
        }
    }

    private void startSingle(LocalModelManager.DownloadableModel m) {
        requestNotifPermissionIfNeeded();
        ModelDownloadService.enqueue(activity, m.id);
        Toast.makeText(activity, t("Downloading in background: ", "बैकग्राउंड डाउनलोड शुरू: ") + m.name, Toast.LENGTH_SHORT).show();
    }

    private void downloadAllMissing() {
        requestNotifPermissionIfNeeded();
        ArrayList<String> ids = new ArrayList<>();
        for (LocalModelManager.DownloadableModel m : LocalModelManager.CATALOG) {
            if (!manager.isDownloaded(m)) ids.add(m.id);
        }
        if (ids.isEmpty()) {
            Toast.makeText(activity, t("All models are already downloaded!", "सभी मॉडल पहले से डाउनलोड हैं!"), Toast.LENGTH_SHORT).show();
            return;
        }
        ModelDownloadService.enqueueAll(activity, ids);
        Toast.makeText(activity, t("Queued " + ids.size() + " model(s) in background", ids.size() + " मॉडल कतार में जोड़े गए"), Toast.LENGTH_SHORT).show();
    }

    /** Plug-and-play activation: loads GGUF directly in-process via EmbeddedLlamaRuntime and opens AI Chat immediately! */
    private void useModelOneClick(LocalModelManager.DownloadableModel model) {
        final java.io.File modelFile = manager.fileFor(model.filename);
        if (!modelFile.isFile()) {
            Toast.makeText(activity, t("Download the model first.", "पहले मॉडल डाउनलोड करें।"), Toast.LENGTH_SHORT).show();
            return;
        }
        manager.setActiveModelId(model.id);
        AiProvider p = new AiProvider(activity, false);
        p.setSelectedKind(AiProvider.Kind.LOCAL);
        p.setEndpoint(AiProvider.Kind.LOCAL, "embedded://" + model.id);
        p.setModel(AiProvider.Kind.LOCAL, model.name);
        refresh();

        if (EmbeddedLlamaRuntime.get().isModelLoaded()
                && modelFile.getAbsolutePath().equals(EmbeddedLlamaRuntime.get().loadedModelPath())) {
            Toast.makeText(activity, t("Ready! Opening AI Chat…", "तैयार! चैट खुल रही है…"), Toast.LENGTH_SHORT).show();
            dialog.dismiss();
            if (onOpenChat != null) onOpenChat.run();
            return;
        }

        ProgressDialog loading = new ProgressDialog(activity);
        loading.setCancelable(false);
        loading.setMessage(t("Loading " + shortName(model.name) + " into memory…\nNo Termux or server needed.",
                shortName(model.name) + " मेमोरी में लोड हो रहा है…"));
        loading.show();

        new Thread(() -> {
            int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() - 1));
            int ctxSize = device.availRamMb >= 2400 ? 2048 : 1024;
            boolean ok = EmbeddedLlamaRuntime.get().loadModel(
                    new NativeInferenceRuntime.ModelConfig(modelFile.getAbsolutePath(), ctxSize, threads, false));
            activity.runOnUiThread(() -> {
                try { if (loading.isShowing()) loading.dismiss(); } catch (Exception ignored) {}
                if (ok) {
                    Toast.makeText(activity, t("● " + shortName(model.name) + " Ready Offline!",
                            "● " + shortName(model.name) + " ऑफ़लाइन तैयार!"), Toast.LENGTH_SHORT).show();
                    dialog.dismiss();
                    if (onOpenChat != null) onOpenChat.run();
                } else {
                    new AlertDialog.Builder(activity)
                            .setTitle(t("Could Not Load Model", "मॉडल लोड नहीं हो सका"))
                            .setMessage(t("Free RAM may be too low for " + model.name + " (" + device.availRamMb
                                    + " MB free). Try closing background apps or picking SmolLM2 360M (270 MB).",
                                    model.name + " के लिए RAM कम है। SmolLM2 360M आज़माएँ।"))
                            .setPositiveButton(t("OK", "ठीक है"), null)
                            .show();
                }
            });
        }).start();
    }

    private void showReadyDialog(LocalModelManager.DownloadableModel model, String cmd) {
        Intent termux = activity.getPackageManager().getLaunchIntentForPackage("com.termux");
        AlertDialog.Builder b = new AlertDialog.Builder(activity)
                .setTitle(t("Model Selected · Start Local Engine", "मॉडल चुना गया · सर्वर चालू करें"))
                .setMessage(t(
                        model.name + " is now active in browserOS.\n\n"
                                + "Start command (already copied!):\n" + cmd
                                + "\n\nPaste in Termux to run completely offline, then tap 'Check & Open Chat'. "
                                + "(Built-in in-process llama.cpp requires Android NDK, not bundled in this APK.)",
                        model.name + " अब सक्रिय है।\n\nकमांड कॉपी हो गई है:\n" + cmd
                                + "\n\nTermux में चलाएँ और फिर 'जाँचें व चैट खोलें' दबाएँ।"))
                .setNegativeButton(t("Close", "बंद करें"), null)
                .setPositiveButton(t("Check & Open Chat", "जाँचें व चैट खोलें"), (d, i) -> useModelOneClick(model));
        if (termux != null) {
            b.setNeutralButton(t("Open Termux", "Termux खोलें"), (d, i) -> activity.startActivity(termux));
        } else {
            b.setNeutralButton(t("Copy Again", "फिर कॉपी"), (d, i) -> {
                copyTermuxCmdSilent(model.filename);
                Toast.makeText(activity, t("Command copied", "कमांड कॉपी हुई"), Toast.LENGTH_SHORT).show();
            });
        }
        b.show();
    }

    private String copyTermuxCmdSilent(String filename) {
        String cmd = "pkg install -y llama-cpp && llama-server -m ~/" + filename
                + " --host 127.0.0.1 --port 8080 -c 2048 -t 4";
        ClipboardManager cm = activity.getSystemService(ClipboardManager.class);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("llama-server", cmd));
        return cmd;
    }

    private void confirmDelete(LocalModelManager.DownloadableModel m) {
        new AlertDialog.Builder(activity)
                .setTitle(t("Delete model?", "मॉडल हटाएँ?"))
                .setMessage(m.name + " (" + m.sizeMb + " MB)")
                .setNegativeButton(t("Cancel", "रद्द करें"), null)
                .setPositiveButton(t("Delete", "हटाएँ"), (d, i) -> {
                    ModelDownloadService.pause(activity, m.id);
                    if (m.id.equals(manager.getActiveModelId())) manager.setActiveModelId("");
                    manager.deleteModel(m.filename);
                    refresh();
                }).show();
    }

    private static String shortName(String full) {
        int p = full.indexOf(" Instruct");
        return p > 0 ? full.substring(0, p) : full;
    }

    private LinearLayout wrapChip(TextView value, String caption) {
        LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER);
        box.setBackground(theme.round(theme.surface, dp(12)));
        box.setPadding(dp(8), dp(8), dp(8), dp(8));
        box.addView(value);
        box.addView(label(caption, 10, false, theme.textMuted));
        return box;
    }

    private TextView statChip(String unused, String val, int color) {
        TextView tv = label(val, 13, true, color);
        tv.setSingleLine();
        tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
        return tv;
    }

    private TextView chipBadge(String text, int color) {
        TextView b = label(text, 10, true, color);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor((color & 0x00ffffff) | 0x22000000);
        gd.setCornerRadius(dp(8));
        b.setBackground(gd);
        b.setPadding(dp(8), dp(3), dp(8), dp(3));
        return b;
    }

    private LinearLayout card(int bgColor, int strokeColor) {
        LinearLayout c = new LinearLayout(activity);
        c.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(bgColor);
        gd.setCornerRadius(dp(14));
        gd.setStroke(dp(1), strokeColor);
        c.setBackground(gd);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        return c;
    }

    private void addCard(LinearLayout c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        body.addView(c, lp);
    }

    private Button accentPill(String text, Runnable r) {
        Button b = rawBtn(text, r);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(theme.brandGradient(dp(12)));
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    private Button pill(String text, int bg, int fg, Runnable r) {
        Button b = rawBtn(text, r);
        b.setTextColor(fg);
        b.setTextSize(12);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(theme.round(bg, dp(12)));
        b.setPadding(dp(12), 0, dp(12), 0);
        return b;
    }

    private Button ghostPill(String text, Runnable r) {
        Button b = rawBtn(text, r);
        b.setTextColor(theme.text);
        b.setTextSize(12);
        b.setBackground(theme.round(theme.surfaceAlt, dp(12)));
        b.setPadding(dp(10), 0, dp(10), 0);
        return b;
    }

    private Button iconBtn(String text, Runnable r) {
        Button b = rawBtn(text, r);
        b.setTextSize(22);
        b.setTextColor(theme.text);
        b.setBackgroundColor(Color.TRANSPARENT);
        return b;
    }

    private Button rawBtn(String text, Runnable r) {
        Button b = new Button(activity);
        b.setText(text);
        b.setAllCaps(false);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private View spacer(int widthDp) {
        View v = new View(activity);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(widthDp), 1));
        return v;
    }

    private TextView label(String s, int sp, boolean bold, int color) {
        TextView v = new TextView(activity);
        v.setText(s);
        v.setTextSize(sp);
        v.setTextColor(color);
        if (bold) v.setTypeface(Typeface.DEFAULT_BOLD);
        return v;
    }

    private String t(String en, String hi) { return hindi ? hi : en; }
    private int dp(int n) { return Math.round(n * activity.getResources().getDisplayMetrics().density); }
}
