package com.taocrypt.micmask.ui2

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.taocrypt.micmask.tr
import top.yukonga.miuix.kmp.basic.ButtonDefaults
import top.yukonga.miuix.kmp.basic.Icon
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.basic.TextButton
import top.yukonga.miuix.kmp.basic.TextField
import top.yukonga.miuix.kmp.icon.MiuixIcons
import top.yukonga.miuix.kmp.icon.extended.GridView
import top.yukonga.miuix.kmp.icon.extended.ListView
import top.yukonga.miuix.kmp.icon.extended.More
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.window.WindowDialog

/** 一项：[fixed] = 内置项（不能改名 / 删除）；[tag] = 卡片上的小标签（如机架「已改」） */
class MItem(val id: String, val title: String, val sub: String, val fixed: Boolean = false, val tag: String? = null)

/** 单项菜单里调用方追加的按钮（编辑 / 复制 / 整套恢复导入值…），排在重命名 / 分享 / 删除前面 */
class MAct(val label: String, val enabled: Boolean = true, val run: () -> Unit)

/**
 * test12：皮肤 / kX 机架共用的管理列表（交互参照音效包与本地音色）：
 * - 卡片网格 / 紧凑列表两种布局，标题栏右侧小图标切换，记在 Prefs [layoutKey]（0 = 卡片，1 = 列表）；
 * - 标题栏右侧小号按钮 [headerActions]（test13：「导入皮肤 / 新建」「导入机架」放这里，不再单占一行）；
 * - 多时自动折叠（[KxRackListFold]，当前使用项始终可见）+「展开全部 (N)」/「收起」；
 * - 拖动排序（列表布局下按住左侧 ≡ 拖动，置顶组 / 普通组内各自移动）；置顶 = 卡片 / 行上的图钉图标，单击切换；
 * - 点名称 = 重命名（内置项除外）；连点两下卡片 = [onOpen]（皮肤进编辑页、机架进插件页）；
 * - 长按进入多选：全选 / 全不选、批量分享、批量删除（需确认，内置项跳过），按钮小号；
 * - 每项 ⋯ 菜单：多列小卡片按钮网格（[menuActs] + 重命名 / 分享 / 删除 / 取消；删除警示色、取消单独着色）。
 * 顺序与置顶由调用方持久化（[items] 已按置顶 + 手动顺序排好，[onMove] 给完整列表里的下标）。
 */
