package in.devos.browser.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/**
 * browserOS (developerOS) Design System.
 * Brand palette:
 *   Pure Black    #000000
 *   Graphite      #1B1B1B
 *   Signal Red    #FF3030
 *   Flame Orange  #FF914D
 *   Pure White    #FFFFFF
 *   Electric Cyan #00CBE5
 */
public final class Theme {
    public static final int BRAND_BLACK = 0xff000000;
    public static final int BRAND_GRAPHITE = 0xff1b1b1b;
    public static final int BRAND_RED = 0xffff3030;
    public static final int BRAND_ORANGE = 0xffff914d;
    public static final int BRAND_WHITE = 0xffffffff;
    public static final int BRAND_CYAN = 0xff00cbe5;

    public static final int MODE_LIGHT = 0;
    public static final int MODE_DARK = 1;
    public static final int MODE_AMOLED = 2;

    public static final int[] ACCENT_COLORS = {
        BRAND_RED,    // Signal Red (developerOS primary)
        BRAND_ORANGE, // Flame Orange
        BRAND_CYAN,   // Electric Cyan
        0xff006b51    // Privacy Green
    };

    private static final String PREFS = "devos_ui_prefs";
    private static final String KEY_MODE = "theme_mode";
    private static final String KEY_ACCENT = "accent_idx";

    public final int mode;
    public final int accent;
    public final int bg;
    public final int surface;
    public final int surfaceAlt;
    public final int text;
    public final int textMuted;
    public final int border;
    public final int homeTop;

    private Theme(int mode, int accentIdx) {
        this.mode = mode;
        this.accent = ACCENT_COLORS[Math.max(0, Math.min(ACCENT_COLORS.length - 1, accentIdx))];
        if (mode == MODE_AMOLED) {
            bg = 0xff05060a;
            surface = 0xcc161922;
            surfaceAlt = 0xdc1f2432;
            text = BRAND_WHITE;
            textMuted = 0xff9aa4b8;
            border = 0x33ffffff;
            homeTop = 0xff1f0b0b;
        } else if (mode == MODE_DARK) {
            bg = 0xff0d111a;
            surface = 0xd8181d29;
            surfaceAlt = 0xe622293a;
            text = BRAND_WHITE;
            textMuted = 0xffa6b0c3;
            border = 0x2effffff;
            homeTop = 0xff2a110d;
        } else {
            bg = 0xfff2f4f8;
            surface = 0xe8ffffff;
            surfaceAlt = 0xfff0f2f7;
            text = 0xff141720;
            textMuted = 0xff5a6275;
            border = 0x1a000000;
            homeTop = 0xffffe8e0;
        }
    }

    public boolean isDark() {
        return mode != MODE_LIGHT;
    }

    public int adaptiveColor(int color) {
        if (isDark()) return color;
        if (color == BRAND_CYAN) return 0xff006e7f;
        if (color == BRAND_ORANGE) return 0xffb84a00;
        if (color == 0xff10b981) return 0xff046c4e;
        return color;
    }

    public int dialogTheme() {
        return isDark()
            ? android.R.style.Theme_DeviceDefault_Dialog_Alert
            : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert;
    }

    public GradientDrawable brandGradient(float radiusPx) {
        GradientDrawable d = new GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            new int[]{BRAND_RED, BRAND_ORANGE});
        d.setCornerRadius(radiusPx);
        return d;
    }

    public static Theme load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return new Theme(prefs.getInt(KEY_MODE, MODE_AMOLED), prefs.getInt(KEY_ACCENT, 0));
    }

    private static android.graphics.Typeface cachedFontRegular;
    private static android.graphics.Typeface cachedFontBold;

    public static android.graphics.Typeface font(Context context, boolean bold) {
        try {
            if (bold && cachedFontBold != null) return cachedFontBold;
            if (!bold && cachedFontRegular != null) return cachedFontRegular;
            android.graphics.Typeface base = context.getResources().getFont(in.devos.browser.R.font.jakarta_family);
            android.graphics.Typeface tf = android.graphics.Typeface.create(base, bold ? 700 : 450, false);
            if (tf != null) {
                if (bold) cachedFontBold = tf;
                else cachedFontRegular = tf;
                return tf;
            }
        } catch (Throwable ignored) {}
        return bold ? android.graphics.Typeface.DEFAULT_BOLD : android.graphics.Typeface.DEFAULT;
    }

    public static void save(Context context, int mode, int accentIdx) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MODE, mode)
            .putInt(KEY_ACCENT, accentIdx)
            .apply();
    }

    public static int getAccentIndex(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_ACCENT, 0);
    }

    public GradientDrawable round(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }
}
