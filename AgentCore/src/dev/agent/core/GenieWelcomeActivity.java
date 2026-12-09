/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.os.Bundle;

/**
 * Setup wizard page: Genie's welcome, with the logo. The first page of setup,
 * started from the wizard script's oem_pre_setup hook, before Google's welcome.
 *
 * It closes itself once it has started the next page, so it does not stay at
 * the bottom of the wizard's stack; Back does nothing, as on Google's welcome.
 */
public class GenieWelcomeActivity extends GenieSetupPage {

    @Override
    protected int layoutRes() {
        return R.layout.genie_setup_welcome;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setPrimaryButton(R.string.setup_start, () -> {
            goNext(RESULT_OK);
            finish();
        });
    }

    @Override
    protected void onBack() {
        // First page of setup: nothing to go back to.
    }
}
