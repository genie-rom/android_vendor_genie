/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.content.Context;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.view.View;

import java.util.ArrayList;

/**
 * The orb on Genie's home screen: three soft, wobbling blobs blended additively,
 * a halo, ripple rings, and orbiting sparks while the agent thinks. Every
 * parameter eases toward a target set by the agent phase, so state changes glide.
 *
 * Motion cues:
 *  - wake(): screen turned on by the power button; the orb jumps up, blooms, rings out.
 *  - LISTENING (long-press power): rises above the assist panel, swells with the mic.
 *  - SPEAKING: stays up and pulses with Genie's voice.
 *  - THINKING / WORKING: shrinks a little, spins faster, sparks orbit.
 *  - DONE: green ring. ERROR: amber shake.
 */
final class GenieOrbView extends View {
    private static final int LAYERS = 3;
    private static final int POINTS = 72;
    private static final int SPARKS = 18;
    private static final float RING_LIFE_S = 1.4f;

    // One palette per AgentState.Phase, by ordinal.
    private static final int[][] PALETTES = {
            {0xFF5B6CFF, 0xFFA855F7, 0xFF22D3EE},  // IDLE
            {0xFF38BDF8, 0xFF22D3EE, 0xFF818CF8},  // LISTENING
            {0xFFA855F7, 0xFFEC4899, 0xFF6366F1},  // THINKING
            {0xFF8B5CF6, 0xFF06B6D4, 0xFFF472B6},  // WORKING
            {0xFF34D399, 0xFF22D3EE, 0xFF6EE7B7},  // DONE
            {0xFFF97316, 0xFFEF4444, 0xFFF59E0B},  // ERROR
            {0xFF22D3EE, 0xFFA855F7, 0xFF38BDF8},  // SPEAKING
    };

    private final float density;
    private final Paint bgPaint = new Paint();
    private final Paint layerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint sparkPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Matrix matrix = new Matrix();
    private final float[] px = new float[POINTS];
    private final float[] py = new float[POINTS];

    // Unit-radius gradients, positioned per frame with a local matrix and rebuilt
    // only when their colour changes.
    private final RadialGradient[] layerShaders = new RadialGradient[LAYERS];
    private final int[] layerShaderColor = new int[LAYERS];
    private RadialGradient haloShader;
    private int haloShaderColor;
    private final RadialGradient coreShader;

    // Smoothed colours, ARGB components 0..255.
    private final float[][] color = new float[LAYERS][4];

    // Sparks: angle offset, speed, radius factor, size.
    private final float[][] sparks = new float[SPARKS][4];

    // Rings: {age seconds, strength}.
    private final ArrayList<float[]> rings = new ArrayList<>();

    private AgentState.Phase phase = AgentState.Phase.IDLE;
    private boolean asleep = true;
    private boolean snap;  // next frame jumps straight to the targets
    private boolean running;
    private long lastNanos;

    private float time;          // animation clock, advances at `speed`
    private float breath;        // real-time clock for breathing
    private float energy = 0.03f, scale = 0.55f, lift = 0.5f, speed = 0.3f, glow = 0.25f;
    private float swirl, level;
    private float bounceY, bounceV;  // vertical spring, in orb radii
    private float shakeX, shakeV;    // horizontal spring, in orb radii

    GenieOrbView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        setClickable(true);
        setLongClickable(true);
        setContentDescription("Genie. Tap to talk.");

        layerPaint.setBlendMode(BlendMode.PLUS);
        haloPaint.setBlendMode(BlendMode.PLUS);
        corePaint.setBlendMode(BlendMode.PLUS);
        sparkPaint.setBlendMode(BlendMode.PLUS);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setBlendMode(BlendMode.PLUS);

        coreShader = new RadialGradient(0, 0, 1,
                new int[] {0xFFFFFFFF, 0x66E0E7FF, 0x00E0E7FF}, new float[] {0f, 0.4f, 1f},
                Shader.TileMode.CLAMP);
        corePaint.setShader(coreShader);

        int[] start = PALETTES[0];
        for (int i = 0; i < LAYERS; i++) setColor(color[i], start[i]);

