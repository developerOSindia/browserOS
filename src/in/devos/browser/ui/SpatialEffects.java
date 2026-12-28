package in.devos.browser.ui;

import android.animation.AnimatorSet;
import android.animation.ObjectAnimator;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/**
 * GPU-accelerated spatial 3D / glassmorphic design helpers inspired by modern
 * Comet, Brave Nightly, and Arc interfaces. Runs purely on RenderNode transforms
 * (zero layout shifts, 60fps+ on Android 10+).
 */
public final class SpatialEffects {
    private static final OvershootInterpolator SPRING = new OvershootInterpolator(1.6f);

    private SpatialEffects() {}

    /**
     * Attaches a tactile touch-reactive 3D perspective tilt + subtle scale spring.
     * Always returns false so normal click listeners fire reliably.
     */
    public static void attach3DTilt(View v, float maxTiltDeg) {
        if (v == null) return;
        float density = v.getResources().getDisplayMetrics().density;
        v.setCameraDistance(5200f * density);
        v.setOnTouchListener((view, ev) -> {
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                float w = Math.max(1f, view.getWidth());
                float h = Math.max(1f, view.getHeight());
                float nx = Math.max(-1f, Math.min(1f, (ev.getX() / w) * 2f - 1f));
                float ny = Math.max(-1f, Math.min(1f, (ev.getY() / h) * 2f - 1f));
                view.setRotationY(nx * maxTiltDeg);
                view.setRotationX(-ny * maxTiltDeg);
                if (action == MotionEvent.ACTION_DOWN) {
                    view.animate().scaleX(0.955f).scaleY(0.955f).translationZ(12f * density)
                        .setDuration(90).start();
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                AnimatorSet reset = new AnimatorSet();
                reset.playTogether(
                    ObjectAnimator.ofFloat(view, View.ROTATION_X, view.getRotationX(), 0f),
                    ObjectAnimator.ofFloat(view, View.ROTATION_Y, view.getRotationY(), 0f),
                    ObjectAnimator.ofFloat(view, View.SCALE_X, view.getScaleX(), 1f),
                    ObjectAnimator.ofFloat(view, View.SCALE_Y, view.getScaleY(), 1f),
                    ObjectAnimator.ofFloat(view, View.TRANSLATION_Z, view.getTranslationZ(), 0f)
                );
                reset.setDuration(240);
                reset.setInterpolator(SPRING);
                reset.start();
            }
            return false;
        });
    }

    /** Translucent glassmorphic surface with crisp 1dp specular border. */
    public static GradientDrawable glassCard(int fillColor, int borderColor, float radiusPx, int strokePx) {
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
