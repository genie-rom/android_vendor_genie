/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import android.content.Intent;
import android.content.pm.ResolveInfo;
import android.os.Bundle;

import java.util.List;

import androidx.activity.OnBackPressedCallback;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.setupcompat.template.FooterBarMixin;
import com.google.android.setupcompat.template.FooterButton;
import com.google.android.setupcompat.util.WizardManagerHelper;
import com.google.android.setupdesign.GlifLayout;

/**
 * Base for Genie's setup wizard pages. Google's setup wizard starts them from
 * the partner hooks in the wizard script (org.lineageos.setupwizard's
 * wizard_script.xml); Lineage's wizard starts the key page from its own script
 * when Google apps are left out.
 *
 * Pages use setupdesign's GlifLayout and footer buttons with the GLIF theme, the
 * same as Google's pages. Moving on starts the wizard's NEXT action with the
 * wizard extras this page was given (WizardManagerHelper.getNextIntent); Back
 * finishes with RESULT_CANCELED and the "onBackPressed" extra the wizard's pages
 * send.
 */
abstract class GenieSetupPage extends AppCompatActivity {
    private static final int REQ_NEXT = 100;
    private static final String GOOGLE_WIZARD = "com.google.android.setupwizard";

    protected GlifLayout layout;

    /** The page's layout, whose root is a GlifLayout with id genie_setup_layout. */
    protected abstract int layoutRes();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(layoutRes());
        layout = findViewById(R.id.genie_setup_layout);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                onBack();
            }
        });
    }

    protected void setPrimaryButton(int text, Runnable action) {
        layout.getMixin(FooterBarMixin.class).setPrimaryButton(
                new FooterButton.Builder(this)
                        .setText(text)
                        .setListener(v -> action.run())
                        .setButtonType(FooterButton.ButtonType.NEXT)
                        .build());
    }

    protected void setSecondaryButton(int text, Runnable action) {
        layout.getMixin(FooterBarMixin.class).setSecondaryButton(
                new FooterButton.Builder(this)
                        .setText(text)
                        .setListener(v -> action.run())
                        .setButtonType(FooterButton.ButtonType.SKIP)
                        .build());
    }

    /** Hands control back to the wizard, which opens its next page above this one. */
    @SuppressWarnings("deprecation")
    protected void goNext(int resultCode) {
        setResult(resultCode);
        Intent next = WizardManagerHelper.getNextIntent(getIntent(), resultCode);
        next.setPackage(wizardPackage(next));
        startActivityForResult(next, REQ_NEXT);
    }

    /**
     * The wizard that should get NEXT. Google's and Lineage's wizards both answer
     * it, and Lineage's is visible to us even when not exported (same system uid);
     * if both are enabled Android shows a chooser. Google's runs the flow whenever
     * it is installed, so it wins; otherwise the only one that answers.
     */
    private String wizardPackage(Intent next) {
        List<ResolveInfo> found = getPackageManager().queryIntentActivities(next, 0);
        for (ResolveInfo info : found) {
            if (GOOGLE_WIZARD.equals(info.activityInfo.packageName)) return GOOGLE_WIZARD;
        }
        return found.size() == 1 ? found.get(0).activityInfo.packageName : null;
    }

    /** Back: return to the wizard's previous page. */
    protected void onBack() {
        setResult(RESULT_CANCELED, new Intent().putExtra("onBackPressed", true));
        finish();
    }
}
