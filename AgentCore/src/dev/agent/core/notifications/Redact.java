/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.notifications;

import java.util.regex.Pattern;

/** Hides what must not leave the phone before notification text goes to a model. */
public final class Redact {
    private static final Pattern CODE_CONTEXT = Pattern.compile(
            "\\b(otp|one[- ]time|verification|verify|passcode|security code|login code|code)\\b",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern CODE = Pattern.compile("\\b\\d{4,8}\\b");

    private Redact() {}

    /** Hides digits that look like one-time codes: 4-8 digit runs in text that talks about codes. */
    public static String codes(String s) {
        return CODE_CONTEXT.matcher(s).find() ? CODE.matcher(s).replaceAll("[code hidden]") : s;
    }
}
