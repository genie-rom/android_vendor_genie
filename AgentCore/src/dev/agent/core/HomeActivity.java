package dev.agent.core;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Insets;
import android.os.Bundle;
import android.view.Gravity;
import android.view.WindowInsets;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.window.OnBackInvokedDispatcher;

/**
 * Genie's home screen: no app grid, no icons, only the orb. The agent is the way
 * to open apps. The orb follows AgentState, wakes up when the power button turns
 * the screen back on, and rises to listen when long-press power summons the agent.
 *
 * Tap the orb: summon the agent (same as long-press power).
 * Long-press the orb: Agent settings.
 * The lock in the top corner is the debug lock (DebugLock): locked, the owner
 * sees only the orb; unlocked, the apps the agent drives, the shade and navigation.
 *
 * Trebuchet stays installed: Quickstep provides recents and gesture navigation,
 * using its fallback recents activity while this is the default home.
 */
public class HomeActivity extends Activity implements AgentState.Listener, DebugLock.Listener {
    private GenieOrbView orb;
    private ImageView lock;
    // Set when the screen goes off; the next time home gets focus, the orb wakes up.
    private boolean wakePending = true;

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) {
                wakePending = true;
                orb.sleep();
            }
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        // Edge to edge is enforced for this target SDK; just keep the gesture bar
        // from drawing a scrim over the orb's background.
        getWindow().setNavigationBarContrastEnforced(false);

        orb = new GenieOrbView(this);
        orb.setOnClickListener(v -> summon());
        orb.setOnLongClickListener(v -> {
            startActivity(new Intent(this, SettingsActivity.class));
            return true;
        });

        lock = new ImageView(this);
        int pad = dp(14);
        lock.setPadding(pad, pad, pad, pad);
        lock.setAlpha(0.45f);
        lock.setOnClickListener(v -> DebugLock.setLocked(this, !DebugLock.isLocked(this)));
        showLock(DebugLock.isLocked(this));

        FrameLayout root = new FrameLayout(this);
        root.addView(orb);
        root.addView(lock, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.TOP | Gravity.END));
        // Keep the lock clear of the status bar and cutout.
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) lock.getLayoutParams();
            p.topMargin = bars.top + dp(4);
            p.rightMargin = bars.right + dp(4);
            lock.setLayoutParams(p);
            return insets;
        });
        setContentView(root);

        // Home has nowhere to go back to.
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> { });

        // SCREEN_OFF is a protected system broadcast, so no export flag is needed.
        registerReceiver(screen, new IntentFilter(Intent.ACTION_SCREEN_OFF));

        DebugLock.apply(this);
        DebugLock.addListener(this);

        // First home after setup: AgentSetup skipped its work while the setup
        // wizard ran (the boot broadcast can arrive mid-setup), so do it now.
        AgentSetup.ensure(this);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(screen);
        DebugLock.removeListener(this);
        super.onDestroy();
    }

    @Override
    protected void onStart() {
        super.onStart();
        // Runs between start and stop, not resume and pause, so the orb keeps
        // moving behind the assist panel while the agent listens.
        AgentState.addListener(this);
        orb.setPhase(AgentState.phase());
        orb.start();
    }

    @Override
    protected void onStop() {
        AgentState.removeListener(this);
        orb.stop();
        super.onStop();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus && wakePending) {
            wakePending = false;
            orb.wake();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        // Home pressed while already home.
        orb.nudge();
    }

    @Override
    public void onPhase(AgentState.Phase phase) {
        orb.setPhase(phase);
    }

    @Override
    public void onLockChanged(boolean locked) { showLock(locked); }

    private void showLock(boolean locked) {
        lock.setImageResource(locked ? R.drawable.ic_lock : R.drawable.ic_lock_open);
        lock.setContentDescription(locked ? "Debug lock: locked" : "Debug lock: unlocked");
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private void summon() {
        startActivity(new Intent(this, AssistActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
