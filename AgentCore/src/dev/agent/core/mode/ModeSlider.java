/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.mode;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;

import dev.agent.core.R;

/**
 * Slide to switch to hand mode, at the bottom of the orb screen and the orb cover.
 *
 * A glass track with a glowing thumb that carries a fingertip (the tap icon), in
 * the orb's colours. While it waits, a ripple pulses out of the thumb and the
 * label shimmers toward the end of the track. Drag the thumb past three
 * quarters of the way to switch; let go earlier and it springs back. A tap nudges
 * the thumb as a hint. An accessibility click (TalkBack) switches directly.
 */
public final class ModeSlider extends View {
    public interface Listener { void onSlid(); }

    private static final String LABEL = "Slide for hand mode";
    private static final float THRESHOLD = 0.72f;
    private static final long SHIMMER_MS = 2400;
    private static final long RIPPLE_MS = 1800;
    // The orb's idle palette (GenieOrbView).
    private static final int INDIGO = 0xFF5B6CFF, VIOLET = 0xFFA855F7;

    private final float density;
    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trackEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint trail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint label = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ripple = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Matrix shimmerMatrix = new Matrix();
    private final RectF rect = new RectF();
    private final Path trackShape = new Path();  // the glow stays inside the pill
    private final Drawable icon;
    private final long born = SystemClock.uptimeMillis();

    private Listener listener;
    private ValueAnimator anim;
    private float progress;        // thumb position, 0 (start) to 1 (end)
    private float inset, thumbR, travel;
    private LinearGradient shimmer;
    private boolean dragging, armed;
    private float downX, downProgress;

    public ModeSlider(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        track.setColor(0x14FFFFFF);
        trackEdge.setStyle(Paint.Style.STROKE);
        trackEdge.setStrokeWidth(dp(1));
        trackEdge.setColor(0x2EFFFFFF);
        label.setTextSize(dp(15));
        label.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        label.setLetterSpacing(0.02f);
        ripple.setStyle(Paint.Style.STROKE);
        ripple.setStrokeWidth(dp(1.5f));
        ripple.setColor(Color.WHITE);
        icon = context.getDrawable(R.drawable.ic_touch).mutate();
        icon.setTint(Color.WHITE);
        setContentDescription("Switch to hand mode");
        setClickable(true);
    }

    public void setListener(Listener l) { listener = l; }

    /** Back to the start, without animation (when the orb screen shows again). */
    public void reset() {
        if (anim != null) anim.cancel();
        progress = 0;
        armed = false;
        invalidate();
    }

    @Override
    public boolean performClick() {
        super.performClick();
        finish();
        return true;
    }

    // ---- layout and drawing ----

    @Override
    protected void onMeasure(int widthSpec, int heightSpec) {
        int w = Math.min(MeasureSpec.getSize(widthSpec), dp(300));
        setMeasuredDimension(w, dp(64));
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        inset = dp(6);
        trackShape.reset();
        trackShape.addRoundRect(0, 0, w, h, h / 2f, h / 2f, Path.Direction.CW);
        thumbR = h / 2f - inset;
        travel = w - 2 * inset - 2 * thumbR;
        // Thumb shaders are centred on (0, 0); onDraw translates to the thumb.
        thumb.setShader(new LinearGradient(-thumbR, -thumbR, thumbR, thumbR, INDIGO, VIOLET, Shader.TileMode.CLAMP));
        glow.setShader(new RadialGradient(0, 0, thumbR * 1.6f, 0x66A855F7, 0x00A855F7, Shader.TileMode.CLAMP));
        trail.setShader(new LinearGradient(0, 0, w, 0,
                new int[] {0x555B6CFF, 0x55A855F7, 0x5522D3EE}, null, Shader.TileMode.CLAMP));
        float textW = label.measureText(LABEL);
        shimmer = new LinearGradient(0, 0, textW, 0,
                new int[] {0x73FFFFFF, 0xFFFFFFFF, 0x73FFFFFF}, new float[] {0.3f, 0.5f, 0.7f},
                Shader.TileMode.CLAMP);
        label.setShader(shimmer);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), r = h / 2f;

        rect.set(0, 0, w, h);
        c.drawRoundRect(rect, r, r, track);
        rect.inset(dp(0.5f), dp(0.5f));
        c.drawRoundRect(rect, r, r, trackEdge);

