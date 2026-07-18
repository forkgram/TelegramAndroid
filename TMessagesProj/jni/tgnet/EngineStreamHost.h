#pragma once

#include <jni.h>
#include "mtproto_engine/mtproto_engine.h"

namespace EngineStreamHost {
bool initialize(JavaVM *vm, JNIEnv *env);
void install(MTEngine *engine);
}
