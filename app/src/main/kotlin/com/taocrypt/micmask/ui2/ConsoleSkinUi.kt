package com.taocrypt.micmask.ui2

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.ConsoleSkins
import com.taocrypt.micmask.L
import com.taocrypt.micmask.MainViewModel
import com.taocrypt.micmask.skin.ConsoleSkin
import com.taocrypt.micmask.skin.SkinError
import com.taocrypt.micmask.skin.SkinStore
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/**
 * test17：调音台悬浮窗皮肤（声卡页调音台卡底部）。与 kX 悬浮面板皮肤同一套 .mkxs 格式：
 * 横排缩略图点选（内置 4 套 + 导入 / 自制的）；导入 .mkxs、分享当前皮肤、编辑（复制当前再改：名字 + 配色，复用 kX 皮肤编辑器的取色器）、删除自制。
 * 缩略图画的是悬浮窗的样子：面板底色、强调色推子、右侧贴边青绿方块。
 * test19：改用独立扩展名 .mmcs（kX 的 .mkxs 拒收并说明）；没选文件弹 kX 同款「没有想导入的皮肤？」，选了无效文件弹窗说明原因；
 * 「新建」（复制当前 / 从默认青绿开始，直接进编辑器）；编辑器可选 / 清除背景（图片、GIF / 动态 WebP、MP4），调不透明度与暗化。
 */
@Composable
internal fun ConsoleSkinSection(vm: MainViewModel) {
    val ctx = LocalContext.current
    val store = remember { ConsoleSkins.store(ctx) }
    var rev by remember { mutableIntStateOf(0) }
    val grev = ConsoleSkins.rev.intValue
    val all = remember(rev, grev) { store.list() }
    var cur by remember(rev, grev) { mutableStateOf(ConsoleSkins.currentId(ctx)) }
    val curSkin = all.firstOrNull { it.id == cur } ?: all.first()
    var editing by remember { mutableStateOf<ConsoleSkin?>(null) }
    var askDel by remember { mutableStateOf(false) }
    val summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    // test19：没选文件 → 与 kX「导入皮肤」同一个弹窗（rememberImportMiss / ImportMissDialog，文案「没有想导入的皮肤？」）；选了但无效 → 弹窗说明原因
    val miss = rememberImportMiss()
    ImportMissDialog(miss)
    var importErr by remember { mutableStateOf<String?>(null) }
    importErr?.let { ImportFailDialog(tr("导入皮肤失败"), it) { importErr = null } }
    var askNew by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) { miss.value = tr("皮肤"); return@rememberLauncherForActivityResult }
        val name = runCatching { com.taocrypt.micmask.AudioIo.displayName(ctx, u) }.getOrNull()
        ConsoleSkins.import(ctx, u, name) { err -> if (err == null) { rev++; cur = ConsoleSkins.currentId(ctx); vm.toast(tr("皮肤已导入并启用")) } else importErr = err }
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("悬浮窗皮肤"), Modifier.weight(1f), fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(ConsoleSkins.label(curSkin), fontSize = 12.sp, color = summary)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (s in all) SkinThumb(s, s.id == curSkin.id) { ConsoleSkins.setCurrent(ctx, s.id); cur = s.id; L.i("UI 调音台皮肤 → ${s.id}") }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            MiniBtn(tr("新建")) { askNew = true }
            MiniBtn(tr("导入")) { picker.launch(SkinStore.PICK_MIME) }
            MiniBtn(tr("编辑")) { editing = if (curSkin.builtin) curSkin.copy(id = store.newId(), name = ConsoleSkins.label(curSkin) + " " + tr("副本")) else curSkin }
            MiniBtn(tr("分享")) { shareConsoleSkin(vm, store.packageBytes(curSkin.id), curSkin.id) }
            if (!curSkin.builtin) MiniBtn(tr("删除")) { askDel = true }
        }
        Text(tr("调音台皮肤是 .mmcs 文件（与 kX 的 .mkxs 分开）：配色，可加背景图、动图或 MP4 视频。内置皮肤的侧边方块各有配色，区别于 kX 的深灰方块。"), fontSize = 12.sp, color = summary)
    }
    // test19：「新建」：从当前皮肤或默认青绿复制一份新皮肤，直接进编辑器
    if (askNew) WindowDialog(show = true, title = tr("新建调音台皮肤"), onDismissRequest = { askNew = false }) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            fun start(base: ConsoleSkin) { askNew = false; editing = base.copy(id = store.newId(), name = ConsoleSkins.label(base) + " " + tr("副本")); L.i("UI 调音台皮肤新建（基于 ${base.id}）") }
            TextButton(tr("复制当前皮肤（{0}）", ConsoleSkins.label(curSkin)), onClick = { start(curSkin) }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
            TextButton(tr("从默认青绿开始"), onClick = { start(ConsoleSkin.BUILTIN[0]) }, modifier = Modifier.fillMaxWidth())
            TextButton(tr("取消"), onClick = { askNew = false }, modifier = Modifier.fillMaxWidth())
        }
    }
    editing?.let { e -> ConsoleSkinEditor(e, { editing = null }) { s ->
        runCatching { store.save(s) }.onSuccess { saved -> ConsoleSkins.setCurrent(ctx, saved.id); editing = null; rev++; vm.toast(tr("皮肤已保存并启用")) }
            .onFailure { x -> vm.toast((x as? SkinError)?.let { tr(it.key, *it.args) } ?: tr("保存皮肤失败")) }
    } }
    if (askDel) WindowDialog(show = true, title = tr("删除这套皮肤？"), summary = ConsoleSkins.label(curSkin), onDismissRequest = { askDel = false }) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            TextButton(tr("取消"), onClick = { askDel = false }, modifier = Modifier.weight(1f))
            TextButton(tr("删除"), onClick = { askDel = false; store.delete(curSkin.id); ConsoleSkins.setCurrent(ctx, ConsoleSkin.DEFAULT_ID); cur = ConsoleSkin.DEFAULT_ID; rev++ }, modifier = Modifier.weight(1f),
                colors = ButtonDefaults.textButtonColorsPrimary())
        }
    }
}

