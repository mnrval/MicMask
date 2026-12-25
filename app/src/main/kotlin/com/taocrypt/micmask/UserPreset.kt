package com.taocrypt.micmask

import com.taocrypt.micmask.skin.SkinDoc
import com.taocrypt.micmask.skin.SkinJson
import com.taocrypt.micmask.UserPreset.Companion.BIG

/**
 * 用户自存的声线 / 场景预设。mode：1 = 普通变声 2 = 虚拟声卡。格式见 docs/preset-spec.md。
 *
 * v1（test11 及以前）只有 name / mode / semis / fx（FxChain 48 参）。v2（test12）在声卡预设上多一个 [card]：
 * 模块卡开关的备份值、JamesDSP 整份设置（jdsp_card JSON，含 Liveprog 脚本）、kX 总开关与当前机架（插件参数、旁路、固定到首页）。
 * 读 v1 时 [card] = null，套用时缺的部分补默认 / 关闭（见 [CardExtra.DEFAULT]）。
 * 纯 Kotlin（JSON 用 [SkinJson] 解析、Jc（紧凑），Base64 用 java.util），JVM 单测可直接跑。
 */
data class UserPreset(val name: String, val mode: Int, val semis: Float, val fx: List<Float>, val card: CardExtra? = null) {

    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>("v" to 2, "name" to name, "mode" to mode, "semis" to semis.toDouble(),
        "fx" to fx.map { it.toDouble() }).also { m -> card?.let { m["card"] = it.toMap() } }
    fun toJson(): String = Jc.str(toMap())

    /**
     * 分享码：MICMASK-PRESET:<base64url(json)>。文本码不带外部文件内容：Liveprog 脚本正文去掉，kX 机架只留结构签名与参数
     * （对方有同结构的机架就绑上，没有就关闭该模块并提示）。
     */
    fun toShareCode(): String = PREFIX + java.util.Base64.getUrlEncoder().encodeToString(copy(card = card?.forText()).toJson().toByteArray())

    companion object {
        const val PREFIX = "MICMASK-PRESET:"
        const val VERSION = 2
        /** 预设 JSON 上限（字符）：Liveprog 脚本 ≤ 1 MB 内联在 jdsp 里，机架 JSON 也可能几百 KB */
        const val BIG = 6 shl 20

        fun fromJson(s: String): UserPreset = fromMap(com.taocrypt.micmask.skin.J.obj(SkinJson.parse(s, 16, BIG)) ?: throw IllegalArgumentException("not an object"))
        fun fromMap(o: Map<String, Any?>): UserPreset {
            val a = o["fx"] as? List<*> ?: throw IllegalArgumentException("no fx")
            val n = com.taocrypt.micmask.inject.FxChain.neutral()
            // 旧版本参数少：缺的补中性值；多的丢弃
            val fx = n.indices.map { i -> (a.getOrNull(i) as? Number)?.toFloat() ?: n[i] }
            val name = (o["name"] as? String ?: throw IllegalArgumentException("no name")).take(24)
            val mode = ((o["mode"] as? Number)?.toInt() ?: 2).coerceIn(1, 2)
            val semis = ((o["semis"] as? Number)?.toFloat() ?: 0f).coerceIn(-24f, 24f)
            val card = if (mode == 2) com.taocrypt.micmask.skin.J.obj(o["card"])?.let { CardExtra.fromMap(it) } else null
            return UserPreset(name, mode, semis, fx, card)
        }
        /** 存在 Prefs 里的预设列表（JSON 数组；v1 / v2 混存都能读，坏的一项跳过） */
        fun listFromJson(s: String?): List<UserPreset> = runCatching { (SkinJson.parse(s ?: "[]", 16, BIG) as? List<*>).orEmpty().mapNotNull { e -> com.taocrypt.micmask.skin.J.obj(e)?.let { runCatching { fromMap(it) }.getOrNull() } } }.getOrDefault(emptyList())
        fun listToJson(l: List<UserPreset>): String = Jc.str(l.map { it.toMap() })

        fun fromShareCode(text: String): UserPreset? = runCatching {
            val i = text.indexOf(PREFIX); if (i < 0) return null
            val b64 = text.substring(i + PREFIX.length).trim().takeWhile { !it.isWhitespace() }
            // v1 用 android Base64 URL_SAFE（带 = 填充），java 的 URL 解码器两种都认
            fromJson(String(java.util.Base64.getUrlDecoder().decode(b64.trimEnd('=').let { it + "=".repeat((4 - it.length % 4) % 4) }), Charsets.UTF_8))
        }.getOrNull()
    }
}

/**
 * v2 声卡预设的附加状态。
 * - [modBak]：模块卡关闭时记下的参数（Prefs fxmod_<首参数下标>，逗号分隔）。模块开 / 关本身由 fx 决定（关 = 参数回中性），这里保证套用后再打开模块能回到预设里的值。
 * - [jdsp]：JamesDSP 整份设置（JdspCfg.toJson，键 on / rv / … / lo / ln / lp）；lp = Liveprog 脚本正文。
 * - [kxOn] / [kx]：kX 总开关与当前机架引用。
 * - [mix]（test13）：调音台各通道 / 总线推子、静音、伴奏对齐微调（ConsoleMix.P_*）；旧预设没有 → null，套用时调音台保持不变。伴奏来源与文件不进预设。
 * - [files]：引用的外部文件（kX 机架 .kxrack、Liveprog 脚本），打包 .mvscp 时放进 files/，文本码里只留名字与 sha256。
 */