        java.util.Random r = new java.util.Random(7);
        for (float[] s : sparks) {
            s[0] = (float) (r.nextFloat() * Math.PI * 2);
            s[1] = 0.5f + r.nextFloat() * 1.1f;
            s[2] = r.nextFloat();
            s[3] = 1.2f + r.nextFloat() * 2.2f;
        }
    }

    // ---- control, main thread ----

    void start() {
        if (running) return;
        running = true;
        lastNanos = 0;
        postInvalidateOnAnimation();
    }

    void stop() { running = false; }

    /**
     * Starts awake and already at the current phase's look, with no wake-up
     * animation: for the orb cover, which must look like the home screen's orb
     * the moment it appears.
     */
    void showSettled() {
        asleep = false;
        snap = true;
    }

    void setPhase(AgentState.Phase p) {
        if (p == phase) return;
        phase = p;
        asleep = false;
        switch (p) {
            case LISTENING:
                bounceV -= 2.8f;
                ring(1f);
                break;
            case DONE:
                bounceV -= 1.2f;
                ring(0.8f);
                break;
            case ERROR:
                shakeV += 5f;
                ring(0.5f);
                break;
            default:
                break;
        }
    }

    /** Screen went off: let the orb sink and dim, so it visibly wakes next time. */
    void sleep() { asleep = true; }

    /** Screen came back on (power button): jump, bloom, ring out. */
    void wake() {
        asleep = false;
        bounceV -= 3.6f;
        ring(1f);
        postDelayed(() -> ring(0.6f), 180);
    }

    /** Home pressed while already home. */
    void nudge() {
        bounceV -= 1.6f;
        ring(0.5f);
    }

    private void ring(float strength) {
        rings.add(new float[] {0f, strength});
    }

    // ---- frame ----

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        bgPaint.setShader(new LinearGradient(0, 0, 0, h, 0xFF06070F, 0xFF0F0B22,
                Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        long now = System.nanoTime();
        float dt = lastNanos == 0 ? 0f : Math.min(0.05f, (now - lastNanos) / 1e9f);
        lastNanos = now;
        update(dt);
        draw(canvas, getWidth(), getHeight());
        if (running) postInvalidateOnAnimation();
    }

    private void update(float dt) {
        level = ease(level, AgentState.level(), dt, 14f);

        float tEnergy, tScale, tLift, tSpeed, tGlow, tSwirl;
        switch (phase) {
            case LISTENING:
                tEnergy = 0.10f + level * 0.22f; tScale = 1.12f + level * 0.2f; tLift = 0.38f;
                tSpeed = 1.6f; tGlow = 1f; tSwirl = 0f;
                break;
            case SPEAKING:
                tEnergy = 0.08f + level * 0.26f; tScale = 1.06f + level * 0.16f; tLift = 0.38f;
                tSpeed = 1.3f; tGlow = 1f; tSwirl = 0f;
                break;
            case THINKING:
                tEnergy = 0.07f; tScale = 0.9f; tLift = 0.38f;
                tSpeed = 2.6f; tGlow = 0.95f; tSwirl = 1f;
                break;
            case WORKING:
                tEnergy = 0.06f; tScale = 0.85f; tLift = 0.42f;
                tSpeed = 2.0f; tGlow = 0.9f; tSwirl = 0.7f;
                break;
            case DONE:
                tEnergy = 0.05f; tScale = 1.05f; tLift = 0.5f;
                tSpeed = 0.9f; tGlow = 1f; tSwirl = 0f;
                break;
            case ERROR:
                tEnergy = 0.09f; tScale = 0.95f; tLift = 0.5f;
                tSpeed = 1.4f; tGlow = 0.9f; tSwirl = 0f;
                break;
            default:
                tEnergy = 0.045f; tScale = 1f; tLift = 0.5f;
                tSpeed = 0.6f; tGlow = 0.8f; tSwirl = 0f;
                break;
        }
        if (asleep) {
            tEnergy = 0.03f; tScale = 0.55f; tSpeed = 0.3f; tGlow = 0.25f; tSwirl = 0f;
        }

        if (snap) {
            snap = false;
            energy = tEnergy; scale = tScale; lift = tLift; speed = tSpeed; glow = tGlow; swirl = tSwirl;
        }
        energy = ease(energy, tEnergy, dt, 4f);
        scale = ease(scale, tScale, dt, 5f);
        lift = ease(lift, tLift, dt, 3.5f);
        speed = ease(speed, tSpeed, dt, 3f);
        glow = ease(glow, tGlow, dt, 3f);
        swirl = ease(swirl, tSwirl, dt, 3f);

        int[] palette = PALETTES[phase.ordinal()];
        for (int i = 0; i < LAYERS; i++) {
            int c = palette[i];
            float[] cur = color[i];
            cur[1] = ease(cur[1], Color.red(c), dt, 3f);
            cur[2] = ease(cur[2], Color.green(c), dt, 3f);
            cur[3] = ease(cur[3], Color.blue(c), dt, 3f);
        }

        // Damped springs for the jump and the shake.
        bounceV += (-60f * bounceY - 9f * bounceV) * dt;
        bounceY += bounceV * dt;
        shakeV += (-260f * shakeX - 7f * shakeV) * dt;
        shakeX += shakeV * dt;

        time += dt * speed;
        breath += dt;

        for (int i = rings.size() - 1; i >= 0; i--) {
            float[] r = rings.get(i);
            r[0] += dt;
            if (r[0] >= RING_LIFE_S) rings.remove(i);
        }
    }

    private void draw(Canvas canvas, float w, float h) {
        canvas.drawRect(0, 0, w, h, bgPaint);

        float base = Math.min(w, h) * 0.22f;
        float r = base * scale * (1f + 0.035f * (float) Math.sin(breath * 1.3f));
        float cx = w / 2f + shakeX * base;
        float cy = h * lift + bounceY * base;

        // Halo.
        int haloColor = argb(color[0], 0.30f * glow);
        if (haloShader == null || haloColor != haloShaderColor) {
            haloShader = unitGradient(haloColor);
            haloShaderColor = haloColor;
        }
        position(haloShader, cx, cy, r * 2.9f);
        haloPaint.setShader(haloShader);
        canvas.drawCircle(cx, cy, r * 2.9f, haloPaint);

        // Ripple rings.
        for (float[] ring : rings) {
            float p = ring[0] / RING_LIFE_S;
            float e = 1f - (1f - p) * (1f - p) * (1f - p);
            float fade = (1f - p) * (1f - p);
            ringPaint.setColor(argb(color[2], Math.min(1f, 0.7f * ring[1] * fade)));
            ringPaint.setStrokeWidth(Math.max(density, base * 0.03f * (1f - p)));
            canvas.drawCircle(cx, cy, r * (1.05f + 1.9f * e), ringPaint);
        }

        // Blobs.
        for (int i = 0; i < LAYERS; i++) {
            // Additive layers: keep each well below full, or the overlap clips to white.
            int c = argb(color[i], Math.min(1f, 0.55f * glow + 0.1f));
            if (layerShaders[i] == null || c != layerShaderColor[i]) {
                layerShaders[i] = unitGradient(c);
                layerShaderColor[i] = c;
            }
            float ox = (float) Math.sin(time * 0.7f + i * 2.1f) * r * 0.09f;
            float oy = (float) Math.cos(time * 0.55f + i * 1.7f) * r * 0.09f;
            blob(cx + ox, cy + oy, r * (1f - i * 0.06f), i);
            position(layerShaders[i], cx + ox, cy + oy, r * 1.25f);
            layerPaint.setShader(layerShaders[i]);
            canvas.drawPath(path, layerPaint);
        }

        // Bright core.
        position(coreShader, cx, cy, r * 0.5f);
        corePaint.setAlpha(Math.round(255 * Math.min(1f, 0.3f * glow + 0.35f * level)));
        canvas.drawCircle(cx, cy, r * 0.5f, corePaint);

        // Orbiting sparks.
        if (swirl > 0.01f) {
            for (int i = 0; i < SPARKS; i++) {
                float[] s = sparks[i];
                float a = s[0] + time * s[1];
                float rr = r * (1.35f + s[2] * 0.6f + 0.08f * (float) Math.sin(time * 2f + s[0]));
                float tw = 0.6f + 0.4f * (float) Math.sin(time * 5f + s[0] * 3f);
                sparkPaint.setColor(argb(color[i % LAYERS], swirl * tw));
                canvas.drawCircle(cx + (float) Math.cos(a) * rr, cy + (float) Math.sin(a) * rr * 0.92f,
                        s[3] * density, sparkPaint);
            }
        }
    }

    /** Builds the wobbling outline of layer i into `path`. */
    private void blob(float cx, float cy, float r, int i) {
        float t = time;
        for (int j = 0; j < POINTS; j++) {
            double a = j * 2 * Math.PI / POINTS;
            double n = Math.sin(3 * a + t * 1.3 + i * 2.1) * 0.5
                    + Math.sin(5 * a - t * 1.9 + i * 1.3) * 0.3
                    + Math.sin(2 * a + t * 0.7 + i * 3.7) * 0.35
                    + Math.sin(7 * a + t * 4.0 + i) * level * 0.5;
            float rr = r * (1f + energy * (float) n);
            px[j] = cx + (float) Math.cos(a) * rr;
            py[j] = cy + (float) Math.sin(a) * rr;
        }
        // Smooth closed curve through the midpoints.
        path.rewind();
        path.moveTo((px[0] + px[1]) / 2f, (py[0] + py[1]) / 2f);
        for (int j = 1; j <= POINTS; j++) {
            int k = j % POINTS;
            int n = (j + 1) % POINTS;
            path.quadTo(px[k], py[k], (px[k] + px[n]) / 2f, (py[k] + py[n]) / 2f);
        }
        path.close();
    }

    private void position(Shader shader, float cx, float cy, float radius) {
        matrix.setScale(radius, radius);
        matrix.postTranslate(cx, cy);
        shader.setLocalMatrix(matrix);
    }

    private static RadialGradient unitGradient(int c) {
        int mid = (Math.round(Color.alpha(c) * 0.6f) << 24) | (c & 0x00FFFFFF);
        return new RadialGradient(0, 0, 1, new int[] {c, mid, c & 0x00FFFFFF},
                new float[] {0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
    }

    private static int argb(float[] c, float alpha) {
        return Color.argb(Math.round(255 * Math.max(0f, Math.min(1f, alpha))),
                Math.round(c[1]), Math.round(c[2]), Math.round(c[3]));
    }

    private static void setColor(float[] out, int c) {
        out[0] = 255;
        out[1] = Color.red(c);
        out[2] = Color.green(c);
        out[3] = Color.blue(c);
    }

    /** Frame-rate independent exponential approach. */
    private static float ease(float cur, float target, float dt, float rate) {
        return cur + (target - cur) * (1f - (float) Math.exp(-dt * rate));
    }
}
