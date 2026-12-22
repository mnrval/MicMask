package com.taocrypt.micmask

import ai.onnxruntime.OrtEnvironment
import android.content.Context
import android.net.Uri
import micmask.core.PthImport
import java.io.File
import java.util.zip.ZipInputStream

/**
 * 手机上把 RVC .pth 转成 MicMask 流式模型（标准档 0.35 s + 省电档 0.55 s）。
 * 模板包 assets/pthkit.zip：<v1|v2>_<32|40|48>k_L<35|55>_{f32,qdq}.onnx + .plan，cal.bin 为 8 段校准特征。
 * 只支持带音高（f0=1）的 v1/v2 推理模型；不含 index 检索。
 */
object PthConvert {

    /** @return 音色 id（生成标准档+省电档两个文件） */
    fun run(ctx: Context, uri: Uri, displayName: String, progress: (String) -> Unit): String =
        PthInstall.convertOnce(uri.toString(), displayName) { convert(ctx, uri, displayName, progress) }

    private fun convert(ctx: Context, uri: Uri, displayName: String, progress: (String) -> Unit): String {
        val mem = PthImport.MemWatch()
        try {
            return convert(ctx, uri, displayName, progress, mem)
        } catch (e: OutOfMemoryError) {
            // 低端机 Java 堆上限小（如 256 MB）。给人看得懂的提示，原始异常进日志
            L.e("pth 导入 $displayName 内存不足：$mem", e)
            throw IllegalStateException(tr("内存不足，转换失败（本机给 App 的内存上限 {0} MB）。请关掉其他应用后重试；仍不行请带日志反馈", PthImport.heapMaxMb()), e)
        } finally {
            L.i("pth 导入内存 $displayName：$mem")
        }
    }

    private fun convert(ctx: Context, uri: Uri, displayName: String, progress: (String) -> Unit, mem: PthImport.MemWatch): String {
        mem.mark("开始")
        val work = java.nio.file.Files.createTempDirectory(ctx.cacheDir.toPath(), "pthimport-").toFile()
        try {
            progress(tr("读取 .pth"))
            val pthFile = File(work, "in.pth")
            ctx.contentResolver.openInputStream(uri)!!.use { i -> pthFile.outputStream().use { i.copyTo(it, 1 shl 20) } }
            PthImport.openPth(pthFile).use { p ->
                val inf = PthImport.info(p)
                L.i("pth 导入 $displayName：version=${inf.version} sr=${inf.sr} f0=${inf.f0} ups=${inf.upsample} vocoder=${inf.vocoder ?: "-"} 说话人=${inf.speakers}；堆上限 ${PthImport.heapMaxMb()}MB")
                if (!PthImport.vocoderSupported(inf.vocoder))
                    throw IllegalArgumentException(tr("不支持该声码器（{0}）：只能导入用 HiFi-GAN 声码器训练的 RVC 模型。Applio 训练时「声码器」请选 HiFi-GAN", inf.vocoder ?: "?"))
                if (inf.f0 != 1) throw IllegalArgumentException(tr("不支持无音高（f0=0）模型"))
                if (inf.version != "v1" && inf.version != "v2") throw IllegalArgumentException(tr("不支持的版本 {0}", inf.version))
                if (inf.sr !in listOf(32000, 40000, 48000)) throw IllegalArgumentException(tr("不支持的采样率 {0}", inf.sr))
                val base = "${inf.version}_${inf.sr / 1000}k"
                val need = setOf("cal.bin") + listOf("L35", "L55").flatMap { l -> listOf("${base}_$l.plan", "${base}_${l}_f32.onnx", "${base}_${l}_qdq.onnx") }
                ctx.assets.open("pthkit.zip").use { a -> ZipInputStream(a.buffered()).use { z ->
                    while (true) { val e = z.nextEntry ?: break
                        if (e.name in need) File(work, e.name).outputStream().use { z.copyTo(it) } } } }
                val miss = need.filter { !File(work, it).exists() }
                if (miss.isNotEmpty()) throw IllegalStateException(tr("模板缺失：{0}", miss.joinToString()))
                val emb = if (inf.version == "v2") 768 else 256
                val cal = PthImport.readCal(File(work, "cal.bin"), emb)
                val vid = displayName.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}-]+"), "_").trim('_').ifEmpty { "pth" }
                val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
                val env = OrtEnvironment.getEnvironment()
                val threads = (Runtime.getRuntime().availableProcessors() / 2).coerceIn(2, 4)
                val staged = java.nio.file.Files.createTempDirectory(dir.toPath(), ".pth-stage-").toFile()
                mem.mark("模板就绪")
                // 两档配方相同（现有模板都是）时只算一次权重；fp32 权重写临时文件、量化时按张量 mmap 读回，不整表常驻 Java 堆
                var w: PthImport.FileWeights? = null; var wPlan: PthImport.Plan? = null
                try {
                    for ((l, suffix) in listOf("L35", "L55").zip(PthInstall.suffixes)) {
                        val tier = if (l == "L35") tr("标准档") else tr("省电档")
                        val plan = PthImport.parsePlan(File(work, "${base}_$l.plan").readText())
                        val prev = wPlan; val had = w
                        val cur: PthImport.FileWeights
                        if (had != null && prev != null && PthImport.sameRecipe(prev, plan)) {
                            L.i("pth 导入 $l：配方与上一档相同，复用权重"); cur = had
                        } else {
                            had?.close(); w = null
                            val t1 = System.currentTimeMillis()
                            cur = PthImport.weightsToFile(p, plan, File(work, "w_$l.f32")) { mem.sample() }
                            w = cur; wPlan = plan
                            L.i("pth 导入 $l：权重 ${cur.file.length() shr 20}MB 已写临时文件，用时 ${System.currentTimeMillis() - t1}ms")
                        }
                        mem.mark("$l 权重")
                        val dst = File(staged, vid + suffix)
                        val t0 = System.currentTimeMillis()
                        PthImport.build(env, plan, cur, File(work, "${base}_${l}_f32.onnx"), File(work, "${base}_${l}_qdq.onnx"), cal, emb,
                            File(work, "tmp_f32.onnx"), dst, threads) { s, _ -> mem.sample(); progress("$tier · ${trStep(s)}") }
                        mem.mark("$l 完成")
                        L.i("pth 导入 → ${dst.name} ${dst.length() shr 20}MB，用时 ${System.currentTimeMillis() - t0}ms")
                    }
                    w?.close(); w = null
                    PthInstall.publish(dir, ModelStore.externalDir(ctx), staged, vid)
                    return vid
                } finally { w?.close(); staged.deleteRecursively() }
            }
        } finally { work.deleteRecursively() }
    }

    private fun trStep(s: String): String = when {
        s.startsWith("校准 ") -> tr("校准 {0}", s.removePrefix("校准 "))
        s.startsWith("拼装") -> tr("拼装模型")
        s == "量化" -> tr("量化")
        else -> tr("完成")
    }
}

