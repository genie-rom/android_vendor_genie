/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.accessibilityservice.AccessibilityService;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

/**
 * One-line status at the top of the screen while the agent works. Not focusable
 * and not touchable, so it never steals input; Screen skips Genie's windows.
 */
final class StatusOverlay {
    private final AccessibilityService svc;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable hider = this::remove;
    private TextView view;

    StatusOverlay(AccessibilityService svc) { this.svc = svc; }

    /** Shows text until the next show or hide. */
    void show(String text) { main.post(() -> put(text)); }

    /**
     * Shows text for ms. The timer starts on the main thread after the text is
     * put up, so the put cannot cancel it.
     */
    void showThenHide(String text, long ms) {
        main.post(() -> {
            put(text);
            main.postDelayed(hider, ms);
        });
    }

    private void put(String text) {
        main.removeCallbacks(hider);
        if (view == null) add();
        view.setText(text);
    }

    void hide() { main.post(this::remove); }

    private void add() {
        view = new TextView(svc);
        view.setTextColor(0xFFFFFFFF);
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        view.setBackgroundColor(0xCC202124);
        int pad = Math.round(12 * svc.getResources().getDisplayMetrics().density);
        view.setPadding(pad, pad / 2, pad, pad / 2);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP;
        lp.y = Math.round(28 * svc.getResources().getDisplayMetrics().density);
        svc.getSystemService(WindowManager.class).addView(view, lp);
    }

    private void remove() {
        if (view == null) return;
        try {
            svc.getSystemService(WindowManager.class).removeView(view);
        } catch (IllegalArgumentException ignored) { }
        view = null;
    }
}
