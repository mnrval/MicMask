package com.taocrypt.micmask

import android.content.Context
import android.os.Environment
import java.io.File
import java.io.FileOutputStream

/**
 * 模型仓库。
 *
 * 双目录查找（谁有文件用谁）：
 *  1. 外部私有目录 Android/data/com.taocrypt.micmask/files/models/  —— adb push / 文件管理器都能放
 *  2. 内部私有目录 /data/data/com.taocrypt.micmask/files/models/    —— 沙盒内一定可写（run-as 拷贝）
 *
 * 注意 Android 11+ 的一个坑：
 *  - adb push 到外部目录会把文件属主留成 shell，App 有时仍读不到；
 *  - 而 `run-as` 进程的 SELinux 域是 runas_app，过不了 /sdcard 的 FUSE，写不进去。
 *  所以真机/模拟器灌模型时，走「adb push 到 /data/local/tmp → run-as cp 到内部目录」最稳。
 *
 * 三件套：
 *  - atri_net_g_t1024_q8.onnx   45.4MB  合成器（INT8 静态量化）
 *  - hubert_dyn8.onnx          116.8MB  内容特征（INT8 动态量化）
 *  - rmvpe_q8.onnx              94.0MB  音高（INT8 静态量化）
 *  - index_mobile.bin           30.1MB  faiss IVF 检索结构（可选）
 */
object ModelStore {

    const val NET_G = "atri_net_g_t1024_q8.onnx"
    const val HUBERT = "hubert_dyn8.onnx"
    const val RMVPE = "rmvpe_q8.onnx"
    /** FCPE 音高模型（可选，按需下载，见 FcpeStore）；不放进 [optional]，文件变声的模型列表里不显示 */
    const val FCPE = "fcpe_q8.onnx"
    const val INDEX = "index_mobile.bin"
    /** 实时变声用的流式合成器（48k，可选）。标准名（见 [SynthNames]），手机上的文件名用 [voiceFile] 换算 */
    const val LIVE_NETG = "micmask_stream_qdq.onnx"
    /** 兼容模式：直接导入的 w-okada voice-changer 导出 ONNX（整段动态长度、fp32），存成 <音色>_stream_compat.onnx */
    const val COMPAT_CANON = "micmask_stream_compat.onnx"
    /** 流式合成器候选（标准名）：App 启动实时时逐个测速，用最快的 */
    val LIVE_NETG_ALL = listOf("micmask_stream_qdq.onnx", "micmask_stream_b50_qdq.onnx", "micmask_stream_fp32.onnx", "micmask_stream_d8.onnx", COMPAT_CANON)
    /** 默认音色在手机上的合成器文件名（atri48_stream_*.onnx，文件名不变） */
    val DEFAULT_VOICE_NETG get() = LIVE_NETG_ALL.map { voiceFile(DEFAULT_VOICE, it) }

    val required = listOf(NET_G, HUBERT, RMVPE)
    /** 磁盘上的文件名（模型状态、导入识别、清单校验用）：默认音色的合成器按它的实际文件名 */
    val optional get() = listOf(INDEX) + DEFAULT_VOICE_NETG

