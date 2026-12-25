package com.taocrypt.micmask.kx

import android.content.Context
import java.io.File

/**
 * 「kX 机架」的多套保存与切换：每套一个 JSON（[KxRack.toJson]）放在 filesDir/kx/racks/，文件名是序号，显示名在 JSON 里。
 * 当前选中的那套与总开关记在 Prefs（kx_cur / kx_on）。只在非音频线程用。
 */
class KxStore(private val ctx: Context) {
    class Entry(val id: String, val name: String, val counts: IntArray, val changed: Boolean = false)
    /** 一个插件在 kX 卡里的一行；[pgm] 插件 id，[hasDefaults] 有插件默认值来源，[imported] / [atDefault] 当前是否等于导入值 / 默认值 */
    class Item(val name: String, val status: Int, val note: String, val tail: Int = KxUi.TAIL_NONE,
               val pgm: Int = -1, val hasDefaults: Boolean = false, val imported: Boolean = true, val atDefault: Boolean = false, val hasParams: Boolean = false)

    private val dir = File(ctx.filesDir, "kx/racks")
    private val prefs = com.taocrypt.micmask.Prefs.main(ctx)

    val lib: Map<String, KxMicrocode> by lazy { KxMicrocodeLib.load { ctx.assets.open("kxfx/microcode.txt") } }

    var on: Boolean
        get() = prefs.getBoolean("kx_on", false)
        set(v) { prefs.edit().putBoolean("kx_on", v).apply() }
    var current: String
        get() = prefs.getString("kx_cur", "").orEmpty()
        set(v) { prefs.edit().putString("kx_cur", v).apply() }

    fun list(): List<Entry> = (dir.listFiles { f -> f.name.endsWith(".json") } ?: emptyArray()).sortedBy { it.name }.mapNotNull { f ->
        val r = runCatching { KxRack.fromJson(f.readText(), lib) }.getOrNull() ?: return@mapNotNull null
        Entry(f.name.removeSuffix(".json"), r.name, r.counts(), r.slots.any { !it.isImported() })
    }

    fun load(id: String): KxRack? = if (id.isEmpty()) null else runCatching { KxRack.fromJson(File(dir, "$id.json").readText(), lib) }.getOrNull()

    /** 导入一份 .kx：解析、建机架、存为新的一套并设为当前。返回新 id；文件不是 kX 设置时抛异常 */
    fun import(bytes: ByteArray, displayName: String): String {
        val doc = KxFile.parse(bytes)
        require(doc.pgms.isNotEmpty()) { "no plugins" }
        val name = displayName.substringAfterLast('/').removeSuffix(".kx").removeSuffix(".KX").take(48).ifBlank { "kX" }
        val rack = KxRack.fromDoc(name, doc, lib)
        rack.compile()   // 编译不过的不保存
        dir.mkdirs()
        val next = ((dir.listFiles()?.mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }?.maxOrNull() ?: 0) + 1).toString().padStart(4, '0')
        File(dir, "$next.json").writeText(rack.toJson())
        current = next
        return next
    }

    /** test12：导入 [exportFiles] 导出的 .kxrack（保存用 JSON）：解析 + 编译通过才存为新的一套并设为当前；同名追加 (2)、(3)… */
    fun importJson(bytes: ByteArray, displayName: String): String {
        require(bytes.size <= KxFile.MAX_BYTES * 4) { "too large" }
        val rack = KxRack.fromJson(String(bytes, Charsets.UTF_8), lib) ?: throw IllegalArgumentException("bad rack json")
        require(rack.slots.isNotEmpty()) { "no plugins" }
        rack.compile()
        val base = rack.name.ifBlank { displayName.substringAfterLast('/').substringBeforeLast('.').take(48).ifBlank { "kX" } }
        rack.name = uniqueName(base)
        dir.mkdirs()
        val next = nextId()
        File(dir, "$next.json").writeText(rack.toJson())
        current = next
        return next
    }
    private fun nextId() = ((dir.listFiles()?.mapNotNull { it.name.removeSuffix(".json").toIntOrNull() }?.maxOrNull() ?: 0) + 1).toString().padStart(4, '0')
    fun uniqueName(base: String): String = com.taocrypt.micmask.ListArrange.uniqueName(base.take(48), list().map { it.name }.toSet())
    /** 导出：每套拷成 <out>/<名字>.kxrack（文件名去掉非法字符，重名加序号） */
    fun exportFiles(ids: List<String>, out: File): List<File> {
        out.deleteRecursively(); out.mkdirs()
        val names = list().associate { it.id to it.name }
        val used = HashSet<String>()
        return ids.mapNotNull { id ->
            val src = File(dir, "$id.json").takeIf { it.isFile } ?: return@mapNotNull null
            val base = (names[id] ?: id).replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").trim('_', '.').take(48).ifEmpty { id }
            var n = base; var k = 2; while (!used.add(n.lowercase())) n = "$base ($k)".also { k++ }
            File(out, "$n$RACK_EXT").also { src.copyTo(it, true) }
        }
    }

    /** 保存的机架 JSON 原文（预设按结构签名匹配用） */
    fun rackJson(id: String): String? = File(dir, "$id.json").takeIf { it.isFile && id.isNotEmpty() && !id.contains('/') }?.readText()

    /** test13：复制一套（参数、旁路、导入副本原样带上），名字加「（副本）」去重；不改当前机架。返回新 id */
    fun copy(rack: KxRack, name: String): String {
        val r = KxRack.fromJson(rack.toJson(), lib) ?: throw IllegalStateException("copy")
        r.name = uniqueName(name)
        dir.mkdirs()
        val next = nextId()
        File(dir, "$next.json").writeText(r.toJson())
        return next
    }
    fun save(id: String, rack: KxRack) { dir.mkdirs(); File(dir, "$id.json").writeText(rack.toJson()) }

    fun delete(id: String) {
        File(dir, "$id.json").delete()
        if (current == id) current = list().firstOrNull()?.id.orEmpty()
    }

    fun items(rack: KxRack): List<Item> = rack.slots.map { Item(it.name, it.status, it.note, KxUi.tailKind(it), it.pgm, it.defaults != null, it.isImported(), it.isDefault(), it.params.isNotEmpty() && it.status != KxRack.SKIP) }

    companion object {
        const val RACK_EXT = ".kxrack"
        /** 文件内容像不像保存的机架 JSON（.kxrack）：以 { 开头且有 "pgms" */
        fun looksLikeRackJson(b: ByteArray): Boolean {
            var i = 0; while (i < b.size && (b[i] == ' '.code.toByte() || b[i] == '\n'.code.toByte() || b[i] == '\r'.code.toByte() || b[i] == '\t'.code.toByte() || b[i] == 0xEF.toByte() || b[i] == 0xBB.toByte() || b[i] == 0xBF.toByte())) i++
            if (i >= b.size || b[i] != '{'.code.toByte()) return false
            return String(b, i, minOf(b.size - i, 4096), Charsets.UTF_8).contains("\"pgms\"")
        }
        /** 机架签名：内容变了才重新下发 Image */
        fun sig(img: IntArray): Int = img.contentHashCode().let { if (it == 0) 1 else it }
    }
}
