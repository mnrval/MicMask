/*
 * MicMask 的 libjamesdsp JNI 封装（本文件为 MicMask 自写，GPL-3.0，与本仓库其余代码相同）。
 * 接口思路参考 RootlessJamesDSP 的 libjamesdsp-wrapper/JamesDspWrapper.cpp（GPL-3.0），代码自写、未复制。
 * 单声道进：复制成交错立体声送 libjamesdsp 处理，取左声道写回。所有调用都在同一个音频线程上进行（Kotlin 侧排队），
 * 因此这里不加锁。
 */
#include <jni.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include "jdsp_header.h"
#include "EELStdOutExtension.h"

typedef struct { JamesDSPLib dsp; float *st; float *out; int cap; } Mm;
static int g_ref = 0;

static int ensure(Mm *m, int n) {
    if (n <= m->cap) return 1;
    float *a = (float *)realloc(m->st, sizeof(float) * 2 * n); if (!a) return 0; m->st = a;
    float *b = (float *)realloc(m->out, sizeof(float) * 2 * n); if (!b) return 0; m->out = b;
    m->cap = n; return 1;
}

#define FN(name) Java_com_taocrypt_micmask_inject_JamesDsp_##name
#define H ((Mm *)(intptr_t)h)

JNIEXPORT jlong JNICALL FN(nCreate)(JNIEnv *env, jclass c, jint sr, jint block) {
    Mm *m = (Mm *)calloc(1, sizeof(Mm)); if (!m) return 0;
    if (g_ref++ == 0) JamesDSPGlobalMemoryAllocation();
    JamesDSPInit(&m->dsp, block > 0 ? block : 480, (float)sr);
    if (!JamesDSPGetMutexStatus(&m->dsp) || !ensure(m, block > 0 ? block : 480)) {
        JamesDSPFree(&m->dsp); free(m->st); free(m->out); free(m);
        if (--g_ref == 0) JamesDSPGlobalMemoryDeallocation();
        return 0;
    }
    return (jlong)(intptr_t)m;
}

JNIEXPORT void JNICALL FN(nFree)(JNIEnv *env, jclass c, jlong h) {
    if (!h) return; Mm *m = H;
    JamesDSPFree(&m->dsp); free(m->st); free(m->out); free(m);
    if (--g_ref == 0) JamesDSPGlobalMemoryDeallocation();
}

JNIEXPORT void JNICALL FN(nProcess)(JNIEnv *env, jclass c, jlong h, jfloatArray buf, jint n) {
    if (!h || n <= 0) return; Mm *m = H;
    if (!ensure(m, n)) return;
    float *x = (*env)->GetPrimitiveArrayCritical(env, buf, NULL); if (!x) return;
    for (int i = 0; i < n; i++) { m->st[2 * i] = x[i]; m->st[2 * i + 1] = x[i]; }
    m->dsp.processFloatMultiplexd(&m->dsp, m->st, m->out, (size_t)n);
    for (int i = 0; i < n; i++) x[i] = m->out[2 * i];
    (*env)->ReleasePrimitiveArrayCritical(env, buf, x, 0);
}

JNIEXPORT void JNICALL FN(nReverb)(JNIEnv *env, jclass c, jlong h, jboolean on, jint preset) {
    if (!h) return; if (on) { Reverb_SetParam(&H->dsp, preset); ReverbEnable(&H->dsp); } else ReverbDisable(&H->dsp);
}
JNIEXPORT void JNICALL FN(nBass)(JNIEnv *env, jclass c, jlong h, jboolean on, jfloat maxGain) {
    if (!h) return; if (on) { BassBoostSetParam(&H->dsp, maxGain); BassBoostEnable(&H->dsp); } else BassBoostDisable(&H->dsp);
}
JNIEXPORT void JNICALL FN(nTube)(JNIEnv *env, jclass c, jlong h, jboolean on, jfloat db) {
    if (!h) return; if (on) { VacuumTubeSetGain(&H->dsp, db); VacuumTubeEnable(&H->dsp); } else VacuumTubeDisable(&H->dsp);
}
JNIEXPORT void JNICALL FN(nLimiter)(JNIEnv *env, jclass c, jlong h, jfloat th, jfloat rel) {
    if (!h) return; JLimiterSetCoefficients(&H->dsp, th, rel);
}
JNIEXPORT void JNICALL FN(nPostGain)(JNIEnv *env, jclass c, jlong h, jfloat db) {
    if (!h) return; JamesDSPSetPostGain(&H->dsp, db);
}
/** 返回 LiveProgStringParser 的结果（>0 成功）；脚本为空时只关闭 */
JNIEXPORT jint JNICALL FN(nLiveprog)(JNIEnv *env, jclass c, jlong h, jboolean on, jstring code) {
    if (!h) return -100; Mm *m = H;
    LiveProgDisable(&m->dsp);
    if (!code) return 0;
    const char *s = (*env)->GetStringUTFChars(env, code, NULL); if (!s) return -101;
    int ret = 0;
    if (strlen(s) > 0) {
        char *dup = strdup(s);
        ret = dup ? LiveProgStringParser(&m->dsp, dup) : -102;
        jdsp_unlock(&m->dsp);   // 上游已知问题：解析失败路径可能不解锁（RootlessJamesDSP 同样在此补解锁）
        free(dup);
        if (on && ret > 0) LiveProgEnable(&m->dsp);
    }
    (*env)->ReleaseStringUTFChars(env, code, s);
    return ret;
}