    /** 实时变声要交给 shell 的模型：特征 + 本机有的合成器（有量化版时不传 d8，ARM 上它最慢） */
    fun liveNames(ctx: Context): List<String> {
        val v = currentVoice(ctx) ?: return listOf(HUBERT, RMVPE)
        // MeanVC2 声纹音色（feat/meanvc2）：送 MeanVC2 套装 + 声纹文件（shell 侧统一叫 mv2_voice.emb），不送 RVC 合成器
        if (isMv2(ctx, v)) {
            // 套装没下载时 locate 找不到 → 不送；shell 加载时报「缺 MeanVC2 模型」显示在状态行
            return listOf(HUBERT, RMVPE) + MeanVc2Stream.SHELL.values + mv2Emb(v) + voiceprintNames(ctx) + focusNames(ctx) + fcpeNames(ctx) + BweSr.liveNames(ctx)
        }
        val netg = LIVE_NETG_ALL.map { voiceFile(v, it) }.filter { locate(ctx, it) != null }
            .let { l -> if (l.size > 1) l.filterNot { it.endsWith("_d8.onnx") } else l }
        return listOf(HUBERT, RMVPE) + netg + listOfNotNull(voiceFile(v, LIVE_INDEX).takeIf { locate(ctx, it) != null }) + voiceprintNames(ctx) + focusNames(ctx) + fcpeNames(ctx)
    }
    /** FCPE 音高模型：下载过就一起交给 shell（不管选没选），变声中切换音高算法不用重传模型 */
    private fun fcpeNames(ctx: Context): List<String> = listOfNotNull(FCPE.takeIf { FcpeStore.ready(ctx) })
    /** 声纹门限模型：下载过就一起交给 shell（不管开关），变声中开关声纹门限即时生效，不用重传模型 */
    private fun voiceprintNames(ctx: Context): List<String> = listOfNotNull(SpeakerEmbedder.MODEL.takeIf { Voiceprint.modelReady(ctx) })
    /** 声纹聚焦（Alkove）模型：三个都下载齐了就一起交给 shell（不管模式），变声中切到聚焦即时生效 */
    private fun focusNames(ctx: Context): List<String> = if (AlkoveStore.modelsReady(ctx)) AlkoveStore.FILES else emptyList()

    // ---------------------------------------------------------------- 多音色
    /** 实时音色文件：<音色>_stream[_b50]_<qdq|fp32|d8>.onnx；DEFAULT_VOICE 是默认音色 ID（手机上默认音色的文件前缀），与标准名前缀 [SynthNames.CANON] 无关 */
    val VOICE_RE = Regex("^(.+?)_stream(_b50)?_(qdq|fp32|d8|compat)\\.onnx$")
    /** 音色的检索索引（由 RVC .index 转成 ATRIIDX1）：<音色>_stream_index.bin */
    val INDEX_RE = Regex("^(.+?)_stream_index\\.bin$")
    /** MeanVC2 声纹音色：<音色>_mv2.emb（256 个浮点数，文本，提取声纹时生成） */
    val MV2_RE = Regex("^(.+?)_mv2\\.emb$")
    fun mv2Emb(v: String) = "${v}_mv2.emb"
    fun isMv2(ctx: Context, v: String) = locate(ctx, mv2Emb(v)) != null
    /**
     * App 进程内（录播转换、电脑联动）给 [LiveRvc] 的文件定位：标准名换成该音色的文件；
     * shell 名 mv2_voice.emb 换成该音色的 <音色>_mv2.emb（RVC 音色没有这个文件，返回 null，引擎按 RVC 走）。
     */
    fun engineLocate(ctx: Context, voice: String, canon: String): File? = when {
        canon == MeanVc2Stream.SHELL_EMB -> locate(ctx, mv2Emb(voice))
        SynthNames.isCanon(canon) -> locate(ctx, voiceFile(voice, canon))
        else -> locate(ctx, canon)
    }
    /** 检索索引标准名 */
    const val LIVE_INDEX = "micmask_stream_index.bin"
    /** 默认音色 ID（也是手机上默认音色文件的前缀 atri48_stream_*；alias_ / bench_ 键、仓库清单都用它），不是标准名前缀 */
    const val DEFAULT_VOICE = "atri48"
    /** 把标准名（micmask_stream_xxx）换成某个音色的文件名 */
    fun voiceFile(voice: String, canonical: String) = SynthNames.voiceFile(voice, canonical)
    /** 发给 shell 时统一用标准名（micmask_stream_xxx），shell 侧不用管音色 */
    fun canonicalName(file: String): String =
        if (MV2_RE.matches(file)) MeanVc2Stream.SHELL_EMB
        else (VOICE_RE.matchEntire(file) ?: INDEX_RE.matchEntire(file))?.let { SynthNames.canonOf(file, it.groupValues[1]) } ?: file
    fun voiceLabel(v: String) = if (v == DEFAULT_VOICE) tr("默认音色") else v
    /** 该音色只有兼容模式模型（w-okada 导出，没转流式版） */
    fun isCompatOnly(ctx: Context, v: String): Boolean {
        val fs = voiceFiles(ctx, v).map { it.name }.filter { it.endsWith(".onnx") }
        return fs.isNotEmpty() && fs.all { it.endsWith("_stream_compat.onnx") }
    }

