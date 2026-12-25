package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** test20：「防止伴奏被打断」提前生效（预设 / 还原记账、学到的录音 App）与兜底自动续播触发条件 */
class FocusResumeTest {
    private val aweme = "com.ss.android.ugc.aweme"
    private val qq = "com.tencent.mobileqq"
    private val music = "com.netease.cloudmusic"

    @Test fun presetBeforeMicOpen() {
        val l = FocusLedger()
        // 没人在录音，也先改内置 / 学到的 / 指定目标
        val pre = l.presetPkgs(listOf(qq, "com.android.phone"))
        assertTrue(aweme in pre); assertTrue(qq in pre); assertFalse("排除电话", "com.android.phone" in pre)
        var p = l.plan(true, emptyList(), 0, pre)
        assertEquals(setOf(aweme, qq), p.set.toSet())
        assertTrue(l.applied(aweme, "default", 0)); l.applied(qq, "allow", 0)
        // 生效期间：预设的包不因「没在录音超过 15 s」还原
        p = l.plan(true, emptyList(), FocusRules.GRACE_MS * 10, pre)
        assertTrue(p.empty)
        // 关开关 / 停止变声 / 切走抓取（active = false）→ 预设的也一并按原值还原
        p = l.plan(false, emptyList(), FocusRules.GRACE_MS * 11, pre)
        assertEquals(listOf(aweme to "default", qq to "allow"), p.restore)
        p.restore.forEach { l.restored(it.first) }
        assertTrue(l.orig.isEmpty())
        // 学到的录音 App 保留（下次提前生效）
        assertTrue(aweme in l.learned && qq in l.learned)
    }

    @Test fun learnedFromRecordingAndPersist() {
        val l = FocusLedger()
        val wx = "com.tencent.mm"
        var p = l.plan(true, listOf(wx), 0, l.presetPkgs(emptyList()))
        assertTrue(wx in p.set)
        assertTrue("新学到", l.applied(wx, "default", 0))
        assertFalse("已学过", l.applied(wx, "default", 1))
        // 录音方不在预设里时仍按 15 s 宽限还原，但学到的列表留着
        l.applied(aweme, "default", 0)
        p = l.plan(true, emptyList(), FocusRules.GRACE_MS + 2, emptyList())
        assertEquals(setOf(wx, aweme), p.restore.map { it.first }.toSet())
        // 下次：学到的进预设
        val txt = l.serializeLearned()
        val n = FocusLedger(); assertEquals(2, n.loadLearned(txt + "\nbad pkg\n\n"))
        assertTrue(wx in n.presetPkgs(emptyList()))
        // 落盘的未还原记录并入时也算学到
        val k = FocusLedger(); k.merge("com.tencent.mobileqq\tallow\n")
        assertTrue(qq in k.learned)
        // 上限
        val c = FocusLedger(); for (i in 0 until FocusRules.MAX_LEARNED + 5) c.learn("com.x.app$i")
        assertEquals(FocusRules.MAX_LEARNED, c.learned.size); assertFalse("com.x.app0" in c.learned)
        assertFalse(c.learn("com.android.dialer"))
    }

    @Test fun resumeOnlyInWindowAfterMicOpenAndWasPlaying() {
        val w = ResumeWatch(3000)
        val ex = setOf(aweme)
        // 在播，目标没开麦
        assertTrue(w.step(true, 0, 0, 0, setOf(music), emptySet(), ex).isEmpty())
        // 目标开麦（录音数 0→1），同一刻已经暂停
        assertEquals(listOf(music), w.step(true, 500, 1, 0, emptySet(), setOf(music), ex))
        assertEquals(setOf(music), w.candidates)
        // 同一次开麦不重复触发
        assertTrue(w.step(true, 1000, 1, 0, emptySet(), setOf(music), ex).isEmpty())
    }

    @Test fun resumeByModeAndWindowLimit() {
        val w = ResumeWatch(3000)
        w.step(true, 0, 0, 0, setOf(music), emptySet(), emptySet())
        // 音频模式 0 → 3 = 开麦；窗口内还在播
        assertTrue(w.step(true, 500, 0, 3, setOf(music), emptySet(), emptySet()).isEmpty())
        // 3 s 后才暂停 → 不管
        assertTrue(w.step(true, 3600, 0, 3, emptySet(), setOf(music), emptySet()).isEmpty())
        // 窗口内暂停 → 续播（另一次开麦）
        val v = ResumeWatch(3000)
        v.step(true, 0, 0, 0, setOf(music), emptySet(), emptySet())
        v.step(true, 500, 0, 2, setOf(music), emptySet(), emptySet())
        assertEquals(listOf(music), v.step(true, 3400, 0, 2, emptySet(), setOf(music), emptySet()))
    }

    @Test fun noResumeForManualPauseOrNotPlayingOrDisabled() {
        // 用户自己暂停（目标没开麦）
        val w = ResumeWatch()
        w.step(true, 0, 0, 0, setOf(music), emptySet(), emptySet())
        assertTrue(w.step(true, 500, 0, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        assertTrue(w.step(true, 1000, 0, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        // 开麦前本来就是暂停的
        val a = ResumeWatch()
        a.step(true, 0, 0, 0, emptySet(), setOf(music), emptySet())
        assertTrue(a.step(true, 500, 1, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        // 目标自己（开麦方）的播放器不算
        val b = ResumeWatch()
        b.step(true, 0, 0, 0, setOf(aweme), emptySet(), emptySet())
        assertTrue(b.step(true, 500, 1, 0, emptySet(), setOf(aweme), setOf(aweme)).isEmpty())
        // 开关关 / 不在抓取
        val c = ResumeWatch()
        c.step(false, 0, 0, 0, setOf(music), emptySet(), emptySet())
        assertTrue(c.step(false, 500, 1, 0, emptySet(), setOf(music), emptySet()).isEmpty())
        // 已经在录音时再来一路（1→2）不算开麦
        val d = ResumeWatch()
        d.step(true, 0, 1, 0, setOf(music), emptySet(), emptySet())
        assertTrue(d.step(true, 500, 2, 0, emptySet(), setOf(music), emptySet()).isEmpty())
    }
}
