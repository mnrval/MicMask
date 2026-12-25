package com.taocrypt.micmask

import android.content.Context
import com.taocrypt.micmask.skin.ConsoleSkin
import com.taocrypt.micmask.skin.ConsoleSkinStore

/** test17：调音台皮肤的 Android 侧入口：存储目录（filesDir/console_skins）、当前皮肤（Prefs cm_skin，空 = 内置青绿）、内置皮肤显示名 */
object ConsoleSkins {
    @Volatile private var migrated = false
    /** test19：皮肤列表有变（导入 / 保存 / 删除，含从「打开方式」导入）时 +1，App 内调音台卡据此重读 */
    val rev = androidx.compose.runtime.mutableIntStateOf(0)

    fun store(ctx: Context): ConsoleSkinStore {
        val s = ConsoleSkinStore(java.io.File(ctx.filesDir, "console_skins"))
        // test19：旧版存成 .mkxs 的调音台皮肤改名为 .mmcs（每个进程查一次）
        if (!migrated) { migrated = true; runCatching { s.migrate() }.onSuccess { if (it > 0) L.i("调音台皮肤：$it 套旧 .mkxs 已迁移为 .mmcs") }.onFailure { L.w("调音台皮肤迁移失败：${it.message}") } }
        return s
    }
    fun currentId(ctx: Context): String = Prefs.main(ctx).getString("cm_skin", "").orEmpty().ifEmpty { ConsoleSkin.DEFAULT_ID }
    fun setCurrent(ctx: Context, id: String) {
        Prefs.main(ctx).edit().putString("cm_skin", if (id == ConsoleSkin.DEFAULT_ID) "" else id).apply()
        ConsoleFloatService.skinChanged(ctx)
    }
    /** 内置皮肤名走翻译；导入 / 自制的显示包里的名字 */
    fun label(s: ConsoleSkin): String = when (s.id) {
        ConsoleSkin.DEFAULT_ID -> tr("青绿")
        "micmask.console.night" -> tr("夜蓝")
        "micmask.console.amber" -> tr("琥珀")
        "micmask.console.mono" -> tr("高对比")
        else -> s.name
    }

    /**
     * test19：导入调音台皮肤（App 内「导入」与分享 / 打开方式进来的 .mmcs 共用）。在后台线程读与校验，结果回主线程 [done]（null = 成功，否则为失败原因）。
     * [name] = 文件显示名：.mkxs 是 kX 皮肤，不再当调音台皮肤（拒收并说明）；其他扩展名拒收；拿不到名字按调音台皮肤试。
     */
    fun import(ctx: Context, uri: android.net.Uri, name: String?, done: (String?) -> Unit) {
        val app = ctx.applicationContext
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        Thread {
            val r = runCatching {
                when (ConsoleSkin.fileKind(name)) {
                    ConsoleSkin.Companion.FileKind.KX -> throw com.taocrypt.micmask.skin.SkinError("这是 kX 悬浮面板皮肤（.mkxs），调音台皮肤是 .mmcs")
                    ConsoleSkin.Companion.FileKind.OTHER -> throw com.taocrypt.micmask.skin.SkinError("不是调音台皮肤（.mmcs）：{0}", name.orEmpty())
                    ConsoleSkin.Companion.FileKind.CONSOLE -> {}
                }
                val b = app.contentResolver.openInputStream(uri)!!.use { s ->
                    val o = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var t = 0L
                    while (true) { val n = s.read(buf); if (n < 0) break; t += n
                        if (t > com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE) throw com.taocrypt.micmask.skin.SkinError("皮肤包过大（上限 {0} MB）", com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE shr 20)
                        o.write(buf, 0, n) }
                    o.toByteArray()
                }
                store(app).import(b)
            }
            main.post {
                r.onSuccess { s -> L.i("UI 调音台皮肤导入：${s.id}"); setCurrent(app, s.id); rev.intValue++; done(null) }
                    .onFailure { e -> L.w("调音台皮肤导入失败：${e.message}")
                        done((e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: tr("不是有效的调音台皮肤（.mmcs）")) }
            }
        }.start()
    }
}
