import java.util.Properties
import java.io.FileInputStream

// MicMask 性能测试包 perftest（原 qnntest，2026-12-12 起改名；目录 testapps/perftest，模块 :perftest，包名 com.taocrypt.micmask.perftest）：独立包名，不影响正式版。
// 最初是 QNN（骁龙 NPU/GPU）可行性测试；下面注释里的 qnntest-N 是历史测试轮次，-P 参数已改名为 perftest*。
// 在 App 进程和 Shizuku shell 进程里分别跑 CPU / QNN-GPU / QNN-HTP(NPU) 三档，测加载与每步耗时。
plugins {
    id("com.android.application")
}

// qnntest-4：默认 ORT 1.22.0（与 qnntest-3 相同）；-PperftestOrt=1.29.0 构建对照包（mobile-rvc 用的版本）
val perftestOrt = (project.findProperty("perftestOrt") as String?) ?: "1.29.0"
// qnntest-6：默认不打包 libQnn*.so（按需导入/下载）；-PperftestBundled=true 恢复打包
// qnntest-7：-PperftestWebgpu=true 改用通用 onnxruntime-android 1.32.0（带 WebGPU EP，不带 QNN）
val perftestWebgpu = (project.findProperty("perftestWebgpu") as String?) == "true"
val perftestBundled = (project.findProperty("perftestBundled") as String?) == "true"
// qnntest-9：-PperftestLitert=true 加 LiteRT CompiledModel + MediaTek NeuroPilot（天玑 NPU），ORT 用通用 onnxruntime-android 1.32.0（同 7c）
//   带了 Google Maven 的 litert-npu-runtime-mediatek（libLiteRtCompilerPlugin_MediaTek / libLiteRtDispatch_MediaTek）：
//   再分发许可未确认，这种包只作私下测试，不附到公开 Release
val perftestLitert = (project.findProperty("perftestLitert") as String?) == "true"
val litertVersion = "2.4.2"
// perftest-1.3（versionCode 4）：卡死时界面不再无响应 + 可导出上次日志；1.2（vc3）：「停止」+ 12 单项超时；1.1（vc2）：状态栏 + 完成提示。版本号自 perftest-1.0 重新起（= 原 qnntest-9c-litert / versionCode 13）；CI 产物名 MicMask-perftest-<perftestVersion>
val perftestVersion = "1.3"

android {
    namespace = "com.taocrypt.micmask.perftest"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.taocrypt.micmask.perftest"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "perftest-$perftestVersion" + (if (perftestLitert) "" else "-nolitert") + (if (perftestWebgpu) "-webgpu" else "") + (if (perftestOrt != "1.29.0") "-ort$perftestOrt" else "") + (if (perftestBundled) "-bundled" else "")
        ndk { abiFilters += listOf("arm64-v8a") }
    }
    val signingProps = (project.findProperty("signingProps") as String?)?.let { path ->
        Properties().apply { FileInputStream(path).use { load(it) } }
    }
    signingConfigs {
        if (signingProps != null) create("taocrypt") {
            storeFile = file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
            storeType = "pkcs12"
        }
    }
    buildTypes {
        if (signingProps != null) {
            getByName("debug") { signingConfig = signingConfigs.getByName("taocrypt") }
            getByName("release") { signingConfig = signingConfigs.getByName("taocrypt") }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        // QNN 的 skel 库要以独立文件存在（DSP 侧按路径加载），必须解包到 lib 目录
        jniLibs { useLegacyPackaging = true; if (!perftestBundled) excludes += "**/libQnn*.so" }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
    // qnntest-9 的 LiteRT 代码只在带 LiteRT 的构建里编译；默认构建用 src/nolitert 的空实现
    sourceSets["main"].kotlin.srcDir(if (perftestLitert) "src/litert/kotlin" else "src/nolitert/kotlin")
}

dependencies {
    if (perftestWebgpu || perftestLitert) implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    else implementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:$perftestOrt")
    if (perftestLitert) {
        implementation("com.google.ai.edge.litert:litert:$litertVersion")
        implementation("com.google.ai.edge.litert:litert-npu-runtime-mediatek:$litertVersion")
    }
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
