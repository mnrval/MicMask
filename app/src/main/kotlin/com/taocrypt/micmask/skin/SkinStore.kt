package com.taocrypt.micmask.skin

import android.content.Context
import com.taocrypt.micmask.L
import java.io.File

/**
 * 已导入的 .mkxs 皮肤：filesDir/skins/<id>/ 是校验通过后解出的文件，filesDir/skins/<id>.mkxs 是原包（分享用）。
 * 内置默认皮肤（assets/skins/default.mkxs，id = micmask.default）不落盘、不能被覆盖或删除。
 * 当前选中的皮肤记在 Prefs "skin_cur"（空 = 默认）；「低功耗：动态背景改静态首帧」记在 "skin_lowpower"。
 */
class SkinStore(private val ctx: Context) {
    class Info(val id: String, val name: String, val author: String, val builtin: Boolean)
    /** 载入好的皮肤：校验结果 + 文件目录（内置默认皮肤为 null，资源从 [mem] 读） */
    class Loaded(val r: SkinPackage.Result, val dir: File?, val mem: Map<String, ByteArray>) {
        val id get() = r.manifest.id
        fun bytes(path: String): ByteArray? = mem[path] ?: dir?.let { d -> File(d, path).takeIf { it.isFile && it.canonicalPath.startsWith(d.canonicalPath + File.separator) }?.readBytes() }
        fun file(path: String): File? = dir?.let { d -> File(d, path).takeIf { it.isFile && it.canonicalPath.startsWith(d.canonicalPath + File.separator) } }
    }

    private val root = File(ctx.filesDir, "skins")
    private val prefs = com.taocrypt.micmask.Prefs.main(ctx)

    var current: String
        get() = prefs.getString("skin_cur", "").orEmpty()
        set(v) { prefs.edit().putString("skin_cur", v).apply() }
    var lowPower: Boolean
        get() = prefs.getBoolean("skin_lowpower", false)
        set(v) { prefs.edit().putBoolean("skin_lowpower", v).apply() }

    fun list(): List<Info> {
        val l = arrayListOf(Info(DEFAULT_ID, "MicMask", "MicMask", true))
        root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }?.sortedBy { it.name }?.forEach { d ->
            val m = runCatching { SkinManifest.parse(SkinJson.parse(File(d, "manifest.json").readText()), d.walkTopDown().filter { it.isFile }.map { it.relativeTo(d).path }.toSet()) }.getOrNull()
            if (m != null) l += Info(m.id, m.name, m.author, false)
        }
        return l
    }

    /** 读当前皮肤；坏了 / 被删就回落默认 */
    fun load(id: String = current): Loaded {
        if (id.isNotEmpty() && id != DEFAULT_ID) {
            val pkg = File(root, "$id$EXT")
            val dir = File(root, id)
            val r = runCatching { if (pkg.isFile && dir.isDirectory) SkinPackage.read(pkg.readBytes()) else null }.onFailure { L.w("皮肤 $id 读取失败，用默认皮肤：${it.message}") }.getOrNull()
            if (r != null) return Loaded(r, dir, emptyMap())
        }
        return builtin(ctx)
    }

    /**
     * 导入 .mkxs：整包校验（见 [SkinPackage.read]），通过后解到临时目录再改名为 skins/<id>/，原包存为 skins/<id>.mkxs。返回皮肤 id。
     * 校验失败抛 [SkinError]（界面显示 tr(key, args)）。
     */
    fun import(bytes: ByteArray): String {
        root.mkdirs()
        val tmp = File(root, ".tmp-" + System.nanoTime()); tmp.mkdirs()
        try {
            val r = SkinPackage.read(bytes) { name, data -> File(tmp, name).apply { parentFile?.mkdirs() }.writeBytes(data) }
            val id = r.manifest.id
            if (id == DEFAULT_ID) throw SkinError("不能覆盖内置默认皮肤")
            val dir = File(root, id)
            dir.deleteRecursively()
            if (!tmp.renameTo(dir)) throw SkinError("保存皮肤失败")
            File(root, "$id$EXT").writeBytes(bytes)
            current = id
            return id
        } finally { tmp.deleteRecursively() }
    }

    /** 皮肤原包字节（编辑器「复制一份再改」用）；内置默认皮肤从 assets 读 */
    fun packageBytes(id: String): ByteArray? =
        if (id.isEmpty() || id == DEFAULT_ID) ctx.assets.open(ASSET).use { it.readBytes() } else File(root, "$id$EXT").takeIf { it.isFile }?.readBytes()
    /** 已存在的皮肤 id（编辑器起新 id 时避重） */
    fun ids(): Set<String> = list().map { it.id }.toSet()

    fun delete(id: String) {
        if (id == DEFAULT_ID || id.isEmpty() || id.contains('/') || id.startsWith(".")) return
        File(root, id).deleteRecursively(); File(root, "$id$EXT").delete()
        if (current == id) current = ""
    }

    /** 分享用：把原包拷到 cache/skinshare/<名字>.mkxs（FileProvider 路径），返回文件 */
    fun shareFile(id: String): File? {
        val src = if (id == DEFAULT_ID || id.isEmpty()) null else File(root, "$id$EXT").takeIf { it.isFile }
        val d = File(ctx.cacheDir, "skinshare").apply { deleteRecursively(); mkdirs() }
        val out = File(d, (if (src == null) "micmask-default" else id).replace(Regex("[^A-Za-z0-9._-]"), "_") + EXT)
        if (src != null) src.copyTo(out, true) else ctx.assets.open(ASSET).use { i -> out.outputStream().use { i.copyTo(it) } }
        return out
    }

    /** test12 批量分享：几套原包拷到 cache/skinshare/（重名加序号），返回文件 */
    fun shareFiles(ids: List<String>): List<File> {
        val d = File(ctx.cacheDir, "skinshare").apply { deleteRecursively(); mkdirs() }
        val used = HashSet<String>()
        return ids.mapNotNull { id ->
            val src = if (id == DEFAULT_ID || id.isEmpty()) null else (File(root, "$id$EXT").takeIf { it.isFile } ?: return@mapNotNull null)
            val base = (if (src == null) "micmask-default" else id).replace(Regex("[^A-Za-z0-9._-]"), "_")
            var n = base; var k = 2; while (!used.add(n)) n = "$base-${k++}"
            val out = File(d, n + EXT)
            if (src != null) src.copyTo(out, true) else ctx.assets.open(ASSET).use { i -> out.outputStream().use { i.copyTo(it) } }
            out
        }
    }

    companion object {
        const val EXT = SkinPackage.EXT
        const val DEFAULT_ID = "micmask.default"
        const val ASSET = "skins/default.mkxs"
        /** 分享 / 导出用的 MIME（系统一般不认识 .mkxs，文件名保持 .mkxs） */
        const val SHARE_MIME = "application/zip"
        /** 导入筛选：系统文件选择器对 .mkxs 多半给 zip 或 octet-stream */
        val PICK_MIME = arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream", "*/*")

        @Volatile private var builtinCache: Loaded? = null
        fun builtin(ctx: Context): Loaded = builtinCache ?: synchronized(this) {
            builtinCache ?: run {
                val bytes = ctx.assets.open(ASSET).use { it.readBytes() }
                val mem = HashMap<String, ByteArray>()
                Loaded(SkinPackage.read(bytes) { n, d -> mem[n] = d }, null, mem).also { builtinCache = it }
            }
        }
    }
}
