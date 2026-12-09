/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// The programs agentd will run as root. Read once at start from a file on
// /system_ext, which AgentCore cannot change: even if AgentCore were tricked or
// compromised, agentd still runs only these.

#pragma once

#include <set>
#include <string>

namespace agentd {

class Allowlist {
  public:
    // One absolute path per line; blank lines and lines starting with # are ignored.
    // A missing file allows nothing.
    static Allowlist Load(const std::string& path);

    bool Allows(const std::string& program) const { return programs_.count(program) > 0; }
    size_t size() const { return programs_.size(); }

  private:
    std::set<std::string> programs_;
};

}  // namespace agentd
