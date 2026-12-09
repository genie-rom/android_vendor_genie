/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.accessibilityservice.AccessibilityService;
import android.app.KeyguardManager;
import android.content.Intent;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import dev.agent.core.mode.Mode;
import dev.agent.core.mode.ModeSlider;

import java.util.List;

/**
 * In agent mode (Mode), an orb covers every app, so the owner only ever
 * sees the orb while the agent operates apps underneath. It goes up as soon as
 * the agent loop starts (before any app opens, so no splash screen flashes) and
 * stays while another app is in front. Genie's own screens (home, settings) are
 * not covered, nor is the lock screen. It looks like the home screen: the status
 * bar stays visible above it, and it has the same hand-mode slider. Sliding it
 * here switches to hand mode and reveals the app underneath.
 *
 * The cover is an accessibility overlay. It takes touches while the agent is idle
 * (tap: summon Genie; long-press: go home), so the owner cannot poke an app they
 * cannot see. While the agent loop runs it lets touches through, because the
 * agent's own taps are injected touches and must reach the app below.
 */
final class OrbCover implements AgentState.Listener, Mode.Listener {
    private final AccessibilityService svc;
    private final WindowManager wm;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable update = this::update;
    private FrameLayout root;
    private GenieOrbView orb;
    private ModeSlider slider;
    private WindowManager.LayoutParams lp;

    OrbCover(AccessibilityService svc) {
        this.svc = svc;
        this.wm = svc.getSystemService(WindowManager.class);
        AgentState.addListener(this);
        Mode.addListener(this);
    }

    /** Something changed on screen; re-decide soon (window events come in bursts). */
    void refresh() {
        main.removeCallbacks(update);
        main.postDelayed(update, 60);
    }

    void release() {
        AgentState.removeListener(this);
        Mode.removeListener(this);
        main.removeCallbacks(update);
        main.post(this::remove);
    }

    @Override
    public void onPhase(AgentState.Phase phase) {
        if (orb != null) orb.setPhase(phase);
        refresh();  // the agent loop may have started or stopped
    }

    @Override
    public void onModeChanged(boolean hand) { refresh(); }

    private void update() {
        boolean cover = !Mode.isHand(svc) && !keyguardShowing()
                && (AgentLoop.isRunning() || appInFront());
        if (!cover) {
            remove();
            return;
        }
        if (orb == null) add();
        boolean touchable = !AgentLoop.isRunning();
        boolean isTouchable = (lp.flags & WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE) == 0;
        if (touchable != isTouchable) {
            if (touchable) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            else lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
            wm.updateViewLayout(root, lp);
        }
    }

    /**
     * True when the frontmost full-screen app window belongs to another app.
     * Genie's dialog-sized windows (the assist panel) are looked past, so the
     * app below does not flash into view while the panel is up.
     */
    private boolean appInFront() {
        DisplayMetrics dm = svc.getResources().getDisplayMetrics();
        String me = svc.getPackageName();
        List<AccessibilityWindowInfo> windows = svc.getWindows();
        Rect b = new Rect();
        for (AccessibilityWindowInfo w : windows) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo root = w.getRoot();
            CharSequence pkg = root == null ? null : root.getPackageName();
            if (pkg == null) continue;
            w.getBoundsInScreen(b);
            boolean fullScreen = b.width() >= dm.widthPixels * 0.9f && b.height() >= dm.heightPixels * 0.8f;
            if (me.contentEquals(pkg)) {
                if (fullScreen) return false;
                continue;
            }
            return true;
        }
        return root != null;  // no app window visible: keep the current state
    }

    private boolean keyguardShowing() {
        KeyguardManager km = svc.getSystemService(KeyguardManager.class);
        return km != null && km.isKeyguardLocked();
    }

    private void add() {
        int statusBar = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsets(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout()).top;
        orb = new GenieOrbView(svc);
        orb.setPhase(AgentState.phase());
        orb.showSettled();
        // The window starts below the status bar; shift the orb up by half of it
        // so it sits where the full-screen home orb does.
        orb.setTranslationY(-statusBar / 2f);
        orb.setOnClickListener(v -> svc.startActivity(new Intent(svc, AssistActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
        orb.setOnLongClickListener(v -> svc.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME));

        // The hand-mode slider, where the home screen has it. Agent mode hides
        // navigation, so the bottom inset is normally zero.
        float density = svc.getResources().getDisplayMetrics().density;
        int navBar = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsets(WindowInsets.Type.navigationBars()).bottom;
        slider = new ModeSlider(svc);
        slider.setListener(() -> Mode.setHand(svc, false));
        FrameLayout.LayoutParams sliderLp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        sliderLp.bottomMargin = navBar + Math.round(44 * density);
        sliderLp.leftMargin = sliderLp.rightMargin = Math.round(32 * density);

        root = new FrameLayout(svc);
        root.addView(orb);
        root.addView(slider, sliderLp);

        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.OPAQUE);
        // Leave the status bar uncovered, as on the home screen.
        lp.setFitInsetsTypes(WindowInsets.Type.statusBars() | WindowInsets.Type.displayCutout());
        lp.setTitle("GenieOrbCover");
        wm.addView(root, lp);
        orb.start();
    }

    private void remove() {
        if (root == null) return;
        orb.stop();
        try { wm.removeView(root); } catch (IllegalArgumentException ignored) { }
        root = null;
        orb = null;
        slider = null;
    }
}
