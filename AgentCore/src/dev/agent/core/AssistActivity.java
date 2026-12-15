/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Bundle;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

import dev.agent.core.triggers.Triggers;

/**
 * Summons Genie. Opened by long-press power (assistant role), or by adb through
 * the DUMP-guarded DebugAsk alias.
 *
 * With a Realtime model set (the default), it starts a live voice conversation
 * in VoiceService and closes. Without one, it runs the older text turn: chime,
 * listen, transcribe, then hand the words to the agent loop; replies are text.
 *
 * DebugAsk extras: "text" runs the agent loop on typed words; "wav" (URL of a
 * 16-bit WAV) runs a voice conversation with that file as the mic; "tool" and
 * "args" run one tool directly; "agentd" (any value) checks the link to agentd;
 * "call" ("missed" or "incoming", with "number" and/or "name") fakes a call for
 * call triggers.
 */
public class AssistActivity extends Activity {
    private static final String TAG = "AgentCore";
    private static final String DEBUG_ALIAS = "dev.agent.core.DebugAsk";

    private TextView status;
    private TextView heard;
    private TextView reply;
    private Recorder recorder;
    private Thread worker;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        buildUi();
        start(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        start(intent);
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (recorder != null) recorder.cancel();
        if (!isChangingConfigurations()) finish();
    }

    private void start(Intent intent) {
        if (worker != null && worker.isAlive()) return;
        String typed = null, wav = null;
        if (intent.getComponent() != null
                && DEBUG_ALIAS.equals(intent.getComponent().getClassName())) {
            if (intent.hasExtra("agentd")) {
                // Debug: check the connection to agentd (ping, then a root exec).
                AgentLoop.debugAgentd();
                finish();
                return;
            }
            if (intent.hasExtra("call")) {
                // Debug: a pretend call for call triggers, as CallWatcher would report it.
                String event = intent.getStringExtra("call");
                String number = String.valueOf(intent.getStringExtra("number"));
                String name = String.valueOf(intent.getStringExtra("name"));
                new Thread(() -> Triggers.get(this).onCall(
                        "null".equals(number) ? "" : number, "null".equals(name) ? "" : name, event),
                        "debug-call").start();
                finish();
                return;
            }
            if (intent.hasExtra("tool")) {
                // Debug: run one tool directly, no LLM, then get out of the way.
                AgentLoop.debugTool(intent.getStringExtra("tool"), intent.getStringExtra("args"));
                finish();
                return;
            }
            typed = intent.getStringExtra("text");
            wav = intent.getStringExtra(VoiceService.EXTRA_WAV_URL);
        }
        AgentConfig config = new AgentConfig(this);
        if (typed == null && config.hasApiKey()
                && (wav != null || !config.realtimeModel().isEmpty())) {
            // Live voice. Started while this panel is on screen, which is what
            // lets the service keep the mic after the panel closes.
            VoiceService.toggle(this, wav);
            finish();
            return;
        }
        final String typedText = typed;
        heard.setText("");
        reply.setText("");
        worker = new Thread(() -> run(typedText), "agent-turn");
        worker.start();
    }

    private void run(String typedText) {
        AgentConfig config = new AgentConfig(this);
        config.repairApiKey();
        if (!config.hasApiKey()) {
            show("No API key", null, "Open Agent settings and add your OpenAI API key.");
            AgentState.set(AgentState.Phase.ERROR);
            return;
        }
        OpenAi api = new OpenAi(config);
        try {
            String text = typedText;
            if (text == null) {
                show("Listening…", null, null);
                AgentState.set(AgentState.Phase.LISTENING);
                chime();
                recorder = new Recorder();
                Recorder.Result r = recorder.record();
                if (r.wav == null) {
                    Log.i(TAG, "recording ended: " + r.why);
                    show("Didn't catch that", null, r.why);
                    AgentState.set("cancelled".equals(r.why)
                            ? AgentState.Phase.IDLE : AgentState.Phase.ERROR);
                    return;
                }
                show("Transcribing…", null, null);
                AgentState.set(AgentState.Phase.THINKING);
                long t0 = System.currentTimeMillis();
                text = api.transcribe(r.wav);
                Log.i(TAG, "stt " + (System.currentTimeMillis() - t0) + "ms: " + text);
                if (text.isEmpty()) {
                    show("Didn't catch that", null, "empty transcript");
                    AgentState.set(AgentState.Phase.ERROR);
                    return;
                }
            }
            show("Working…", text, null);
            AgentState.set(AgentState.Phase.THINKING);
            // Hand the task to the agent loop and get out of the way, so the
            // agent sees and operates the app underneath, not this panel.
            String err = AgentLoop.start(text);
            if (err != null) {
                show("Can't start", text, err);
                AgentState.set(AgentState.Phase.ERROR);
                return;
            }
            Log.i(TAG, "handed to agent loop: " + text);
            runOnUiThread(this::finish);
        } catch (Exception e) {
            Log.w(TAG, "turn failed", e);
            show("Something went wrong", null, e.getMessage());
            AgentState.set(AgentState.Phase.ERROR);
        }
    }

    private void chime() {
        ToneGenerator tone = new ToneGenerator(AudioManager.STREAM_SYSTEM, 100);
        tone.startTone(ToneGenerator.TONE_PROP_ACK, 150);
        try { Thread.sleep(250); } catch (InterruptedException ignored) { }
        tone.release();
    }

    private void show(String s, String heardText, String replyText) {
        runOnUiThread(() -> {
            status.setText(s);
            if (heardText != null) heard.setText("“" + heardText + "”");
            if (replyText != null) reply.setText(replyText);
        });
    }

    private void buildUi() {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(24);
        root.setPadding(pad, pad, pad, pad);

        status = text(22);
        heard = text(16);
        reply = text(18);
        root.addView(status);
        root.addView(heard);
        root.addView(reply);
        setContentView(root);

        Window w = getWindow();
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        w.setGravity(Gravity.BOTTOM);
        // Light dim, so the home orb stays visible above the panel while listening.
        w.setDimAmount(0.2f);
        setFinishOnTouchOutside(true);
    }

    private TextView text(int sp) {
        TextView t = new TextView(this);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(0, dp(6), 0, dp(6));
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
