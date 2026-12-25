// MicMask：RNNoise JNI 绑定（48 kHz 单声道，每帧 480 样本 = 10 ms）
#include <jni.h>
#include <stdlib.h>
#include "rnnoise.h"

#define FRAME 480

JNIEXPORT jlong JNICALL Java_com_taocrypt_micmask_inject_RnNoise_nCreate(JNIEnv *env, jclass c) {
    return (jlong)(intptr_t)rnnoise_create(NULL);
}

JNIEXPORT void JNICALL Java_com_taocrypt_micmask_inject_RnNoise_nDestroy(JNIEnv *env, jclass c, jlong h) {
    if (h) rnnoise_destroy((DenoiseState *)(intptr_t)h);
}

/** 原地处理 480 个 float（-1..1）；返回语音概率 0..1 */
JNIEXPORT jfloat JNICALL Java_com_taocrypt_micmask_inject_RnNoise_nProcess(JNIEnv *env, jclass c, jlong h, jfloatArray buf) {
    if (!h) return 0.f;
    float tmp[FRAME];
    (*env)->GetFloatArrayRegion(env, buf, 0, FRAME, tmp);
    for (int i = 0; i < FRAME; i++) tmp[i] *= 32768.f;   // RNNoise 用 16 bit 幅度的 float
    float vad = rnnoise_process_frame((DenoiseState *)(intptr_t)h, tmp, tmp);
    for (int i = 0; i < FRAME; i++) tmp[i] *= (1.f / 32768.f);
    (*env)->SetFloatArrayRegion(env, buf, 0, FRAME, tmp);
    return vad;
}