private fun shareConsoleSkin(vm: MainViewModel, bytes: ByteArray, id: String) {
    val ctx = vm.getApplication<android.app.Application>()
    runCatching {
        val d = java.io.File(ctx.cacheDir, "skinshare").apply { mkdirs() }
        val f = java.io.File(d, "console-" + id.replace(Regex("[^A-Za-z0-9._-]"), "_") + ConsoleSkin.EXT).apply { writeBytes(bytes) }
        val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = SkinStore.SHARE_MIME
            putExtra(android.content.Intent.EXTRA_STREAM, uri); putExtra(android.content.Intent.EXTRA_TITLE, f.name)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }.onFailure { L.e("分享调音台皮肤失败", it); vm.toast(tr("分享失败：{0}", it.message)) }
}

/** 缩略图：面板底色 + 三根强调色推子 + 右侧贴边方块（皮肤方块色）；选中时外圈强调色 */
@Composable
private fun SkinThumb(s: ConsoleSkin, sel: Boolean, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val bmp = remember(s.bgName, s.bgData?.size, s.id) { bgThumb(s) }
    Column(Modifier.width(72.dp).clip(RoundedCornerShape(10.dp)).clickable { onClick() }.padding(2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(68.dp, 48.dp).border(if (sel) 2.dp else 1.dp, if (sel) cs.primary else Color(0x33808080), RoundedCornerShape(10.dp)).padding(3.dp)) {
            Canvas(Modifier.fillMaxWidth().height(42.dp)) {
                val r = 7.dp.toPx()
                drawRoundRect(Color(s.panel), size = Size(size.width - 10.dp.toPx(), size.height), cornerRadius = CornerRadius(r))
                // test19：背景图缩略（cover 裁切 + 不透明度 + 暗化）；MP4 只画底色加 ▶ 标记
                if (bmp != null) {
                    val pw = size.width - 10.dp.toPx(); val ph = size.height
                    val f = com.taocrypt.micmask.skin.SkinGeom.fit(pw, ph, bmp.width.toFloat(), bmp.height.toFloat(), "cover")
                    val clip = androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(0f, 0f, pw, ph, CornerRadius(r))) }
                    clipPath(clip) {
                        drawImage(bmp, dstOffset = androidx.compose.ui.unit.IntOffset(f[0].toInt(), f[1].toInt()),
                            dstSize = androidx.compose.ui.unit.IntSize((f[2] - f[0]).toInt(), (f[3] - f[1]).toInt()), alpha = s.bgOpacity.coerceIn(0f, 1f))
                        drawRect(Color.Black.copy(alpha = s.bgDim.coerceIn(0f, 1f)))
                    }
                }
                for (k in 0..2) {
                    val x = 10.dp.toPx() + k * 12.dp.toPx(); val top = 8.dp.toPx(); val bot = size.height - 8.dp.toPx()
                    drawLine(Color(s.track), Offset(x, top), Offset(x, bot), 3.dp.toPx())
                    val y = bot - (bot - top) * floatArrayOf(0.7f, 0.45f, 0.85f)[k]
                    drawLine(Color(s.accent), Offset(x, y), Offset(x, bot), 3.dp.toPx())
                }
                drawRoundRect(Color(s.ball), topLeft = Offset(size.width - 8.dp.toPx(), size.height * 0.2f), size = Size(8.dp.toPx(), size.height * 0.6f), cornerRadius = CornerRadius(3.dp.toPx()))
            }
        }
        Text((if (s.hasBg && ConsoleSkin.isVideo(s.bgName!!)) "▶ " else "") + ConsoleSkins.label(s), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (sel) cs.primary else cs.onSurface)
    }
}

