package dev.agent.core;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Insets;
import android.os.Bundle;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Setup wizard page: the OpenAI API key, entered or scanned from a QR code.
 *
 * The wizard (org.lineageos.setupwizard) starts this through the action in its
 * wizard script. Like the wizard's own pages, it moves on by starting the
 * wizard's NEXT action with the wizard extras it was given and staying open
 * below the next page, and goes back by finishing with RESULT_CANCELED and the
 * wizard's "onBackPressed" extra. Starting the wizard's non-exported
 * WizardManager works because both apps run as android.uid.system.
 */
public class GenieSetupActivity extends Activity {
    // WizardManagerHelper (external/setupcompat) names, copied: AgentCore does not link setupcompat.
    private static final String ACTION_NEXT = "com.android.wizard.NEXT";
    private static final String EXTRA_RESULT_CODE = "com.android.setupwizard.ResultCode";
    private static final int REQ_SCAN = 1;
    private static final int REQ_NEXT = 2;

    private AgentConfig config;
    private TextView state;
    private EditText key;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        config = new AgentConfig(this);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, pad, pad, pad);

        TextView title = new TextView(this);
        title.setText("Set up Genie");
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 32);
        title.setPadding(0, pad, 0, pad / 2);
        root.addView(title);

        TextView body = new TextView(this);
        body.setText("Genie's agent uses OpenAI. Scan a QR code that holds your API key, "
                + "or type it below. The key stays on this phone.\n\n"
                + "You can skip this and add it later in Agent settings.");
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        body.setPadding(0, 0, 0, pad);
        root.addView(body);

        state = new TextView(this);
        state.setPadding(0, 0, 0, pad / 2);
        root.addView(state);

        Button scan = new Button(this);
        scan.setText("Scan API key QR code");
        scan.setOnClickListener(v -> startActivityForResult(new Intent(this, QrScanActivity.class), REQ_SCAN));
        root.addView(scan);

        key = new EditText(this);
        key.setHint("sk-…");
        key.setSingleLine(true);
        key.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        root.addView(key);

        LinearLayout buttons = new LinearLayout(this);
        buttons.setGravity(Gravity.END);
        buttons.setPadding(0, pad, 0, 0);
        Button skip = new Button(this, null, android.R.attr.borderlessButtonStyle);
        skip.setText("Skip");
        skip.setOnClickListener(v -> next());
        Button done = new Button(this);
        done.setText("Next");
        done.setOnClickListener(v -> saveAndNext());
        buttons.addView(skip);
        buttons.addView(done);
        root.addView(buttons);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(scroll);
        refresh();
    }

    private void saveAndNext() {
        String typed = AgentConfig.normalizeKey(key.getText().toString());
        if (typed.isEmpty()) {
            if (!config.hasApiKey()) {
                Toast.makeText(this, "Enter or scan a key, or tap Skip", Toast.LENGTH_SHORT).show();
                return;
            }
        } else if (!typed.startsWith("sk-")) {
            Toast.makeText(this, "That doesn't look like an OpenAI API key", Toast.LENGTH_LONG).show();
            return;
        } else {
            saveKey(typed);
        }
        next();
    }

    private void saveKey(String apiKey) {
        config.save(apiKey, config.sttModel(), config.llmModel(), config.reasoningEffort());
    }

    /** Hands control back to the wizard, which opens its next page. */
    private void next() {
        setResult(RESULT_OK);
        Intent next = new Intent(ACTION_NEXT);
        // A superset of WizardManagerHelper.copyWizardManagerExtras: the wizard
        // bundle (script and action id), flow flags and theme.
        Bundle extras = getIntent().getExtras();
        if (extras != null) next.putExtras(extras);
        next.putExtra(EXTRA_RESULT_CODE, RESULT_OK);
        // Stay open, like the wizard's own pages, so Back from the next page
        // returns here. The wizard's Finish page closes it (same task affinity).
        startActivityForResult(next, REQ_NEXT);
    }

    @Override
    public void onBackPressed() {
        // The extra the wizard's pages send on Back; the previous page uses it to
        // tell Back apart from a cancelled subactivity.
        setResult(RESULT_CANCELED, new Intent().putExtra("onBackPressed", true));
        finish();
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
        saveKey(scanned);
        refresh();
        Toast.makeText(this, "API key saved", Toast.LENGTH_SHORT).show();
    }

    private void refresh() {
        state.setText(config.hasApiKey() ? "Saved key: " + config.apiKeyHint() : "No key saved yet.");
    }
}
