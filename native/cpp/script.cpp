#include "script.h"

#include <random>

#include "quickjs.h"

namespace gen {
namespace {

struct Room {
    ScriptHost& host;
    ScriptResult result;
    bool done = false;
};

Room& room(JSContext* c) { return *static_cast<Room*>(JS_GetContextOpaque(c)); }

std::string text(JSContext* c, JSValueConst v) {
    size_t n = 0;
    const char* s = JS_ToCStringLen(c, &n, v);
    std::string out(s ? s : "", s ? n : 0);
    if (s) JS_FreeCString(c, s);
    return out;
}

std::string failure(JSContext* c) {
    JSValue e = JS_GetException(c);
    std::string out = text(c, e);
    JSValue stack = JS_IsObject(e) ? JS_GetPropertyStr(c, e, "stack") : JS_UNDEFINED;
    if (!JS_IsUndefined(stack)) out += "\n" + text(c, stack);
    JS_FreeValue(c, stack);
    JS_FreeValue(c, e);
    // A failing conversion leaves an exception of its own behind.
    JS_FreeValue(c, JS_GetException(c));
    return out;
}

JSValue send(JSContext* c, JSValueConst, int n, JSValueConst* v) {
    if (n > 0) room(c).host.send(text(c, v[0]));
    return JS_UNDEFINED;
}

JSValue load(JSContext* c, JSValueConst, int n, JSValueConst* v) {
    const std::string s = n > 0 ? room(c).host.load(text(c, v[0])) : "";
    return s.empty() ? JS_NULL : JS_NewStringLen(c, s.data(), s.size());
}

JSValue finish(JSContext* c, JSValueConst, int n, JSValueConst* v) {
    Room& r = room(c);
    if (!r.done && n > 0) r.result.value = text(c, v[0]);
    if (!r.done && n > 1) r.result.error = text(c, v[1]);
    r.done = true;
    return JS_UNDEFINED;
}

JSValue chance(JSContext* c, JSValueConst, int, JSValueConst*) {
    static thread_local std::random_device source;
    return JS_NewUint32(c, source());
}

// Calls a function of the prelude. Returns false when it threw.
bool call(JSContext* c, const char* name, std::initializer_list<const std::string*> args) {
    JSValue global = JS_GetGlobalObject(c), f = JS_GetPropertyStr(c, global, name);
    JSValue v[2] = {JS_UNDEFINED, JS_UNDEFINED};
    int n = 0;
    for (const std::string* a : args) v[n++] = JS_NewStringLen(c, a->data(), a->size());
    JSValue r = JS_Call(c, f, global, n, v);
    const bool ok = !JS_IsException(r);
    JS_FreeValue(c, r);
    for (JSValue& x : v) JS_FreeValue(c, x);
    JS_FreeValue(c, f);
    JS_FreeValue(c, global);
    return ok;
}

}  // namespace

ScriptResult run(const std::string& prelude, const std::string& code, const std::string& args, ScriptHost& host, size_t memory) {
    Room r{host, {}, false};
    JSRuntime* rt = JS_NewRuntime();
    if (!rt) return {"", "out of memory"};
    JS_SetMemoryLimit(rt, memory);
    JS_SetMaxStackSize(rt, 768 * 1024);
    JS_SetInterruptHandler(rt, [](JSContext*, void* h) { return static_cast<ScriptHost*>(h)->stopped() ? 1 : 0; }, &host);
    JSContext* c = JS_NewContext(rt);
    if (!c) {
        JS_FreeRuntime(rt);
        return {"", "out of memory"};
    }
    JS_SetContextOpaque(c, &r);
    JSValue global = JS_GetGlobalObject(c);
    JS_SetPropertyStr(c, global, "__send", JS_NewCFunction(c, send, "__send", 1));
    JS_SetPropertyStr(c, global, "__load", JS_NewCFunction(c, load, "__load", 1));
    JS_SetPropertyStr(c, global, "__finish", JS_NewCFunction(c, finish, "__finish", 2));
    JS_SetPropertyStr(c, global, "__chance", JS_NewCFunction(c, chance, "__chance", 0));
    JS_FreeValue(c, global);

    JSValue set = JS_Eval(c, prelude.c_str(), prelude.size(), "gen.js", JS_EVAL_TYPE_GLOBAL);
    bool ok = !JS_IsException(set);
    JS_FreeValue(c, set);
    ok = ok && call(c, "__start", {&code, &args});
    while (ok && !r.done) {
        JSContext* at = nullptr;
        int more;
        while ((more = JS_ExecutePendingJob(rt, &at)) > 0 && !host.stopped()) {}
        if (more < 0) {
            ok = false;
            break;
        }
        if (r.done) break;
        std::string answer;
        if (host.stopped() || !host.next(answer)) {
            r.result.error = host.stopped() ? "stopped" : "the script never answered";
            break;
        }
        ok = call(c, "__deliver", {&answer});
    }
    if (!ok && !r.done) r.result.error = host.stopped() ? "stopped" : failure(c);
    JS_FreeContext(c);
    JS_FreeRuntime(rt);
    return r.result;
}

}  // namespace gen
