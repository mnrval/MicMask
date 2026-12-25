package com.taocrypt.micmask.ui2

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SponsorSnapTest {
    private val ok: (String) -> Boolean = { it.startsWith("{") }
    private val now = 1_798_100_000L

    @Test fun stampPrefersGenerated() {
        // wall.json：generated 在 updated 后面也取 generated
        assertEquals(1798070700L, SponsorSnap.stampOf("""{"format":2,"updated":1798000000,"generated":1798070700,"sponsors":[]}"""))
        // 旧的爱发电名单只有 updated
        assertEquals(1798005481L, SponsorSnap.stampOf("{\n \"format\": 1,\n \"updated\": 1798005481,\n \"sponsors\": []}"))
        assertEquals(0L, SponsorSnap.stampOf("""{"sponsors":[]}"""))
        assertEquals(0L, SponsorSnap.stampOf("not json"))
        // 毫秒换成秒
        assertEquals(1798070700L, SponsorSnap.stampOf("""{"generated":1798070700123}"""))
    }

    @Test fun liveFirstAndSnapshotsUntouched() = runBlocking {
        var snapCalls = 0
        val p = SponsorSnap.load({ "{live}" }, listOf({ snapCalls++; "{snap}" }), { "{cache}" to 1L }, ok, now)!!
        assertEquals(WallSrc.LIVE, p.src); assertEquals("{live}", p.text); assertEquals(now, p.asOf)
        assertEquals(0, snapCalls)
        assertTrue(SponsorSnap.shouldStore(p))
    }

    @Test fun liveFailsThenFirstValidSnapshot() = runBlocking {
        val calls = mutableListOf<String>()
        val p = SponsorSnap.load(
            { throw java.io.IOException("429") },
            listOf(
                { calls += "raw"; null },                                   // 直连 + 镜像都不通
                { calls += "cdn"; "<html>error</html>" },                   // 返回网页：不合格
                { calls += "legacy"; """{"updated":1798005481,"sponsors":[]}""" },
                { calls += "never"; "{x}" },
            ),
            { null }, ok, now)!!
        assertEquals(listOf("raw", "cdn", "legacy"), calls)
        assertEquals(WallSrc.SNAPSHOT, p.src); assertEquals(1798005481L, p.asOf)
        assertTrue(SponsorSnap.shouldStore(p))
    }

    @Test fun snapshotNewerThanCacheWins() = runBlocking {
        val p = SponsorSnap.load({ null }, listOf({ """{"generated":1798070700}""" }), { "{old}" to 1798000000L }, ok, now)!!
        assertEquals(WallSrc.SNAPSHOT, p.src); assertEquals(1798070700L, p.asOf)
    }

    @Test fun cacheNewerThanSnapshotWins() = runBlocking {
        // 下午实时拿过一次、晚上后台挂了：早上 08:05 的快照比本机缓存旧
        val p = SponsorSnap.load({ null }, listOf({ """{"generated":1798070700}""" }), { "{afternoon}" to 1798090000L }, ok, now)!!
        assertEquals(WallSrc.CACHE, p.src); assertEquals("{afternoon}", p.text); assertEquals(1798090000L, p.asOf)
        assertFalse(SponsorSnap.shouldStore(p))
    }

    @Test fun everythingFailsUsesCache() = runBlocking {
        val p = SponsorSnap.load({ null }, listOf({ throw RuntimeException() }, { "" }), { "{cache}" to 5L }, ok, now)!!
        assertEquals(WallSrc.CACHE, p.src); assertEquals(5L, p.asOf)
    }

    @Test fun nothingAtAll() = runBlocking {
        assertNull(SponsorSnap.load({ null }, listOf({ null }), { null }, ok, now))
        // 缓存内容坏了也不用
        assertNull(SponsorSnap.load({ null }, emptyList(), { "garbage" to 5L }, ok, now))
        // 读缓存抛异常也不崩
        assertNull(SponsorSnap.load({ null }, emptyList(), { throw IllegalStateException() }, ok, now))
    }
}
