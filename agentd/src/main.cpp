// agentd: the agent's native daemon. Runs as root in its own SELinux domain.
// M2 scope: start under init, report who and where it is running, then idle.

#include <unistd.h>

#include <android-base/logging.h>
#include <selinux/selinux.h>

int main(int /*argc*/, char** argv) {
    android::base::InitLogging(argv, android::base::LogdLogger(android::base::SYSTEM));

    char* context = nullptr;
    if (getcon(&context) < 0) context = nullptr;
    LOG(INFO) << "agentd started: pid=" << getpid() << " uid=" << getuid()
              << " context=" << (context ? context : "unknown");
    freecon(context);

    for (;;) pause();
}