data class CardExtra(
    val modBak: Map<String, String> = emptyMap(),
    val jdsp: String? = null,
    val kxOn: Boolean = false,
    val kx: KxRef? = null,
    val files: List<ExtFile> = emptyList(),
    val mix: List<Float>? = null,
) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf<String, Any?>("modBak" to LinkedHashMap(modBak), "jdsp" to jdsp?.let { SkinJson.parse(it, 8, BIG) },
        "kxOn" to kxOn, "kx" to kx?.toMap(), "files" to files.map { it.toMap() }).also { m -> mix?.let { m["mix"] = it.map { v -> v.toDouble() } } }

    /** 文本码用：去掉 Liveprog 正文（只留名字，sha256 在 files 里） */
    fun forText(): CardExtra = copy(jdsp = jdsp?.let { stripLive(it) })

    /** 引用的外部文件（打包开关显示与否看它是否为空） */
    val hasExternal get() = files.isNotEmpty()

    companion object {
        val DEFAULT = CardExtra()
        const val KIND_KX = "kx"
        const val KIND_LIVE = "liveprog"
        fun fromMap(o: Map<String, Any?>): CardExtra = CardExtra(
            (com.taocrypt.micmask.skin.J.obj(o["modBak"]) ?: emptyMap()).mapNotNull { (k, v) -> if (k.startsWith("fxmod_") && v is String && v.length < 2048) k to v else null }.toMap(),
            (o["jdsp"] as? Map<*, *>)?.let { Jc.str(it) } ?: (o["jdsp"] as? String),
            o["kxOn"] == true,
            com.taocrypt.micmask.skin.J.obj(o["kx"])?.let { KxRef.fromMap(it) },
            (o["files"] as? List<*>).orEmpty().mapNotNull { com.taocrypt.micmask.skin.J.obj(it)?.let { m -> ExtFile.fromMap(m) } },
            (o["mix"] as? List<*>)?.let { l -> mixFrom(l) },
        )
        /** 调音台参数：按 ConsoleMix.N 补齐 / 截断，非数字项取默认，数值钳到合法范围 */
        fun mixFrom(l: List<*>): List<Float> {
            val d = com.taocrypt.micmask.inject.ConsoleMix.defaults()
            return d.indices.map { i -> ((l.getOrNull(i) as? Number)?.toFloat()?.takeIf { !it.isNaN() } ?: d[i]).coerceIn(-1000f, 1000f) }
        }
        /** jdsp JSON 去掉 lp（脚本正文） */
        fun stripLive(j: String): String = runCatching {
            val m = SkinDoc.mutable(SkinJson.parse(j, 8, BIG)) as MutableMap<String, Any?>; m["lp"] = ""; Jc.str(m)
        }.getOrDefault(j)
        /** jdsp JSON 里改 Liveprog：[on] 开关、[text] 正文（null = 不改）、[name] 名字（null = 不改） */
        fun patchLive(j: String, on: Boolean, text: String?, name: String?): String = runCatching {
            @Suppress("UNCHECKED_CAST") val m = SkinDoc.mutable(SkinJson.parse(j, 8, BIG)) as MutableMap<String, Any?>
            m["lo"] = on; if (text != null) m["lp"] = text; if (name != null) m["ln"] = name; Jc.str(m)
        }.getOrDefault(j)
        fun liveOn(j: String?): Boolean = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(j ?: return false, 8, BIG))?.get("lo") == true }.getOrDefault(false)
        fun liveText(j: String?): String = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(j ?: return "", 8, BIG))?.get("lp") as? String }.getOrNull().orEmpty()
        fun liveName(j: String?): String = runCatching { com.taocrypt.micmask.skin.J.obj(SkinJson.parse(j ?: return "", 8, BIG))?.get("ln") as? String }.getOrNull().orEmpty()
    }
}

/**
 * kX 机架引用：[name] 显示名、[sig] 结构签名（插件 id / guid / 连线，不含参数，见 [rackSig]）、[file] 对应外部文件路径（files/ 下），
 * [state] 每个插件的参数与运行模式（0 运行 / 1 旁路 / 2 静音）、[pins] 固定到首页（KxPins.format 格式）。
 */
