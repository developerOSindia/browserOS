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
    public final int homeTopPrivate;

    private Theme(int mode, int accentIdx) {
        this.mode = mode;
        this.accent = ACCENT_COLORS[Math.max(0, Math.min(ACCENT_COLORS.length - 1, accentIdx))];
        if (mode == MODE_AMOLED) {
            bg = BRAND_BLACK;
            surface = BRAND_GRAPHITE;
            surfaceAlt = 0xff242424;
            text = BRAND_WHITE;
            textMuted = 0xffa6a6a6;
            border = 0xff2c2c2c;
            homeTop = 0xff1f0b0b;
            homeTopPrivate = 0xff061a20;
        } else if (mode == MODE_DARK) {
            bg = 0xff121212;
            surface = BRAND_GRAPHITE;
            surfaceAlt = 0xff272727;
            text = BRAND_WHITE;
            textMuted = 0xffb0b0b0;
            border = 0xff333333;
            homeTop = 0xff2a110d;
            homeTopPrivate = 0xff08222a;
        } else {
            bg = 0xfff6f6f7;
            surface = BRAND_WHITE;
            surfaceAlt = 0xffefefef;
            text = BRAND_GRAPHITE;
            textMuted = 0xff5f6368;
            border = 0xffe0e0e0;
            homeTop = 0xffffe8e0;
            homeTopPrivate = 0xffe0f7fb;
        }
    }

    public boolean isDark() {
        return mode != MODE_LIGHT;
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
        return new Theme(prefs.getInt(KEY_MODE, MODE_LIGHT), prefs.getInt(KEY_ACCENT, 0));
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
