package com.taocrypt.micmask

import android.content.Context
import com.taocrypt.micmask.repo.ModelRepo
import com.taocrypt.micmask.repo.VoicePreview
import org.json.JSONObject
import java.io.File

/**
 * MeanVC2 模型的下载与存放（feat/meanvc2）。
 *
 * 与其他模型一样只走「设置 → 模型仓库」里用户启用的仓库，App 内不写任何地址：
 * 清单 = 仓库 models.json 同目录下的 meanvc2/hashes.json（不改 models.json）。
 * url 以 / 开头按仓库站点解析（CNB LFS 直链），其余相对 hashes.json；有 parts 的按顺序拼接后整体校验 size + sha256
 * （复用 ModelRepo.receive：.part → 校验 → 改名）。多个仓库按顺序试，第一个成功的为准。
 * 存 filesDir/meanvc2/，文件名同仓库 path。两套：
 *  - stream_int8（实时变声：fbank、asr、dit、vocos、gtm，约 74 MB），记录在 .ok.json；
 *  - speaker_int8（P2 提取声纹的说话人编码器 speaker/speaker.int8.onnx，约 387 MB，CC BY-SA 3.0），记录在 .ok_speaker.json，
 *    只在提取声纹时下载；分片多（275 段），每段先落到 speaker/.parts/ 下，中断后再下只补缺的段（断点续传），拼好后整体校验。
 */
object MeanVc2Store {
    private const val SET = "stream_int8"
    const val SPEAKER_SET = "speaker_int8"
    /** 分片多于这个数的文件按段落盘、可跨次续传（说话人编码器 275 段；实时套装各文件 ≤13 段，仍走原来的整文件接收） */
    private const val STAGED_PARTS = 20

    fun dir(ctx: Context) = File(ctx.filesDir, "meanvc2")

    private fun meta(ctx: Context) = File(dir(ctx), ".ok.json")
    private fun speakerMeta(ctx: Context) = File(dir(ctx), ".ok_speaker.json")

    /** 5 个文件都在且与上次校验通过时记录的大小一致 */
    fun ready(ctx: Context): Boolean {
        val m = runCatching { JSONObject(meta(ctx).readText()) }.getOrNull() ?: return false
        return MeanVc2Stream.FILES.values.all { f -> File(dir(ctx), f).let { it.isFile && it.length() == m.optLong(f, -1) } }
    }

    /** 实时套装占用（字节），不含说话人编码器 */
    fun sizeBytes(ctx: Context): Long = MeanVc2Stream.FILES.values.sumOf { File(dir(ctx), it).takeIf { f -> f.isFile }?.length() ?: 0L }

    /** 实时套装占用（MB），不含说话人编码器 */
    fun sizeMb(ctx: Context): Long = sizeBytes(ctx) shr 20

    /** 删除实时套装（说话人编码器另由 [deleteSpeaker] 删） */
    fun delete(ctx: Context) {
        MeanVc2Stream.FILES.values.forEach { File(dir(ctx), it).let { f -> OrtLoad.dropCache(f); f.delete() } }
        meta(ctx).delete()
    }

    // ---------------------------------------------------------------- 说话人编码器（P2 提取声纹）
    /** 编码器文件（上次校验通过时 hashes.json 里 sets.speaker_int8 的 .onnx）；没下好返回 null */
    fun speakerFile(ctx: Context): File? {
        val m = runCatching { JSONObject(speakerMeta(ctx).readText()) }.getOrNull() ?: return null
        val keys = m.keys().asSequence().toList()
        if (keys.isEmpty()) return null
        if (!keys.all { k -> File(dir(ctx), k).let { it.isFile && it.length() == m.optLong(k, -1) } }) return null
        return keys.firstOrNull { it.endsWith(".onnx") }?.let { File(dir(ctx), it) }
    }

    fun speakerReady(ctx: Context) = speakerFile(ctx) != null

