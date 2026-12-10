/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.mode;

import android.app.Activity;
import android.os.Bundle;

/**
 * The "Agent mode" app icon, for leaving hand mode from the launcher. It has
 * no window: it switches to agent mode, which shows the orb, and finishes.
 */
public final class AgentModeActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Mode.showAgent(this);
        finish();
    }
}
