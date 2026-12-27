package in.devos.browser.ui;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/**
 * Lightweight native theme palette supporting Light, Dark, and AMOLED Black modes
 * plus selectable accent colors.
 */
public final class Theme {
    public static final int MODE_LIGHT = 0;
    public static final int MODE_DARK = 1;
    public static final int MODE_AMOLED = 2;

    public static final int[] ACCENT_COLORS = {
        0xffe9550b, // DevOS Orange
        0xff176cd9, // Ocean Blue
        0xff006b51, // Emerald Green
        0xff7046be  // Royal Purple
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
            bg = 0xff000000;
            surface = 0xff0f1218;
            surfaceAlt = 0xff181e29;
            text = 0xfff5f7fa;
            textMuted = 0xff9aa5b5;
            border = 0xff232a36;
            homeTop = 0xff120c08;
            homeTopPrivate = 0xff0d0f1d;
        } else if (mode == MODE_DARK) {
            bg = 0xff0f141e;
            surface = 0xff182030;
            surfaceAlt = 0xff222c40;
            text = 0xfff1f5f9;
            textMuted = 0xff94a3b8;
            border = 0xff2c3850;
            homeTop = 0xff1e1612;
            homeTopPrivate = 0xff15182e;
        } else {
            bg = 0xfff6f8fb;
            surface = Color.WHITE;
            surfaceAlt = 0xfff1f4f8;
            text = 0xff11244a;
            textMuted = 0xff606b7c;
            border = 0xffe2e8f0;
            homeTop = 0xffffdfc6;
            homeTopPrivate = 0xffe4e5ff;
        }
    }

    public boolean isDark() {
        return mode != MODE_LIGHT;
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
