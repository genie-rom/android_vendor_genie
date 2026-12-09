/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "Allowlist.h"

#include <android-base/file.h>
#include <android-base/logging.h>
#include <android-base/strings.h>

namespace agentd {

Allowlist Allowlist::Load(const std::string& path) {
    Allowlist list;
    std::string content;
    if (!android::base::ReadFileToString(path, &content)) {
        PLOG(ERROR) << "cannot read allowlist " << path << "; exec is disabled";
        return list;
    }
    for (const std::string& raw : android::base::Split(content, "\n")) {
        std::string line = android::base::Trim(raw);
        if (line.empty() || line[0] == '#') continue;
        if (line[0] != '/') {
            LOG(WARNING) << "allowlist: ignoring \"" << line << "\" (not an absolute path)";
            continue;
        }
        list.programs_.insert(line);
    }
    return list;
}

}  // namespace agentd
