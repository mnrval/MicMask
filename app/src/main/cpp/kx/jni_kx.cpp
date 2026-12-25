// MicMask kX 机架 JNI（com.taocrypt.micmask.kx.KxNative）。Copyright (c) 2026 Taocrypt. GPL-3.0-or-later.
#include <jni.h>
#include <vector>
#include <sched.h>
#include "kx_engine.h"

using kx::Rack;

extern "C" {

JNIEXPORT jlong JNICALL Java_com_taocrypt_micmask_kx_KxNative_nCreate(JNIEnv* env, jclass, jintArray img) {
    if (!img) return 0;
    const jsize n = env->GetArrayLength(img);
    std::vector<int32_t> v((size_t)n);
    env->GetIntArrayRegion(img, 0, n, reinterpret_cast<jint*>(v.data()));
    return reinterpret_cast<jlong>(Rack::create(v.data(), v.size()));
}

JNIEXPORT void JNICALL Java_com_taocrypt_micmask_kx_KxNative_nFree(JNIEnv*, jclass, jlong h) {
    delete reinterpret_cast<Rack*>(h);
}

// 音频线程：用 GetPrimitiveArrayCritical 免拷贝（不分配）
JNIEXPORT void JNICALL Java_com_taocrypt_micmask_kx_KxNative_nProcess(JNIEnv* env, jclass, jlong h, jfloatArray buf, jint n) {
    Rack* k = reinterpret_cast<Rack*>(h);
    if (!k || !buf) return;
    const jsize len = env->GetArrayLength(buf);
    if (n > len) n = len;
    float* p = static_cast<float*>(env->GetPrimitiveArrayCritical(buf, nullptr));
    if (!p) return;
    k->process(p, p, n);
    env->ReleasePrimitiveArrayCritical(buf, p, 0);
}

// test13：带伴奏（送 FX 总线 KX_FX(0/1)）；两块数组都用 Critical 免拷贝。h = 0 时只做符号探测
JNIEXPORT void JNICALL Java_com_taocrypt_micmask_kx_KxNative_nProcessAux(JNIEnv* env, jclass, jlong h, jfloatArray buf, jfloatArray aux, jint n) {
    Rack* k = reinterpret_cast<Rack*>(h);
    if (!k || !buf || !aux || n <= 0) return;
    const jsize len = env->GetArrayLength(buf);
    const jsize alen = env->GetArrayLength(aux);
    if (n > len) n = len;
    if (n > alen) n = alen;
    float* p = static_cast<float*>(env->GetPrimitiveArrayCritical(buf, nullptr));
    if (!p) return;
    float* a = static_cast<float*>(env->GetPrimitiveArrayCritical(aux, nullptr));
    if (!a) { env->ReleasePrimitiveArrayCritical(buf, p, 0); return; }
    k->process(p, p, n, a);
    env->ReleasePrimitiveArrayCritical(aux, a, JNI_ABORT);
    env->ReleasePrimitiveArrayCritical(buf, p, 0);
}

// 命令四元组数组 [kind,a,b,c]*；返回实际放入的条数
JNIEXPORT jint JNICALL Java_com_taocrypt_micmask_kx_KxNative_nPush(JNIEnv* env, jclass, jlong h, jintArray cmds) {
    Rack* k = reinterpret_cast<Rack*>(h);
    if (!k || !cmds) return 0;
    const jsize n = env->GetArrayLength(cmds) / 4;
    std::vector<int32_t> v((size_t)n * 4);
    env->GetIntArrayRegion(cmds, 0, n * 4, reinterpret_cast<jint*>(v.data()));
    int put = 0;
    for (int i = 0; i < n; i++) {
        kx::Cmd c{v[i * 4], v[i * 4 + 1], v[i * 4 + 2], v[i * 4 + 3]};
        if (!k->push(c)) break;
        put++;
    }
    return put;
}

JNIEXPORT jlong JNICALL Java_com_taocrypt_micmask_kx_KxNative_nInstr(JNIEnv*, jclass, jlong h) {
    Rack* k = reinterpret_cast<Rack*>(h);
    return k ? (jlong)k->lastInstr() : 0;
}

JNIEXPORT jint JNICALL Java_com_taocrypt_micmask_kx_KxNative_nReg(JNIEnv*, jclass, jlong h, jint i) {
    Rack* k = reinterpret_cast<Rack*>(h);
    return k ? k->reg(i) : 0;
}

// test10：诊断 / 避开小核（音频线程调用；sched_getcpu 走 vDSO，几十 ns）
JNIEXPORT jint JNICALL Java_com_taocrypt_micmask_kx_KxNative_nCpu(JNIEnv*, jclass) { return sched_getcpu(); }

JNIEXPORT jlong JNICALL Java_com_taocrypt_micmask_kx_KxNative_nGetAff(JNIEnv*, jclass) {
    cpu_set_t m; CPU_ZERO(&m);
    if (sched_getaffinity(0, sizeof(m), &m) != 0) return -1;
    jlong bits = 0; for (int i = 0; i < 64; i++) if (CPU_ISSET(i, &m)) bits |= (jlong)1 << i;
    return bits;
}

// 当前线程亲和设为 bits（低 64 核）；成功返回 true
JNIEXPORT jboolean JNICALL Java_com_taocrypt_micmask_kx_KxNative_nSetAff(JNIEnv*, jclass, jlong bits) {
    if (bits == 0) return JNI_FALSE;
    cpu_set_t m; CPU_ZERO(&m);
    for (int i = 0; i < 64; i++) if (bits & ((jlong)1 << i)) CPU_SET(i, &m);
    return sched_setaffinity(0, sizeof(m), &m) == 0 ? JNI_TRUE : JNI_FALSE;
}

} // extern "C"
