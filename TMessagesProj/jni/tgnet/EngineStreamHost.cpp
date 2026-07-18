#include "EngineStreamHost.h"
#include "EngineHost.h"

#include <limits>
#include <string>

namespace EngineStreamHost {
namespace {
JavaVM *javaVm = nullptr;
jclass hostClass = nullptr;
jmethodID openMethod = nullptr;
jmethodID writeMethod = nullptr;
jmethodID closeMethod = nullptr;
jmethodID resumeMethod = nullptr;

struct Env {
    JNIEnv *value = nullptr;
    bool attached = false;
    Env() {
        if (javaVm->GetEnv(reinterpret_cast<void **>(&value), JNI_VERSION_1_6) == JNI_EDETACHED) {
            attached = javaVm->functions->AttachCurrentThread(javaVm, reinterpret_cast<void **>(&value), nullptr) == JNI_OK;
            if (!attached) value = nullptr;
        }
    }
    ~Env() { if (attached) javaVm->DetachCurrentThread(); }
};

MTEngine *engine(void *context) { return static_cast<EngineHost *>(context)->engine(); }
MTEngine *engine() {
    auto host = EngineHost::getInstance();
    return host ? host->engine() : nullptr;
}
void fail(void *context, uint64_t id) {
    static constexpr char message[] = "Android TLS bridge error";
    mt_stream_closed(engine(context), id, MTString{message, sizeof(message) - 1});
}

jstring string(JNIEnv *env, MTString value) {
    return env->NewStringUTF(value.data ? std::string(value.data, value.length).c_str() : "");
}

bool exception(JNIEnv *env) {
    if (!env->ExceptionCheck()) return false;
    env->ExceptionClear();
    return true;
}

void open(void *context, uint64_t id, const MTStreamTarget *target) {
    Env env;
    if (!env.value || !target || !target->tls || target->carrier) { fail(context, id); return; }
    auto e = env.value;
    if (e->PushLocalFrame(4) < 0) { exception(e); fail(context, id); return; }
    auto host = string(e, target->host);
    auto name = host ? string(e, target->server_name) : nullptr;
    auto alpn = name ? string(e, target->alpn) : nullptr;
    bool failed = exception(e) || !host || !name || !alpn;
    if (!failed) {
        e->CallStaticVoidMethod(hostClass, openMethod, static_cast<jlong>(id), host,
            static_cast<jint>(target->port), name, alpn, static_cast<jboolean>(target->carrier));
        failed = exception(e);
    }
    e->PopLocalFrame(nullptr);
    if (failed) fail(context, id);
}

void write(void *context, uint64_t id, MTBytes bytes) {
    Env env;
    if (!env.value || bytes.length > static_cast<size_t>(std::numeric_limits<jsize>::max())) {
        fail(context, id); return;
    }
    auto e = env.value;
    auto data = e->NewByteArray(static_cast<jsize>(bytes.length));
    bool failed = exception(e) || !data;
    if (!failed) {
        e->SetByteArrayRegion(data, 0, static_cast<jsize>(bytes.length), reinterpret_cast<const jbyte *>(bytes.data));
        failed = exception(e);
        if (!failed) {
            e->CallStaticVoidMethod(hostClass, writeMethod, static_cast<jlong>(id), data);
            failed = exception(e);
        }
    }
    if (data) e->DeleteLocalRef(data);
    if (failed) fail(context, id);
}

void close(void *, uint64_t id) {
    Env env;
    if (!env.value) return;
    env.value->CallStaticVoidMethod(hostClass, closeMethod, static_cast<jlong>(id));
    exception(env.value);
}
void resume(void *context, uint64_t id) {
    Env env;
    if (!env.value) { fail(context, id); return; }
    env.value->CallStaticVoidMethod(hostClass, resumeMethod, static_cast<jlong>(id));
    if (exception(env.value)) fail(context, id);
}
void opened(JNIEnv *, jclass, jlong id) {
    if (auto e = engine()) mt_stream_opened(e, static_cast<uint64_t>(id));
}
jboolean received(JNIEnv *env, jclass, jlong id, jbyteArray bytes, jint count) {
    auto e = engine();
    if (!e || !bytes || count <= 0 || count > env->GetArrayLength(bytes)) return JNI_FALSE;
    auto data = env->GetByteArrayElements(bytes, nullptr);
    if (!data) {
        exception(env);
        static constexpr char message[] = "TLS receive allocation failed";
        mt_stream_closed(e, static_cast<uint64_t>(id), MTString{message, sizeof(message) - 1});
        return JNI_FALSE;
    }
    auto result = mt_stream_received(e, static_cast<uint64_t>(id), MTBytes{reinterpret_cast<const uint8_t *>(data), static_cast<size_t>(count)});
    env->ReleaseByteArrayElements(bytes, data, JNI_ABORT);
    return result ? JNI_TRUE : JNI_FALSE;
}
void sent(JNIEnv *, jclass, jlong id, jint count) {
    if (auto e = engine(); e && count > 0) mt_stream_sent(e, static_cast<uint64_t>(id), static_cast<size_t>(count));
}
void closed(JNIEnv *env, jclass, jlong id, jstring error) {
    if (auto e = engine()) {
        const char *data = error ? env->GetStringUTFChars(error, nullptr) : nullptr;
        mt_stream_closed(e, static_cast<uint64_t>(id), MTString{data, data ? static_cast<size_t>(env->GetStringUTFLength(error)) : 0});
        if (data) env->ReleaseStringUTFChars(error, data);
    }
}
}

bool initialize(JavaVM *vm, JNIEnv *env) {
    javaVm = vm;
    auto local = env->FindClass("org/telegram/messenger/forkgram/EngineStreamHost");
    if (!local) return false;
    hostClass = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    if (!hostClass) return false;
    openMethod = env->GetStaticMethodID(hostClass, "open", "(JLjava/lang/String;ILjava/lang/String;Ljava/lang/String;Z)V");
    writeMethod = env->GetStaticMethodID(hostClass, "write", "(J[B)V");
    closeMethod = env->GetStaticMethodID(hostClass, "close", "(J)V");
    resumeMethod = env->GetStaticMethodID(hostClass, "resume", "(J)V");
    if (!openMethod || !writeMethod || !closeMethod || !resumeMethod) return false;
    const JNINativeMethod methods[] = {
        {"nativeOpened", "(J)V", reinterpret_cast<void *>(opened)},
        {"nativeReceived", "(J[BI)Z", reinterpret_cast<void *>(received)},
        {"nativeSent", "(JI)V", reinterpret_cast<void *>(sent)},
        {"nativeClosed", "(JLjava/lang/String;)V", reinterpret_cast<void *>(closed)},
    };
    return env->RegisterNatives(hostClass, methods, sizeof(methods) / sizeof(methods[0])) == JNI_OK;
}

void install(MTEngine *engine) {
    static const MTStreamHost host{open, write, close, resume};
    if (engine && hostClass) mt_engine_set_stream_host(engine, &host);
}
}
