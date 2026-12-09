/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "Server.h"

#include <sys/socket.h>
#include <unistd.h>

#include <string>
#include <thread>

#include <android-base/logging.h>
#include <android-base/unique_fd.h>

namespace agentd {

namespace {

constexpr uid_t kRootUid = 0;
constexpr uid_t kSystemUid = 1000;      // AID_SYSTEM: AgentCore
constexpr size_t kMaxRequest = 1 << 20;  // a request line larger than this is refused

bool CallerAllowed(int fd, ucred* cred) {
    socklen_t len = sizeof(*cred);
    if (getsockopt(fd, SOL_SOCKET, SO_PEERCRED, cred, &len) != 0) return false;
    return cred->uid == kRootUid || cred->uid == kSystemUid;
}

bool WriteAll(int fd, const std::string& s) {
    size_t done = 0;
    while (done < s.size()) {
        ssize_t n = TEMP_FAILURE_RETRY(write(fd, s.data() + done, s.size() - done));
        if (n <= 0) return false;
        done += n;
    }
    return true;
}

}  // namespace

void Server::Run() {
    for (;;) {
        int fd = TEMP_FAILURE_RETRY(accept4(listen_fd_, nullptr, nullptr, SOCK_CLOEXEC));
        if (fd < 0) {
            PLOG(ERROR) << "accept";
            sleep(1);
            continue;
        }
        ucred cred{};
        if (!CallerAllowed(fd, &cred)) {
            LOG(WARNING) << "refused connection from uid " << cred.uid << " pid " << cred.pid;
            close(fd);
            continue;
        }
        std::thread([this, fd] { Serve(fd); }).detach();
    }
}

// Reads request lines until the caller hangs up; answers each with one line.
void Server::Serve(int raw_fd) const {
    android::base::unique_fd fd(raw_fd);
    std::string buf;
    char chunk[4096];
    for (;;) {
        ssize_t n = TEMP_FAILURE_RETRY(read(fd.get(), chunk, sizeof(chunk)));
        if (n <= 0) return;
        buf.append(chunk, n);
        size_t nl;
        while ((nl = buf.find('\n')) != std::string::npos) {
            std::string line = buf.substr(0, nl);
            buf.erase(0, nl + 1);
            if (line.empty()) continue;
            if (!WriteAll(fd.get(), rpc_.Handle(line) + "\n")) return;
        }
        if (buf.size() > kMaxRequest) {
            LOG(WARNING) << "request too large; closing";
            return;
        }
    }
}

}  // namespace agentd
