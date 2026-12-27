package in.devos.browser.monetization;

import android.content.Context;
import android.content.SharedPreferences;
import in.devos.browser.BuildConfig;

/**
 * Privacy-first monetization & entitlement boundary.
 * - FOSS flavor never includes advertising SDKs or proprietary billing code.
 * - Private browsing never displays sponsored content or initializes ad SDKs.
 * - Production ads/billing remain disabled until explicit consent & valid credentials exist.
 */
public final class MonetizationManager {
    private static final String PREFS = "devos_entitlements";

    public static String flavor() {
        return BuildConfig.FLAVOR;
    }

    public static boolean isFoss() {
        return "foss".equals(BuildConfig.FLAVOR);
    }

    public static boolean isPro(Context context) {
        if ("pro".equals(BuildConfig.FLAVOR)) return true;
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("mock_pro", false);
    }

    public static boolean adsEnabledInSurface(Context context, boolean isPrivateSession) {
        if (isFoss() || isPrivateSession || isPro(context)) return false;
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return prefs.getBoolean("ad_consent", false) && prefs.getBoolean("sponsored_home_enabled", false);
    }

    public static String statusSummary(Context context, boolean hindi) {
        if (isFoss()) {
            return hindi ? "FOSS संस्करण · कोई विज्ञापन या बिलिंग नहीं" : "FOSS build · No ads or billing SDKs";
        }
        if (isPro(context)) {
            return hindi ? "DevOS Pro · विज्ञापन-मुक्त" : "DevOS Pro · Ad-free";
        }
        return hindi ? "निःशुल्क · विज्ञापन बंद (कॉन्फ़िगर नहीं)" : "Standard · Ads disabled (unconfigured)";
    }
}
