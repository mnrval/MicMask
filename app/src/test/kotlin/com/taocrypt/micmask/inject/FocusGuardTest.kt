package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** test19：防止伴奏被打断：appops 输出解析、排除名单、设置 / 还原记账、落盘与恢复 */
class FocusGuardTest {
    @Test fun parseMode() {
        assertEquals("ignore", FocusRules.parseMode("TAKE_AUDIO_FOCUS: ignore; time=+3m2s ago"))
        assertEquals("allow", FocusRules.parseMode("Uid mode: TAKE_AUDIO_FOCUS: allow\nTAKE_AUDIO_FOCUS: allow"))
        assertEquals("default", FocusRules.parseMode("No operations."))
        assertNull(FocusRules.parseMode(""))
        assertNull(FocusRules.parseMode("ERR IOException: x"))
        assertNull(FocusRules.parseMode("Error: Unknown package: com.x"))
        assertNull(FocusRules.parseMode("something else"))
    }

    @Test fun commands() {
        assertEquals("cmd appops set com.tencent.mobileqq TAKE_AUDIO_FOCUS ignore 2>&1", FocusRules.setCmd("com.tencent.mobileqq", "ignore"))
        // 原值 default → 设回 default（不用 appops reset，那会重置整个包）
        assertEquals("cmd appops set com.tencent.mm TAKE_AUDIO_FOCUS default 2>&1", FocusRules.setCmd("com.tencent.mm", "default"))
    }

    @Test fun excluded() {
        for (p in listOf("com.android.phone", "com.google.android.dialer", "com.android.server.telecom", "com.android.incallui", "com.vivo.dialer", "android", "com.taocrypt.micmask", "bad pkg;rm", ""))
            assertTrue(p, FocusRules.excluded(p))
        for (p in listOf("com.tencent.mobileqq", "com.tencent.mm", "com.tencent.tmgp.sgame")) assertFalse(p, FocusRules.excluded(p))
    }

    @Test fun setAndRestoreBookkeeping() {
        val l = FocusLedger()
        // 开着：两个目标在录（含一个电话，排除）
        var p = l.plan(true, listOf("com.tencent.mobileqq", "com.android.phone"), 0)
        assertEquals(listOf("com.tencent.mobileqq"), p.set); assertTrue(p.restore.isEmpty())
        l.applied("com.tencent.mobileqq", "default", 0)
        // 再看到不重复改；新目标增量加入
        p = l.plan(true, listOf("com.tencent.mobileqq", "com.tencent.mm"), 1000)
        assertEquals(listOf("com.tencent.mm"), p.set)
        l.applied("com.tencent.mm", "allow", 1000)
        // QQ 停止录音：宽限期内不还原，过了才还原（还原成它的原值）
        p = l.plan(true, listOf("com.tencent.mm"), 1000 + FocusRules.GRACE_MS)
        assertTrue(p.restore.isEmpty())
        p = l.plan(true, listOf("com.tencent.mm"), 1000 + FocusRules.GRACE_MS + 1)
        assertEquals(listOf("com.tencent.mobileqq" to "default"), p.restore)
        l.restored("com.tencent.mobileqq")
        // 关开关 / 切走抓取 / 停止变声：全部还原
        p = l.plan(false, listOf("com.tencent.mm"), 99_999)
        assertEquals(listOf("com.tencent.mm" to "allow"), p.restore); assertTrue(p.set.isEmpty())
        l.restored("com.tencent.mm")
        assertTrue(l.orig.isEmpty())
        assertTrue(l.plan(false, emptyList(), 100_000).empty)
    }

    @Test fun persistAndRecover() {
        val l = FocusLedger()
        l.applied("com.tencent.mobileqq", "default", 0); l.applied("com.tencent.mm", "allow", 0)
        val txt = l.serialize()
        assertEquals(listOf("com.tencent.mobileqq" to "default", "com.tencent.mm" to "allow"), FocusLedger.parse(txt))
        // 坏行跳过
        assertEquals(listOf("com.a.b" to "ignore"), FocusLedger.parse("com.a.b\tignore\nbad line\ncom.c.d\twhat\n;rm -rf\tallow"))
        // 新注入进程并入落盘记录：不在变声 → 全部按原值还原
        val n = FocusLedger()
        assertEquals(2, n.merge(txt))
        assertEquals(0, n.merge(txt))
        val p = n.plan(false, emptyList(), 0)
        assertEquals(setOf("com.tencent.mobileqq" to "default", "com.tencent.mm" to "allow"), p.restore.toSet())
        // 账上已有的以账上原值为准
        val k = FocusLedger(); k.applied("com.tencent.mm", "deny", 0); k.merge(txt)
        assertEquals("deny", k.orig["com.tencent.mm"])
        assertEquals("", FocusLedger().serialize())
    }
}
