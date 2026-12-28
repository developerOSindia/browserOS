package in.devos.browser.ui;

import android.app.*;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.*;
import android.widget.*;
import in.devos.browser.agent.AgentInbox;
import java.util.*;

/**
 * Centralized Agent Inbox showing completed reports, pending approvals,
 * website changes, failed tasks, briefings, and automation notices.
 */
public final class AgentInboxScreen {
    private static final AgentInbox SHARED_INBOX = new AgentInbox();

    public static AgentInbox shared() { return SHARED_INBOX; }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Dialog dialog;
    private LinearLayout list;
    private EditText search;
    private TextView countView;

    public AgentInboxScreen(Activity activity, Theme theme, boolean hindi) {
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
        top.addView(label(t("Agent Inbox", "एजेंट इनबॉक्स"), 19, true, theme.text),
                new LinearLayout.LayoutParams(0, -2, 1));
        countView = label("", 12, true, Theme.BRAND_CYAN);
        top.addView(countView);
        root.addView(top, -1, dp(52));

        search = new EditText(activity);
        search.setHint(t("Search reports, alerts & approvals…", "रिपोर्ट व अलर्ट खोजें…"));
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.textMuted);
        search.setSingleLine(true);
        search.setPadding(dp(12), dp(8), dp(12), dp(8));
        GradientDrawable sb = new GradientDrawable();
        sb.setColor(theme.surface);
        sb.setCornerRadius(dp(10));
        search.setBackground(sb);
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        root.addView(search, new LinearLayout.LayoutParams(-1, dp(42)));

        ScrollView scroll = new ScrollView(activity);
        list = new LinearLayout(activity);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, dp(10), 0, dp(6));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        render();
        dialog.setContentView(root);
    }

    private void render() {
        list.removeAllViews();
        int unread = SHARED_INBOX.unreadCount();
        countView.setText(unread + t(" unread", " अपठित"));
        String q = search.getText() == null ? "" : search.getText().toString();
        List<AgentInbox.Item> items = SHARED_INBOX.list(null, q, false);
        if (items.isEmpty()) {
            TextView empty = label(t(
                    "Your Agent Inbox is empty.\nCompleted research reports, scheduled briefings, download notices, and pending approvals will appear here.",
                    "आपका एजेंट इनबॉक्स खाली है।\nपूर्ण शोध रिपोर्ट, अलर्ट और लंबित अनुमतियाँ यहाँ दिखाई देंगी।"),
                    13, false, theme.textMuted);
            empty.setPadding(dp(8), dp(24), dp(8), dp(24));
            list.addView(empty);
            return;
        }
        for (AgentInbox.Item it : items) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(theme.surface);
            bg.setCornerRadius(dp(10));
            card.setBackground(bg);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = dp(8);
            card.addView(label((it.read ? "" : "● ") + it.category.name() + " · " + it.title,
                    14, !it.read, it.read ? theme.textMuted : theme.text));
            if (!it.body.isEmpty()) {
                TextView body = label(it.body, 12, false, theme.textMuted);
                body.setPadding(0, dp(4), 0, dp(6));
                card.addView(body);
            }
            LinearLayout actions = new LinearLayout(activity);
            Button readBtn = smallBtn(it.read ? t("Read", "पढ़ा गया") : t("Mark Read", "पढ़ा चिह्नित करें"), () -> {
                SHARED_INBOX.markRead(it.id);
                render();
            });
            Button archBtn = smallBtn(t("Archive", "संग्रह करें"), () -> {
                SHARED_INBOX.archive(it.id);
                render();
            });
            actions.addView(readBtn);
            View gap = new View(activity);
            actions.addView(gap, new LinearLayout.LayoutParams(dp(12), 1));
            actions.addView(archBtn);
            card.addView(actions);
            list.addView(card, lp);
        }
    }

    private Button smallBtn(String text, Runnable action) {
        Button b = new Button(activity);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(12);
        b.setTextColor(Theme.BRAND_CYAN);
        b.setBackgroundColor(Color.TRANSPARENT);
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
