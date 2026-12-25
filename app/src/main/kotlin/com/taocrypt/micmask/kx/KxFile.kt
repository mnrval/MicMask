package com.taocrypt.micmask.kx

/**
 * kX「保存设置」文件（.kx）：GBK 编码 INI。[pgm_N] 里 guid / name / flag / p0..pn / conn_<本插件输入寄存器>=<来源 pgm> <来源寄存器>，
 * [microcode] mc_i = 第 i 个执行的 pgm。文件本身不含微码，只按 GUID 引用插件。
 */
class KxPgm(val id: Int, val guid: String, val name: String, val flag: Int, val params: IntArray, val conns: Map<Int, KxSrc>)

class KxDoc(val device: String, val pgms: List<KxPgm>, val order: List<Int>) {
    /** 按执行顺序排好的插件（[microcode] 里没列到的接在最后） */
    val ordered: List<KxPgm> get() {
        val byId = pgms.associateBy { it.id }
        val out = order.mapNotNull { byId[it] }.toMutableList()
        pgms.forEach { if (it !in out) out += it }
        return out
    }
}

object KxFile {
    const val MAX_BYTES = 2 shl 20

    private fun num(s: String): Long? {
        val t = s.trim()
        return runCatching { if (t.startsWith("0x") || t.startsWith("0X")) t.substring(2).toLong(16) else if (t.startsWith("-0x")) -t.substring(3).toLong(16) else t.toLong() }.getOrNull()
    }

    fun decode(bytes: ByteArray): String {
        // BOM / UTF-8 优先识别，否则按 GBK（kX 中文系统保存的默认编码）
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        val utf8 = runCatching { Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(bytes)).toString() }.getOrNull()
        if (utf8 != null) return utf8
        return String(bytes, charset("GBK"))
    }

    fun parse(bytes: ByteArray): KxDoc {
        require(bytes.size <= MAX_BYTES) { "too large" }
        return parseText(decode(bytes))
    }

    fun parseText(text: String): KxDoc {
        val secs = LinkedHashMap<String, LinkedHashMap<String, String>>()
        var cur: LinkedHashMap<String, String>? = null
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith(";")) continue
            if (l.startsWith("[") && l.endsWith("]")) { cur = LinkedHashMap(); secs[l.substring(1, l.length - 1).trim().lowercase()] = cur; continue }
            val eq = l.indexOf('=')
            if (eq > 0 && cur != null) cur[l.substring(0, eq).trim().lowercase()] = l.substring(eq + 1).trim()
        }
        val pgms = ArrayList<KxPgm>()
        for ((k, v) in secs) {
            if (!k.startsWith("pgm_")) continue
            val id = k.substring(4).toIntOrNull() ?: continue
            val guid = v["guid"]?.lowercase() ?: continue
            if (!Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}").matches(guid)) continue
            var n = 0; while (v.containsKey("p$n")) n++
            val ps = IntArray(n) { (num(v["p$it"]!!) ?: 0L).toInt() }
            val conns = HashMap<Int, KxSrc>()
            for ((ck, cv) in v) if (ck.startsWith("conn_")) {
                val reg = runCatching { ck.substring(5).toInt(16) }.getOrNull() ?: continue
                val f = cv.split(Regex("\\s+"))
                if (f.size < 2) continue
                val src = num(f[0])?.toInt() ?: continue; val sn = num(f[1])?.toInt() ?: continue
                conns[reg] = KxSrc(if (src < 0) -1 else src, sn)
            }
            pgms += KxPgm(id, guid, v["name"].orEmpty().take(64), (num(v["flag"] ?: "3") ?: 3L).toInt(), ps, conns)
            if (pgms.size > 255) break
        }
        val mc = secs["microcode"].orEmpty()
        val order = mc.entries.filter { it.key.startsWith("mc_") }.sortedBy { it.key.substring(3).toIntOrNull() ?: 0 }.mapNotNull { num(it.value)?.toInt() }
        val device = secs["general"]?.get("device_0").orEmpty()
        // test13：conn_xx=-1 0xN 里 N 是芯片原始物理寄存器号（不是 kX 的 0x2xxx 编号），按 [General] device_0 的芯片换算
        val k1 = is10k1(device)
        val fixed = pgms.map { pg ->
            if (pg.conns.values.none { it.pgm < 0 && it.num in 0 until 0x2000 }) pg
            else KxPgm(pg.id, pg.guid, pg.name, pg.flag, pg.params, pg.conns.mapValues { (_, c) -> if (c.pgm < 0) KxSrc(-1, physReg(c.num, k1)) else c })
        }
        return KxDoc(device, fixed, order)
    }

    /** device_0 形如「SB0350 10k2 [c000]」「SB0060 10k1 [b000]」；写明 10k1 才按 10k1，其余（含读不到）按 10k2 */
    fun is10k1(device: String): Boolean = Regex("(?i)\\b10k1\\b").containsMatchIn(device)

    /**
     * 原始物理寄存器号 → kX 编号（按 kX dsp.h：KX_FX 10k2 0x00–0x3f / 10k1 0x00–0x0f；KX_IN 10k2 0x40+ / 10k1 0x10+；
     * KX_OUT 10k2 0x60+ / 10k1 0x20+）。已是 kX 编号（≥ 0x2000）或不在这些范围内的原样返回。
     */
    fun physReg(n: Int, k1: Boolean): Int = when {
        n >= 0x2000 || n < 0 -> n
        k1 && n < 0x10 -> KxConst.KX_FX(n)
        k1 && n < 0x20 -> KxConst.KX_IN(n - 0x10)
        k1 && n < 0x30 -> KxConst.KX_OUT(n - 0x20)
        !k1 && n < 0x40 -> KxConst.KX_FX(n)
        !k1 && n < 0x60 -> KxConst.KX_IN(n - 0x40)
        !k1 && n < 0x80 -> KxConst.KX_OUT(n - 0x60)
        else -> n
    }
}
