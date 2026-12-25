package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 悬浮调音台插件搜索：类型名、实例名、中文类别名、英文翻译、拼音首字母 */
class KxSearchTest {
    private val lib = KxEngineTest.lib
    private fun slot(guid: String, inst: String): KxSlot { val d = KxPlugins.def(guid, lib)!!; return KxSlot(1, guid, inst, d, d.microcode(lib)!!, IntArray(d.params.size), 0, KxRack.OK, "", emptyMap()) }

    @Test fun initials() {
        assertEquals("hx", KxSearch.initials("混响"))
        assertEquals("ychs", KxSearch.initials("延迟回声"))
        assertEquals("hx delay", KxSearch.initials("混响 Delay"))
    }

    @Test fun matchByTypeInstanceZhEnPinyin() {
        val rv = slot("80100009-0adf-11d6-bfbc-d4f706e10c52", "回声机")
        val en = mapOf("混响" to "Reverb", "延迟回声" to "Delay / echo")
        val tr = { t: String -> en[t] ?: t }
        assertTrue(KxSearch.matches(rv, "reverb", tr))
        assertTrue(KxSearch.matches(rv, "混响", tr))
        assertTrue(KxSearch.matches(rv, "HX", tr))
        assertTrue("实例名", KxSearch.matches(rv, "回声", tr))
        assertTrue("实例名拼音", KxSearch.matches(rv, "hs", tr))
        assertTrue(KxSearch.matches(rv, "", tr))
        assertFalse(KxSearch.matches(rv, "chorus", tr))
        val dl = slot("bc7d0aa0-118a-11d8-b0d0-94d55a284910", "x")
        assertTrue(KxSearch.matches(dl, "回声", tr)); assertTrue(KxSearch.matches(dl, "echo", tr)); assertTrue(KxSearch.matches(dl, "yc", tr))
        assertFalse(KxSearch.matches(dl, "混响", tr))
    }
}
