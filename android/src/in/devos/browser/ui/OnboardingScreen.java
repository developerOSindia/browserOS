package in.devos.browser.ui;

import android.content.Context;

/**
 * Onboarding state helpers for OnboardingComposeScreen.
 */
public final class OnboardingScreen {
    private static final String PREFS = "devos_browser_prefs";
    private static final String KEY_DONE = "onboarding_done";

    public static boolean shouldShow(Context context) {
        return !context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false);
    }

    public static void markDone(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_DONE, true).apply();
    }

    private OnboardingScreen() {}
}
