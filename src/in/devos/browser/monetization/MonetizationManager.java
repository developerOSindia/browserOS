package in.devos.browser.monetization;

import android.content.Context;
import in.devos.browser.BuildConfig;

/**
 * DevOS is 100% free, local-first, with zero mandatory accounts, subscriptions, or ads.
 * This class preserves a clean flavor boundary and ensures private browsing is always ad-free.
 */
public final class MonetizationManager {
    public static String flavor() {
        return BuildConfig.FLAVOR;
    }

    public static boolean isFoss() {
        return "foss".equals(BuildConfig.FLAVOR);
    }

    public static boolean isPro(Context context) {
        // All core features are free in every build.
        return true;
    }

    public static boolean adsEnabledInSurface(Context context, boolean isPrivateSession) {
        // Advertising SDKs are not bundled and ads are disabled by default.
        return false;
    }

    public static String statusSummary(Context context, boolean hindi) {
        return hindi
            ? "100% निःशुल्क · लोकल-फ़र्स्ट · कोई विज्ञापन या सदस्यता नहीं (" + BuildConfig.FLAVOR + ")"
            : "100% Free · Local-first · No ads or subscriptions (" + BuildConfig.FLAVOR + ")";
    }
}
