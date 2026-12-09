/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// agentd: Genie's root daemon, in its own SELinux domain. It does for AgentCore
// what an app cannot: today, running allowlisted programs as root; later, raw
// input, screen capture and call audio (DESIGN.md, "agentd").
//
// init creates the socket (agentd.rc); AgentCore connects to it (AgentdClient).

#include <sys/socket.h>
#include <unistd.h>

#include <android-base/logging.h>
#include <cutils/sockets.h>
#include <selinux/selinux.h>

#include "Allowlist.h"
#include "Rpc.h"
#include "Server.h"

namespace {

constexpr char kSocketName[] = "agentd";
constexpr char kAllowlistPath[] = "/system_ext/etc/genie/agentd.allow";

void LogIdentity() {
    char* context = nullptr;
    if (getcon(&context) < 0) context = nullptr;
    LOG(INFO) << "agentd started: pid=" << getpid() << " uid=" << getuid()
              << " context=" << (context ? context : "unknown");
    freecon(context);
}

}  // namespace

int main(int /*argc*/, char** argv) {
    android::base::InitLogging(argv, android::base::LogdLogger(android::base::SYSTEM));
    LogIdentity();

    agentd::Allowlist allowlist = agentd::Allowlist::Load(kAllowlistPath);
    LOG(INFO) << "allowlist: " << allowlist.size() << " programs";

    int fd = android_get_control_socket(kSocketName);
    if (fd < 0 || listen(fd, 8) != 0) {
        // Without its socket agentd has nothing to do. Idle rather than exit, so init
        // does not restart it in a loop.
        PLOG(ERROR) << "no control socket \"" << kSocketName << "\"; idling";
        for (;;) pause();
    }

    agentd::Rpc rpc(allowlist);
    agentd::Server(fd, rpc).Run();
}
