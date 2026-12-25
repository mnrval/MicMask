// MicMask — GPL-3.0-or-later（接口改写自 GlassMic native/capture.h，GPL-3.0）
#pragma once
#include "micmask_shm.h"
#include <jni.h>
namespace mm {
extern const MmPcm* mappedAudio;
extern MmSlot* mappedStats;
bool fillAudio(void* out,bool floating,int channels,int rate,int frames,const void* stream);
// 构建 6：按库名 + 符号名装 inline hook 的接口（内嵌 ShadowHook 或借用目标应用自带的那份），opensl.cpp 也用它
using HookByName=void*(*)(const char* lib,const char* sym,void* proxy,void** orig);
extern HookByName hookSym;
void installAudioHooks();
void installRecordMetadata(JNIEnv* env,void* api);
void installOpenSl();
}
