/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// Runs one program as root, with no shell: argv goes straight to execv, so
// arguments are never parsed and cannot inject commands.

#pragma once

#include <string>
#include <vector>

namespace agentd {

struct ExecResult {
    int exit_code = -1;      // the program's exit status, or -1 if it did not exit normally
    bool timed_out = false;  // killed after the timeout
    std::string out;         // stdout, cut at kMaxOutput
    std::string err;         // stderr, cut at kMaxOutput
};

constexpr size_t kMaxOutput = 64 * 1024;

// argv[0] must be an absolute path. Kills the program after timeout_ms.
ExecResult Exec(const std::vector<std::string>& argv, int timeout_ms);

}  // namespace agentd
