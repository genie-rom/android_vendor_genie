/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

// Serves Rpc on the listening socket init created for agentd (/dev/socket/agentd).
// Only the system uid (AgentCore) and root may talk to it; the kernel reports the
// caller's uid (SO_PEERCRED), so it cannot be faked. One thread per connection.

#pragma once

#include "Rpc.h"

namespace agentd {

class Server {
  public:
    Server(int listen_fd, const Rpc& rpc) : listen_fd_(listen_fd), rpc_(rpc) {}

    // Accepts connections forever.
    [[noreturn]] void Run();

  private:
    void Serve(int fd) const;

    int listen_fd_;
    const Rpc& rpc_;
};

}  // namespace agentd
