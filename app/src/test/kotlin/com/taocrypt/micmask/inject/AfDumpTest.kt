package com.taocrypt.micmask.inject

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** test19：dumpsys media.audio_flinger 录音线程效果链解析（样例按 Android 12–14 的输出格式整理） */
class AfDumpTest {
    private val sample = """
Output thread 0x7a1c0b2000, name AudioOut_D, tid 1234, type 0 (MIXER):
  Output device: 0x2 (AUDIO_DEVICE_OUT_SPEAKER)
  1 Effect Chains
  Effect Chain 0x7a (session 0):
    1 effects for session 0
    Effect ID 12:
		Session State Registered Enabled Suspended:
		00000   003   y          y       n
		Descriptor:
		- UUID: 11111111-2222-3333-4444-555555555555
		- TYPE: 22222222-2222-3333-4444-555555555555
		- name: Output Equalizer

Input thread 0x7a1c3c4000, name AudioIn_1E, tid 2345, type 1 (RECORD):
  Input device: 0x80000004 (AUDIO_DEVICE_IN_BUILTIN_MIC)
  Audio source: 7 (AUDIO_SOURCE_VOICE_COMMUNICATION)
  1 Tracks of which 1 are active
    Active Client Session S  Format Chn mask  SRate Source  Server FrmCnt
         yes   10234   473  A 00000001 00000010 48000      7 00001e00    480
  1 Effect Chains
  Effect Chain 0x7a1c4f0000 (session 473):
    3 effects for session 473
    In buffer: 0x7a10 Out buffer: 0x7a10 active tracks: 1
    Effect ID 81:
		Session State Registered Enabled Suspended:
		00473   003   y          y       n
		Descriptor:
		- UUID: bb392ec0-8d4d-11e0-a896-0002a5d5c51b
		- TYPE: 7b491460-8d4d-11e0-bd61-0002a5d5c51b
		- apiVersion: 00020000
		- flags: 00000000
		- name: Acoustic Echo Canceler
		- implementor: The Android Open Source Project
    Effect ID 82:
		Session State Registered Enabled Suspended:
		00473   003   y          n       n
		Descriptor:
		- UUID: c06c8400-8e06-11e0-9cb6-0002a5d5c51b
		- TYPE: 58b4b260-8e06-11e0-aa8e-0002a5d5c51b
		- name: Noise Suppression
    Effect ID 83:
		Session State Registered Enabled Suspended:
		00473   003   y          y       n
		Descriptor:
		- UUID: aa8130e0-66fc-11e0-bad0-0002a5d5c51b
		- TYPE: 0a8abfe0-654c-11e0-ba26-0002a5d5c51b
		- name: Automatic Gain Control

Input thread 0x7a1c5d6000, name AudioIn_2E, tid 3456, type 1 (RECORD):
  Input device: 0x80000080 (AUDIO_DEVICE_IN_WIRED_HEADSET)
  0 Effect Chains
""".trimIndent()

    @Test fun parsesInputEffectChainsOnly() {
        val m = AfDump.parse(sample)
        assertEquals(setOf(473), m.keys)   // 播放线程 session 0 不算
        val s = m.getValue(473)
        assertTrue(s.device.contains("BUILTIN_MIC"))
        assertEquals(listOf("Acoustic Echo Canceler", "Noise Suppression", "Automatic Gain Control"), s.effects.map { it.name })
        assertEquals(listOf("AEC", "NS", "AGC"), s.effects.map { it.kind })
        assertEquals(listOf(true, false, true), s.effects.map { it.enabled })
        assertEquals("bb392ec0-8d4d-11e0-a896-0002a5d5c51b", s.effects[0].uuid)
        assertEquals(AfDump.TYPE_NS, s.effects[1].type)
    }

    @Test fun describeLine() {
        val m = AfDump.parse(sample)
        val d = AfDump.describe(m[473], 473, 7, "com.tencent.mobileqq")
        assertTrue(d, d.contains("session=473") && d.contains("VOICE_COMMUNICATION") && d.contains("BUILTIN_MIC") && d.contains("Acoustic Echo Canceler[AEC 开"))
        assertTrue(AfDump.describe(null, 9, 1, "x").contains("无"))
    }

    @Test fun tolerantToOddOutput() {
        assertTrue(AfDump.parse("").isEmpty())
        assertTrue(AfDump.parse("Can't find service: media.audio_flinger").isEmpty())
        // 没有状态表头：enabled 未知；按名字归类
        val m = AfDump.parse("Input thread 0x1, type 1 (RECORD):\n  Effect Chain 0x2 (session 99):\n    Effect ID 1:\n      - name: Vendor Noise Reducer\n")
        val e = m.getValue(99).effects.single()
        assertNull(e.enabled); assertEquals("NS", e.kind); assertFalse(e.uuid.isNotEmpty())
    }
}
