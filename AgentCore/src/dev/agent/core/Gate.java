/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core;

import java.util.regex.Pattern;

/**
 * Touch-side half of the confirmation gate (DESIGN.md, option c): spots taps on
 * controls that look like they send, pay, book, delete or post. In M4 every
 * such tap is blocked (dry-run); M5 routes it to a spoken confirmation instead.
 * Heuristic by nature; the semantic gate in agentd is the real guarantee.
 */
public final class Gate {
    private static final Pattern RISKY = Pattern.compile(
            "\\b(send|sending|pay|payment|book|request|confirm|place order|order now|buy|purchase|checkout|"
            + "delete|remove|erase|reset|uninstall|post|publish|share|submit|transfer|subscribe|"
            + "call|dial|accept|agree|sign out|log out)\\b",
            Pattern.CASE_INSENSITIVE);

    // Fields where pressing Enter only searches or moves on, never sends.
    private static final Pattern SAFE_SUBMIT = Pattern.compile(
            "\\b(search|query|find|url|address|location|destination|where to|to|recipient|"
            + "recipients|number|phone|contact|name|go)\\b",
            Pattern.CASE_INSENSITIVE);

    private Gate() {}

    /** Enter in a chat box can mean send; allow it only in search-like fields. */
    public static boolean submitAllowed(String fieldRiskText) {
        return fieldRiskText != null && SAFE_SUBMIT.matcher(fieldRiskText).find()
                && !isRisky(fieldRiskText);
    }

    public static boolean isRisky(String label) {
        return label != null && RISKY.matcher(label).find();
    }

    public static String blocked(String label) {
        return "BLOCKED (dry-run): \"" + label + "\" looks like a final action (send, pay, book, "
                + "delete, post...). Do not try another way to trigger it. Stop and tell the user "
                + "exactly what would happen, so they can do it themselves.";
    }
}
