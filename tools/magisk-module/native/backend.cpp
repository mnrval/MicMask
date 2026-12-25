// MicMask — GPL-3.0-or-later
// Zygisk 后端（只在白名单应用进程里加载）：hook 录音读取，把共享通道里的变声音频填进去。
//   必做：AudioRecord::read（Java AudioRecord 与多数原生录音都走这里），配合 JNI native_start / native_release 取格式
//   尽力：AAudio（AAudioStream_read 与数据回调）、OpenSL ES（见 opensl.cpp）
// AAudio 独占（EXCLUSIVE）/ 低延迟（可能走 MMAP）（第 6 轮核对）：MMAP 录音的数据不经 AudioRecord::read，但应用拿数据仍然只有两条路——
//   AAudioStream_read（阻塞读）和数据回调，这两个都是 libaaudio 的导出函数 / 构建器上设的回调，与底层是 MMAP 还是 legacy 无关，
//   上面两个 hook 都覆盖（回调模式在 openStream 时把用户回调包一层：先填共享音频、再交给用户回调）。Oboe 经 dlsym 调用同一批函数，inline hook 同样生效。
//   兜底：如果这两条路的 hook 没装全（某些 ROM 的 libaaudio 导出变了），在 AAudioStreamBuilder_setSharingMode / setPerformanceMode
//   把独占降级成共享、低延迟降级成普通，让流走 legacy（AudioRecord）路径，由 AudioRecord::read 的 hook 接住；降级记 logcat（MicMaskZyg）与 hookMask。
// 改写自 GlassMic（lm060719/glassmic-module，GPL-3.0）native/capture.cpp：数据源改为 /dev/micmask 共享通道（s16 单声道），
// 统计写进本进程的 MmSlot。音频回调里不分配内存、不做 JNI / IPC、不加锁等待。
// 构建 6（字节系兼容，见 shpath.h）：ShadowHook 维护者说明一个进程只能有一份 libshadowhook.so（bytedance/android-inline-hook#109）。
//   非字节系应用：和以前一样，preAppSpecialize 初始化内嵌 ShadowHook，postAppSpecialize 装 inline hook（path=embedded）。
//   字节系应用：不初始化内嵌 ShadowHook；启动时只用 Zygisk 的 JNI 挂钩接管 Java AudioRecord（native_read_in_*），
//     后台等应用自带的 ShadowHook 初始化完成后，按地址借用它的接口装 inline hook（path=reuse）；
//     等不到或不能借用 → 只挂 Java 录音（path=jni_only），应用开始录音时再查几次。每条路径与耗时都写进 /dev/micmask/zyg。
#include "capture.h"
#include "reader.h"
#include "shhost.h"
#include "shpath.h"
#include "zmark.h"
#include <sys/types.h>
#include "zygisk.hpp"
#include <aaudio/AAudio.h>
#include <shadowhook.h>
#include <android/dlext.h>
#include <android/log.h>
#include <array>
#include <cstring>
#include <dlfcn.h>
#include <mutex>
#include <pthread.h>
#include <unistd.h>
namespace mm {
static_assert(std::atomic<pthread_t>::is_always_lock_free);
const MmPcm* mappedAudio=nullptr;
MmSlot* mappedStats=nullptr;
static ReaderPool<32> readers;
// Threads inside AAudioStream_read. Its legacy path calls AudioRecord::read on
// the same thread, which must not consume the shared timeline a second time.
static std::array<std::atomic<pthread_t>,32> aaudioThreads{};
static bool insideAAudio() {
    const pthread_t self=pthread_self();
    for(auto& t:aaudioThreads)if(t.load(std::memory_order_acquire)==self)return true;
    return false;
}
// Threads inside a hooked Java AudioRecord.native_read_in_* (JNI-only / defer path). The JNI wrapper fills
// the Java buffer itself, so the inline AudioRecord::read hook on the same thread must not fill again.
static std::array<std::atomic<pthread_t>,32> jniThreads{};
static bool insideJniRead() {
    const pthread_t self=pthread_self();
    for(auto& t:jniThreads)if(t.load(std::memory_order_acquire)==self)return true;
    return false;
}
// ---- 装 inline hook 用的接口：内嵌 ShadowHook，或借用目标应用自带的（复用）
static HostSh gHost;
static void* embHook(const char* l,const char* s,void* n,void** o){return shadowhook_hook_sym_name(l,s,n,o);}
static int embErrno(){return shadowhook_get_errno();}
static void* hostHookMulti(const char* l,const char* s,void* n,void** o){return gHost.hook_sym_name_2(l,s,n,o,SH_HOOK_WITH_MULTI_MODE);}
static void* hostHookPlain(const char* l,const char* s,void* n,void** o){return gHost.hook_sym_name(l,s,n,o);}
static int hostErrno(){return gHost.get_errno?gHost.get_errno():-1;}
HookByName hookSym=embHook;
static int (*hookErrno)()=embErrno;
// ---- 路径与诊断
enum : int { PATH_NONE=0, PATH_EMBEDDED=1, PATH_DEFER=2, PATH_REUSE=3, PATH_JNI_ONLY=4 };
static std::atomic<int> gPath{PATH_NONE};
static int gPlan=PLAN_EMBEDDED;
static char gName[96]="?";
static ShWhy gWhy=WHY_NONE;
static std::mutex reuseMutex;             // 后台等待线程与「开始录音时再查一次」互斥；录音回调从不拿它
static std::atomic<int> lateTries{0};
// 真正在接管录音的位（安装阶段判断是否成功用；32 / 64 是运行时标记，SH_* 是路径标记）
constexpr uint32_t kWorkingHooks=MM_HOOK_RECORD_READ|MM_HOOK_AAUDIO_READ|MM_HOOK_AAUDIO_CB|MM_HOOK_OPENSL|MM_HOOK_JNI_READ;
bool fillAudio(void* out,bool floating,int channels,int rate,int frames,const void* stream) {
    if(!mappedAudio||!mappedStats)return false;
    return readers.fill(stream,mappedAudio,mappedStats,out,floating,channels,rate,frames);
}
using Read=int32_t(*)(AAudioStream*,void*,int32_t,int64_t);
using SetCallback=void(*)(AAudioStreamBuilder*,AAudioStream_dataCallback,void*);
using Open=aaudio_result_t(*)(AAudioStreamBuilder*,AAudioStream**);
using Close=aaudio_result_t(*)(AAudioStream*);
using Delete=aaudio_result_t(*)(AAudioStreamBuilder*);
static Read originalRead=nullptr;
static SetCallback originalSet=nullptr;
static Open originalOpen=nullptr;static Close originalClose=nullptr;static Delete originalDelete=nullptr;
using SetMode=void(*)(AAudioStreamBuilder*,int32_t);
static SetMode originalSharing=nullptr,originalPerf=nullptr;
// 回调模式能否接管：setDataCallback 与 openStream 两个 hook 都在才行
static bool callbackCovered() {return originalSet&&originalOpen&&originalClose;}
static bool aaudioCovered() {return originalRead&&callbackCovered();}
static void setSharingMode(AAudioStreamBuilder* builder,aaudio_sharing_mode_t mode) {
    if(mode==AAUDIO_SHARING_MODE_EXCLUSIVE){
        if(mappedStats)mappedStats->hookMask.fetch_or(MM_HOOK_AAUDIO_EXCL_SEEN);
        if(!aaudioCovered()){
            // read / 回调 hook 不全：独占 MMAP 流可能漏接，降级为共享（legacy 路径由 AudioRecord::read 接住）
            __android_log_print(ANDROID_LOG_WARN,"MicMaskZyg","AAudio EXCLUSIVE -> SHARED (read=%d cb=%d)",originalRead!=nullptr,callbackCovered());
            if(mappedStats)mappedStats->hookMask.fetch_or(MM_HOOK_AAUDIO_FORCED_SHARED);
            mode=AAUDIO_SHARING_MODE_SHARED;
        }
    }
    originalSharing(builder,mode);
}
static void setPerformanceMode(AAudioStreamBuilder* builder,aaudio_performance_mode_t mode) {
    if(mode==AAUDIO_PERFORMANCE_MODE_LOW_LATENCY){
        if(mappedStats)mappedStats->hookMask.fetch_or(MM_HOOK_AAUDIO_EXCL_SEEN);
        if(!aaudioCovered()){
            __android_log_print(ANDROID_LOG_WARN,"MicMaskZyg","AAudio LOW_LATENCY -> NONE (read=%d cb=%d)",originalRead!=nullptr,callbackCovered());
            if(mappedStats)mappedStats->hookMask.fetch_or(MM_HOOK_AAUDIO_FORCED_SHARED);
            mode=AAUDIO_PERFORMANCE_MODE_NONE;
        }
    }
    originalPerf(builder,mode);
}
struct Callback {AAudioStream_dataCallback function=nullptr;void* user=nullptr;AAudioStream* stream=nullptr;};
struct Template {AAudioStreamBuilder* builder=nullptr;AAudioStream_dataCallback function=nullptr;void* user=nullptr;};
static std::array<Callback,128> callbacks;
static std::array<Template,64> templates;
static std::mutex controlMutex; // Never acquired by an audio callback.
static aaudio_data_callback_result_t callback(AAudioStream* stream,void* user,void* data,int32_t frames) {
    auto* cb=static_cast<Callback*>(user);
    const auto format=AAudioStream_getFormat(stream);
    if(AAudioStream_getDirection(stream)==AAUDIO_DIRECTION_INPUT&&(format==AAUDIO_FORMAT_PCM_I16||format==AAUDIO_FORMAT_PCM_FLOAT))
        fillAudio(data,AAudioStream_getFormat(stream)==AAUDIO_FORMAT_PCM_FLOAT,
                  AAudioStream_getChannelCount(stream),AAudioStream_getSampleRate(stream),frames,stream);
    return cb->function(stream,cb->user,data,frames);
}
static void setCallback(AAudioStreamBuilder* builder,AAudioStream_dataCallback cb,void* user) {
    std::lock_guard<std::mutex> lock(controlMutex);
    Template* slot=nullptr;
    for(auto& t:templates)if(t.builder==builder){slot=&t;break;}
    if(!slot)for(auto& t:templates)if(!t.builder){slot=&t;break;}
    if(slot)*slot={cb?builder:nullptr,cb,user};
    originalSet(builder,cb,user);
}
static aaudio_result_t openStream(AAudioStreamBuilder* builder,AAudioStream** stream) {
    std::lock_guard<std::mutex> lock(controlMutex);
    Template* t=nullptr;for(auto& item:templates)if(item.builder==builder){t=&item;break;}
    Callback* wrapper=nullptr;
    if(t&&t->function&&originalSet&&originalClose)for(auto& cb:callbacks)if(!cb.stream){wrapper=&cb;break;}
    if(!wrapper)return originalOpen(builder,stream);
    *wrapper={t->function,t->user,reinterpret_cast<AAudioStream*>(UINTPTR_MAX)};
    originalSet(builder,callback,wrapper);
    auto result=originalOpen(builder,stream);
    originalSet(builder,t->function,t->user);
    if(result==AAUDIO_OK&&stream)wrapper->stream=*stream;else wrapper->stream=nullptr;
    return result;
}
static aaudio_result_t closeStream(AAudioStream* stream) {
    auto result=originalClose(stream);
    if(result==AAUDIO_OK){std::lock_guard<std::mutex> lock(controlMutex);for(auto& cb:callbacks)if(cb.stream==stream)cb.stream=nullptr;}
    return result;
}
static aaudio_result_t deleteBuilder(AAudioStreamBuilder* builder) {
    auto result=originalDelete(builder);
    if(result==AAUDIO_OK){std::lock_guard<std::mutex> lock(controlMutex);for(auto& t:templates)if(t.builder==builder)t.builder=nullptr;}
    return result;
}
static int32_t read(AAudioStream* stream,void* data,int32_t frames,int64_t timeout) {
    std::atomic<pthread_t>* mark=nullptr;
    for(auto& t:aaudioThreads){pthread_t empty=0;if(t.compare_exchange_strong(empty,pthread_self(),std::memory_order_acq_rel)){mark=&t;break;}}
    int32_t n=originalRead(stream,data,frames,timeout);
    if(mark)mark->store(0,std::memory_order_release);
    const auto format=AAudioStream_getFormat(stream);
    if(n>0&&AAudioStream_getDirection(stream)==AAUDIO_DIRECTION_INPUT&&(format==AAUDIO_FORMAT_PCM_I16||format==AAUDIO_FORMAT_PCM_FLOAT))
        fillAudio(data,AAudioStream_getFormat(stream)==AAUDIO_FORMAT_PCM_FLOAT,
                  AAudioStream_getChannelCount(stream),AAudioStream_getSampleRate(stream),n,stream);
    return n;
}
struct Record {
    std::atomic<uintptr_t> object{0};
    std::atomic<uint64_t> format{0};
};
static std::array<Record,64> records;
static jfieldID nativeRecord=nullptr;
static jmethodID sampleRate=nullptr,channelCount=nullptr,audioFormat=nullptr;
static jint (*originalStart)(JNIEnv*,jobject,jint,jint)=nullptr;
static void (*originalRelease)(JNIEnv*,jobject)=nullptr;
static void clearRecord(uintptr_t ptr) {
    for(auto& r:records)if(r.object.load(std::memory_order_acquire)==ptr)r.object.store(0,std::memory_order_release);
}
static void lateReuse();
static jint startRecord(JNIEnv* env,jobject object,jint sync,jint session) {
    jint result=originalStart(env,object,sync,session);
    lateReuse();
    if(result||!nativeRecord)return result;
    uintptr_t ptr=uintptr_t(env->GetLongField(object,nativeRecord));
    int sr=env->CallIntMethod(object,sampleRate);
    int ch=env->CallIntMethod(object,channelCount);
    int fmt=env->CallIntMethod(object,audioFormat);
    if(env->ExceptionCheck()){env->ExceptionClear();return result;}
    if(!ptr||sr<8000||sr>192000||ch<1||ch>8||(fmt!=2&&fmt!=4))return result;
    clearRecord(ptr);
    for(auto& r:records){
        uintptr_t expected=0;
        if(r.object.compare_exchange_strong(expected,UINTPTR_MAX)){
            r.format.store(uint64_t(uint32_t(sr))|(uint64_t(ch)<<32)|(uint64_t(fmt==4)<<40),std::memory_order_relaxed);
            r.object.store(ptr,std::memory_order_release);break;
        }
    }
    return result;
}
static void releaseRecord(JNIEnv* env,jobject object) {
    if(nativeRecord)clearRecord(uintptr_t(env->GetLongField(object,nativeRecord)));
    originalRelease(env,object);
}
using RecordRead=ssize_t(*)(void*,void*,size_t,bool);
static RecordRead originalRecordRead=nullptr;
static ssize_t recordRead(void* object,void* data,size_t bytes,bool blocking) {
    ssize_t n=originalRecordRead(object,data,bytes,blocking);
    if(n<=0||insideAAudio()||insideJniRead())return n;
    for(auto& r:records)if(r.object.load(std::memory_order_acquire)==uintptr_t(object)){
        uint64_t meta=r.format.load(std::memory_order_relaxed);
        int sr=int(uint32_t(meta)),ch=int((meta>>32)&255);bool floating=(meta>>40)&1;
        fillAudio(data,floating,ch,sr,int(n)/(ch*(floating?4:2)),object);break;
    }
    return n;
}
// ---- Java AudioRecord.read 的 JNI 挂钩（字节系：不靠 inline hook 也能接管 Java 录音）
// 签名按 AOSP frameworks/base core/jni/android_media_AudioRecord.cpp：数组版的 offset / size / 返回值都以数组元素计，
// direct buffer 版从缓冲起点写、返回字节数。
static jint (*originalReadBytes)(JNIEnv*,jobject,jbyteArray,jint,jint,jboolean)=nullptr;
static jint (*originalReadShorts)(JNIEnv*,jobject,jshortArray,jint,jint,jboolean)=nullptr;
static jint (*originalReadFloats)(JNIEnv*,jobject,jfloatArray,jint,jint,jboolean)=nullptr;
static jint (*originalReadDirect)(JNIEnv*,jobject,jobject,jint,jboolean)=nullptr;
struct JniReadMark {
    std::atomic<pthread_t>* mark=nullptr;
    JniReadMark(){for(auto& t:jniThreads){pthread_t empty=0;if(t.compare_exchange_strong(empty,pthread_self(),std::memory_order_acq_rel)){mark=&t;break;}}}
    ~JniReadMark(){if(mark)mark->store(0,std::memory_order_release);}
};
static bool recordFormat(JNIEnv* env,jobject object,uintptr_t& ptr,int& sr,int& ch,bool& floating) {
    if(!nativeRecord)return false;
    ptr=uintptr_t(env->GetLongField(object,nativeRecord));
    if(env->ExceptionCheck()){env->ExceptionClear();return false;}
    if(!ptr)return false;
    for(auto& r:records)if(r.object.load(std::memory_order_acquire)==ptr){
        uint64_t meta=r.format.load(std::memory_order_relaxed);
        sr=int(uint32_t(meta));ch=int((meta>>32)&255);floating=(meta>>40)&1;
        return sr>0&&ch>0;
    }
    return false;
}
// elem：数组元素字节数（byte=1 short=2 float=4）；n：本次读到的元素数
static void fillJavaArray(JNIEnv* env,jobject object,jarray array,jint offset,jint n,int elem) {
    uintptr_t ptr=0;int sr=0,ch=0;bool floating=false;
    if(n<=0||offset<0||!recordFormat(env,object,ptr,sr,ch,floating))return;
    const int sample=floating?4:2;
    if(elem!=1&&elem!=sample)return;   // short[] 配 float 格式之类：不认，放行
    const int frames=int((int64_t(n)*elem)/(sample*ch));
    if(frames<=0)return;
    void* base=env->GetPrimitiveArrayCritical(array,nullptr);
    if(!base){env->ExceptionClear();return;}
    fillAudio(static_cast<char*>(base)+int64_t(offset)*elem,floating,ch,sr,frames,reinterpret_cast<const void*>(ptr));
    env->ReleasePrimitiveArrayCritical(array,base,0);
}
static jint readBytes(JNIEnv* env,jobject object,jbyteArray a,jint off,jint size,jboolean blocking) {
    if(!originalReadBytes)return -3;
    jint n;{JniReadMark m;n=originalReadBytes(env,object,a,off,size,blocking);}
    fillJavaArray(env,object,a,off,n,1);return n;
}
static jint readShorts(JNIEnv* env,jobject object,jshortArray a,jint off,jint size,jboolean blocking) {
    if(!originalReadShorts)return -3;
    jint n;{JniReadMark m;n=originalReadShorts(env,object,a,off,size,blocking);}
    fillJavaArray(env,object,a,off,n,2);return n;
}
static jint readFloats(JNIEnv* env,jobject object,jfloatArray a,jint off,jint size,jboolean blocking) {
    if(!originalReadFloats)return -3;
    jint n;{JniReadMark m;n=originalReadFloats(env,object,a,off,size,blocking);}
    fillJavaArray(env,object,a,off,n,4);return n;
}
static jint readDirect(JNIEnv* env,jobject object,jobject buffer,jint size,jboolean blocking) {
    if(!originalReadDirect)return -3;
    jint n;{JniReadMark m;n=originalReadDirect(env,object,buffer,size,blocking);}
    uintptr_t ptr=0;int sr=0,ch=0;bool floating=false;
    if(n>0&&buffer&&recordFormat(env,object,ptr,sr,ch,floating)){
        void* data=env->GetDirectBufferAddress(buffer);
        const int frames=n/(ch*(floating?4:2));
        if(data&&frames>0)fillAudio(data,floating,ch,sr,frames,reinterpret_cast<const void*>(ptr));
        else env->ExceptionClear();
    }
    return n;
}
void installRecordMetadata(JNIEnv* env,void* apiPtr) {
    auto* api=static_cast<zygisk::Api*>(apiPtr);
    jclass cls=env->FindClass("android/media/AudioRecord");
    if(!cls){env->ExceptionClear();return;}
    // Android 17 renamed the field. Both names store the native AudioRecord
    // pointer (see AOSP getFieldSp), so keep one format/cache path for all APIs.
    nativeRecord=env->GetFieldID(cls,"mNativeAudioRecordHandle","J");
    if(env->ExceptionCheck()){
        env->ExceptionClear();nativeRecord=env->GetFieldID(cls,"mNativeRecorderInJavaObj","J");
    }
    if(env->ExceptionCheck()){env->ExceptionClear();nativeRecord=nullptr;env->DeleteLocalRef(cls);return;}
    sampleRate=env->GetMethodID(cls,"getSampleRate","()I");
    if(env->ExceptionCheck()){env->ExceptionClear();nativeRecord=nullptr;env->DeleteLocalRef(cls);return;}
    channelCount=env->GetMethodID(cls,"getChannelCount","()I");
    if(env->ExceptionCheck()){env->ExceptionClear();nativeRecord=nullptr;env->DeleteLocalRef(cls);return;}
    audioFormat=env->GetMethodID(cls,"getAudioFormat","()I");
    if(env->ExceptionCheck()||!nativeRecord||!sampleRate||!channelCount||!audioFormat){
        env->ExceptionClear();nativeRecord=nullptr;env->DeleteLocalRef(cls);return;
    }
    // 字节系（PLAN_DEFER）另外挂 4 个 read：不靠 inline hook 也能接管 Java 录音
    const bool withRead=gPlan==PLAN_DEFER;
    JNINativeMethod methods[]{
        {const_cast<char*>("native_start"),const_cast<char*>("(II)I"),reinterpret_cast<void*>(startRecord)},
        {const_cast<char*>("native_release"),const_cast<char*>("()V"),reinterpret_cast<void*>(releaseRecord)},
        {const_cast<char*>("native_read_in_byte_array"),const_cast<char*>("([BIIZ)I"),reinterpret_cast<void*>(readBytes)},
        {const_cast<char*>("native_read_in_short_array"),const_cast<char*>("([SIIZ)I"),reinterpret_cast<void*>(readShorts)},
        {const_cast<char*>("native_read_in_float_array"),const_cast<char*>("([FIIZ)I"),reinterpret_cast<void*>(readFloats)},
        {const_cast<char*>("native_read_in_direct_buffer"),const_cast<char*>("(Ljava/lang/Object;IZ)I"),reinterpret_cast<void*>(readDirect)}
    };
    api->hookJniNativeMethods(env,"android/media/AudioRecord",methods,withRead?6:2);
    originalStart=reinterpret_cast<decltype(originalStart)>(methods[0].fnPtr);
    originalRelease=reinterpret_cast<decltype(originalRelease)>(methods[1].fnPtr);
    uint32_t mask=originalStart&&originalRelease?MM_HOOK_RECORD_META:0;
    if(withRead){
        originalReadBytes=reinterpret_cast<decltype(originalReadBytes)>(methods[2].fnPtr);
        originalReadShorts=reinterpret_cast<decltype(originalReadShorts)>(methods[3].fnPtr);
        originalReadFloats=reinterpret_cast<decltype(originalReadFloats)>(methods[4].fnPtr);
        originalReadDirect=reinterpret_cast<decltype(originalReadDirect)>(methods[5].fnPtr);
        // 格式要靠 native_start 记下来，start 没挂上时 read 包装什么都不做（只放行）
        if(originalStart&&(originalReadBytes||originalReadShorts||originalReadFloats||originalReadDirect))mask|=MM_HOOK_JNI_READ;
    }
    if(mappedStats)mappedStats->hookMask.fetch_or(mask);
    env->DeleteLocalRef(cls);
}
// 装 inline hook（两条路共用；用 hookSym 指向的那份 ShadowHook）。只装一次。返回装上的位。
static std::atomic<bool> inlineDone{false};
static uint32_t installInline() {
    if(inlineDone.exchange(true))return 0;
    uint32_t mask=0;
    if(hookSym("libaaudio.so","AAudioStream_read",reinterpret_cast<void*>(read),reinterpret_cast<void**>(&originalRead)))mask|=MM_HOOK_AAUDIO_READ;
    hookSym("libaaudio.so","AAudioStreamBuilder_setDataCallback",reinterpret_cast<void*>(setCallback),reinterpret_cast<void**>(&originalSet));
    hookSym("libaaudio.so","AAudioStreamBuilder_openStream",reinterpret_cast<void*>(openStream),reinterpret_cast<void**>(&originalOpen));
    hookSym("libaaudio.so","AAudioStream_close",reinterpret_cast<void*>(closeStream),reinterpret_cast<void**>(&originalClose));
    hookSym("libaaudio.so","AAudioStreamBuilder_delete",reinterpret_cast<void*>(deleteBuilder),reinterpret_cast<void**>(&originalDelete));
    // 第 6 轮：回调模式要 setDataCallback + openStream + close 都挂上才算能接管（以前只看 setDataCallback）
    if(callbackCovered())mask|=MM_HOOK_AAUDIO_CB;
    // 独占 / 低延迟兜底：hook 不全时降级（hook 都在时原样放行，MMAP 流照样被 read / 回调 hook 接住）
    hookSym("libaaudio.so","AAudioStreamBuilder_setSharingMode",reinterpret_cast<void*>(setSharingMode),reinterpret_cast<void**>(&originalSharing));
    hookSym("libaaudio.so","AAudioStreamBuilder_setPerformanceMode",reinterpret_cast<void*>(setPerformanceMode),reinterpret_cast<void**>(&originalPerf));
    if(originalStart&&hookSym("libaudioclient.so","_ZN7android11AudioRecord4readEPvmb",reinterpret_cast<void*>(recordRead),reinterpret_cast<void**>(&originalRecordRead)))mask|=MM_HOOK_RECORD_READ;
    if(mappedStats)mappedStats->hookMask.fetch_or(mask);
    installOpenSl();
    return mask|(mappedStats?(mappedStats->hookMask.load()&MM_HOOK_OPENSL):0);
}
// 按掩码定阶段：有真正在接管的位 = 已挂钩，否则失败（记下 ShadowHook 的 errno）
static void finishStage() {
    if(!mappedStats)return;
    const uint32_t m=mappedStats->hookMask.load();
    if(!(m&kWorkingHooks))mappedStats->error.store(uint32_t(hookErrno()));
    mappedStats->stage.store((m&kWorkingHooks)?MM_STAGE_HOOKED:MM_STAGE_FAILED);
}
static uint32_t maskNow(){return mappedStats?mappedStats->hookMask.load():0;}
// 内嵌路径装完后，30 s 内看应用有没有再加载自己的一份 ShadowHook（只记诊断：两份同在是 #109 说的冲突条件）
static void watchForeign() {
    for(int i=1;i<=30;++i){
        sleep(1);
        HostSh h;int count=0;
        if(findHostSh(&h,reinterpret_cast<const void*>(&watchForeign),&count)){
            const char* v=h.get_version?h.get_version():"?";
            zmark("shwarn %s foreign_sh lib=%s v=%s init=%d count=%d after_s=%d",gName,h.path,v?v:"?",h.get_init_errno?h.get_init_errno():-1,count,i);
            __android_log_print(ANDROID_LOG_WARN,"MicMaskZyg","app loaded its own ShadowHook (%s) next to the embedded one",h.path);
            return;
        }
    }
}
static void installEmbedded() {
    if(mappedStats)mappedStats->stage.store(MM_STAGE_INSTALLING);
    const long long t0=monoUs();
    int error=shadowhook_init(SHADOWHOOK_MODE_UNIQUE,false);   // prepare 里已初始化过，这里返回第一次的结果
    if(error){
        if(mappedStats){mappedStats->error.store(uint32_t(error));mappedStats->stage.store(MM_STAGE_FAILED);}
        __android_log_print(ANDROID_LOG_ERROR,"MicMaskZyg","ShadowHook initialization failed: %d (%s)",error,shadowhook_to_errmsg(error));
        zmark("shinst %s path=embedded init_err=%d",gName,error);
        return;
    }
    hookSym=embHook;hookErrno=embErrno;
    uint32_t mask=installInline();
    finishStage();
    zmark("shinst %s path=embedded mask=0x%x hook_ms=%.1f",gName,maskNow(),(monoUs()-t0)/1000.0);
    __android_log_print(ANDROID_LOG_INFO,"MicMaskZyg","native backend initialized (embedded); mask=%u",mask);
    watchForeign();
}
// 查一次进程里有没有应用自带、可借用的 ShadowHook（调用方持 reuseMutex）
static ShState probe(HostSh* h,int* count) {
    ShState s;
    s.found=findHostSh(h,reinterpret_cast<const void*>(&probe),count);
    if(!s.found)return s;
    s.initErrno=h->get_init_errno();
    s.major=shMajor(h->get_version());
    s.hasV2Api=h->hook_sym_name_2!=nullptr;
    s.mode=h->get_mode?h->get_mode():-1;
    return s;
}
// 按决定执行（调用方持 reuseMutex）。when：start = 启动后后台等待；rec = 应用开始录音时再查
static void applyDecision(ShDecision d,const ShState& s,const HostSh& h,const char* when,long long waitMs) {
    const char* v=s.found&&h.get_version?h.get_version():"-";
    if(d.act==ACT_REUSE_MULTI||d.act==ACT_REUSE_PLAIN){
        gHost=h;
        hookSym=d.act==ACT_REUSE_MULTI?hostHookMulti:hostHookPlain;hookErrno=hostErrno;
        const long long t=monoUs();
        installInline();
        const double hookMs=(monoUs()-t)/1000.0;
        if(mappedStats){mappedStats->hookMask.fetch_or(MM_HOOK_SH_HOST);mappedStats->hookMask.fetch_and(~uint32_t(MM_HOOK_SH_WAIT));}
        finishStage();
        gPath.store(PATH_REUSE);
        zmark("shpath reuse %s when=%s lib=%s v=%s mode=%d api=%s wait_ms=%lld hook_ms=%.1f mask=0x%x err=%d",
              gName,when,h.path,v?v:"?",s.mode,d.act==ACT_REUSE_MULTI?"multi":"plain",waitMs,hookMs,maskNow(),hostErrno());
        __android_log_print(ANDROID_LOG_INFO,"MicMaskZyg","inline hooks via the app's own ShadowHook (%s); mask=%u",h.path,maskNow());
        return;
    }
    gWhy=d.why;
    if(mappedStats)mappedStats->hookMask.fetch_and(~uint32_t(MM_HOOK_SH_WAIT));
    finishStage();
    gPath.store(PATH_JNI_ONLY);
    zmark("shpath jni_only %s when=%s why=%s lib=%s v=%s init=%d mode=%d wait_ms=%lld mask=0x%x",
          gName,when,shWhyName(d.why),s.found?h.path:"-",v?v:"?",s.found?s.initErrno:-1,s.mode,waitMs,maskNow());
}
// 字节系：启动后后台等应用自带的 ShadowHook
static void runDeferred() {
    if(mappedStats){
        mappedStats->hookMask.fetch_or(MM_HOOK_SH_WAIT);
        // JNI read 已挂上就先算「已挂钩」（Java 录音已能接管），否则先标「安装中」
        mappedStats->stage.store((mappedStats->hookMask.load()&MM_HOOK_JNI_READ)?MM_STAGE_HOOKED:MM_STAGE_INSTALLING);
    }
    zmark("shpath defer %s mask=0x%x",gName,maskNow());
    const long long t0=monoMs();
    long long seenAt=-1;int lastInit=-100;
    std::lock_guard<std::mutex> lock(reuseMutex);
    for(;;){
        HostSh h;int count=0;
        ShState s=probe(&h,&count);
        const long long el=monoMs()-t0;
        s.timedOut=el>=SH_WAIT_TOTAL_MS;
        if(s.found&&(seenAt<0||s.initErrno!=lastInit)){
            // 第一次看到、或初始化状态变了：各记一行（区分「库加载了」和「初始化完」各在什么时候）
            if(seenAt<0)seenAt=el;
            lastInit=s.initErrno;
            const char* v=h.get_version();
            zmark("shhost %s lib=%s v=%s init=%d mode=%d count=%d after_ms=%lld",gName,h.path,v?v:"?",s.initErrno,s.mode,count,el);
        }
        ShDecision d=shDecide(s);
        if(d.act!=ACT_WAIT){applyDecision(d,s,h,"start",el);return;}
        usleep(SH_WAIT_STEP_MS*1000);
    }
}
// 字节系、停在 JNI-only（可重试）时：应用开始录音（native_start 返回后）再查一次，最多 SH_LATE_TRIES 次。不阻塞等锁。
static void lateReuse() {
    if(gPlan!=PLAN_DEFER||gPath.load()!=PATH_JNI_ONLY||!shRetriable(gWhy))return;
    if(lateTries.fetch_add(1)>=SH_LATE_TRIES)return;
    std::unique_lock<std::mutex> lock(reuseMutex,std::try_to_lock);
    if(!lock.owns_lock())return;
    const long long t0=monoMs();
    HostSh h;int count=0;
    ShState s=probe(&h,&count);
    s.timedOut=true;
    ShDecision d=shDecide(s);
    if(d.act==ACT_REUSE_MULTI||d.act==ACT_REUSE_PLAIN)applyDecision(d,s,h,"rec",monoMs()-t0);
    else{
        gWhy=d.why;
        zmark("shpath late %s try=%d why=%s lib=%s init=%d",gName,lateTries.load(),shWhyName(d.why),s.found?h.path:"-",s.found?s.initErrno:-1);
    }
}
void installAudioHooks() {
    if(gPlan==PLAN_DEFER)runDeferred();
    else installEmbedded();
}
}
static int nothingFd=-1;
extern "C" void* __real_dlopen(const char* name,int flags);
// ShadowHook dlopen()s this library once while hooking the linker, to learn the
// soinfo layout from its constructor call. ROMs rarely ship it, so the module
// provides one; without a descriptor the normal search path is still tried.
extern "C" void* __wrap_dlopen(const char* name,int flags) {
    if(nothingFd>=0&&name&&strcmp(name,"libshadowhook_nothing.so")==0) {
        android_dlextinfo ext{};ext.flags=ANDROID_DLEXT_USE_LIBRARY_FD;ext.library_fd=nothingFd;
        return android_dlopen_ext(name,flags,&ext);
    }
    return __real_dlopen(name,flags);
}
// 构建 6：先告诉后端进程名与路径（loader 按包名用 planFor 定），再 metadata / prepare
extern "C" __attribute__((visibility("default"))) void mm_zyg_plan(const char* name,int plan) {
    if(name){strncpy(mm::gName,name,sizeof(mm::gName)-1);mm::gName[sizeof(mm::gName)-1]=0;}
    mm::gPlan=plan==mm::PLAN_DEFER?mm::PLAN_DEFER:mm::PLAN_EMBEDDED;
}
// 在 preAppSpecialize 里调用（此时还能按描述符映射模块里的文件）。
// 字节系（PLAN_DEFER）：不初始化内嵌 ShadowHook（一个进程只能有一份，留给应用自己的那份），返回 0。
// 其他：和构建 5 一样初始化内嵌的，记耗时。
extern "C" __attribute__((visibility("default"))) int mm_zyg_prepare(int nothing) {
    if(mm::gPlan==mm::PLAN_DEFER){mm::gPath.store(mm::PATH_DEFER);return 0;}
    const long long t0=mm::monoUs();
    nothingFd=nothing;
    int error=shadowhook_init(SHADOWHOOK_MODE_UNIQUE,false);
    nothingFd=-1;
    mm::gPath.store(mm::PATH_EMBEDDED);
    mm::zmark("shpath embedded %s init_ms=%.1f e=%d",mm::gName,(mm::monoUs()-t0)/1000.0,error);
    return error;
}
extern "C" __attribute__((visibility("default"))) void mm_zyg_bind(const mm::MmPcm* audio,mm::MmSlot* stats) {
    mm::mappedAudio=audio;mm::mappedStats=stats;
    if(stats)stats->stage.store(mm::MM_STAGE_BOUND);
}
extern "C" __attribute__((visibility("default"))) void mm_zyg_metadata(JNIEnv* env,void* api) {
    mm::installRecordMetadata(env,api);
}
extern "C" __attribute__((visibility("default"))) void mm_zyg_install() {mm::installAudioHooks();}
