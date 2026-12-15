/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.app.Activity;
import android.app.role.RoleManager;
import android.content.Intent;
import android.graphics.Insets;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import dev.agent.core.triggers.Trigger;
import dev.agent.core.triggers.Triggers;

import java.util.List;

/** Where the user enters the OpenAI API key and picks models. */
public class SettingsActivity extends Activity {
    private static final int REQ_SCAN = 1;
    private TextView state;
    private AgentConfig config;
    private Button test;
    private TextView testResult;
    private LinearLayout triggers;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AgentSetup.ensure(this);
        config = new AgentConfig(this);
        if (config.repairApiKey()) {
            Toast.makeText(this, "Saved key cleaned up (removed env-line prefix)", Toast.LENGTH_LONG).show();
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(16 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Agent settings");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        title.setPadding(0, 0, 0, pad);
        root.addView(title);

        state = new TextView(this);
        root.addView(state);

        // Applies at once, no Save needed.
        Switch transcript = new Switch(this);
        transcript.setText("Show transcript at the top\nWhat you say and Genie's replies. Errors always show.");
        transcript.setChecked(config.showTranscript());
        transcript.setPadding(0, pad / 2, 0, pad / 2);
        transcript.setOnCheckedChangeListener((b, on) -> config.setShowTranscript(on));
        root.addView(transcript);

        // What Genie is waiting on (dev.agent.core.triggers); filled in onResume.
        TextView triggersTitle = new TextView(this);
        triggersTitle.setText("Triggers");
        triggersTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        triggersTitle.setPadding(0, pad, 0, pad / 4);
        root.addView(triggersTitle);
        triggers = new LinearLayout(this);
        triggers.setOrientation(LinearLayout.VERTICAL);
        root.addView(triggers);

        // Stopgap setup: scan a QR code that holds the key (or an OPENAI_API_KEY=... line).
        Button scan = new Button(this);
        scan.setText("Scan API key QR code");
        scan.setOnClickListener(v -> startActivityForResult(new Intent(this, QrScanActivity.class), REQ_SCAN));
        root.addView(scan);

        EditText key = field(root, "OpenAI API key (leave empty to keep the saved one)", "");
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText stt = field(root, "Speech-to-text model", config.sttModel());
        EditText llm = field(root, "LLM model", config.llmModel());
        EditText effort = field(root, "Reasoning effort (empty to omit)", config.reasoningEffort());
        EditText realtime = field(root, "Realtime voice model (empty: no spoken replies, speech-to-text only)",
                config.realtimeModel());
        EditText voice = field(root, "Voice", config.voice());

        Button save = new Button(this);
        save.setText("Save");
        save.setOnClickListener(v -> {
            config.save(key.getText().toString().trim(), stt.getText().toString(),
                    llm.getText().toString(), effort.getText().toString());
            config.saveVoice(realtime.getText().toString(), voice.getText().toString());
            key.setText("");
            refresh(config);
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
        });
        root.addView(save);

        test = new Button(this);
        test.setText("Test key");
        testResult = new TextView(this);
        test.setOnClickListener(v -> testKey());
        root.addView(test);
        root.addView(testResult);

        Button clear = new Button(this);
        clear.setText("Remove API key");
        clear.setOnClickListener(v -> { config.clearApiKey(); refresh(config); });
        root.addView(clear);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        // Apps are drawn edge to edge; keep content clear of the status and nav bars.
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(scroll);
        refresh(config);
    }

    @Override
    protected void onResume() {
        super.onResume();
        showTriggers();
    }

    /** One row per trigger, each with a Remove button. */
    private void showTriggers() {
        triggers.removeAllViews();
        List<Trigger> all = Triggers.get(this).list();
        if (all.isEmpty()) {
            TextView none = new TextView(this);
            none.setText("None. Ask Genie to do something later, or when a notification or call comes in.");
            triggers.addView(none);
            return;
        }
        for (Trigger t : all) {
            TextView line = new TextView(this);
            line.setText(t.describe());
            triggers.addView(line);
            Button remove = new Button(this);
            remove.setText("Remove #" + t.id());
            remove.setOnClickListener(v -> {
                Triggers.get(this).remove(t.id());
                showTriggers();
            });
            triggers.addView(remove);
        }
    }

    @Override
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
            Toast.makeText(this, "That QR code doesn't hold an OpenAI API key", Toast.LENGTH_LONG).show();
            return;
        }
        config.save(scanned, config.sttModel(), config.llmModel(), config.reasoningEffort());
        refresh(config);
        Toast.makeText(this, "API key saved from QR code", Toast.LENGTH_SHORT).show();
        testKey();
    }

    private void testKey() {
        if (!config.hasApiKey()) {
            testResult.setText("No API key saved.");
            return;
        }
        test.setEnabled(false);
        testResult.setText("Testing…");
        new Thread(() -> {
            OpenAi api = new OpenAi(config);
            String sttModel = config.sttModel(), llmModel = config.llmModel();
            String rtModel = config.realtimeModel();
            String sttErr = api.checkModel(sttModel);
            String llmErr = api.checkModel(llmModel);
            String msg = "STT " + sttModel + ": " + (sttErr == null ? "OK" : sttErr)
                    + "\nLLM " + llmModel + ": " + (llmErr == null ? "OK" : llmErr);
            if (!rtModel.isEmpty()) {
                String rtErr = api.checkModel(rtModel);
                msg += "\nRealtime " + rtModel + ": " + (rtErr == null ? "OK" : rtErr);
            }
            final String result = msg;
            runOnUiThread(() -> {
                testResult.setText(result);
                test.setEnabled(true);
            });
        }, "key-test").start();
    }

    private void refresh(AgentConfig config) {
        RoleManager roles = getSystemService(RoleManager.class);
        boolean assistant = roles != null && roles.isRoleHeld(RoleManager.ROLE_ASSISTANT);
        state.setText("API key: " + config.apiKeyHint()
                + "\nAssistant role: " + (assistant ? "held" : "not held"));
    }

    private EditText field(LinearLayout root, String label, String value) {
        TextView l = new TextView(this);
        l.setText(label);
        root.addView(l);
        EditText e = new EditText(this);
        e.setSingleLine(true);
        e.setText(value);
        root.addView(e);
        return e;
    }
}
