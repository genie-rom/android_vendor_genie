/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "Exec.h"

#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>

#include <algorithm>

#include <android-base/logging.h>
#include <android-base/unique_fd.h>

namespace agentd {

namespace {

using android::base::unique_fd;

int64_t NowMs() {
    timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000LL + ts.tv_nsec / 1000000;
}

// Appends what is readable on fd to buf (up to kMaxOutput). Returns false at EOF.
bool Drain(int fd, std::string* buf) {
    char chunk[4096];
    ssize_t n = TEMP_FAILURE_RETRY(read(fd, chunk, sizeof(chunk)));
    if (n <= 0) return false;
    if (buf->size() < kMaxOutput) buf->append(chunk, std::min<size_t>(n, kMaxOutput - buf->size()));
    return true;
}

}  // namespace

ExecResult Exec(const std::vector<std::string>& argv, int timeout_ms) {
    ExecResult r;
    int out_pipe[2], err_pipe[2];
    if (pipe2(out_pipe, O_CLOEXEC) != 0 || pipe2(err_pipe, O_CLOEXEC) != 0) {
        PLOG(ERROR) << "pipe";
        r.err = "agentd: pipe failed";
        return r;
    }
    unique_fd out_r(out_pipe[0]), out_w(out_pipe[1]), err_r(err_pipe[0]), err_w(err_pipe[1]);

    std::vector<char*> args;
    for (const std::string& a : argv) args.push_back(const_cast<char*>(a.c_str()));
    args.push_back(nullptr);

    pid_t pid = fork();
    if (pid < 0) {
        PLOG(ERROR) << "fork";
        r.err = "agentd: fork failed";
        return r;
    }
    if (pid == 0) {
        // Child: stdin from /dev/null, stdout and stderr into the pipes.
        int null_fd = open("/dev/null", O_RDONLY);
        dup2(null_fd, STDIN_FILENO);
        dup2(out_w.get(), STDOUT_FILENO);
        dup2(err_w.get(), STDERR_FILENO);
        execv(args[0], args.data());
        _exit(127);
    }
    out_w.reset();
    err_w.reset();

    // Read both pipes until they close or the time is up.
    int64_t deadline = NowMs() + timeout_ms;
    bool out_open = true, err_open = true;
    while (out_open || err_open) {
        int64_t left = deadline - NowMs();
        if (left <= 0) {
            r.timed_out = true;
            break;
        }
        pollfd fds[2] = {{out_open ? out_r.get() : -1, POLLIN, 0},
                         {err_open ? err_r.get() : -1, POLLIN, 0}};
        int n = TEMP_FAILURE_RETRY(poll(fds, 2, static_cast<int>(left)));
        if (n < 0) break;
        if (fds[0].revents) out_open = Drain(out_r.get(), &r.out);
        if (fds[1].revents) err_open = Drain(err_r.get(), &r.err);
    }

    // The pipes can close before the program exits; it still gets only the time left.
    int status = 0;
    pid_t done = 0;
    while (!r.timed_out && (done = TEMP_FAILURE_RETRY(waitpid(pid, &status, WNOHANG))) == 0) {
        if (NowMs() >= deadline) r.timed_out = true;
        else usleep(10 * 1000);
    }
    if (r.timed_out) {
        kill(pid, SIGKILL);
        TEMP_FAILURE_RETRY(waitpid(pid, &status, 0));
        return r;
    }
    if (done == pid && WIFEXITED(status)) r.exit_code = WEXITSTATUS(status);
    return r;
}

}  // namespace agentd