data class KxRef(val name: String, val sig: String, val file: String, val state: List<KxSlotState>, val pins: String) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf("name" to name, "sig" to sig, "file" to file,
        "state" to state.map { linkedMapOf<String, Any?>("id" to it.pgm, "p" to it.params.toList(), "m" to it.mode) }, "pins" to pins)
    companion object {
        fun fromMap(o: Map<String, Any?>): KxRef = KxRef((o["name"] as? String).orEmpty().take(48), (o["sig"] as? String).orEmpty().take(80), (o["file"] as? String).orEmpty().take(200),
            (o["state"] as? List<*>).orEmpty().take(512).mapNotNull { e -> com.taocrypt.micmask.skin.J.obj(e)?.let { m ->
                val id = (m["id"] as? Number)?.toInt() ?: return@let null
                KxSlotState(id, (m["p"] as? List<*>).orEmpty().take(256).map { (it as? Number)?.toInt() ?: 0 }.toIntArray(), ((m["m"] as? Number)?.toInt() ?: 0).coerceIn(0, 2))
            } }, (o["pins"] as? String).orEmpty().take(512))
        /**
         * 机架结构签名：保存的机架 JSON（KxRack.toJson）里每个插件的 id / g / n / c 拼起来取 sha256 前 16 字节（hex）。
         * 参数（p / p0）与旁路（f）不参与，所以同一份 .kx 导入后改过参数仍算同一套。
         */
        fun rackSig(rackJson: String): String {
            val o = com.taocrypt.micmask.skin.J.obj(SkinJson.parse(rackJson, 16, BIG)) ?: throw IllegalArgumentException("bad rack")
            val sb = StringBuilder()
            for (e in (o["pgms"] as? List<*>).orEmpty()) { val m = com.taocrypt.micmask.skin.J.obj(e) ?: continue
                sb.append(m["id"]).append('|').append(m["g"]).append('|').append(m["n"]).append('|').append(Jc.str(m["c"])).append(';') }
            return PresetMkx.sha256(sb.toString().toByteArray()).take(32)
        }
        /** 从机架 JSON 读每个插件的参数与模式（f：7 = 旁路 1、1 = 静音 2、其他 = 运行 0；与 KxRack.toJson 一致） */
        fun stateOf(rackJson: String): List<KxSlotState> = (com.taocrypt.micmask.skin.J.obj(SkinJson.parse(rackJson, 16, BIG))?.get("pgms") as? List<*>).orEmpty().mapNotNull { e ->
            val m = com.taocrypt.micmask.skin.J.obj(e) ?: return@mapNotNull null
            val id = (m["id"] as? Number)?.toInt() ?: return@mapNotNull null
            val f = (m["f"] as? Number)?.toInt() ?: 3
            KxSlotState(id, (m["p"] as? List<*>).orEmpty().map { (it as? Number)?.toInt() ?: 0 }.toIntArray(), when (f) { 7 -> 1; 1 -> 2; else -> 0 })
        }
    }
}

class KxSlotState(val pgm: Int, val params: IntArray, val mode: Int) {
    override fun equals(other: Any?) = other is KxSlotState && other.pgm == pgm && other.mode == mode && other.params.contentEquals(params)
    override fun hashCode() = pgm * 31 + params.contentHashCode() * 7 + mode
}

/** 外部文件：[kind] kx / liveprog，[path] 包内路径（files/ 下的相对路径），[name] 原文件名，[sha256] 小写 hex，[size] 字节数 */
data class ExtFile(val kind: String, val path: String, val name: String, val sha256: String, val size: Long) {
    fun toMap(): LinkedHashMap<String, Any?> = linkedMapOf("kind" to kind, "path" to path, "name" to name, "sha256" to sha256, "size" to size)
    companion object {
        fun fromMap(o: Map<String, Any?>): ExtFile? {
            val kind = o["kind"] as? String ?: return null
            if (kind != CardExtra.KIND_KX && kind != CardExtra.KIND_LIVE) return null
            val path = o["path"] as? String ?: return null
            val sha = (o["sha256"] as? String)?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) } ?: return null
            return ExtFile(kind, path.take(200), (o["name"] as? String).orEmpty().take(120), sha, (o["size"] as? Number)?.toLong() ?: 0L)
        }
    }
}

/** 紧凑 JSON 输出（无缩进；整数不带小数点；键按插入顺序） */
internal object Jc {
    fun str(v: Any?): String = StringBuilder().also { w(v, it) }.toString()
    private fun w(v: Any?, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(v)
            is Number -> { val d = v.toDouble(); if (d == Math.rint(d) && kotlin.math.abs(d) < 1e15) sb.append(d.toLong()) else sb.append(if (d.toFloat().toDouble() == d) d.toFloat().toString() else d.toString()) }
            is String -> { sb.append('"'); for (c in v) when { c == '"' -> sb.append("\\\""); c == '\\' -> sb.append("\\\\"); c == '\n' -> sb.append("\\n"); c == '\r' -> sb.append("\\r"); c == '\t' -> sb.append("\\t"); c < ' ' -> sb.append("\\u%04x".format(c.code)); else -> sb.append(c) }; sb.append('"') }
            is Map<*, *> -> { sb.append('{'); var f = true; for ((k, x) in v) { if (!f) sb.append(','); f = false; w(k.toString(), sb); sb.append(':'); w(x, sb) }; sb.append('}') }
            is List<*> -> { sb.append('['); v.forEachIndexed { i, x -> if (i > 0) sb.append(','); w(x, sb) }; sb.append(']') }
            is IntArray -> w(v.toList(), sb)
            else -> w(v.toString(), sb)
        }
    }
}
