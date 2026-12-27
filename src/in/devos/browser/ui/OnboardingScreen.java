package in.devos.browser.ui;

import android.app.*;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.view.*;
import android.widget.*;

/**
 * Optional 4-step first-run onboarding guide introducing browserOS features in plain language.
 * Users can skip anytime or re-open from Help Center / Menu.
 */
public final class OnboardingScreen {
    public interface Listener {
        void onOpenLocalModels();
        void onOpenAiSettings();
    }

    private static final String PREFS = "devos_browser_prefs";
    private static final String KEY_DONE = "onboarding_done";

    public static boolean shouldShow(Context context) {
        return !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false);
    }

    public static void markDone(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, true).apply();
    }

    private final Activity activity;
    private final Theme theme;
    private final boolean hindi;
    private final Listener listener;
    private final Dialog dialog;
    private final TextView stepBadge, titleView, bodyView;
    private final Button nextBtn, altBtn;
    private int step = 0;

    public OnboardingScreen(Activity activity, Theme theme, boolean hindi, Listener listener) {
        this.activity = activity;
        this.theme = theme;
        this.hindi = hindi;
        this.listener = listener;
        this.dialog = new Dialog(activity, theme.isDark()
            ? android.R.style.Theme_Material_NoActionBar
            : android.R.style.Theme_Material_Light_NoActionBar);

        LinearLayout root = new LinearLayout(activity);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER_HORIZONTAL);
        root.setBackgroundColor(theme.bg);
        root.setPadding(dp(24), dp(24), dp(24), dp(24));

        LinearLayout top = new LinearLayout(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        stepBadge = label("", 12, true);
        stepBadge.setTextColor(Theme.BRAND_CYAN);
        top.addView(stepBadge, new LinearLayout.LayoutParams(0, -2, 1));
        Button skip = btn(t("Skip", "छोड़ें"), () -> { markDone(activity); dialog.dismiss(); });
        skip.setTextColor(theme.textMuted);
        top.addView(skip, -2, dp(42));
        root.addView(top, -1, -2);

        Space sp1 = new Space(activity);
        root.addView(sp1, new LinearLayout.LayoutParams(1, 0, 1));

        ImageView logo = new ImageView(activity);
        logo.setImageDrawable(activity.getApplicationInfo().loadIcon(activity.getPackageManager()));
        root.addView(logo, dp(88), dp(88));

        titleView = label("", 24, true);
        titleView.setGravity(Gravity.CENTER);
        titleView.setPadding(0, dp(24), 0, dp(10));
        root.addView(titleView, -1, -2);

        bodyView = label("", 15, false);
        bodyView.setGravity(Gravity.CENTER);
        bodyView.setTextColor(theme.textMuted);
        bodyView.setLineSpacing(dp(3), 1.1f);
        root.addView(bodyView, -1, -2);

        Space sp2 = new Space(activity);
        root.addView(sp2, new LinearLayout.LayoutParams(1, 0, 1));

        altBtn = btn("", this::onAlt);
        altBtn.setBackground(theme.round(theme.surface, dp(14)));
        altBtn.setTextColor(theme.text);
        altBtn.setTextSize(14);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, dp(48));
        alp.bottomMargin = dp(10);
        root.addView(altBtn, alp);

        nextBtn = btn("", this::onNext);
        nextBtn.setBackground(theme.brandGradient(dp(14)));
        nextBtn.setTextColor(Color.WHITE);
        nextBtn.setTextSize(15);
        nextBtn.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(nextBtn, -1, dp(52));

        render();
        dialog.setContentView(root);
    }

    public void show() { dialog.show(); }

    private void render() {
        stepBadge.setText(t("STEP ", "चरण ") + (step + 1) + " / 4");
        altBtn.setVisibility(step == 3 ? View.VISIBLE : View.GONE);
        if (step == 0) {
            titleView.setText(t("Welcome to browserOS", "browserOS में स्वागत है"));
            bodyView.setText(t(
                "A free, fast, privacy-first Android browser by developerOS.\n\nNo account, no subscription, and no ads — built to keep you in control.",
                "developerOS का निःशुल्क, तेज़ और सुरक्षित Android ब्राउज़र।\n\nकोई खाता नहीं, कोई विज्ञापन नहीं।"));
            nextBtn.setText(t("Next  →", "आगे  →"));
        } else if (step == 1) {
            titleView.setText(t("Block Ads & Popups", "विज्ञापन व पॉपअप रोकें"));
            bodyView.setText(t(
                "Built-in HaGeZi 100,899+ rule filter, popup & ad-redirect protection, tracking link cleaner, and isolated Private Mode with screenshot lock.",
                "100,899+ फ़िल्टर नियम, पॉपअप व रीडायरेक्ट रोकथाम, ट्रैकिंग लिंक सफ़ाई और सुरक्षित निजी मोड।"));
            nextBtn.setText(t("Next  →", "आगे  →"));
        } else if (step == 2) {
            titleView.setText(t("Video Player & Offline Files", "वीडियो प्लेयर व ऑफ़लाइन फ़ाइलें"));
            bodyView.setText(t(
                "Tap '▶ Player' over web videos for swipe brightness/volume, speed, captions, zoom, and resumable offline saving with folders.",
                "वेब वीडियो पर '▶ प्लेयर' दबाएँ — जेस्चर, गति, उपशीर्षक और ऑफ़लाइन डाउनलोड।"));
            nextBtn.setText(t("Next  →", "आगे  →"));
        } else {
            titleView.setText(t("Choose Your AI Setup", "अपना AI सेटअप चुनें"));
            bodyView.setText(t(
                "You can run an offline AI model like Qwen2.5 0.5B on your phone, connect your own API key (Grok, Gemini, OpenAI, Claude), or just browse without AI.",
                "आप फ़ोन पर Qwen2.5 0.5B मॉडल चला सकते हैं, अपनी API कुंजी जोड़ सकते हैं, या बिना AI के ब्राउज़ कर सकते हैं।"));
            altBtn.setText(t("Download Offline AI Model (Qwen)", "ऑफ़लाइन AI मॉडल डाउनलोड करें"));
            nextBtn.setText(t("Start Browsing  →", "ब्राउज़िंग शुरू करें  →"));
        }
    }

    private void onNext() {
        if (step < 3) {
            step++;
            render();
        } else {
            markDone(activity);
            dialog.dismiss();
        }
    }

    private void onAlt() {
        markDone(activity);
        dialog.dismiss();
        if (listener != null) listener.onOpenLocalModels();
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
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setOnClickListener(v -> r.run());
        return b;
    }

    private String t(String en, String hi) { return hindi ? hi : en; }
    private int dp(int n) { return Math.round(n * activity.getResources().getDisplayMetrics().density); }
}
