// Runs one JavaScript add-on in a sealed room: no files, no system, only the messages it exchanges
// with its host. Has no Android dependency (see native/cpp/test_script.cpp).
#pragma once
#include <cstddef>
#include <string>

namespace gen {

class ScriptHost {
public:
    virtual ~ScriptHost() = default;
    virtual void send(const std::string& message) = 0;       // the script asks for something, as JSON
    virtual bool next(std::string& answer) = 0;              // waits for an answer; false when none will come
    virtual std::string load(const std::string& module) = 0; // source of a library, or empty
    virtual bool stopped() = 0;                              // asked often; true ends the script at once
};

struct ScriptResult {
    std::string value;  // JSON
    std::string error;
};

// `prelude` sets up the room, then `code` runs as a module and is called with `args` (JSON).
ScriptResult run(const std::string& prelude, const std::string& code, const std::string& args, ScriptHost& host, size_t memory);

}  // namespace gen
