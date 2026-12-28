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
                "Build declarative workflows with triggers, bounded retries, dry-run validation, and approval checkpoints. Arbitrary scripts are blocked. Respects Android background scheduling limits.",
                "ट्रिगर, सीमित रीट्राई, ड्राई-रन व अनुमति जाँच वाले सुरक्षित वर्कफ़्लो। स्क्रिप्ट निष्पादन अवरुद्ध है।"),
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
        Button dryBtn = pill(t("Dry Run", "ड्राई रन"), Theme.BRAND_ORANGE, () -> showTrace(wf, true));
        Button runBtn = pill(t("Run Now", "अभी चलाएँ"), Theme.BRAND_RED, () -> runAndPostToInbox(wf));
        row.addView(dryBtn, new LinearLayout.LayoutParams(0, dp(38), 1));
        View sp = new View(activity);
        row.addView(sp, new LinearLayout.LayoutParams(dp(8), 1));
        row.addView(runBtn, new LinearLayout.LayoutParams(0, dp(38), 1));
        card.addView(row);

        parent.addView(card, lp);
    }

    private void runAndPostToInbox(WorkflowEngine.Workflow wf) {
        WorkflowEngine.RunResult res = engine.run(wf, false, false, (s, vars) -> "ok:" + s.action.name());
        StringBuilder sb = new StringBuilder();
        sb.append(res.message).append('\n');
        for (String line : res.trace) sb.append("• ").append(line).append('\n');
        in.devos.browser.agent.AgentInbox.Category cat = res.pausedForApproval
                ? in.devos.browser.agent.AgentInbox.Category.PENDING_APPROVAL
                : (res.ok ? in.devos.browser.agent.AgentInbox.Category.AUTOMATION
                          : in.devos.browser.agent.AgentInbox.Category.FAILED_TASK);
        AgentInboxScreen.shared().add(cat, wf.name, sb.toString().trim(), "", System.currentTimeMillis());
        new AlertDialog.Builder(activity)
                .setTitle(wf.name + " → " + t("Agent Inbox", "एजेंट इनबॉक्स"))
                .setMessage(sb.toString().trim())
                .setNegativeButton(t("Close", "बंद करें"), null)
                .setPositiveButton(t("Open Inbox", "इनबॉक्स खोलें"), (d, i) ->
                        new AgentInboxScreen(activity, theme, hindi).show())
                .show();
    }

    private void showTrace(WorkflowEngine.Workflow wf, boolean dryRun) {
        WorkflowEngine.RunResult res = engine.run(wf, dryRun, false, (s, vars) -> "simulated:" + s.action.name());
        StringBuilder sb = new StringBuilder();
        sb.append(res.message).append("\n\n");
        for (String line : res.trace) sb.append("• ").append(line).append('\n');
        new AlertDialog.Builder(activity)
                .setTitle(wf.name + (dryRun ? " (Dry Run)" : " (Approval Gate)"))
                .setMessage(sb.toString().trim())
                .setPositiveButton(t("OK", "ठीक है"), null)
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