/** RVC .index → <音色>_stream_index.bin */
object IndexConvert {
    /** AI 页「高级」检索条数上限的取值：1 万（默认，与旧版一致）/ 3 万 / 全部 */
    const val CAP_KEY = "ai_index_cap"
    const val CAP_DEFAULT = 10000
    val CAPS = intArrayOf(10000, 30000, Int.MAX_VALUE)
    fun cap(ctx: Context): Int = Prefs.main(ctx).getInt(CAP_KEY, CAP_DEFAULT).let { if (it in CAPS) it else CAP_DEFAULT }

    /** 保留向量 kept×d×4 最多占本进程 Java 堆上限的 40%；不压到 1 万以下（旧版默认值，原本就能跑） */
    fun memBudget(): Long = (Runtime.getRuntime().maxMemory() * 0.4).toLong().coerceAtLeast(CAP_DEFAULT * 768L * 4)
    /** 按内存估算 v2（768 维）最多能留多少条，给界面提示用 */
    fun maxKeepV2(): Int = micmask.core.FaissImport.maxKeep(768, memBudget())

    fun run(ctx: Context, uri: Uri, vid: String): micmask.core.FaissImport.Info {
        val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
        val dst = File(dir, ModelStore.voiceFile(vid, ModelStore.LIVE_INDEX))
        val cap = cap(ctx); val budget = memBudget()
        lateinit var inf: micmask.core.FaissImport.Info
        writeAtomic(dst) { tmp ->
            inf = ctx.contentResolver.openInputStream(uri)!!.use { micmask.core.FaissImport.convert(it, tmp, cap = cap, maxBytes = budget) }
        }
        L.i("index 导入 → ${dst.name}：原 ${inf.ntotal} 条，上限 ${if (cap == Int.MAX_VALUE) "全部" else cap}，保留 ${inf.kept} 条 × ${inf.d} 维，" +
            "${inf.nlist} 簇→${inf.lists} 组，${dst.length() shr 20}MB；堆上限 ${Runtime.getRuntime().maxMemory() shr 20}MB，预算 ${budget shr 20}MB" +
            if (inf.memCapped) "（按内存降到 ${inf.limit} 条）" else "")
        return inf
    }

    /** 给 .index 找音色：同批导入的 .pth 只有一个就用它；否则找文件名里包含的音色名（取最长） */
    fun pickVoice(ctx: Context, fileName: String, batch: List<String>): String? {
        if (batch.size == 1) return batch[0]
        val n = fileName.lowercase()
        return (batch + ModelStore.voices(ctx)).distinct().filter { it.length >= 2 && n.contains(it.lowercase()) }.maxByOrNull { it.length }
    }
}
