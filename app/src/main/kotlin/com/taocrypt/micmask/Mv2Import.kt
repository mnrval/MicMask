package com.taocrypt.micmask

import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest

/**
 * MeanVC2 模型手动导入的纯规则（round5；不碰 Android API、不调 tr()，JVM 单测 Mv2ImportTest）。
 *
 * 期望的 size + sha256 取自官方模型仓库 meanvc2/hashes.json（2026-12-12 上传的 MeanVC2-ONNX@2db9743 int8 套装），写死在这里；
 * App 内不写任何仓库地址。仓库里文件换版本时要同步改这张表（否则手动导入会拒收新版本文件，在线下载不受影响）。
 */
object Mv2Import {
    /**
     * [name] = 导入时认的文件名；[path] = MeanVc2Store.dir 下的相对路径（与仓库 path 相同）；
     * [srSet] = 高频补全模型所属的仓库集合（BweSr.SET_*，非高频补全为 null）；[label] = 导入成功提示里的名字
     */
    data class Spec(val name: String, val path: String, val size: Long, val sha256: String, val speaker: Boolean,
                    val srSet: String? = null, val label: String = name)

    val STREAM = listOf(
        Spec("fbank.onnx", "fbank.onnx", 908_339L, "ecbe193170abe98a8c0ba9299e8fe21b418145aca924e351c667b9257c3e28c8", false),
        Spec("asr.int8.onnx", "asr.int8.onnx", 28_655_587L, "553869e3159af4497582072e66f09c16032a3b98ac2bad5c195b7443627616be", false),
        Spec("dit.int8.onnx", "dit.int8.onnx", 13_849_138L, "52ac682ed1790b196333d1dbf99fa2806b6c52076c85e438c9dede968572675a", false),
        Spec("vocos.int8.onnx", "vocos.int8.onnx", 12_998_461L, "a0dbd4c83708f6e787ceebf1c1b0833398dbdea6af770887d27b19119bba2e16", false),
        Spec("gtm.onnx", "gtm.onnx", 17_441_893L, "f03ff1e9da3c373445f7518fa36fc99980fe4326447235fa89ea1923f57ee224", false),
    )
    val SPEAKER = Spec("speaker.int8.onnx", "speaker/speaker.int8.onnx", 387_106_790L, "ccd31b45eb2162937b94921d6e64fdd2cf5bf77193ad6f738e85f06a914a95ca", true)
    val ALL = STREAM + SPEAKER

    /**
     * 高频补全模型（「导入模型」按钮也认，和 FCPE 一样按文件名识别）：size + sha256 取自官方模型仓库 meanvc2/hashes.json 的
     * sets.sr_lavasr_fp16 / sr_lavasr_int8 / sr_novasr（2026-12-20 读 CNB main）；path 同 BweSr.PATHS，集合名同 BweSr.SET_*（单测 Mv2ImportSrTest 核对）。
     * 不放进 [ALL]：MeanVC2 实时套装 / 编码器的导入与提示不受影响。
     */
    val SR = listOf(
        Spec("lavasr_v2.fp16.onnx", "sr/lavasr_v2.fp16.onnx", 28_011_439L, "a488a8fe6384a5253aef9c82a4fa988c02d359353d8cb55fa258ff40dfb22a03", false, "sr_lavasr_fp16", "LavaSR v2 fp16"),
        Spec("lavasr_v2.int8.onnx", "sr/lavasr_v2.int8.onnx", 15_104_345L, "54accb501c9a03652f710ba8b22c4cf463bfea13936b6ad5e336343b59e9c684", false, "sr_lavasr_int8", "LavaSR v2 int8"),
        Spec("novasr.onnx", "sr/novasr.onnx", 176_384L, "cef10bb3f25f295d5bb119342f8d0f306f0a544dcff511421f5025f5242dda75", false, "sr_novasr", "NovaSR"),
    )

    /** 浏览器 / 网盘重复下载的改名（与 importModelFiles 的 canon 同规则）：「 (1)」「（2）」「-1」「_1」「 copy」 */
    private val DUP = Regex("""(?:\s*[（(]\d{1,3}[)）]|[-_ ]\d{1,3}|\s+copy)$""", RegexOption.IGNORE_CASE)

    /** 按文件名认出是哪个 MeanVC2 文件（去掉目录、大小写不敏感、去掉重复下载后缀）；不是返回 null */
    fun identify(displayName: String): Spec? = match(ALL, displayName)

    /** 按文件名认出是哪个高频补全模型（规则同 [identify]）；不是返回 null */
    fun identifySr(displayName: String): Spec? = match(SR, displayName)

    private fun match(list: List<Spec>, displayName: String): Spec? {
        val n = displayName.substringAfterLast('/').substringAfterLast('\\').trim()
        list.firstOrNull { it.name.equals(n, ignoreCase = true) }?.let { return it }
        // 后缀加在最后一个扩展名前：asr.int8 (1).onnx
        val ext = n.substringAfterLast('.', "")
        val stem = n.substringBeforeLast('.')
        val cand = (stem.replace(DUP, "") + if (ext.isEmpty()) "" else ".$ext").trim()
        return list.firstOrNull { it.name.equals(cand, ignoreCase = true) }
    }

    /** 边拷边算 sha256（流式，不整读进内存）：返回 (字节数, 小写十六进制 sha256)；[tick] 收到累计字节 */
    fun copyHash(input: InputStream, out: OutputStream, tick: (Long) -> Unit = {}): Pair<Long, String> {
        val md = MessageDigest.getInstance("SHA-256")
        val b = ByteArray(1 shl 16); var n = 0L; var last = 0L
        while (true) {
            val k = input.read(b); if (k < 0) break
            out.write(b, 0, k); md.update(b, 0, k); n += k
            if (n - last >= (4L shl 20)) { last = n; tick(n) }
        }
        tick(n)
        return n to md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 校验结果：null = 通过；"size" = 大小不符；"sha" = 内容（sha256）不符 */
    fun mismatch(spec: Spec, size: Long, sha: String): String? = when {
        size != spec.size -> "size"
        !sha.equals(spec.sha256, ignoreCase = true) -> "sha"
        else -> null
    }

    /** 实时套装还缺哪些（按 [have] 已校验通过的文件名） */
    fun missingStream(have: Collection<String>): List<String> = STREAM.map { it.name }.filter { it !in have }
}
