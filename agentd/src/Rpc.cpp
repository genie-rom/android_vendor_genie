/*
 * SPDX-FileCopyrightText: The Genie Project
 * SPDX-License-Identifier: Apache-2.0
 */

#include "Rpc.h"

#include <android-base/logging.h>
#include <json/json.h>

#include <algorithm>
#include <memory>
#include <vector>

#include "Exec.h"

namespace agentd {

namespace {

constexpr int kVersion = 1;
constexpr int kDefaultTimeoutMs = 5000;
constexpr int kMaxTimeoutMs = 60000;

// JSON-RPC 2.0 error codes.
constexpr int kParseError = -32700;
constexpr int kInvalidRequest = -32600;
constexpr int kMethodNotFound = -32601;
constexpr int kInvalidParams = -32602;
constexpr int kNotAllowed = -32001;  // ours: program not on the allowlist

std::string Write(const Json::Value& v) {
    Json::StreamWriterBuilder w;
    w["indentation"] = "";
    return Json::writeString(w, v);
}

std::string Error(const Json::Value& id, int code, const std::string& message) {
    Json::Value r;
    r["jsonrpc"] = "2.0";
    r["id"] = id;
    r["error"]["code"] = code;
    r["error"]["message"] = message;
    return Write(r);
}

std::string Result(const Json::Value& id, const Json::Value& result) {
    Json::Value r;
    r["jsonrpc"] = "2.0";
    r["id"] = id;
    r["result"] = result;
    return Write(r);
}

}  // namespace

std::string Rpc::Handle(const std::string& request) const {
    Json::Value req;
    std::string errs;
    Json::CharReaderBuilder rb;
    std::unique_ptr<Json::CharReader> reader(rb.newCharReader());
    if (!reader->parse(request.data(), request.data() + request.size(), &req, &errs)) {
        return Error(Json::Value(), kParseError, "parse error: " + errs);
    }
    // jsoncpp aborts on lookups into the wrong type, so check every type first.
    if (!req.isObject()) return Error(Json::Value(), kInvalidRequest, "a request is an object");
    const Json::Value id = req.get("id", Json::Value());
    if (!req["method"].isString()) return Error(id, kInvalidRequest, "a request needs a method");
    const std::string method = req["method"].asString();
    const Json::Value params = req.get("params", Json::Value(Json::objectValue));
    if (!params.isObject()) return Error(id, kInvalidParams, "params must be an object");

    if (method == "ping") {
        Json::Value r;
        r["version"] = kVersion;
        return Result(id, r);
    }

    if (method == "exec") {
        const Json::Value& a = params["argv"];
        if (!a.isArray() || a.empty()) return Error(id, kInvalidParams, "exec needs argv");
        std::vector<std::string> argv;
        for (const Json::Value& v : a) {
            if (!v.isString()) return Error(id, kInvalidParams, "argv must be strings");
            argv.push_back(v.asString());
        }
        if (!allowlist_.Allows(argv[0])) {
            LOG(WARNING) << "exec refused: " << argv[0] << " is not on the allowlist";
            return Error(id, kNotAllowed, argv[0] + " is not on agentd's allowlist");
        }
        const Json::Value& t = params["timeout_ms"];
        if (!t.isNull() && !t.isInt()) return Error(id, kInvalidParams, "timeout_ms must be an integer");
        int timeout_ms = t.isNull() ? kDefaultTimeoutMs : std::clamp(t.asInt(), 1, kMaxTimeoutMs);

        ExecResult x = Exec(argv, timeout_ms);
        LOG(INFO) << "exec " << argv[0] << " -> exit " << x.exit_code
                  << (x.timed_out ? " (timed out)" : "");
        Json::Value r;
        r["exit"] = x.exit_code;
        r["timed_out"] = x.timed_out;
        r["stdout"] = x.out;
        r["stderr"] = x.err;
        return Result(id, r);
    }

    return Error(id, kMethodNotFound, "no method " + method);
}

}  // namespace agentd