    /** 编码器（含没下完的分片）占用（MB） */
    fun speakerSizeMb(ctx: Context): Long =
        File(dir(ctx), "speaker").walkTopDown().filter { it.isFile }.sumOf { it.length() } shr 20

    fun deleteSpeaker(ctx: Context) {
        speakerMeta(ctx).delete()
        File(dir(ctx), "speaker").deleteRecursively()
    }

    /** 仓库清单里说话人编码器套装的总大小（字节），给首次使用弹窗显示实际大小；取不到抛异常 */
    fun speakerBytes(repos: List<String>): Long {
        if (repos.isEmpty()) throw java.io.IOException(tr("没有启用的模型仓库"))
        val errs = ArrayList<String>()
        for (repo in repos) {
            val r = runCatching {
                val hu = hashesUrl(repo)
                val (_, items) = setItems(JSONObject(get(hu)), SPEAKER_SET)
                items.sumOf { it.getLong("size") }
            }
            r.getOrNull()?.let { return it }
            errs += repo.substringAfter("://").take(40) + "：" + (r.exceptionOrNull()?.message ?: "?")
        }
        throw java.io.IOException(errs.joinToString("；"))
    }

    // ---------------------------------------------------------------- 高频补全（BweSr）：sr_lavasr_fp16 / sr_lavasr_int8 / sr_novasr
    private fun srMeta(ctx: Context, set: String) = File(dir(ctx), ".ok_$set.json")

    /** 集合 [set] 的文件（上次校验通过时记录的路径与大小都对上）；没下好返回 null */
    fun srFile(ctx: Context, set: String): File? {
        val m = runCatching { JSONObject(srMeta(ctx, set).readText()) }.getOrNull() ?: return null
        val keys = m.keys().asSequence().toList()
        if (keys.isEmpty() || !keys.all { k -> File(dir(ctx), k).let { it.isFile && it.length() == m.optLong(k, -1) } }) return null
        return keys.firstOrNull { it.endsWith(".onnx") }?.let { File(dir(ctx), it) }
    }

    fun srReady(ctx: Context, set: String) = srFile(ctx, set) != null

    /** 已下载的高频补全模型占用（字节） */
    fun srBytes(ctx: Context): Long = File(dir(ctx), "sr").walkTopDown().filter { it.isFile }.sumOf { it.length() }

    fun deleteSr(ctx: Context) {
        listOf(BweSr.SET_FP16, BweSr.SET_INT8, BweSr.SET_NOVA).forEach { srMeta(ctx, it).delete() }
        File(dir(ctx), "sr").let { d -> d.listFiles()?.forEach { f -> if (f.isFile) OrtLoad.dropCache(f) }; d.deleteRecursively() }
        L.i("高频补全：已删除模型")
    }

    /** 仓库清单里这几个集合的总大小（字节），给开关弹窗显示实际大小；取不到抛异常 */
    fun setsBytes(repos: List<String>, sets: List<String>): Long {
        if (repos.isEmpty()) throw java.io.IOException(tr("没有启用的模型仓库"))
        val errs = ArrayList<String>()
        for (repo in repos) {
            val r = runCatching { val root = JSONObject(get(hashesUrl(repo))); sets.sumOf { s -> setItems(root, s).second.sumOf { it.getLong("size") } } }
            r.getOrNull()?.let { return it }
            errs += repo.substringAfter("://").take(40) + "：" + (r.exceptionOrNull()?.message ?: "?")
        }
        throw java.io.IOException(errs.joinToString("；"))
    }

    /** 下载高频补全模型集合 [sets]（已就绪的跳过）；[progress] 0..1 按集合平均 */
    fun downloadSr(ctx: Context, repos: List<String>, sets: List<String>, progress: (Float, String) -> Unit) {
        val todo = sets.filterNot { srReady(ctx, it) }
        for ((i, set) in todo.withIndex()) {
            fromRepos(repos) { repo -> downloadFrom(ctx, repo, set, srMeta(ctx, set)) { p, f -> progress((i + p) / todo.size, f) } }
        }
        progress(1f, "")
    }