@Composable
fun ManagedList(
    title: String, layoutKey: String, items: List<MItem>, cur: String, pins: Set<String>,
    onSelect: (String) -> Unit, onMove: (Int, Int) -> Unit, onPin: (String) -> Unit,
    onRename: (String, String) -> Unit, onDelete: (List<String>) -> Unit, onShare: (List<String>) -> Unit,
    thumb: (@Composable (MItem, Modifier) -> Unit)? = null,
    headerActions: List<Pair<String, () -> Unit>> = emptyList(),
    menuActs: (MItem) -> List<MAct> = { emptyList() },
    onOpen: ((MItem) -> Unit)? = null,
    fixedNote: String = tr("内置项不能改名或删除"),
) {
    val ctx = LocalContext.current
    val pf = remember { com.taocrypt.micmask.Prefs.main(ctx) }
    var grid by remember { mutableStateOf(pf.getInt(layoutKey, 0) == 0) }
    var all by rememberSaveable(layoutKey) { mutableStateOf(false) }
    var sel by remember(layoutKey) { mutableStateOf<Set<String>?>(null) }
    var menu by remember { mutableStateOf<MItem?>(null) }
    var askDel by remember { mutableStateOf<List<String>?>(null) }
    var rename by remember { mutableStateOf<MItem?>(null) }
    val lastTap = remember { longArrayOf(0L) }
    val lastId = remember { arrayOf("") }
    val Summary = MiuixTheme.colorScheme.onSurfaceVariantSummary
    val primary = MiuixTheme.colorScheme.primary
    val limit = if (grid) com.taocrypt.micmask.kx.KxRackListFold.CARD_N else com.taocrypt.micmask.kx.KxRackListFold.LIST_N
    val shownIdx = com.taocrypt.micmask.kx.KxRackListFold.visible(items.map { it.id }, cur, limit, all || sel != null)
    val shown = shownIdx.map { items[it] }

    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$title · ${items.size}", Modifier.weight(1f), fontSize = 13.sp, color = Summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            headerActions.forEach { (t, run) -> MiniBtn(t, onClick = run) }
        }
        Box(Modifier.padding(start = 2.dp).size(30.dp).clip(RoundedCornerShape(8.dp)).clickable { grid = !grid; pf.edit().putInt(layoutKey, if (grid) 0 else 1).apply() },
            contentAlignment = Alignment.Center) {
            Icon(if (grid) MiuixIcons.ListView else MiuixIcons.GridView, if (grid) tr("列表布局") else tr("卡片布局"), Modifier.size(17.dp), tint = Summary)
        }
    }
    // 多选栏（test13：一行小号按钮）
    sel?.let { s ->
        val deletable = items.filter { !it.fixed }.map { it.id }
        val allIds = items.map { it.id }.toSet()
        val n = s.count { it in deletable }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp).clip(RoundedCornerShape(12.dp)).background(MiuixTheme.colorScheme.secondaryContainer).padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(tr("已选 {0} 个", s.size), Modifier.weight(1f), fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            MiniBtn(if (s.containsAll(allIds)) tr("全不选") else tr("全选")) { sel = if (s.containsAll(allIds)) emptySet() else allIds }
            MiniBtn(tr("分享"), enabled = s.isNotEmpty()) { onShare(items.map { it.id }.filter { it in s }) }
            MiniBtn(tr("删除"), enabled = n > 0, color = MiuixTheme.colorScheme.error) { askDel = s.filter { it in deletable } }
            MiniBtn(tr("完成"), primary = true) { sel = null }
        }
    }
    // test14：图钉与 ⋯ 统一成同一种小圆按钮（同尺寸 / 同圆角 / 同图标大小 / 同色），两者紧挨（[pinMore]）
    // test15：图钉与 ⋯ 间距 4 dp、列表 / 卡片两种布局都并排，带缩略图时一起放缩略图右上角。
    // test16：去掉 test15 加的浅圆底（列表布局里两者都无底色、尺寸与位置不变）；缩略图上保留原有的半透明黑底 + 白图标，否则浅色缩略图上看不见
    val actBg = Color.Transparent
    @Composable fun moreBtn(e: MItem, tint: Color, onDark: Boolean = false) {
        if (sel == null) Box(Modifier.size(ACT_BTN).clip(RoundedCornerShape(ACT_BTN / 2)).background(if (onDark) Color(0x88000000) else actBg).clickable { menu = e }, contentAlignment = Alignment.Center) {
            Icon(MiuixIcons.More, tr("更多"), Modifier.size(ACT_ICON), tint = if (onDark) Color.White.copy(alpha = 0.9f) else tint)
        }
    }
    @Composable fun pinBtn(e: MItem, onDark: Boolean = false) {
        val on = e.id in pins
        if (sel == null) Box(Modifier.size(ACT_BTN).clip(RoundedCornerShape(ACT_BTN / 2))
            .background(if (onDark) Color(0x88000000) else actBg).clickable { onPin(e.id) }, contentAlignment = Alignment.Center) {
            PinGlyph(on, if (on) primary else if (onDark) Color.White.copy(alpha = 0.8f) else Summary, Modifier.size(ACT_ICON - 1.dp))
        }
    }
    @Composable fun pinMore(e: MItem, onDark: Boolean = false) {
        if (sel == null) Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            pinBtn(e, onDark)
            moreBtn(e, Summary, onDark)
        }
    }
    @Composable fun tagChip(e: MItem) {
        e.tag?.let { Text(it, Modifier.padding(start = 4.dp).clip(RoundedCornerShape(6.dp)).background(primary.copy(alpha = 0.16f)).padding(horizontal = 5.dp, vertical = 1.dp),
            fontSize = 10.sp, color = primary, maxLines = 1) }
    }
    fun tap(e: MItem) {
        val s = sel
        if (s != null) { sel = if (e.id in s) s - e.id else s + e.id; return }
        val now = android.os.SystemClock.uptimeMillis()
        if (onOpen != null && lastId[0] == e.id && now - lastTap[0] < 350L) { lastTap[0] = 0L; onOpen(e); return }
        lastTap[0] = now; lastId[0] = e.id
        onSelect(e.id)
    }
    fun long(e: MItem) { val s = sel; sel = (s ?: emptySet()) + e.id }
    // 点名称 = 重命名（多选时 / 内置项照常算点卡片）
    fun nameMod(e: MItem): Modifier = if (sel == null && !e.fixed) Modifier.clickable { rename = e } else Modifier

    if (grid) Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        shown.chunked(2).forEach { pair ->
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { e ->
                    val using = e.id == cur
                    val picked = sel?.contains(e.id) == true
                    val bg = if (picked) primary.copy(alpha = 0.28f) else MiuixTheme.colorScheme.secondaryContainer
                    Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).background(bg)
                        .then(if (using) Modifier.background(primary.copy(alpha = 0.10f)) else Modifier)
                        .pointerInput(e.id, sel) { detectTapGestures(onTap = { tap(e) }, onLongPress = { long(e) }) }.padding(8.dp)) {
                        if (thumb != null) {
                            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(8.dp)).background(Color(0xFF2C2C2E))) {
                                thumb(e, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
                                if (using) Text(tr("使用中"), Modifier.align(Alignment.TopStart).padding(4.dp).clip(RoundedCornerShape(6.dp)).background(primary)
                                    .padding(horizontal = 6.dp, vertical = 1.dp), fontSize = 10.sp, color = MiuixTheme.colorScheme.onPrimary)
                                Box(Modifier.align(Alignment.TopEnd).padding(3.dp)) { pinMore(e, onDark = true) }
                            }
                            Spacer(Modifier.height(6.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(start = 4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (sel != null) Text(if (picked) "☑ " else "☐ ", fontSize = 13.sp, color = primary)
                                    Box(Modifier.weight(1f, fill = false).then(nameMod(e))) {
                                        MarqueeText(e.title, Modifier, fontSize = 14.sp, color = if (using) primary else Color.Unspecified, key = "ml:$layoutKey:" + e.id)
                                    }
                                    tagChip(e)
                                }
                                Text((if (using && thumb == null) tr("使用中") + " · " else "") + e.sub, fontSize = 11.sp, color = Summary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (thumb == null) pinMore(e)
                        }
                    }
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }
    } else Column(Modifier.padding(start = 14.dp, end = 8.dp)) {
        ReorderList(shown, key = { it.id }, onMove = { a, b ->
            val (f, t) = com.taocrypt.micmask.VoiceFold.fullMove(items, shown, a, b)
            if (f >= 0 && t >= 0) onMove(f, t)
        }, onTap = { tap(it) }, onLongPress = { long(it) }) { e, handle, dragging ->
            val using = e.id == cur
            val picked = sel?.contains(e.id) == true
            Row(Modifier.fillMaxWidth().padding(vertical = 1.dp).clip(RoundedCornerShape(8.dp))
                .background(if (dragging) MiuixTheme.colorScheme.secondaryContainer else if (picked) primary.copy(alpha = 0.22f) else if (using) primary.copy(alpha = 0.14f) else Color.Transparent)
                // test13：点按 / 长按 / 长按后移动拖动统一由 ReorderList 处理（行上不再单独挂 detectTapGestures，免得长按同时触发多选和拖动）
                .padding(start = 2.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(handle.size(30.dp), contentAlignment = Alignment.Center) { Text("≡", fontSize = 16.sp, color = Summary) }
                Text(if (sel != null) (if (picked) "☑" else "☐") else if (using) "●" else "○", fontSize = 12.sp, color = if (using || picked) primary else Summary, modifier = Modifier.padding(end = 6.dp))
                Box(Modifier.weight(1f).then(nameMod(e))) { MarqueeText(e.title, Modifier.fillMaxWidth(), fontSize = 14.sp, key = "mll:$layoutKey:" + e.id) }
                tagChip(e)
                // test13：作者 / 说明靠右（右对齐、紧挨着图钉与 ⋯）
                Text(e.sub, fontSize = 11.sp, color = Summary, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = androidx.compose.ui.text.style.TextAlign.End,
                    modifier = Modifier.padding(start = 6.dp).weight(0.55f, fill = false))
                pinMore(e)
            }
        }
    }
    if (items.size > limit && sel == null) Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        MiniBtn(if (all) tr("收起") else tr("展开全部 ({0})", items.size)) { all = !all }
    }
    if (sel == null && items.size > 1) Text(if (grid) tr("点名称改名，连点两下打开；长按多选；切到列表布局可按住 ≡ 拖动排序") else tr("按住 ≡ 或长按后直接移动可拖动排序；长按不动为多选"),
        Modifier.padding(horizontal = 18.dp), fontSize = 11.sp, color = Summary)

    menu?.let { e ->
        val close = { menu = null }
        val acts = buildList {
            addAll(menuActs(e))
            add(MAct(tr("重命名"), !e.fixed) { rename = e })
            add(MAct(tr("分享")) { onShare(listOf(e.id)) })
        }
        WindowDialog(show = true, title = e.title, summary = if (e.fixed) fixedNote else null, onDismissRequest = close) {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val cells = acts.map { a -> Triple(a.label, a.enabled, 0) to a.run } +
                    listOf(Triple(tr("删除"), !e.fixed, 1) to { askDel = listOf(e.id) }, Triple(tr("取消"), true, 2) to {})
                cells.chunked(3).forEach { row ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        row.forEach { (c, run) -> MenuCell(c.first, c.second, c.third, Modifier.weight(1f)) { close(); run() } }
                        repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
    rename?.let { e ->
        var t by remember(e.id) { mutableStateOf(e.title) }
        WindowDialog(show = true, title = tr("重命名"), onDismissRequest = { rename = null }) {
            Column {
                TextField(value = t, onValueChange = { t = it.take(48) }, label = tr("名称"), singleLine = true)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(tr("取消"), onClick = { rename = null }, modifier = Modifier.weight(1f))
                    TextButton(tr("保存"), enabled = t.isNotBlank(), onClick = { onRename(e.id, t); rename = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
                }
            }
        }
    }
    askDel?.let { ids ->
        val names = items.filter { it.id in ids }.joinToString("、") { it.title }
        WindowDialog(show = true, title = tr("删除 {0} 项", ids.size), summary = tr("「{0}」会被删除，不能恢复。", names.take(120)), onDismissRequest = { askDel = null }) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(tr("取消"), onClick = { askDel = null }, modifier = Modifier.weight(1f))
                TextButton(tr("删除"), onClick = { onDelete(ids); askDel = null; sel = null }, modifier = Modifier.weight(1f), colors = ButtonDefaults.textButtonColorsPrimary())
            }
        }
    }
}

/** 单项菜单的一格小卡片按钮：[kind] 0 普通、1 删除（警示色）、2 取消（单独着色） */
@Composable
internal fun MenuCell(t: String, enabled: Boolean, kind: Int, modifier: Modifier, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val (bg, fg) = when (kind) {
        1 -> cs.error.copy(alpha = 0.14f) to cs.error
        2 -> cs.primary.copy(alpha = 0.14f) to cs.primary
        else -> cs.secondaryContainer to cs.onSecondaryContainer
    }
    Box(modifier.height(44.dp).clip(RoundedCornerShape(12.dp)).background(if (enabled) bg else cs.secondaryContainer.copy(alpha = 0.4f))
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Text(t, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = if (enabled) fg else cs.onSurfaceVariantSummary.copy(alpha = 0.5f),
            fontWeight = if (kind == 0) FontWeight.Normal else FontWeight.SemiBold)
    }
}

/** test13：小号按钮（列表标题栏、多选栏、二级页面用），比 [SmallBtn] 再小一号 */
@Composable
internal fun MiniBtn(t: String, enabled: Boolean = true, primary: Boolean = false, color: Color? = null, onClick: () -> Unit) {
    val cs = MiuixTheme.colorScheme
    val shape = RoundedCornerShape(12.dp)
    val bg = when { primary -> cs.primary; color != null -> color.copy(alpha = 0.14f); else -> cs.secondaryContainer }
    val fg = when { primary -> cs.onPrimary; color != null -> color; else -> cs.onSecondaryContainer }
    Text(t, Modifier.clip(shape).background(if (enabled) bg else bg.copy(alpha = 0.4f)).clickable(enabled = enabled, onClick = onClick)
        .padding(horizontal = 9.dp, vertical = 4.dp), fontSize = 12.sp, maxLines = 1, color = if (enabled) fg else fg.copy(alpha = 0.4f))
}

/** test14：卡片 / 行上图钉与 ⋯ 按钮的统一尺寸 */
private val ACT_BTN = 24.dp
private val ACT_ICON = 16.dp

/** 图钉图标（实心 = 已置顶，描边 = 未置顶），Canvas 画，不依赖图标库 */
@Composable
internal fun PinGlyph(on: Boolean, tint: Color, modifier: Modifier) {
    androidx.compose.foundation.Canvas(modifier) {
        val w = size.width; val h = size.height
        val head = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.30f, h * 0.08f); lineTo(w * 0.70f, h * 0.08f); lineTo(w * 0.64f, h * 0.20f)
            lineTo(w * 0.70f, h * 0.48f); lineTo(w * 0.86f, h * 0.60f); lineTo(w * 0.14f, h * 0.60f)
            lineTo(w * 0.30f, h * 0.48f); lineTo(w * 0.36f, h * 0.20f); close()
        }
        val sw = w * 0.10f
        if (on) drawPath(head, tint) else drawPath(head, tint, style = androidx.compose.ui.graphics.drawscope.Stroke(width = sw, join = androidx.compose.ui.graphics.StrokeJoin.Round))
        drawLine(tint, androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.60f), androidx.compose.ui.geometry.Offset(w * 0.5f, h * 0.95f), strokeWidth = sw, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    }
}

