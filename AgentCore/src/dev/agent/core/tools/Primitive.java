/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

package dev.agent.core.tools;

import org.json.JSONObject;

/**
 * A mechanism tools are built from (shell, intent, settings, screen...). Primitives
 * are code and rarely change; tools are entries in assets/tools.json that name a
 * primitive in their "run" object ("use") and fill in its fields.
 *
 * A primitive gets the tool's run object with the model's arguments already filled
 * in, never the raw arguments. It returns one line for the model, optionally
 * followed by more lines; failures start with "ERROR:".
 */
public interface Primitive {
    String run(JSONObject call) throws Exception;
}