    /**
     * 检查一个 ONNX 是不是 w-okada voice-changer 导出的 RVC 模型（输入 feats/p_len/pitch/pitchf/sid）。
     * 返回 null 表示可以作为兼容模式导入，否则返回不能导入的原因。
     */
    fun checkCompatOnnx(f: File): String? = runCatching {
        val env = ai.onnxruntime.OrtEnvironment.getEnvironment()
        env.createSession(f.absolutePath, ai.onnxruntime.OrtSession.SessionOptions()).use { s ->
            val ins = s.inputInfo
            if ("feats" !in ins || "p_len" !in ins) return tr("不是 RVC 模型（缺 feats/p_len 输入）")
            if ("pitch" !in ins || "pitchf" !in ins) return tr("只支持带音高（f0）的模型")
            val ft = (ins["feats"]!!.info as? ai.onnxruntime.TensorInfo)
            if (ft?.type != ai.onnxruntime.OnnxJavaType.FLOAT) return tr("只支持 fp32 模型（导出时关掉半精度）")
            val m = s.metadata.customMetadata["metadata"]?.let { org.json.JSONObject(it) }
            val emb = m?.optInt("embChannels", 0)?.takeIf { it > 0 } ?: ft.shape.getOrNull(2)?.toInt() ?: 0
            val layer = m?.optInt("embOutputLayer", if (emb == 256) 9 else 12) ?: if (emb == 256) 9 else 12
            val proj = m?.optBoolean("useFinalProj", emb == 256) ?: (emb == 256)
            val ok = (emb == 768 && layer == 12 && !proj) || (emb == 256 && layer == 9 && proj)
            if (!ok) return tr("不支持的特征：{0} 维 第 {1} 层（只支持 hubert_base v1/v2）", emb, layer)
            null
        }
    }.getOrElse { tr("读取模型失败：{0}", it.message) }
    /** 用户给音色起的显示名（编辑），没起就用默认 */
    fun voiceLabel(ctx: Context, v: String): String =
        ctx.getSharedPreferences("live", 0).getString("alias_$v", null)?.takeIf { it.isNotBlank() } ?: voiceLabel(v)
    fun setVoiceAlias(ctx: Context, v: String, alias: String) {
        ctx.getSharedPreferences("live", 0).edit().putString("alias_$v", alias.trim()).apply()
    }
    /** 某音色的全部文件（两个目录） */
    fun voiceFiles(ctx: Context, v: String): List<File> = candidateDirs(ctx).flatMap { d ->
        d.listFiles()?.filter { it.isFile && (VOICE_RE.matchEntire(it.name) ?: INDEX_RE.matchEntire(it.name) ?: MV2_RE.matchEntire(it.name))?.groupValues?.get(1) == v } ?: emptyList()
    }.let { fs -> staleExternal(ctx).let { st -> if (st.isEmpty()) fs else fs.filterNot { it.parentFile == externalDir(ctx) && it.name in st } } }
    fun hasIndex(ctx: Context, v: String) = locate(ctx, voiceFile(v, LIVE_INDEX)) != null
    fun voiceSize(ctx: Context, v: String): Long = voiceFiles(ctx, v).sumOf { it.length() }
    /** 删除音色：删文件 + 测速缓存 + 别名 */
    fun deleteVoice(ctx: Context, v: String): Int {
        val fs = voiceFiles(ctx, v)
        fs.forEach { OrtLoad.dropCache(it); NeonVocoder.dropCache(it); it.delete() }
        ctx.getSharedPreferences("live", 0).edit().remove("bench_$v").remove("alias_$v").apply()
        return fs.size
    }
    /** 只有文件变声用的模型（合成器 + 检索索引）；hubert/rmvpe 实时也要用，不在这里删 */
    val FILE_ONLY = listOf(NET_G, INDEX)
    fun fileOnlyBytes(ctx: Context): Long = FILE_ONLY.sumOf { n -> candidateDirs(ctx).sumOf { File(it, n).takeIf { f -> f.isFile }?.length() ?: 0L } }
    /** 删除文件变声模型，返回释放的字节数 */
    fun deleteFileModels(ctx: Context): Long {
        var b = 0L
        for (d in candidateDirs(ctx)) for (n in FILE_ONLY) {
            val f = File(d, n)
            if (f.isFile) { b += f.length(); OrtLoad.dropCache(f); NeonVocoder.dropCache(f); f.delete() }
        }
        return b
    }
    fun voices(ctx: Context): List<String> = candidateDirs(ctx)
        .flatMap { d -> d.listFiles()?.filter { it.isFile && it.length() > 1024 }?.mapNotNull { (VOICE_RE.matchEntire(it.name) ?: MV2_RE.matchEntire(it.name))?.groupValues?.get(1) } ?: emptyList() }
        .distinct().sortedBy { if (it == DEFAULT_VOICE) "" else it }
    fun currentVoice(ctx: Context): String? {
        val all = voices(ctx)
        val want = ctx.getSharedPreferences("live", 0).getString("voice", DEFAULT_VOICE)
        return if (want in all) want else all.firstOrNull()
    }

