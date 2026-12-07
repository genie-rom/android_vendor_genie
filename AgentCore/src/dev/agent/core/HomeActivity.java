package dev.agent.core;

import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.window.OnBackInvokedDispatcher;

/**
 * Genie's home screen: no app grid, no icons, only the orb. The agent is the way
 * to open apps. The orb follows AgentState, wakes up when the power button turns
 * the screen back on, and rises to listen when long-press power summons the agent.
 *
 * Tap the orb: summon the agent (same as long-press power).
 * Long-press the orb: Agent settings.
 *
 * Trebuchet stays installed: Quickstep provides recents and gesture navigation,
 * using its fallback recents activity while this is the default home.
 */
public class HomeActivity extends Activity implements AgentState.Listener {
    private GenieOrbView orb;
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
        setContentView(orb);

        // Home has nowhere to go back to.
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, () -> { });

        // SCREEN_OFF is a protected system broadcast, so no export flag is needed.
        registerReceiver(screen, new IntentFilter(Intent.ACTION_SCREEN_OFF));

        // First home after setup: AgentSetup skipped its work while the setup
        // wizard ran (the boot broadcast can arrive mid-setup), so do it now.
        AgentSetup.ensure(this);
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(screen);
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

    private void summon() {
        startActivity(new Intent(this, AssistActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
    }
}
