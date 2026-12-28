package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.*;
import android.widget.*;
import in.devos.browser.automation.WorkflowEngine;
import java.util.*;

/**
 * Interactive declarative Workflow Studio allowing users to inspect templates,
 * validate steps via dry-run, and test approval gates without executing arbitrary scripts.
 */
public final class WorkflowStudioScreen {
    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final WorkflowEngine engine = new WorkflowEngine();
    private final Dialog dialog;

    public WorkflowStudioScreen(Activity activity, Theme theme, boolean hindi) {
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
        top.addView(label(t("Automation Studio", "ऑटोमेशन स्टूडियो"), 19, true, theme.text),
                new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(top, -1, dp(52));

        TextView intro = label(t(
                "Inspect declarative workflow templates with dry-run simulation and approval checkpoints. Live background workflow execution is not connected yet; no fake actions run.",
                "ड्राई-रन सिमुलेशन व अनुमति जाँच वाले वर्कफ़्लो टेम्पलेट। लाइव पृष्ठभूमि निष्पादन अभी उपलब्ध नहीं है।"),
                12, false, theme.textMuted);
        intro.setPadding(dp(4), 0, dp(4), dp(10));
        root.addView(intro);

        ScrollView scroll = new ScrollView(activity);
        LinearLayout list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        for (WorkflowEngine.Workflow wf : WorkflowEngine.builtInTemplates()) {
            addWorkflowCard(list, wf);
        }

        TextView note = label(t(
                "Note: Background execution uses Android scheduling limits (JobScheduler/OS windows) rather than continuous 24/7 polling.",
                "नोट: पृष्ठभूमि कार्य Android शेड्यूलिंग सीमाओं के अधीन चलते हैं।"),
                11, false, theme.textMuted);
        note.setPadding(dp(4), dp(12), dp(4), dp(4));
        list.addView(note);

        dialog.setContentView(root);
    }

    private void addWorkflowCard(LinearLayout parent, WorkflowEngine.Workflow wf) {
        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(theme.surface);
        bg.setCornerRadius(dp(12));
        card.setBackground(bg);

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(10);
        card.addView(label(wf.name, 15, true, theme.text));
        card.addView(label(t("Trigger: ", "ट्रिगर: ") + wf.trigger.name() + " · " + wf.steps.size()
                + t(" steps · max interval ", " चरण · अंतराल ") + wf.intervalMinutes + "m", 12, false, Theme.BRAND_CYAN));

        StringBuilder stepsText = new StringBuilder();
        for (int i = 0; i < wf.steps.size(); i++) {
            WorkflowEngine.Step s = wf.steps.get(i);
            stepsText.append(i + 1).append(". ").append(s.action.name())
                    .append(s.requiresApproval ? " [approval]" : "")
                    .append(": ").append(s.target);
            if (i + 1 < wf.steps.size()) stepsText.append('\n');
        }
        TextView body = label(stepsText.toString(), 12, false, theme.textMuted);
        body.setPadding(0, dp(6), 0, dp(8));
        card.addView(body);

        LinearLayout row = new LinearLayout(activity);
        Button dryBtn = pill(t("Simulate (Dry Run)", "सिमुलेट (ड्राई रन)"), Theme.BRAND_ORANGE, () -> runAndPostToInbox(wf, true));
        Button runBtn = pill(t("Run Live", "लाइव चलाएँ"), Theme.BRAND_RED, () -> runAndPostToInbox(wf, false));
        row.addView(dryBtn, new LinearLayout.LayoutParams(0, dp(38), 1));
        View sp = new View(activity);
        row.addView(sp, new LinearLayout.LayoutParams(dp(8), 1));
        row.addView(runBtn, new LinearLayout.LayoutParams(0, dp(38), 1));
        card.addView(row);

        parent.addView(card, lp);
    }

    private void runAndPostToInbox(WorkflowEngine.Workflow wf, boolean dryRun) {
        // Honest execution boundary: no placeholder executor. Dry-run simulates; live returns UNSUPPORTED.
        WorkflowEngine.RunResult res = engine.run(wf, dryRun, false, null);
        StringBuilder sb = new StringBuilder();
        sb.append(res.status.name()).append(": ").append(res.message).append('\n');
        for (String line : res.trace) sb.append("• ").append(line).append('\n');
        in.devos.browser.agent.AgentInbox.Category cat;
        if (res.status == WorkflowEngine.RunResult.Status.PENDING_APPROVAL) {
            cat = in.devos.browser.agent.AgentInbox.Category.PENDING_APPROVAL;
        } else if (res.status == WorkflowEngine.RunResult.Status.SIMULATED) {
            cat = in.devos.browser.agent.AgentInbox.Category.WORKFLOW_SIMULATION;
        } else if (res.status == WorkflowEngine.RunResult.Status.UNSUPPORTED) {
            cat = in.devos.browser.agent.AgentInbox.Category.UNSUPPORTED_TASK;
        } else if (res.status == WorkflowEngine.RunResult.Status.EXECUTED) {
            cat = in.devos.browser.agent.AgentInbox.Category.AUTOMATION;
        } else {
            cat = in.devos.browser.agent.AgentInbox.Category.FAILED_TASK;
        }
        AgentInboxScreen.shared().add(cat, wf.name + " [" + res.status.name() + "]",
                sb.toString().trim(), "", System.currentTimeMillis());
        new AlertDialog.Builder(activity)
                .setTitle(wf.name + " → " + res.status.name())
                .setMessage(sb.toString().trim())
                .setNegativeButton(t("Close", "बंद करें"), null)
                .setPositiveButton(t("Open Inbox", "इनबॉक्स खोलें"), (d, i) ->
                        activity.startActivity(in.devos.browser.ui.compose.ComposeHostActivity.inboxIntent(activity, hindi)))
                .show();
    }

    private Button pill(String text, int color, Runnable action) {
        Button b = new Button(activity);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(13);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(9));
        b.setBackground(bg);
        b.setOnClickListener(v -> action.run());
        return b;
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