    /** 外部私有目录：Android/data/com.taocrypt.micmask/files/models */
    fun externalDir(ctx: Context): File =
        File(ctx.getExternalFilesDir(null) ?: File(ctx.filesDir, "ext"), "models")

    /** 内部私有目录：/data/data/com.taocrypt.micmask/files/models */
    fun internalDir(ctx: Context): File = File(ctx.filesDir, "models")

    /** 搜索顺序：外部优先（方便随时替换），再内部；外部删不掉的同名旧副本除外（见 [staleExternal]，locate 对它优先内部） */
    fun candidateDirs(ctx: Context): List<File> {
        val internal = internalDir(ctx)
        val external = externalDir(ctx)
        if (File(internal, ".pth-ready").isDirectory) {
            try { PthInstall.recover(internal, external) }
            catch (e: Exception) { L.w("待完成的音色安装：${e.message}") }
        }
        return listOf(external, internal)
    }

    /** 按文件名在候选目录里定位，找不到返回 null */
    fun locate(ctx: Context, name: String): File? {
        // MeanVC2 套装存在 MeanVc2Store 自己的目录，交给 shell 时用 mv2_<文件名>
        MeanVc2Stream.SHELL.entries.firstOrNull { it.value == name }?.let { (g, _) ->
            return File(MeanVc2Store.dir(ctx), MeanVc2Stream.FILES.getValue(g)).takeIf { it.isFile && it.length() > 1024 }
        }
        // 高频补全模型（mv2_sr_*）：按当前设置映射到 MeanVc2Store 的 sr/ 下
        if (name.startsWith(BweSr.SHELL_PREFIX)) return BweSr.locateShell(ctx, name)
        val dirs = candidateDirs(ctx)
        val marker = File(internalDir(ctx), ".pth-ready/voice")
        if (marker.isFile && PthInstall.suffixes.any(name::endsWith)) {
            val pending = runCatching { marker.readText() }.getOrNull()
            if (pending == null || PthInstall.suffixes.any { name == pending + it }) return null
        }
        // 外部同名旧副本删不掉（外部目录不可写）时，这个名字优先用内部目录的新文件
        val order = if (name in staleExternal(ctx)) dirs.reversed() else dirs
        return order.map { File(it, name) }.firstOrNull { it.exists() && it.length() > 1024 }
    }

    /** 外部删不掉、内部已有新文件的名字（见 [PthInstall.dropExternal]）；内部那份不在了就不算，仍用外部 */
    fun staleExternal(ctx: Context): Set<String> {
        val internal = internalDir(ctx)
        return PthInstall.staleExternal(internal, externalDir(ctx)).filterTo(HashSet()) { File(internal, it).let { f -> f.isFile && f.length() > 1024 } }
    }

    /** 新文件写进内部目录后删外部同名旧副本；删不掉只记日志，查找时优先内部 */
    fun dropExternal(ctx: Context, name: String, what: String) =
        PthInstall.dropExternal(internalDir(ctx), externalDir(ctx), name, what)

    /** 展示用主目录：优先返回真的装着东西的那个 */
    fun primaryDir(ctx: Context): File =
        candidateDirs(ctx).firstOrNull { d -> d.listFiles()?.any { it.isFile } == true }
            ?: externalDir(ctx)

