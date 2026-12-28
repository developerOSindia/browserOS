package in.devos.browser.ui;

import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Material Design 3 + shadcn-inspired design tokens and lightweight component
 * builders for browserOS (zero extra runtime dependencies, 48dp+ touch targets,
 * consistent 4dp grid spacing, and GPU-friendly elevation/ripples).
 */
public final class DesignTokens {
    // 4dp spacing scale (Material 3 / Tailwind-style)
    public static final int SPACE_XS = 4;
    public static final int SPACE_SM = 8;
    public static final int SPACE_MD = 12;
    public static final int SPACE_LG = 16;
    public static final int SPACE_XL = 24;
    public static final int SPACE_2XL = 32;

    // Corner radius scale
    public static final float RADIUS_SM = 8f;
    public static final float RADIUS_MD = 12f;
    public static final float RADIUS_LG = 16f;
    public static final float RADIUS_XL = 22f;
    public static final float RADIUS_PILL = 999f;

    // Accessible minimum touch target
    public static final int MIN_TOUCH_DP = 48;

    private DesignTokens() {}

    public static int dp(Context ctx, float value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, ctx.getResources().getDisplayMetrics()));
    }

    /** Translucent glassmorphic surface with native ripple feedback. */
    public static RippleDrawable interactiveCard(
            Context ctx, int fillColor, int borderColor, int rippleColor, float radiusDp) {
        GradientDrawable content = SpatialEffects.glassCard(
            fillColor, borderColor, dp(ctx, radiusDp), Math.max(1, dp(ctx, 0.75f)));
        return new RippleDrawable(ColorStateList.valueOf(rippleColor), content, content);
    }

    /** Compact status pill badge (e.g. LIVE, BETA, ALPHA, ON-DEVICE). */
    public static TextView pillBadge(Context ctx, String label, int bgColor, int fgColor) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(fgColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        tv.setLetterSpacing(0.06f);
        tv.setAllCaps(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(dp(ctx, 7), dp(ctx, 2), dp(ctx, 7), dp(ctx, 2));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(bgColor);
        bg.setCornerRadius(dp(ctx, RADIUS_PILL));
        tv.setBackground(bg);
        return tv;
    }

    /** Primary CTA button with developerOS red-to-orange gradient and ripple. */
    public static TextView primaryButton(Context ctx, Theme theme, String label) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(Theme.BRAND_WHITE);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(ctx, MIN_TOUCH_DP));
        btn.setPadding(dp(ctx, SPACE_LG), dp(ctx, SPACE_MD), dp(ctx, SPACE_LG), dp(ctx, SPACE_MD));
        GradientDrawable grad = theme.brandGradient(dp(ctx, RADIUS_MD));
        btn.setBackground(new RippleDrawable(ColorStateList.valueOf(0x44ffffff), grad, grad));
        SpatialEffects.attach3DTilt(btn, 4.5f);
        return btn;
    }

    /** Subtle outlined secondary button with 48dp minimum touch height. */
    public static TextView secondaryButton(Context ctx, Theme theme, String label) {
        TextView btn = new TextView(ctx);
        btn.setText(label);
        btn.setTextColor(theme.text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setGravity(Gravity.CENTER);
        btn.setMinHeight(dp(ctx, MIN_TOUCH_DP));
        btn.setPadding(dp(ctx, SPACE_LG), dp(ctx, SPACE_SM), dp(ctx, SPACE_LG), dp(ctx, SPACE_SM));
        btn.setBackground(interactiveCard(
            ctx, theme.surface, theme.border, theme.isDark() ? 0x26ffffff : 0x18000000, RADIUS_MD));
        return btn;
    }

    /** Creates a clean vertical card container using M3 spacing tokens. */
    public static LinearLayout glassSection(Context ctx, Theme theme, float radiusDp) {
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(ctx, SPACE_LG), dp(ctx, SPACE_LG), dp(ctx, SPACE_LG), dp(ctx, SPACE_LG));
        box.setBackground(SpatialEffects.glassCard(
            theme.surface, theme.border, dp(ctx, radiusDp), Math.max(1, dp(ctx, 0.75f))));
        return box;
    }

    /** Ensures any view meets the accessible 48dp minimum tap target. */
    public static void ensureTouchTarget(Context ctx, View view) {
        int min = dp(ctx, MIN_TOUCH_DP);
        view.setMinimumWidth(min);
        view.setMinimumHeight(min);
    }
}
