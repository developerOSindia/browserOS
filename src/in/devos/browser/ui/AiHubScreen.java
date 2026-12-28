package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;
import in.devos.browser.agent.SkillRegistry;
import in.devos.browser.ai.*;
import in.devos.browser.monetization.MonetizationManager;

/**
 * Unified AI Workspace Hub covering Agent, Knowledge, Device Capabilities,
 * Local Model Catalog, Skills, MCP Servers info, and Support DevOS (free/open-source).
 */
public final class AiHubScreen {
    public interface Listener {
        void onOpenAgent();
        void onOpenKnowledge();
        void onOpenClassicChat();
        void onOpenSettings();
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final boolean guest;
    private final Listener listener;
    private final Dialog dialog;

    public AiHubScreen(Activity activity, Theme theme, boolean hindi, Listener listener) {
        this(activity, theme, hindi, false, listener);
    }

    public AiHubScreen(Activity activity, Theme theme, boolean hindi, boolean guest, Listener listener) {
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
        top.addView(label(t("browserOS AI", "browserOS AI"), 19, true),
            new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        addCard(list, t("Run AI on Phone (Qwen / Llama)", "फ़ोन पर AI चलाएँ (Qwen / Llama)"),
            t("Download quantized GGUF models, manage storage, and connect localhost server", "मॉडल डाउनलोड करें और ऑफ़लाइन सेटअप करें"),
            () -> activity.startActivity(in.devos.browser.ui.compose.ComposeHostActivity.modelsIntent(activity, hindi, guest)));
        addCard(list, t("Autonomous Agent", "स्वायत्त एजेंट"),
            t("Research, summarize, and run permission-checked browser tasks", "अनुमति-आधारित शोध और ब्राउज़र कार्य"),
            () -> { dialog.dismiss(); listener.onOpenAgent(); });
        addCard(list, t("AI Chat (Classic)", "AI चैट"),
            t("Quick offline page search or BYOK chat", "त्वरित ऑफ़लाइन खोज या अपनी कुंजी से चैट"),
            () -> { dialog.dismiss(); listener.onOpenClassicChat(); });
        addCard(list, t("External Tools (MCP Servers)", "बाहरी टूल्स (MCP सर्वर)"),
            t("Connect opt-in remote HTTPS tool servers & inspect discovered tools", "ऑप्ट-इन HTTPS MCP सर्वर जोड़ें और जाँचें"),
            () -> new McpScreen(activity, theme, hindi, guest).show());
        addCard(list, t("Automation Studio", "ऑटोमेशन स्टूडियो"),
            t("Declarative workflows with dry-run & approval gates (no scripts)", "ड्राई-रन व अनुमति वाले वर्कफ़्लो"),
            () -> new WorkflowStudioScreen(activity, theme, hindi).show());
        addCard(list, t("Agent Inbox", "एजेंट इनबॉक्स"),
            t("Reports, briefings, alerts & pending approvals", "रिपोर्ट, अलर्ट व लंबित अनुमतियाँ"),
            () -> activity.startActivity(in.devos.browser.ui.compose.ComposeHostActivity.inboxIntent(activity, hindi)));
        addCard(list, t("Devices, Sync & Profiles", "डिवाइस, सिंक व प्रोफ़ाइल"),
            t("browserOS Drop rules, WebDAV sync policy, Mesh & profile isolation", "ड्रॉप, सिंक नीति व प्रोफ़ाइल विवरण"),
            () -> new ConnectivityScreen(activity, theme, hindi).show());
        addCard(list, t("Knowledge Library", "नॉलेज लाइब्रेरी"),
            t("Search saved articles, notes, and cited reports (SQLite FTS4)", "सहेजे लेख, नोट्स और रिपोर्ट खोजें"),
            () -> { dialog.dismiss(); listener.onOpenKnowledge(); });
        addCard(list, t("browserOS Pulse", "browserOS पल्स"),
            t("Live RAM, storage, battery, thermal status, and model tier", "RAM, स्टोरेज, बैटरी और मॉडल सिफारिश"),
            this::showDeviceInfo);
        addCard(list, t("Local Models Catalog", "स्थानीय मॉडल सूची"),
            t("Quantized Gemma, Qwen, Llama, SmolLM & Phi compatibility", "मॉडल RAM/स्टोरेज अनुकूलता"),
            this::showModels);
        addCard(list, t("Skills (11 built-in)", "कौशल (11 बिल्ट-इन)"),
            t("Declarative workflows with explicit tool allowlists", "सुरक्षित उपकरण अनुमतियों वाले कौशल"),
            this::showSkills);
        addCard(list, t("Providers & Settings", "प्रदाता व सेटिंग्स"),
            t("xAI Grok, Gemini, OpenAI, Claude, Groq, Ollama, LM Studio", "अपनी कुंजी (Keystore एन्क्रिप्टेड)"),
            () -> { dialog.dismiss(); listener.onOpenSettings(); });
        addCard(list, t("browserOS Studio (8 agents)", "browserOS स्टूडियो"),
            t("Research, Study, Shopping, Coding, News, Translation, Files & Productivity", "विशेषज्ञ एजेंट प्रोफ़ाइल"),
            this::showAgentStudio);
        addCard(list, t("browserOS Lab (experimental)", "browserOS लैब"),
            t("Experimental feature flags (all off by default)", "प्रयोगात्मक सुविधाएँ"),
            this::showLab);
        addCard(list, t("Developer Tools", "डेवलपर टूल्स"),
            t("Offline JSON formatter, SHA-256, Base64, Regex tester", "ऑफ़लाइन डेवलपर उपयोगिताएँ"),
            () -> activity.startActivity(in.devos.browser.ui.compose.ComposeHostActivity.devToolsIntent(activity, hindi)));
        addCard(list, t("Resource Manager", "रिसोर्स मैनेजर"),
            t("Eco / Balanced / Turbo budgets with mandatory safety caps", "बैटरी व तापमान सुरक्षा"),
            this::showResourceBudgets);
        addCard(list, t("Support browserOS", "browserOS का समर्थन करें"),
            MonetizationManager.statusSummary(activity, hindi),
            this::showSupport);

        dialog.setContentView(root);
    }

    public void show() { dialog.show(); }

    private void showDeviceInfo() {
        DeviceCapabilityManager.Profile p = DeviceCapabilityManager.inspect(activity);
        new AlertDialog.Builder(activity)
            .setTitle(t("Device AI Capability", "डिवाइस AI क्षमता"))
            .setMessage(p.summaryText(hindi))
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private void showModels() {
        activity.startActivity(in.devos.browser.ui.compose.ComposeHostActivity.modelsIntent(activity, hindi, guest));
    }

    private void showSkills() {
        SkillRegistry reg = new SkillRegistry();
        StringBuilder sb = new StringBuilder();
        for (SkillRegistry.Skill s : reg.all()) {
            sb.append("• ").append(s.name).append(": ").append(s.description)
                .append("\n  [").append(String.join(", ", s.allowedTools)).append("]\n\n");
        }
        new AlertDialog.Builder(activity)
            .setTitle(t("Built-in Declarative Skills", "बिल्ट-इन कौशल"))
            .setMessage(sb.toString().trim())
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private void showAgentStudio() {
        in.devos.browser.agent.AgentStudio studio = new in.devos.browser.agent.AgentStudio();
        StringBuilder sb = new StringBuilder();
        for (in.devos.browser.agent.AgentStudio.Profile p : studio.all()) {
            sb.append("• ").append(p.name).append(" (max ").append(p.maxSteps).append(" steps)\n")
                .append("  ").append(p.role).append("\n")
                .append("  Tools: ").append(String.join(", ", p.allowedTools)).append("\n\n");
        }
        new AlertDialog.Builder(activity)
            .setTitle(t("browserOS Agent Studio", "browserOS एजेंट स्टूडियो"))
            .setMessage(sb.toString().trim())
            .setPositiveButton(t("Open Agent", "एजेंट खोलें"), (d, i) -> {
                dialog.dismiss();
                listener.onOpenAgent();
            })
            .setNegativeButton(t("Close", "बंद करें"), null)
            .show();
    }

    private void showResourceBudgets() {
        DeviceCapabilityManager.Profile p = DeviceCapabilityManager.inspect(activity);
        StringBuilder sb = new StringBuilder();
        for (ResourceManager.Mode m : ResourceManager.Mode.values()) {
            ResourceManager.Budget b = ResourceManager.computeBudget(
                m, p.safeModelRamBudgetMb, p.cpuCores, p.batteryPct, p.charging,
                p.isThermallyThrottled(), p.lowMemory);
            sb.append("• ").append(m.label(hindi)).append(": ")
                .append("ctx ").append(b.maxContextTokens)
                .append(", threads ").append(b.maxThreads)
                .append(", steps ").append(b.maxAgentSteps)
                .append(b.allowInference ? "" : " [PAUSED]")
                .append("\n  ").append(b.reason).append("\n\n");
        }
        new AlertDialog.Builder(activity)
            .setTitle(t("Resource Budgets", "रिसोर्स बजट"))
            .setMessage(sb.toString().trim())
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private void showLab() {
        String[] keys = {
            LabFlags.FLAG_LOCAL_SERVER, LabFlags.FLAG_DEVICE_MESH,
            LabFlags.FLAG_MULTIMODAL, LabFlags.FLAG_OFFLINE_ZIM, LabFlags.FLAG_FLOW_BUILDER
        };
        String[] names = {
            t("Local AI Server (experimental)", "स्थानीय AI सर्वर"),
            t("Device Mesh / Bridge (experimental)", "डिवाइस मेश / ब्रिज"),
            t("Multimodal / Voice / OCR (experimental)", "मल्टीमॉडल / वॉइस / OCR"),
            t("Offline Archive / ZIM (experimental)", "ऑफ़लाइन आर्काइव / ZIM"),
            t("Flow Workflow Builder (experimental)", "फ़्लो वर्कफ़्लो बिल्डर")
        };
        boolean[] checked = new boolean[keys.length];
        for (int i = 0; i < keys.length; i++) checked[i] = LabFlags.isEnabled(activity, keys[i]);
        new AlertDialog.Builder(activity)
            .setTitle(t("browserOS Lab", "browserOS लैब"))
            .setMultiChoiceItems(names, checked, (d, i, on) -> LabFlags.toggle(activity, keys[i]))
            .setPositiveButton(t("Done", "हो गया"), null)
            .show();
    }

    private void showSupport() {
        new AlertDialog.Builder(activity)
            .setTitle(t("Support browserOS", "browserOS का समर्थन करें"))
            .setMessage(t(
                "browserOS (by developerOS) is 100% free, local-first, and privacy-respecting.\n\n" +
                "• No mandatory accounts\n• No subscriptions or paywalls\n• No hidden tracking or ads\n• Bring your own AI keys or local server",
                "browserOS (developerOS) 100% निःशुल्क और लोकल-फ़र्स्ट है।\n\n• कोई अनिवार्य खाता नहीं\n• कोई विज्ञापन या ट्रैकिंग नहीं\n• अपनी AI कुंजी या स्थानीय सर्वर का उपयोग करें"))
            .setPositiveButton(t("OK", "ठीक है"), null)
            .show();
    }

    private void addCard(LinearLayout parent, String title, String subtitle, Runnable action) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(theme.round(theme.surface, dp(14)));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.addView(label(title, 16, true));
        TextView sub = label(subtitle, 13, false);
        sub.setTextColor(theme.textMuted);
        sub.setPadding(0, dp(3), 0, 0);
        card.addView(sub);
        card.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        parent.addView(card, lp);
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