    fun modelDir(ctx: Context): File = primaryDir(ctx).let { d ->
        if (d == externalDir(ctx)) Dirs.extOrInternal(d, internalDir(ctx), "模型目录") else d.also { it.mkdirs() }
    }

    /** 两个目录都给出来，便于排查 */
    fun modelDirHint(ctx: Context): String = candidateDirs(ctx).joinToString("\n") { it.absolutePath }

    class Status(
        val items: List<Item>,
    ) {
        val ready: Boolean get() = required.all { name -> items.first { it.name == name }.present }
    }

    class Item(val name: String, val present: Boolean, val sizeBytes: Long, val required: Boolean)

    fun status(ctx: Context): Status {
        val items = (required.map { it to true } + optional.map { it to false }).map { (n, req) ->
            val f = locate(ctx, n)
            Item(n, f != null, f?.length() ?: 0L, req)
        }
        return Status(items)
    }

    // ---------------------------------------------------------------- 全量包自动导入

    /**
     * 把打包进 APK 的模型释放到工作目录 —— 「装完就能用」的关键一环。
     *
     * 只在**全量包**（`model_assets/models/` 里有东西）时才有活干；
     * 轻量包 assets 里没有 models/ 目录，这里会立刻返回 0，不影响原来的 adb push 流程。
     *
     * 已存在且大小一致的文件直接跳过 —— 所以重复调用是幂等的，
     * 用户自己替换过的模型也不会被覆盖。
     *
     * @param onProgress 已复制文件数 / 总文件数 的回调（切后台线程前会调到 UI）
     * @return 实际复制的文件数
     */
    fun ensureExtractedFromAssets(
        ctx: Context,
        onProgress: ((done: Int, total: Int, name: String) -> Unit)? = null,
    ): Int {
        val names = try {
            ctx.assets.list("models")?.filter { !it.isNullOrBlank() }?.sorted() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        if (names.isEmpty()) return 0

        val dir = Dirs.extOrInternal(externalDir(ctx), internalDir(ctx), "导入内置模型")   // 外部建不出改用内部（查找两处都认）
        var done = 0
        var copied = 0

        for (n in names) {
            val dst = File(dir, n)
            val assetSize = assetSizeOf(ctx, "models/$n")
            done++
            // 大小一致 = 已经导过了（也覆盖「用户自己替换成别的同内容模型」的情况）
            val upToDate = dst.exists() && dst.length() > 1024 &&
                (assetSize <= 0 || dst.length() == assetSize)
            if (upToDate) {
                onProgress?.invoke(done, names.size, n)
                continue
            }
            try {
                ctx.assets.open("models/$n").use { ins ->
                    FileOutputStream(dst).use { outs -> ins.copyTo(outs, 1 shl 20) }
                }
                copied++
                L.i("导入模型 $n ($(%.1f MB))".format(dst.length() / 1048576.0))
            } catch (t: Throwable) {
                L.w("导入模型 $n 失败：${t.message}")
                // 半截文件必须删掉，否则下次会被当成「已存在」而永久损坏
                runCatching { if (dst.exists()) dst.delete() }
            }
            onProgress?.invoke(done, names.size, n)
        }
        return copied
    }

    /**
     * 读 assets 里某个文件的字节数。
     *
     * `.onnx` / `.bin` / `.data` 在 build.gradle.kts 里声明了 noCompress，
     * 所以正常情况下 openFd() 能拿到真实长度；万一被压缩了就退化成 -1，
     * 此时跳过「大小比对」改用「存在即跳过」。
     */
    private fun assetSizeOf(ctx: Context, path: String): Long = try {
        ctx.assets.openFd(path).use { it.length }
    } catch (e: Exception) {
        -1L
    }

    /** assets 里是否带了模型（= 这是全量包） */
    fun hasBundledModels(ctx: Context): Boolean = try {
        !ctx.assets.list("models").isNullOrEmpty()
    } catch (e: Exception) {
        false
    }

    fun externalRootHint(): String =
        Environment.getExternalStorageDirectory().absolutePath
}
