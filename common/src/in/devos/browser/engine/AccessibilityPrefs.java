package in.devos.browser.engine;

import java.util.Locale;

/**
 * Pure-Java accessibility, comfort, and low-bandwidth preference model.
 * Keeps clamping, validation, and export logic consistent across Views, Compose, and tests.
 */
public final class AccessibilityPrefs {
    public final int textZoomPct;
    public final boolean highContrast;
    public final boolean extraSpacing;
    public final boolean reducedMotion;
    public final int readerTheme; // 0=Paper, 1=Sepia, 2=Dark, 3=Obsidian
    public final float ttsRate;
    public final String ttsLanguage;
    public final boolean simpleMode;
    public final boolean dataSaver;
    public final String activeProfileId;

    public AccessibilityPrefs(
            int textZoomPct,
            boolean highContrast,
            boolean extraSpacing,
            boolean reducedMotion,
            int readerTheme,
            float ttsRate,
            String ttsLanguage,
            boolean simpleMode,
            boolean dataSaver,
            String activeProfileId
    ) {
        this.textZoomPct = clampTextZoom(textZoomPct);
        this.highContrast = highContrast;
        this.extraSpacing = extraSpacing;
        this.reducedMotion = reducedMotion;
        this.readerTheme = Math.max(0, Math.min(readerTheme, 3));
        this.ttsRate = clampTtsRate(ttsRate);
        this.ttsLanguage = ttsLanguage == null ? "" : ttsLanguage.trim();
        this.simpleMode = simpleMode;
        this.dataSaver = dataSaver;
        this.activeProfileId = normalizeProfileId(activeProfileId);
    }

    public static int clampTextZoom(int pct) {
        return Math.max(85, Math.min(pct, 180));
    }

    public static float clampTtsRate(float rate) {
        if (Float.isNaN(rate) || Float.isInfinite(rate)) return 1.0f;
        return Math.max(0.5f, Math.min(rate, 2.0f));
    }

    public static String normalizeProfileId(String id) {
        String low = id == null ? "" : id.trim().toLowerCase(Locale.ROOT);
        if (low.equals("work") || low.equals("research") || low.equals("study") || low.equals("family")) {
            return low;
        }
        return "personal";
    }

    public String exportSummaryText() {
        return "browserOS Preferences Export (no passwords, keys, or private history)\n"
            + "profile=" + activeProfileId + "\n"
            + "text_zoom_pct=" + textZoomPct + "\n"
            + "high_contrast=" + highContrast + "\n"
            + "extra_spacing=" + extraSpacing + "\n"
            + "reduced_motion=" + reducedMotion + "\n"
            + "reader_theme=" + readerTheme + "\n"
            + "tts_rate=" + String.format(Locale.ROOT, "%.2f", ttsRate) + "\n"
            + "tts_language=" + (ttsLanguage.isEmpty() ? "system-default" : ttsLanguage) + "\n"
            + "simple_mode=" + simpleMode + "\n"
            + "data_saver=" + dataSaver + "\n";
    }

    public static String profileDisclosure(String profileId) {
        String norm = normalizeProfileId(profileId);
        return "Profile '" + norm + "' separates bookmarks, preferences, and notes logically. "
            + "Android WebView shares cookies across non-private profiles; use Private Mode for isolated sessions.";
    }
}
