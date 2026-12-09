/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.content.Intent;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Setup wizard page: the OpenAI API key, scanned from a QR code or typed, or
 * skipped. Started from the wizard script's oem_post_setup hook, after Google's
 * pages (or from Lineage's own script when Google apps are left out).
 *
 * It stays open below the next page, like the wizard's own pages, so Back from
 * the finish page returns here. It takes the wizard's task affinity (see the
 * manifest), so the finish page's finishAffinity() also closes it.
 */
public class GenieSetupActivity extends GenieSetupPage {
    private static final int REQ_SCAN = 1;

    private AgentConfig config;
    private TextView state;
    private EditText key;

    @Override
    protected int layoutRes() {
        return R.layout.genie_setup_key;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new AgentConfig(this);
        state = findViewById(R.id.genie_key_state);
        key = findViewById(R.id.genie_key_input);
        findViewById(R.id.genie_key_scan).setOnClickListener(
                v -> startActivityForResult(new Intent(this, QrScanActivity.class), REQ_SCAN));
        setPrimaryButton(R.string.setup_next, this::saveAndNext);
        setSecondaryButton(R.string.setup_skip, () -> goNext(RESULT_OK));
        refresh();
    }

    private void saveAndNext() {
        String typed = AgentConfig.normalizeKey(key.getText().toString());
        if (typed.isEmpty()) {
            if (!config.hasApiKey()) {
                Toast.makeText(this, R.string.setup_key_missing, Toast.LENGTH_SHORT).show();
                return;
            }
        } else if (!typed.startsWith("sk-")) {
            Toast.makeText(this, R.string.setup_key_invalid, Toast.LENGTH_LONG).show();
            return;
        } else {
            saveKey(typed);
        }
        goNext(RESULT_OK);
    }

    private void saveKey(String apiKey) {
        config.save(apiKey, config.sttModel(), config.llmModel(), config.reasoningEffort());
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_SCAN || data == null) return;
        if (resultCode != RESULT_OK) {
            String error = data.getStringExtra("error");
            if (error != null) Toast.makeText(this, error, Toast.LENGTH_LONG).show();
            return;
        }
        String scanned = AgentConfig.normalizeKey(data.getStringExtra(QrScanActivity.EXTRA_TEXT));
        if (!scanned.startsWith("sk-")) {
            Toast.makeText(this, R.string.setup_key_qr_invalid, Toast.LENGTH_LONG).show();
            return;
        }
        saveKey(scanned);
        key.setText("");
        refresh();
        Toast.makeText(this, R.string.setup_key_saved, Toast.LENGTH_SHORT).show();
    }

    private void refresh() {
        state.setText(config.hasApiKey()
                ? getString(R.string.setup_key_state_saved, config.apiKeyHint())
                : getString(R.string.setup_key_state_none));
    }
}
