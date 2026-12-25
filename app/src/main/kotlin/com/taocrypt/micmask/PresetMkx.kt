package com.taocrypt.micmask

import com.taocrypt.micmask.skin.SkinJson
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * .mvscp 预设包（test12 起，test13 由 .mkx 改名；格式见 docs/preset-spec.md）：zip，里面
 * （导入端继续认旧后缀 .mkx，内部同一 zip 结构；preset.json 里的版本键仍叫 "mkx"）
 * - preset.json：{"mkx": 1, "app": "MicMask", "preset": <UserPreset v2>}；preset.card.files 列出每个外部文件的 path / sha256 / size；
 * - files/<path>：外部文件原样（kX 机架 .kxrack、Liveprog 脚本）。
 * 读包时：整包 ≤ [MAX_PACKAGE]、条目 ≤ [MAX_ENTRIES]、单个文件 ≤ [MAX_FILE]（按实际解压字节数计，不信 zip 头）；
 * 条目名只允许 preset.json 与 files/ 下的安全相对路径（拒绝绝对路径、..、反斜杠、盘符、控制字符 = zip slip）；
 * 每个列出的文件都必须在包里且 sha256 一致；没列出的条目忽略。纯 Kotlin，可单测。
 */
object PresetMkx {
    const val FORMAT = 1
    const val EXT = ".mvscp"
    /** 旧后缀（test12 导出的包），导入照认 */
    const val LEGACY_EXT = ".mkx"
    /** 后缀（不带点、小写）是不是预设包 */
    fun isPackageExt(ext: String) = ext == EXT.drop(1) || ext == LEGACY_EXT.drop(1)
    const val MAX_PACKAGE = 8 shl 20
    const val MAX_FILE = 4 shl 20
    const val MAX_ENTRIES = 32
    /** 分享 MIME：系统不认识 .mvscp，用通用二进制（application/zip 会让部分接收方按压缩包改名 / 解压），文件名保持 .mvscp */
    const val MIME = "application/octet-stream"

    class MkxError(val key: String, vararg val args: Any) : Exception(key)
    class Unpacked(val preset: UserPreset, val files: Map<String, ByteArray>)

    fun sha256(b: ByteArray): String = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** 包内文件名：只留安全字符，空了用 file */
    fun safeName(n: String): String = n.substringAfterLast('/').substringAfterLast('\\').replace(Regex("[^\\p{L}\\p{N}._ ()-]"), "_").trim('.', ' ', '_').take(80).ifEmpty { "file" }

    /** 路径检查（zip slip）：files/ 下的相对路径，段不能是 . / ..，不含反斜杠 / 冒号 / 控制字符 */
    fun safePath(p: String): Boolean {
        if (p.isEmpty() || p.length > 200 || p.startsWith("/") || p.contains('\\') || p.contains(':') || p.any { it < ' ' }) return false
        val segs = p.split('/')
        return segs.none { it.isEmpty() || it == "." || it == ".." }
    }

    /** 打包：[files] = 包内相对路径（不含 files/ 前缀）→ 内容；preset.card.files 按实际内容重算 sha256 / size */
    fun pack(p: UserPreset, files: Map<String, ByteArray>): ByteArray {
        for (k in files.keys) require(safePath(k)) { "bad path $k" }
        val card = p.card?.let { c -> c.copy(files = c.files.map { f -> files[f.path]?.let { b -> f.copy(sha256 = sha256(b), size = b.size.toLong()) } ?: f }) }
        val doc = linkedMapOf<String, Any?>("mkx" to FORMAT, "app" to "MicMask", "preset" to p.copy(card = card).toMap())
        val bo = ByteArrayOutputStream()
        ZipOutputStream(bo).use { z ->
            z.putNextEntry(ZipEntry("preset.json")); z.write(Jc.str(doc).toByteArray()); z.closeEntry()
            for ((k, b) in files) { z.putNextEntry(ZipEntry("files/$k")); z.write(b); z.closeEntry() }
        }
        return bo.toByteArray()
    }

    fun isZip(b: ByteArray) = b.size >= 4 && b[0] == 'P'.code.toByte() && b[1] == 'K'.code.toByte() && b[2] == 3.toByte() && b[3] == 4.toByte()

    fun unpack(bytes: ByteArray): Unpacked {
        if (bytes.size > MAX_PACKAGE) throw MkxError("预设包过大（上限 {0} MB）", MAX_PACKAGE shr 20)
        if (!isZip(bytes)) throw MkxError("不是 .mvscp 预设包")
        var json: ByteArray? = null
        val files = HashMap<String, ByteArray>()
        var n = 0; var total = 0L
        ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (++n > MAX_ENTRIES) throw MkxError("预设包条目过多")
                val name = e.name
                if (e.isDirectory) { if (name != "files/" && !(name.startsWith("files/") && safePath(name.removePrefix("files/").trimEnd('/')))) throw MkxError("预设包里有不安全的路径：{0}", name.take(60)); continue }
                val rel = when {
                    name == "preset.json" -> null
                    name.startsWith("files/") && safePath(name.removePrefix("files/")) -> name.removePrefix("files/")
                    else -> throw MkxError("预设包里有不安全的路径：{0}", name.take(60))
                }
                val bo = ByteArrayOutputStream(); val buf = ByteArray(16384)
                while (true) {
                    val r = z.read(buf); if (r < 0) break
                    bo.write(buf, 0, r); total += r
                    if (bo.size() > MAX_FILE) throw MkxError("预设包里的文件过大（上限 {0} MB）", MAX_FILE shr 20)
                    if (total > MAX_PACKAGE * 2L) throw MkxError("预设包过大（上限 {0} MB）", MAX_PACKAGE shr 20)
                }
                if (rel == null) { if (json != null) throw MkxError("预设包格式不对"); json = bo.toByteArray() }
                else { if (rel in files) throw MkxError("预设包格式不对"); files[rel] = bo.toByteArray() }
            }
        }
        val j = json ?: throw MkxError("预设包里没有 preset.json")
        val doc = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(String(j, Charsets.UTF_8), 24, MAX_FILE)) }.getOrNull() ?: throw MkxError("预设包格式不对")
        val ver = (doc["mkx"] as? Number)?.toInt() ?: throw MkxError("预设包格式不对")
        if (ver > FORMAT) throw MkxError("预设包版本较新（{0}），请先升级 App", ver)
        val p = runCatching { UserPreset.fromMap(com.taocrypt.micmask.skin.J.obj(doc["preset"]) ?: throw IllegalArgumentException()) }.getOrNull() ?: throw MkxError("预设包格式不对")
        val keep = HashMap<String, ByteArray>()
        for (f in p.card?.files.orEmpty()) {
            if (!safePath(f.path)) throw MkxError("预设包里有不安全的路径：{0}", f.path.take(60))
            val b = files[f.path] ?: continue          // 没打包进来：按缺少外部文件处理
            if (sha256(b) != f.sha256) throw MkxError("外部文件校验失败：{0}", f.name.ifEmpty { f.path })
            keep[f.path] = b
        }
        return Unpacked(p, keep)
    }
}
