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

/**
 * The M3 slice: chime, listen, transcribe, ask the LLM, run one tool.
 * Opened by long-press power (assistant role), or by adb through the
 * DUMP-guarded DebugAsk alias with a "text" extra that skips the mic.
 */
public class AssistActivity extends Activity {
    private static final String TAG = "AgentCore";
    private static final String DEBUG_ALIAS = "dev.agent.core.DebugAsk";

    private static final String INSTRUCTIONS =
            "You are the voice agent on this phone. The user speaks English, Hindi, or a mix "
            + "of both. If one of your tools fits the request, call it. Otherwise reply in one "
            + "or two short sentences, in the user's language.";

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
        String typed = null;
        if (intent.getComponent() != null
                && DEBUG_ALIAS.equals(intent.getComponent().getClassName())) {
            typed = intent.getStringExtra("text");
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
            return;
        }
        OpenAi api = new OpenAi(config);
        try {
            String text = typedText;
            if (text == null) {
                show("Listening…", null, null);
                chime();
                recorder = new Recorder();
                Recorder.Result r = recorder.record();
                if (r.wav == null) {
                    Log.i(TAG, "recording ended: " + r.why);
                    show("Didn't catch that", null, r.why);
                    return;
                }
                show("Transcribing…", null, null);
                long t0 = System.currentTimeMillis();
                text = api.transcribe(r.wav);
                Log.i(TAG, "stt " + (System.currentTimeMillis() - t0) + "ms: " + text);
                if (text.isEmpty()) {
                    show("Didn't catch that", null, "empty transcript");
                    return;
                }
            }
            show("Thinking…", text, null);

            long t1 = System.currentTimeMillis();
            OpenAi.Turn turn = api.respond(INSTRUCTIONS, text, Tools.definitions());
            Log.i(TAG, "llm " + (System.currentTimeMillis() - t1) + "ms: "
                    + (turn.toolName != null ? "tool " + turn.toolName + " " + turn.toolArgs : "text " + turn.text));

            if (turn.toolName != null) {
                final String name = turn.toolName;
                final org.json.JSONObject args = turn.toolArgs;
                runOnUiThread(() -> {
                    String done = Tools.run(this, name, args);
                    Log.i(TAG, "tool result: " + done);
                    status.setText("Done");
                    reply.setText(done);
                });
            } else {
                show("Agent", text, turn.text.isEmpty() ? "(no reply)" : turn.text);
            }
        } catch (Exception e) {
            Log.w(TAG, "turn failed", e);
            show("Something went wrong", null, e.getMessage());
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