    /** models.json 的地址 → 同目录 meanvc2/hashes.json */
    fun hashesUrl(repoInput: String): String {
        val mu = ModelRepo.manifestUrl(ModelRepo.normalizeInput(repoInput))
        require(mu.isNotEmpty()) { tr("还没填模型仓库地址") }
        return mu.substringBeforeLast('/') + "/meanvc2/hashes.json"
    }

    private fun get(url: String): String {
        val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
        c.connectTimeout = 15000; c.readTimeout = 30000; c.setRequestProperty("User-Agent", "MicMask")
        try {
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}：$url")
            return c.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
        } finally { c.disconnect() }
    }

    /** 从已启用的仓库 [repos] 下载实时套装；[progress] 0..1。拿不到抛异常，消息给用户看 */
    fun download(ctx: Context, repos: List<String>, progress: (Float, String) -> Unit) {
        if (ready(ctx)) { progress(1f, ""); return }
        fromRepos(repos) { repo -> downloadFrom(ctx, repo, SET, meta(ctx), progress) }
    }

    /** 从已启用的仓库下载说话人编码器（只在提取声纹时调用）；[progress] 里抛异常即中止（已下好的分片保留，下次续传） */
    fun downloadSpeaker(ctx: Context, repos: List<String>, progress: (Float, String) -> Unit) {
        if (speakerReady(ctx)) { progress(1f, ""); return }
        fromRepos(repos) { repo -> downloadFrom(ctx, repo, SPEAKER_SET, speakerMeta(ctx), progress) }
    }

    private fun fromRepos(repos: List<String>, one: (String) -> Unit) {
        if (repos.isEmpty()) throw java.io.IOException(tr("没有启用的模型仓库"))
        val errs = ArrayList<String>()
        for (repo in repos) {
            val r = runCatching { one(repo) }
            if (r.isSuccess) return
            val e = r.exceptionOrNull()
            if (e is java.util.concurrent.CancellationException) throw e
            if (e is InterruptedException) throw e
            val why = e?.let { it.message ?: it.javaClass.simpleName } ?: "?"
            L.w("MeanVC2 模型：仓库 $repo 下载失败：$why")
            errs += repo.substringAfter("://").take(40) + "：" + why
        }
        throw java.io.IOException(errs.joinToString("；"))
    }

    private fun setItems(root: JSONObject, set: String): Pair<List<String>, List<JSONObject>> {
        val want = root.optJSONObject("sets")?.optJSONArray(set)?.let { a -> List(a.length()) { a.getString(it) } }
            ?: throw java.io.IOException(if (set.startsWith("sr_")) tr("仓库里还没有高频补全模型") else tr("仓库里没有 MeanVC2 模型"))
        val files = root.getJSONArray("files")
        val byPath = (0 until files.length()).map { files.getJSONObject(it) }.associateBy { it.getString("path") }
        return want to want.map { p -> byPath[p] ?: throw java.io.IOException(tr("仓库清单缺 {0}", p)) }
    }

    private fun downloadFrom(ctx: Context, repo: String, set: String, metaFile: File, progress: (Float, String) -> Unit) {
        val hu = hashesUrl(repo)
        val (_, items) = setItems(JSONObject(get(hu)), set)
        val total = items.sumOf { it.getLong("size") }.coerceAtLeast(1)
        var done = 0L
        val d = dir(ctx).apply { mkdirs() }
        val ok = JSONObject()
        for (it in items) {
            val path = it.getString("path"); val size = it.getLong("size"); val sha = it.getString("sha256")
            val dst = File(d, path)
            dst.parentFile?.mkdirs()
            val parts = it.optJSONArray("parts")?.let { a -> List(a.length()) { i -> VoicePreview.resolve(hu, a.getString(i)) } }
                ?: listOf(VoicePreview.resolve(hu, it.getString("url")))
            if (!(dst.isFile && dst.length() == size && sha256(dst).equals(sha, true))) {
                L.i("MeanVC2 模型：下载 $path ${size shr 20}MB（${parts.size} 段，${hu.substringAfter("://").substringBefore('/')}）")
                val base = done
                val tick = { b: Long -> progress(((base + b).toFloat() / total).coerceAtMost(1f), path) }
                if (parts.size > STAGED_PARTS) receiveStaged(parts, dst, size, sha, tick)
                else ModelRepo.receive(parts, dst, size, sha) { b -> tick(b) }
            }
            done += size; ok.put(path, size)
            progress((done.toFloat() / total).coerceAtMost(1f), path)
        }
        metaFile.writeText(ok.toString())
        L.i("MeanVC2 模型：$set 就绪 ${total shr 20}MB（$hu）")
    }

    /**
     * 分片多的大文件：每段用 ModelRepo.receive 单独落盘到 <文件>.parts/pNNN（沿用它的 LFS 指针检测、分片长度检查与一次重试），
     * 已完整的段下次直接跳过（跨次断点续传；段的完整性靠 receive 的长度检查 + 最后的整体 sha256 兜底）。
     * 全部到齐后按序拼成 .part，整体校验 size + sha256，通过才改名；不符则删掉全部分片重下。
     */
    private fun receiveStaged(urls: List<String>, dst: File, size: Long, sha: String, progress: (Long) -> Unit) {
        val pd = File(dst.parentFile, ".parts").apply { mkdirs() }
        // 记下这批分片对应的目标 sha，换了文件版本就丢掉旧分片
        val tag = File(pd, "sha256")
        if (tag.isFile && !tag.readText().trim().equals(sha, true)) { pd.deleteRecursively(); pd.mkdirs() }
        tag.writeText(sha)
        var have = 0L
        val files = urls.indices.map { File(pd, "p%03d".format(it)) }
        var resumed = 0
        for ((i, u) in urls.withIndex()) {
            if (Thread.currentThread().isInterrupted) throw InterruptedException()
            val pf = files[i]
            if (pf.isFile && pf.length() > 0) { have += pf.length(); resumed++; progress(have); continue }
            val base = have
            ModelRepo.receive(listOf(u), pf, 0L, "") { b -> progress(base + b) }
            have += pf.length()
            progress(have)
        }
        if (resumed > 0) L.i("MeanVC2 模型：${dst.name} 续传，沿用已下好的 $resumed / ${urls.size} 段")
        if (have != size) { pd.deleteRecursively(); throw java.io.IOException(tr("{0} 下载不完整（文件长度不符），请重新下载", dst.name)) }
        val tmp = File(dst.parentFile, dst.name + ".part")
        tmp.delete()
        val md = java.security.MessageDigest.getInstance("SHA-256")
        tmp.outputStream().buffered(1 shl 20).use { out ->
            val b = ByteArray(1 shl 16)
            for (pf in files) {
                pf.inputStream().use { i -> while (true) { val n = i.read(b); if (n < 0) break; out.write(b, 0, n); md.update(b, 0, n) } }
                pf.delete()   // 边拼边删，峰值占用约一份文件
            }
        }
        val got = md.digest().joinToString("") { "%02x".format(it) }
        pd.deleteRecursively()
        if (tmp.length() != size || !got.equals(sha, true)) {
            tmp.delete()
            throw java.io.IOException(tr("{0} 校验失败（sha256 不符）", dst.name))
        }
        dst.delete()
        if (!tmp.renameTo(dst)) { tmp.delete(); throw java.io.IOException(tr("改名失败：{0}", dst.name)) }
    }

    // ---------------------------------------------------------------- round5：手动导入（不走仓库）
    /** 一个文件的导入结果：[err] = null 通过；否则给用户看的原因 */
    class Imported(val spec: Mv2Import.Spec, val err: String?)

    /**
     * 手动导入一个 MeanVC2 文件：流式写到 <目标>.part 同时算 sha256，按内置表（[Mv2Import]）校验 size + sha256，
     * 通过才改名到 dir 下对应路径；不符删掉 .part 并返回哪里不对。实时套装 / 编码器不在这里写 .ok*.json（见 [finishImport]）；
     * 高频补全模型（[Mv2Import.SR]，「导入模型」按钮）每个集合只有一个文件，通过后直接写该集合的 .ok_<集合>.json。
     */
    fun importOne(ctx: Context, spec: Mv2Import.Spec, input: java.io.InputStream, tick: (Long) -> Unit = {}): Imported {
        val dst = File(dir(ctx), spec.path); dst.parentFile?.mkdirs()
        val tmp = File(dst.parentFile, dst.name + ".part"); tmp.delete()
        val (n, sha) = tmp.outputStream().buffered(1 shl 20).use { o -> Mv2Import.copyHash(input, o, tick) }
        val bad = Mv2Import.mismatch(spec, n, sha)
        if (bad != null) {
            tmp.delete()
            L.w("MeanVC2 手动导入：${spec.name} 校验不符（$bad：${n} 字节 sha256 ${sha.take(12)}…，应为 ${spec.size} 字节 ${spec.sha256.take(12)}…）")
            return Imported(spec, if (bad == "size") {
                    if (spec.srSet != null) tr("{0} 大小不对（{1} 字节，应为 {2} 字节），不是官方文件或已损坏", spec.name, n, spec.size)
                    else tr("{0} 大小不对（{1} 字节，应为 {2} 字节），可能没下完整或不是官方文件", spec.name, n, spec.size)
                } else tr("{0} 内容校验不符（sha256 不同），不是官方文件或已损坏", spec.name))
        }
        when {
            spec.srSet != null -> srMeta(ctx, spec.srSet).delete()
            spec.speaker -> speakerMeta(ctx).delete()
            else -> meta(ctx).delete()
        }
        OrtLoad.dropCache(dst)
        dst.delete()
        if (!tmp.renameTo(dst)) { tmp.delete(); return Imported(spec, tr("改名失败：{0}", dst.name)) }
        // 高频补全集合都只有一个文件：校验通过即写下载完成时同样的 .ok_<集合>.json（路径 → 大小），srFile / srReady 立刻认得
        if (spec.srSet != null) srMeta(ctx, spec.srSet).writeText(JSONObject().put(spec.path, spec.size).toString())
        L.i("MeanVC2 手动导入：${spec.name} 校验通过（${n shr 20} MB）→ ${spec.path}")
        return Imported(spec, null)
    }

    /**
     * 导入后整理：[verified] = 本次校验通过的文件名。实时套装 5 个都在且大小对时写 .ok.json（本次没导入的那几个先按内置表补算一次 sha256）；
     * 编码器通过时写 .ok_speaker.json。返回实时套装还缺的文件名（全齐为空）。
     */
    fun finishImport(ctx: Context, verified: Set<String>): List<String> {
        val d = dir(ctx)
        if (Mv2Import.SPEAKER.name in verified) speakerMeta(ctx).writeText(JSONObject().put(Mv2Import.SPEAKER.path, Mv2Import.SPEAKER.size).toString())
        if (Mv2Import.STREAM.none { it.name in verified } && ready(ctx)) return emptyList()
        val oldMeta = runCatching { JSONObject(meta(ctx).readText()) }.getOrNull()
        val ok = HashSet(verified)
        for (sp in Mv2Import.STREAM) {
            if (sp.name in ok) continue
            val f = File(d, sp.path)
            if (!f.isFile || f.length() != sp.size) continue
            if (oldMeta?.optLong(sp.path, -1) == sp.size || sha256(f).equals(sp.sha256, true)) ok += sp.name
        }
        val miss = Mv2Import.missingStream(ok)
        if (miss.isEmpty()) {
            val m = JSONObject(); Mv2Import.STREAM.forEach { m.put(it.path, it.size) }
            meta(ctx).writeText(m.toString())
            L.i("MeanVC2 手动导入：实时套装就绪")
        }
        return miss
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 16); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