/** 皮肤缩略图：把皮肤的紧凑态离屏画成位图（与悬浮调音台同一套渲染），按 id + 版本缓存；动态背景只取静态画面 */
@Composable
fun SkinThumb(vm: com.taocrypt.micmask.MainViewModel, id: String, rev: Any?, modifier: Modifier) {
    val ctx = LocalContext.current
    val key = "$id@$rev"
    val bmp by androidx.compose.runtime.produceState<android.graphics.Bitmap?>(ThumbCache.get(key), key) {
        // key 变了（列表置顶 / 排序后同一槽位换了皮肤）时 value 还是上一个皮肤的图：先按新 key 取缓存，没有就清空再渲染，避免旧图残留
        value = ThumbCache.get(key)
        if (value != null) return@produceState
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            val loaded = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val mem = HashMap<String, ByteArray>()
                    val r = com.taocrypt.micmask.skin.SkinPackage.read(vm.skinBytes(id) ?: return@runCatching null) { n, b -> mem[n] = b }
                    val l = r.layouts[com.taocrypt.micmask.skin.SkinDoc.COMPACT] ?: r.layouts.values.firstOrNull() ?: return@runCatching null
                    com.taocrypt.micmask.skin.SkinRes(com.taocrypt.micmask.skin.SkinStore.Loaded(r, null, mem), com.taocrypt.micmask.skin.SkinStore.builtin(ctx).r.styles.types, true) to l
                }.getOrNull()
            } ?: return@withContext null
            runCatching {
                val (res, l) = loaded
                val v = com.taocrypt.micmask.skin.SkinView(ctx, res, l, SkinPreviewHost, 1f)
                val u = android.view.View.MeasureSpec.makeMeasureSpec(0, android.view.View.MeasureSpec.UNSPECIFIED)
                v.measure(u, u)
                val w = v.measuredWidth.coerceAtLeast(1); val h = v.measuredHeight.coerceAtLeast(1)
                v.layout(0, 0, w, h)
                val sc = minOf(1f, 480f / w)
                val b = android.graphics.Bitmap.createBitmap((w * sc).toInt().coerceAtLeast(1), (h * sc).toInt().coerceAtLeast(1), android.graphics.Bitmap.Config.ARGB_8888)
                val c = android.graphics.Canvas(b); c.scale(sc, sc); v.draw(c)
                res.release()
                b.also { ThumbCache.put(key, it) }
            }.getOrNull()
        }
    }
    bmp?.let { androidx.compose.foundation.Image(it.asImageBitmap(), null, modifier, contentScale = androidx.compose.ui.layout.ContentScale.Fit) }
}


private object ThumbCache {
    private val m = object : LinkedHashMap<String, android.graphics.Bitmap>(16, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, android.graphics.Bitmap>?) = size > 24
    }
    @Synchronized fun get(k: String) = m[k]
    @Synchronized fun put(k: String, b: android.graphics.Bitmap) { m[k] = b }
}
