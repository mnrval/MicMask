package com.taocrypt.micmask.kx

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import kotlin.math.log10

/**
 * 整机架：主机上用 clang++ 把 kx_engine.cpp + jni_kx.cpp 编成 JNI 库，走 KxStage →（JNI 原地）Rack::process，
 * 与 Kotlin 参考引擎逐位对照，并确认输出 ≠ 输入、不静音。没有 clang++ / JNI 头时跳过。
 */
class KxRackNativeTest {
    companion object {
        private var loaded = false
        @BeforeClass @JvmStatic fun build() {
            val cc = listOf("clang++", "clang++-19", "clang++-18", "g++").firstOrNull { c ->
                runCatching { ProcessBuilder(c, "--version").redirectErrorStream(true).start().let { it.inputStream.readBytes(); it.waitFor() == 0 } }.getOrDefault(false) } ?: return
            val jh = File(System.getProperty("java.home")).let { if (File(it, "include/jni.h").exists()) it else it.parentFile }
            val inc = File(jh, "include"); if (!File(inc, "jni.h").exists()) return
            val os = File(inc, "linux").takeIf { it.isDirectory } ?: File(inc, "darwin")
            val out = File("build/kx-host").apply { mkdirs() }; val so = File(out, "libkxhost.so")
            val cpp = File("src/main/cpp")
            val p = ProcessBuilder(cc, "-shared", "-fPIC", "-O3", "-std=c++17", "-I", cpp.path, "-I", inc.path, "-I", os.path,
                File(cpp, "kx/kx_engine.cpp").path, File(cpp, "kx/jni_kx.cpp").path, "-o", so.path).redirectErrorStream(true).start()
            val log = p.inputStream.readBytes().decodeToString()
            if (p.waitFor() != 0) { println(log); return }
            System.load(so.absolutePath); loaded = true
        }
        object Jni : KxBackend {
            override val available = true
            override fun create(img: IntArray) = KxNative.nCreate(img)
            override fun free(h: Long) = KxNative.nFree(h)
            override fun process(h: Long, buf: FloatArray, n: Int) = KxNative.nProcess(h, buf, n)
            override fun push(h: Long, cmds: IntArray) = KxNative.nPush(h, cmds)
            override fun instr(h: Long) = KxNative.nInstr(h)
        }
        /** 合成的整机架（不含用户效果包）：AC97 → APS Compressor → Delay B → ReverbStation → k1lt（写物理输出） */
        val RACK = """
            [general]
            device_0=test
            [pgm_1]
            guid=9a35a629-3467-4fbe-bab9-99fa62fc2a73
            flag=0x3
            [pgm_2]
            guid=441a09a2-3d0b-11d6-a4c7-8fae6d701845
            flag=0x3
            conn_4000=1 0x8000
            conn_4001=1 0x8001
            [pgm_3]
            guid=bc7d0aa0-118a-11d8-b0d0-94d55a284910
            flag=0x3
            conn_4000=2 0x8000
            conn_4001=2 0x8001
            [pgm_4]
            guid=4b430233-0573-4ea4-8dff-a196ad09f906
            flag=0x3
            conn_4000=3 0x8000
            conn_4001=3 0x8001
            [pgm_5]
            guid=fc2acf07-5b4b-4c80-a157-1e6fd59909b6
            flag=0x3
            conn_4000=4 0x8000
            conn_4001=4 0x8001
            conn_4002=4 0x8000
            conn_4003=4 0x8001
            [microcode]
            mc_0=1
            mc_1=2
            mc_2=3
            mc_3=4
            mc_4=5
        """.trimIndent()
        fun input(n: Int): FloatArray { val r = java.util.Random(5); return FloatArray(n) { i ->
            if ((i / 4800) % 2 == 0) (0.1 * Math.sin(i * 2 * Math.PI * 150 / 48000) + 0.05 * Math.sin(i * 2 * Math.PI * 1100 / 48000)).toFloat() else ((r.nextDouble() - 0.5) * 0.1).toFloat() } }
        fun db(a: FloatArray) = 10 * log10(a.sumOf { it.toDouble() * it } / a.size + 1e-20)
    }

    private fun runBoth(rack: KxRack): Pair<FloatArray, FloatArray> {
        val img = rack.compile().image
        val n = 48000; val x = input(n)
        val ref = x.copyOf(); val e = KxRefEngine(img)
        val st = KxStage(Jni); assertTrue(st.load(img)); st.setOn(true)
        val nat = x.copyOf()
        var o = 0
        while (o < n) {
            val m = minOf(480, n - o)
            val b = ref.copyOfRange(o, o + m); e.process(b, m); b.copyInto(ref, o)
            val c = nat.copyOfRange(o, o + m); st.process(c, m); c.copyInto(nat, o)
            o += m
        }
        assertTrue(st.current != 0L)
        st.release()
        return ref to nat
    }

    @Test fun wholeRackNativeMatchesReferenceAndChangesSignal() {
        assumeTrue("no host compiler / JNI headers", loaded)
        val rack = KxRack.fromDoc("t", KxFile.parseText(RACK), KxEngineTest.lib)
        assertEquals(5, rack.slots.size)
        val (ref, nat) = runBoth(rack)
        val x = input(ref.size)
        for (i in ref.indices) if (ref[i] != nat[i].coerceIn(-1f, 1f) && ref[i].coerceIn(-1f, 1f) != nat[i]) throw AssertionError("sample $i ref=${ref[i]} native=${nat[i]}")
        val diff = FloatArray(x.size) { ref[it] - x[it] }
        println("整机架：in ${"%.1f".format(db(x))} dB out ${"%.1f".format(db(nat))} dB 差 ${"%.1f".format(db(diff))} dB")
        assertTrue("机架输出静音", db(nat) > db(x) - 30)
        assertTrue("机架输出与输入相同", db(diff) > db(x) - 30)
    }

    @Test fun mx6VariantWithUnknownInputsIsBypassedNotSilenced() {
        // 同 GUID 的 16 输入 MX6（用户包里见到的版本）：按库里的参数布局会把推子读成 0 → 整条链静音；应按直通旁路
        val t = """
            [pgm_1]
            guid=9a35a629-3467-4fbe-bab9-99fa62fc2a73
            flag=0x3
            [pgm_2]
            guid=1175058b-a0df-4960-bdfb-0d4d2b3fd750
            flag=0x40000003
            ${(0 until 84).joinToString("\n") { "p$it=0x0" }}
            ${(0 until 16).joinToString("\n") { "conn_40${"%02x".format(it)}=1 0x800${it and 1}" }}
            [pgm_3]
            guid=fc2acf07-5b4b-4c80-a157-1e6fd59909b6
            flag=0x3
            conn_4000=2 0x8000
            conn_4001=2 0x8001
            [microcode]
            mc_0=1
            mc_1=2
            mc_2=3
        """.trimIndent()
        val rack = KxRack.fromDoc("v", KxFile.parseText(t), KxEngineTest.lib)
        val s = rack.slot(2)!!
        assertEquals(KxRack.APPROX, s.status); assertEquals(1, s.mode); assertEquals(KxRack.VARIANT_NOTE, s.note)
        val e = KxRefEngine(rack.compile().image)
        val x = input(9600); val y = x.copyOf(); e.process(y, y.size)
        assertTrue("变体 MX6 不应让机架静音：${db(y)}", db(y) > db(x) - 30)
    }
}
