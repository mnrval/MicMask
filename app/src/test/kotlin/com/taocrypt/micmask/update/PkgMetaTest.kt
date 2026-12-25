package com.taocrypt.micmask.update

import com.taocrypt.micmask.update.PkgMeta.Info
import com.taocrypt.micmask.update.PkgMeta.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PkgMetaTest {
    private val ref = PkgMeta.REF
    private val other = "0123456789abcdef".repeat(4)

    @Test fun match() {
        val k = PkgMeta.kind(false, Info(listOf(ref)))
        assertEquals(Kind.A, k); assertFalse(PkgMeta.flagged(k))
    }

    @Test fun matchColonUpper() {
        val c = ref.uppercase().chunked(2).joinToString(":")
        assertTrue(c.startsWith("A4:C0:EE:C5") && c.endsWith("3C:A4"))
        assertEquals(Kind.A, PkgMeta.kind(false, Info(listOf(c))))
    }

    @Test fun mismatch() {
        val k = PkgMeta.kind(false, Info(listOf(other)))
        assertEquals(Kind.B, k); assertTrue(PkgMeta.flagged(k))
        assertEquals("pm:b", PkgMeta.line(k))
    }

    @Test fun debugSkips() {
        assertEquals(Kind.D, PkgMeta.kind(true, Info(listOf(other))))
        assertEquals(Kind.D, PkgMeta.kind(true, null))
        assertFalse(PkgMeta.flagged(Kind.D))
    }

    @Test fun readFailurePasses() {
        val k = PkgMeta.kind(false, null)
        assertEquals(Kind.U, k); assertFalse(PkgMeta.flagged(k))
        assertEquals("pm:u IllegalStateException", PkgMeta.line(k, IllegalStateException("x")))
        assertEquals(Kind.U, PkgMeta.kind(false, Info(emptyList(), emptyList())))
        assertEquals(Kind.U, PkgMeta.kind(false, Info(listOf("", ":"))))
    }

    @Test fun history() {
        assertEquals(Kind.A, PkgMeta.kind(false, Info(listOf(other), listOf(ref, other))))
        assertEquals(Kind.B, PkgMeta.kind(false, Info(listOf(other), listOf("ff".repeat(32), other))))
        assertEquals(Kind.A, PkgMeta.kind(false, Info(listOf(other)), setOf(ref, other)))
    }

    @Test fun noticeNeedsGate() {
        assertTrue(PkgMeta.notice(Kind.B, true))
        assertFalse(PkgMeta.notice(Kind.B, false))
        for (k in listOf(Kind.A, Kind.D, Kind.U)) { assertFalse(PkgMeta.notice(k, true)); assertFalse(PkgMeta.notice(k, false)) }
    }

    @Test fun forcesOnlyByMinVersion() {
        val none = Updater.Release("v2.1.4-alpha.17", "", "", emptyList(), null)
        assertFalse(none.forces("2.1.4-alpha.17")); assertFalse(none.forces("0.0.1"))
        val min = none.copy(minVersion = "2.1.4-alpha.17")
        assertTrue(min.forces("2.1.4-alpha.16")); assertFalse(min.forces("2.1.4-alpha.17"))
    }

    @Test fun multiple() = assertEquals(Kind.A, PkgMeta.kind(false, Info(listOf(other, ref))))

    @Test fun hexAbc() =
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", PkgMeta.hex("abc".toByteArray()))

    @Test fun logLinesAreShortCodes() {
        for (k in Kind.values()) assertTrue(PkgMeta.line(k).matches(Regex("pm:[abdu]")))
    }
}

class LaunchTallyTest {
    private val h = 3600_000L
    private val t0 = 1_766_000_000_000L

    @Test fun firstBumpSetsTime() {
        val t = LaunchTally.bump(LaunchTally.T(0, 0L), t0)
        assertEquals(1, t.count); assertEquals(t0, t.first)
        val t2 = LaunchTally.bump(t, t0 + 5 * h)
        assertEquals(2, t2.count); assertEquals(t0, t2.first)
    }

    @Test fun countGate() {
        assertFalse(LaunchTally.ready(LaunchTally.T(2, t0), t0 + 48 * h))
        assertTrue(LaunchTally.ready(LaunchTally.T(3, t0), t0 + 48 * h))
    }

    @Test fun ageGate() {
        assertFalse(LaunchTally.ready(LaunchTally.T(10, t0), t0 + 24 * h - 1))
        assertTrue(LaunchTally.ready(LaunchTally.T(10, t0), t0 + 24 * h))
    }

    @Test fun bothNeeded() {
        var t = LaunchTally.T(0, 0L)
        t = LaunchTally.bump(t, t0); t = LaunchTally.bump(t, t0 + h); t = LaunchTally.bump(t, t0 + 2 * h)
        assertFalse(LaunchTally.ready(t, t0 + 2 * h))         // 3 次但不满 24 小时
        assertTrue(LaunchTally.ready(t, t0 + 24 * h))         // 再过时间
    }

    @Test fun clockBackOrNoFirst() {
        assertFalse(LaunchTally.ready(LaunchTally.T(5, t0), t0 - 48 * h))
        assertFalse(LaunchTally.ready(LaunchTally.T(5, 0L), t0))
    }

    @Test fun constants() {
        assertEquals(3, LaunchTally.MIN_COUNT); assertEquals(24 * h, LaunchTally.MIN_AGE_MS)
    }
}
