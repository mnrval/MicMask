package com.taocrypt.micmask

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** test16：App 内伴奏预览的载入 / 状态 / 交接（不启动 AudioTrack） */
class AccPreviewTest {
    private fun pcm(samples: Int): java.io.File = java.io.File.createTempFile("acc", ".pcm").apply {
        deleteOnExit(); writeBytes(ByteArray(samples * 2) { (it % 7).toByte() })
    }

    @Test fun loadStateAndHandoff() {
        AccPreview.unload()
        assertNull(AccPreview.state())
        val f = pcm(AccPreview.SR * 2)          // 2 s
        assertTrue(AccPreview.load(f))
        assertTrue(AccPreview.loaded)
        val s = AccPreview.state()!!
        assertEquals(2000, s.lenMs); assertEquals(0, s.posMs); assertFalse(s.playing)
        assertTrue(AccPreview.load(f))          // 同一文件不重载
        assertNull(AccPreview.handoff(f.path))   // 没在播放 → 不交给注入进程接着播
        assertFalse(AccPreview.loaded)
        assertNull(AccPreview.state())
    }

    @Test fun volAndLoopCarryToNewLoad() {
        AccPreview.unload()
        AccPreview.vol = 1.3f; AccPreview.looping = true
        assertTrue(AccPreview.load(pcm(480)))
        assertEquals(10, AccPreview.state()!!.lenMs)
        AccPreview.unload(); AccPreview.vol = 1f; AccPreview.looping = false
    }
}