/** 编辑：名字 + 七项配色（点色块打开 kX 皮肤编辑器同款取色器）；保存时打成 .mkxs 并走整包校验 */
@Composable
private fun ConsoleSkinEditor(init: ConsoleSkin, onDismiss: () -> Unit, onSave: (ConsoleSkin) -> Unit) {
    var s by remember { mutableStateOf(init) }
    var name by remember { mutableStateOf(init.name) }
    var pick by remember { mutableStateOf<Int?>(null) }
    val ctx = LocalContext.current
    var bgErr by remember { mutableStateOf<String?>(null) }
    bgErr?.let { ImportFailDialog(tr("背景不能用"), it) { bgErr = null } }
    // test19：背景图 / 动图 / MP4（打进皮肤包；单图 ≤ 4 MB、视频 ≤ 16 MB，格式与尺寸同 kX 规则）
    val bgPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { u ->
        if (u == null) return@rememberLauncherForActivityResult
        runCatching {
            val nm = com.taocrypt.micmask.AudioIo.displayName(ctx, u).trim()
            val ext = nm.substringAfterLast('.', "").lowercase()
            val n = if (ext in ConsoleSkin.BG_EXT) nm else nm + "." + (when (ctx.contentResolver.getType(u)) { "image/png" -> "png"; "image/jpeg" -> "jpg"; "image/webp" -> "webp"; "image/gif" -> "gif"; "video/mp4" -> "mp4"; else -> ext.ifEmpty { "bin" } })
            val cap = if (ConsoleSkin.isVideo(n)) ConsoleSkin.MAX_BG_VIDEO else ConsoleSkin.MAX_BG
            val b = ctx.contentResolver.openInputStream(u)!!.use { st ->
                val o = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var t = 0L
                while (true) { val k = st.read(buf); if (k < 0) break; t += k
                    if (t > cap) throw SkinError(if (ConsoleSkin.isVideo(n)) "背景视频过大：{0}（上限 {1} MB）" else "背景图过大：{0}（上限 {1} MB）", n, cap shr 20)
                    o.write(buf, 0, k) }
                o.toByteArray()
            }
            ConsoleSkin.checkBg(n, b); n to b
        }.onSuccess { (n, b) -> s = s.copy(bgName = n, bgData = b); L.i("UI 调音台皮肤背景：$n（${b.size} 字节）") }
            .onFailure { e -> bgErr = (e as? SkinError)?.let { tr(it.key, *it.args) } ?: tr("读取文件失败：{0}", e.message.orEmpty()) }
    }
    val fields = listOf(
        tr("面板底色") to s.panel, tr("强调色") to s.accent, tr("轨道 / 按钮底") to s.track, tr("文字") to s.text,
        tr("次要文字") to s.sub, tr("强调色上的文字") to s.onAccent, tr("侧边方块") to s.ball)
    fun set(i: Int, c: Int) { s = when (i) { 0 -> s.copy(panel = c); 1 -> s.copy(accent = c, stroke = (c and 0xFFFFFF) or 0x66000000); 2 -> s.copy(track = c); 3 -> s.copy(text = c)
        4 -> s.copy(sub = c); 5 -> s.copy(onAccent = c); else -> s.copy(ball = c) } }
    WindowDialog(show = true, title = tr("编辑调音台皮肤"), onDismissRequest = onDismiss) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            TextField(value = name, onValueChange = { name = it.take(64) }, label = tr("名称"), singleLine = true, modifier = Modifier.fillMaxWidth())
            SkinThumb(s.copy(name = name), true) {}
            fields.forEachIndexed { i, (label, c) ->
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { pick = i }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f), fontSize = 14.sp)
                    Text(toHex(c), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary, modifier = Modifier.padding(end = 8.dp))
                    Swatch(c, 26.dp)
                }
            }
            SetRow(tr("背景"), if (s.hasBg) s.bgName else tr("纯色")) {
                SmallBtn(tr("选择"), outline = true) { bgPicker.launch(arrayOf("image/png", "image/jpeg", "image/webp", "image/gif", "video/mp4")) }
                if (s.hasBg) SmallBtn("×") { s = s.noBg() }
            }
            if (s.hasBg) {
                Text(tr("背景按铺满裁切显示；动图 / 视频在面板收起或灭屏时暂停"), fontSize = 12.sp, color = MiuixTheme.colorScheme.onSurfaceVariantSummary)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("不透明度"), fontSize = 13.sp, modifier = Modifier.width(64.dp))
                    ThinSlider(s.bgOpacity, { s = s.copy(bgOpacity = it) }, Modifier.weight(1f))
                    Text("${(s.bgOpacity * 100).toInt()}%", fontSize = 12.sp, modifier = Modifier.width(44.dp))
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("暗化"), fontSize = 13.sp, modifier = Modifier.width(64.dp))
                    ThinSlider(s.bgDim, { s = s.copy(bgDim = it) }, Modifier.weight(1f))
                    Text("${(s.bgDim * 100).toInt()}%", fontSize = 12.sp, modifier = Modifier.width(44.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                TextButton(tr("取消"), onClick = onDismiss, modifier = Modifier.weight(1f))
                TextButton(tr("保存"), onClick = { onSave(s.copy(name = name.trim().ifEmpty { s.name })) }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
    pick?.let { i -> ColorPickerDialog(fields[i].first, toHex(fields[i].second), { pick = null }) { h -> h?.let { parseHex(it) }?.let { set(i, it) }; pick = null } }
}


/** test19：背景缩略图（只解首帧、按 ≤ 256 px 采样）；MP4 / 解不出返回 null */
private fun bgThumb(s: ConsoleSkin): androidx.compose.ui.graphics.ImageBitmap? {
    val d = s.bgData ?: return null
    if (s.bgName == null || ConsoleSkin.isVideo(s.bgName)) return null
    return runCatching {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size, o)
        var k = 1; while (maxOf(o.outWidth, o.outHeight) / (k * 2) >= 256) k *= 2
        android.graphics.BitmapFactory.decodeByteArray(d, 0, d.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = k })?.asImageBitmap()
    }.getOrNull()
}

/** test19：导入失败（选了文件但无效）时的弹窗：原因 + 知道了 */
@Composable
internal fun ImportFailDialog(title: String, reason: String, onDismiss: () -> Unit) {
    WindowDialog(show = true, title = title, summary = reason, onDismissRequest = onDismiss) {
        TextButton(tr("知道了"), onClick = onDismiss, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColorsPrimary())
    }
}
