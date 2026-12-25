package com.taocrypt.micmask

/**
 * test19：调音台「音效」页（调音台悬浮窗第三个页签；test20 起 App 内调音台卡不再有「音效包」区块）的纯规则
 * （不碰 Android API、不调 tr()，JVM 单测 ConsoleSfxTest）。
 *
 * 数据源不另造：就是音效包功能里的 [UiState.sounds]（[SoundBoard.list]，files/sounds/<分组>/），只取「音效包」那一栏
 * （分组不是「本地」的；本地音频不算音效包）。点一项 = [MainViewModel.playSound]（同主变声悬浮窗点音效、App 音效包页「送麦」：
 * 送进麦克风，正在送的那个高亮，再点同一个停止）。
 *
 * 持久化（Prefs.main）：悬浮窗当前页签 cm_page（0 主控 / 1 伴奏 / 2 音效），卡片 / 列表 cm_sfx_view（悬浮窗与 App 卡共用），
 * App 卡里「音效包」区块展开 cm_sfx_open。
 */
object ConsoleSfx {
    const val PAGE_MAIN = 0
    const val PAGE_ACC = 1
    const val PAGE_SFX = 2
    const val PAGE_KEY = "cm_page"
    const val VIEW_KEY = "cm_sfx_view"
    /** test19 App 卡「音效包」区块展开状态；test20 区块移除后不再使用 */
    const val OPEN_KEY = "cm_sfx_open"
    const val VIEW_GRID = 0
    const val VIEW_LIST = 1
    /** 悬浮窗卡片视图每行几个 */
    const val GRID_COLS = 3

    /** 存的页签值 → 有效页签（旧版只有 0 / 1，越界回主控） */
    fun page(raw: Int): Int = if (raw in PAGE_MAIN..PAGE_SFX) raw else PAGE_MAIN
    fun view(raw: Int): Int = if (raw == VIEW_LIST) VIEW_LIST else VIEW_GRID
    fun nextView(v: Int): Int = if (view(v) == VIEW_GRID) VIEW_LIST else VIEW_GRID

    class Entry(val id: String, val name: String, val dur: String, val playing: Boolean)
    /** [preset] = 预设音效分组（目录「效果包」，界面显示「预设音效」） */
    class Section(val pack: String, val preset: Boolean, val entries: List<Entry>)

    enum class Empty { NONE, NO_SOUNDS, ALL_HIDDEN }

    fun isSfx(s: SoundBoard.Sound) = s.pack != SfxGroups.LOCAL

    fun dur(ms: Long): String { val d = (ms / 1000).coerceAtLeast(0); return "%d:%02d".format(d / 60, d % 60) }

    /**
     * 按分组（保持 [sounds] 里的先后）排好的音效。[hideOff] = 悬浮窗：音效包页里关了「在悬浮窗显示」的分组（packsOff）不列出，
     * 同主变声悬浮窗；App 卡里全部列出（同 App 音效包页）。
     */
    fun sections(sounds: List<SoundBoard.Sound>, playing: String?, packsOff: Set<String>, hideOff: Boolean): List<Section> =
        sounds.filter { isSfx(it) && !(hideOff && it.pack in packsOff) }.groupBy { it.pack }.map { (pack, list) ->
            Section(pack, pack == SfxGroups.FX, list.map { Entry(it.id, it.name, dur(it.durMs), it.id == playing) })
        }

    /** 空状态：一个音效都没有 → 引导去导入；有但所在分组都关了悬浮窗显示 → 提示去开（仅 [hideOff]） */
    fun empty(sounds: List<SoundBoard.Sound>, packsOff: Set<String>, hideOff: Boolean): Empty {
        val all = sounds.filter(::isSfx)
        return when {
            all.isEmpty() -> Empty.NO_SOUNDS
            hideOff && all.all { it.pack in packsOff } -> Empty.ALL_HIDDEN
            else -> Empty.NONE
        }
    }

    /** 列表变了才重建悬浮窗里的项（高亮另画，不重建） */
    fun signature(sounds: List<SoundBoard.Sound>, packsOff: Set<String>, view: Int): String =
        sounds.filter(::isSfx).joinToString(",") { it.id } + "|" + packsOff.sorted().joinToString(",") + "|" + view(view)

    /** 有音效正在送麦（test19 用于快捷行「音效包」键高亮；test20 起快捷行去掉该键，判定保留） */
    fun quickOn(sounds: List<SoundBoard.Sound>, playing: String?): Boolean = playing != null && sounds.any { it.id == playing && isSfx(it) }
}