        float cx = inset + thumbR + progress * travel, cy = h / 2f;

        // The trail behind the thumb, filling the track as it slides.
        if (progress > 0) {
            rect.set(inset, inset, cx + thumbR, h - inset);
            c.drawRoundRect(rect, thumbR, thumbR, trail);
        }

        // The label, centred in the space right of the resting thumb, fading as it moves.
        float alpha = Math.max(0f, 1f - progress * 1.8f);
        if (alpha > 0) {
            float textW = label.measureText(LABEL);
            float left = inset + 2 * thumbR;
            float x = left + (w - inset - left - textW) / 2f;
            float y = cy - (label.descent() + label.ascent()) / 2f;
            float t = ((SystemClock.uptimeMillis() - born) % SHIMMER_MS) / (float) SHIMMER_MS;
            shimmerMatrix.setTranslate(x + (t * 2f - 1f) * textW, 0);
            shimmer.setLocalMatrix(shimmerMatrix);
            label.setAlpha(Math.round(alpha * 255));
            c.drawText(LABEL, x, y, label);
        }

        // The thumb: a soft glow, a ripple while it waits, the gradient disc, the icon.
        c.save();
        c.clipPath(trackShape);
        c.translate(cx, cy);
        c.drawCircle(0, 0, thumbR * 1.6f, glow);
        if (alpha > 0) {
            float t = ((SystemClock.uptimeMillis() - born) % RIPPLE_MS) / (float) RIPPLE_MS;
            ripple.setAlpha(Math.round((1f - t) * 110 * alpha));
            c.drawCircle(0, 0, thumbR * (1f + 0.45f * t), ripple);
        }
        c.drawCircle(0, 0, thumbR, thumb);
        c.restore();
        int size = dp(26);
        icon.setBounds(Math.round(cx - size / 2f), Math.round(cy - size / 2f),
                Math.round(cx + size / 2f), Math.round(cy + size / 2f));
        icon.draw(c);

        if (!dragging && alpha > 0 && isAttachedToWindow()) postInvalidateOnAnimation();
    }

    // ---- touch ----

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float x = e.getX();
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float cx = inset + thumbR + progress * travel;
                dragging = Math.abs(x - cx) <= thumbR + dp(16);
                if (anim != null) anim.cancel();
                downX = x;
                downProgress = progress;
                if (dragging) getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            }
            case MotionEvent.ACTION_MOVE:
                if (dragging && travel > 0) {
                    progress = clamp(downProgress + (x - downX) / travel);
                    boolean nowArmed = progress >= THRESHOLD;
                    if (nowArmed != armed) {
                        armed = nowArmed;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                if (dragging) {
                    dragging = false;
                    if (progress >= THRESHOLD) finish();
                    else animateTo(0, null);
                } else if (Math.abs(x - downX) < dp(8)) {
                    hint();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                animateTo(0, null);
                return true;
            default:
                return true;
        }
    }

    /** Slides to the end, then switches. */
    private void finish() {
        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
        animateTo(1, () -> {
            if (listener != null) listener.onSlid();
        });
    }

    /** A tap: the thumb peeks a little to the right and settles back. */
    private void hint() {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(progress, 0.22f, 0f);
        anim.setDuration(650);
        anim.setInterpolator(new DecelerateInterpolator());
        anim.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        anim.start();
    }

    private void animateTo(float target, Runnable then) {
        if (anim != null) anim.cancel();
        anim = ValueAnimator.ofFloat(progress, target);
        anim.setDuration(target > progress ? 220 : 380);
        anim.setInterpolator(target > progress ? new DecelerateInterpolator() : new OvershootInterpolator(1.4f));
        anim.addUpdateListener(a -> {
            progress = (float) a.getAnimatedValue();
            invalidate();
        });
        if (then != null) {
            anim.addListener(new AnimatorListenerAdapter() {
                private boolean cancelled;

                @Override
                public void onAnimationCancel(Animator a) { cancelled = true; }

                @Override
                public void onAnimationEnd(Animator a) { if (!cancelled) then.run(); }
            });
        }
        anim.start();
    }

    private static float clamp(float v) { return Math.max(0f, Math.min(1f, v)); }

    private int dp(float v) { return Math.round(v * density); }
}
