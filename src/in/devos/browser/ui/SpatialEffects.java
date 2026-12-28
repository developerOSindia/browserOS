package in.devos.browser.ui;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * GPU-accelerated Apple Liquid Glass & spatial spring design helpers.
 * Runs purely on RenderNode transforms (zero layout shifts, 60/120fps on Android 10+).
 * Respects system Reduce Motion via ValueAnimator.areAnimatorsEnabled().
 */
public final class SpatialEffects {
    private static final OvershootInterpolator SPRING = new OvershootInterpolator(1.35f);
    private static final OvershootInterpolator FLUID_SPRING = new OvershootInterpolator(0.95f);
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(2.2f);

    private SpatialEffects() {}

    /** Tactile Apple spring press + optional subtle haptic tick. */
    public static void attachSpringTap(View v, boolean haptic) {
        if (v == null) return;
        v.setOnTouchListener((view, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                if (haptic) view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                if (ValueAnimator.areAnimatorsEnabled()) {
                    view.animate().scaleX(0.90f).scaleY(0.90f).setDuration(95).setInterpolator(EASE_OUT).start();
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    view.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(SPRING).start();
                } else {
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                }
            }
            return false;
        });
    }

    /** Staggered iOS-style entrance animation (fade + subtle float + scale). */
    public static void staggerEntrance(View v, int index) {
        if (v == null || !ValueAnimator.areAnimatorsEnabled()) return;
        float density = v.getResources().getDisplayMetrics().density;
        int capped = Math.min(index, 7);
        v.setAlpha(0f);
        v.setTranslationY(18f * density);
        v.setScaleX(0.965f);
        v.setScaleY(0.965f);
        v.animate()
            .alpha(1f)
            .translationY(0f)
            .scaleX(1f)
            .scaleY(1f)
            .setStartDelay(capped * 36L)
            .setDuration(320)
            .setInterpolator(FLUID_SPRING)
            .start();
    }

    /** Smoothly slides an indicator pill horizontally to targetX using Apple spring curve. */
    public static void glidePill(View pill, float targetX) {
        if (pill == null) return;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            pill.setTranslationX(targetX);
            return;
        }
        pill.animate()
            .translationX(targetX)
            .setDuration(280)
            .setInterpolator(FLUID_SPRING)
            .start();
    }

    /**
     * Attaches a tactile touch-reactive 3D perspective tilt + subtle scale spring + micro-haptic.
     * Always returns false so normal click listeners fire reliably.
     */
    public static void attach3DTilt(View v, float maxTiltDeg) {
        if (v == null) return;
        float density = v.getResources().getDisplayMetrics().density;
        v.setCameraDistance(5200f * density);
        v.setOnTouchListener((view, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    float w = Math.max(1f, view.getWidth());
                    float h = Math.max(1f, view.getHeight());
                    float nx = Math.max(-1f, Math.min(1f, (ev.getX() / w) * 2f - 1f));
                    float ny = Math.max(-1f, Math.min(1f, (ev.getY() / h) * 2f - 1f));
                    view.setRotationY(nx * maxTiltDeg);
                    view.setRotationX(-ny * maxTiltDeg);
                }
                if (action == MotionEvent.ACTION_DOWN) {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        view.animate().scaleX(0.955f).scaleY(0.955f).translationZ(10f * density)
                            .setDuration(90).setInterpolator(EASE_OUT).start();
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (ValueAnimator.areAnimatorsEnabled()) {
                    AnimatorSet reset = new AnimatorSet();
                    reset.playTogether(
                        ObjectAnimator.ofFloat(view, View.ROTATION_X, view.getRotationX(), 0f),
                        ObjectAnimator.ofFloat(view, View.ROTATION_Y, view.getRotationY(), 0f),
                        ObjectAnimator.ofFloat(view, View.SCALE_X, view.getScaleX(), 1f),
                        ObjectAnimator.ofFloat(view, View.SCALE_Y, view.getScaleY(), 1f),
                        ObjectAnimator.ofFloat(view, View.TRANSLATION_Z, view.getTranslationZ(), 0f)
                    );
                    reset.setDuration(260);
                    reset.setInterpolator(SPRING);
                    reset.start();
                } else {
                    view.setRotationX(0f);
                    view.setRotationY(0f);
                    view.setScaleX(1f);
                    view.setScaleY(1f);
                    view.setTranslationZ(0f);
                }
            }
            return false;
        });
    }

    /** Translucent Liquid Glass surface with subtle top specular inner highlight & crisp border. */
    public static Drawable glassCard(int fillColor, int borderColor, float radiusPx, int strokePx) {
        GradientDrawable base = new GradientDrawable();
        base.setColor(fillColor);
        base.setCornerRadius(radiusPx);
        base.setStroke(strokePx, borderColor);

        boolean darkFill = Color.luminance(fillColor | 0xFF000000) < 0.5;
        GradientDrawable specular = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            darkFill
                ? new int[]{0x1DFFFFFF, 0x05FFFFFF, 0x00000000}
                : new int[]{0x99FFFFFF, 0x18FFFFFF, 0x00FFFFFF}
        );
        specular.setCornerRadius(radiusPx);

        LayerDrawable layers = new LayerDrawable(new Drawable[]{base, specular});
        layers.setLayerInset(1, strokePx, strokePx, strokePx, strokePx);
        return layers;
    }

    /** Backward-compatible helper when a GradientDrawable type is required explicitly. */
    public static GradientDrawable glassShape(int fillColor, int borderColor, float radiusPx, int strokePx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fillColor);
        d.setCornerRadius(radiusPx);
        d.setStroke(strokePx, borderColor);
        return d;
    }

    /**
     * Deep obsidian/frosted spatial backdrop with soft ambient radial glow orbs
     * (Signal Red, Flame Orange, Electric Cyan) giving layered 3D depth.
     */
    public static Drawable ambientBackdrop(int baseColor, boolean isDark, boolean isPrivate) {
        return new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                float w = b.width();
                float h = b.height();
                if (w <= 0 || h <= 0) return;

                canvas.drawColor(baseColor);

                int c1 = isPrivate
                    ? (isDark ? 0x3800CBE5 : 0x2200CBE5)
                    : (isDark ? 0x35FF3030 : 0x1BFF3030);
                int c2 = isPrivate
                    ? (isDark ? 0x243B82F6 : 0x183B82F6)
                    : (isDark ? 0x2AFF914D : 0x16FF914D);
                int c3 = isDark ? 0x2200CBE5 : 0x1400CBE5;

                drawOrb(canvas, w * 0.16f, h * 0.08f, Math.max(w, h) * 0.50f, c1);
                drawOrb(canvas, w * 0.90f, h * 0.18f, Math.max(w, h) * 0.44f, c2);
                drawOrb(canvas, w * 0.50f, h * 0.86f, Math.max(w, h) * 0.52f, c3);
            }

            private void drawOrb(Canvas canvas, float cx, float cy, float radius, int color) {
                Shader shader = new RadialGradient(
                    cx, cy, Math.max(1f, radius),
                    new int[]{color, 0x00000000},
                    new float[]{0f, 1f},
                    Shader.TileMode.CLAMP);
                paint.setShader(shader);
                canvas.drawCircle(cx, cy, radius, paint);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }
}
