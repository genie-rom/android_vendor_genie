/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// agentd's methods, as JSON-RPC 2.0 (one request per line, one response per line).
//
//   ping                          -> {"version": 1}
//   exec {argv[], timeout_ms?}    -> {"exit", "stdout", "stderr", "timed_out"}
//                                    argv[0] must be on the allowlist
//
// New hardware primitives (uinput input, screen capture, call audio) become new
// methods here, each in its own file next to Exec.

#pragma once

#include <string>

#include "Allowlist.h"

namespace agentd {

class Rpc {
  public:
    explicit Rpc(const Allowlist& allowlist) : allowlist_(allowlist) {}

    // Handles one request line; returns the response line (without the newline).
    std::string Handle(const std::string& request) const;

  private:
    const Allowlist& allowlist_;
};

}  // namespace agentd
