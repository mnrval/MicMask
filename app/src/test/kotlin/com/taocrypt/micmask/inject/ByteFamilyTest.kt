package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** 模块构建 6：字节系应用名单（App 提示用）与模块 shpath.h 一致 */
class ByteFamilyTest {
    @Test fun matchesByteDanceApps() {
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme.lite"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme:push"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme@0"))
        assertTrue(ByteFamily.isByteFamily("com.ss.android.ugc.aweme@999"))
        assertTrue(ByteFamily.isByteFamily("com.zhiliaoapp.musically"))
        assertTrue(ByteFamily.isByteFamily("com.larus.nova"))
        assertTrue(ByteFamily.isByteFamily("com.dragon.read"))
        assertTrue(ByteFamily.isByteFamily(" com.lemon.lv "))
    }

    @Test fun prefixDoesNotCrossWordBoundary() {
        assertFalse(ByteFamily.isByteFamily("com.dragon.reader"))
        assertFalse(ByteFamily.isByteFamily("com.ss.androidx.demo"))
        assertFalse(ByteFamily.isByteFamily("com.tencent.mm"))
        assertFalse(ByteFamily.isByteFamily("com.tencent.mobileqq"))
        assertFalse(ByteFamily.isByteFamily(""))
        assertFalse(ByteFamily.isByteFamily("@0"))
    }

    /** 模块 loader 用 shpath.h 的 kByteFamily 判定，App 提示用这里：两边必须同一份名单（同序） */
    @Test fun sameListAsModuleHeader() {
        val header = listOf("../tools/magisk-module/native/shpath.h", "tools/magisk-module/native/shpath.h")
            .map { File(it) }.firstOrNull { it.isFile }
        assertNotNull("找不到 tools/magisk-module/native/shpath.h", header)
        val text = header!!.readText()
        val block = text.substringAfter("BYTE_FAMILY_BEGIN").substringBefore("BYTE_FAMILY_END")
        val body = block.substringAfter("kByteFamily[] = {").substringBefore("};")
        val native = Regex("^\\s*\"([^\"]+)\"", RegexOption.MULTILINE).findAll(body).map { it.groupValues[1] }.toList()
        assertTrue("shpath.h 里没解析出名单", native.isNotEmpty())
        assertEquals(ByteFamily.PREFIXES, native)
    }
}
