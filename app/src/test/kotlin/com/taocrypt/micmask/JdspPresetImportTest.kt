package com.taocrypt.micmask

import com.taocrypt.micmask.inject.FxChain
import com.taocrypt.micmask.inject.JdspCfg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class JdspPresetImportTest {
    private fun tar(files: Map<String, String>): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        files.forEach { (n, s) ->
            val d = s.toByteArray(); val h = ByteArray(512)
            n.toByteArray().copyInto(h, 0); "%011o\u0000".format(d.size).toByteArray().copyInto(h, 124); h[156] = '0'.code.toByte()
            "ustar\u0000".toByteArray().copyInto(h, 257)
            out.write(h); out.write(d); out.write(ByteArray((512 - d.size % 512) % 512))
        }
        out.write(ByteArray(1024)); return out.toByteArray()
    }

    @Test fun mapsKnownKeys() {
        val eq = (FxChain.EQ_F.map { it.toString() } + List(15) { if (it == 0) "15.0" else "3.0" }).joinToString(";")
        val t = tar(mapOf(
            "metadata" to "version=2",
            "dsp_equalizer.xml" to """<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><boolean name="eq_enable" value="true" /><string name="eq_bands">$eq</string><string name="eq_filter_type">0</string></map>""",
            "dsp_bass.xml" to """<map><boolean name="bass_enable" value="true" /><float name="bass_max_gain" value="8.0" /></map>""",
            "dsp_reverb.xml" to """<map><boolean name="reverb_enable" value="true" /><string name="reverb_preset">5</string></map>""",
            "dsp_output_control.xml" to """<map><float name="limiter_threshold" value="-3.0" /><float name="limiter_release" value="80.0" /><float name="output_postgain" value="2.0" /></map>""",
            "dsp_liveprog.xml" to """<map><boolean name="liveprog_enable" value="true" /><string name="liveprog_file">/x/Liveprog/a.eel</string></map>""",
            "liveprog" to "@init\nx=1;\n@sample\nspl0=spl0*x;\n",
            "dsp_stereowide.xml" to """<map><boolean name="stereowide_enable" value="true" /></map>""",
        ))
        val r = JdspPresetImport.parse(t, FxChain.neutral(), JdspCfg())
        assertEquals(12f, r.fx[FxChain.P_EQ0], 1e-4f); assertEquals(3f, r.fx[FxChain.P_EQ0 + 1], 1e-4f)
        assertTrue(r.jdsp.on && r.jdsp.bassOn && r.jdsp.bassGain == 8f && r.jdsp.reverbOn && r.jdsp.reverbPreset == 5 && r.jdsp.liveOn && r.jdsp.live.contains("@sample"))
        assertEquals(-3f, r.fx[FxChain.P_LIM_TH], 1e-4f); assertEquals(2f, r.fx[FxChain.P_OUT], 1e-4f)
        assertEquals(JdspPresetImport.APPROX, r.items.first { it.label == "15 段均衡" }.status)
        assertEquals(JdspPresetImport.SKIP, r.items.first { it.label == "立体声展宽" }.status)
    }
}
