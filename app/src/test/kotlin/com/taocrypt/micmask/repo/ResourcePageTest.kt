package com.taocrypt.micmask.repo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** round8：下载提示入口 → 官网资源下载页锚点（不调 tr()） */
class ResourcePageTest {
    @Test fun urlWithAnchor() {
        assertEquals("https://micmask.taocrypt.com/resources/", ResourcePage.URL)
        assertEquals("https://micmask.taocrypt.com/resources/", ResourcePage.url(null))
        assertEquals("https://micmask.taocrypt.com/resources/?r=rvc-base#rvc-base", ResourcePage.url(ResourcePage.RVC_BASE))
        assertEquals(8, ResourcePage.ALL.toSet().size)
        assertTrue(ResourcePage.ALL.containsAll(listOf("rvc-base", "rvc-voice", "meanvc2-base", "meanvc2-voice", "gptsovits-base", "gptsovits-voice", "soundpack", "shizuku")))
    }

    @Test fun singleAnchorEntries() {
        assertEquals(listOf("meanvc2-base"), ResourcePage.anchors(DownloadNetHint.TOPIC_MV2))
        assertEquals(listOf("soundpack"), ResourcePage.anchors(DownloadNetHint.TOPIC_SFX))
        assertEquals(listOf("rvc-base"), ResourcePage.anchors(DownloadNetHint.TOPIC_RVC_BASE))
        assertEquals(listOf("rvc-base"), ResourcePage.anchors(DownloadNetHint.TOPIC_FCPE))
        assertEquals(listOf("rvc-voice"), ResourcePage.anchors(DownloadNetHint.TOPIC_RVC_VOICE))
        assertEquals(listOf("gptsovits-base"), ResourcePage.anchors(DownloadNetHint.TOPIC_TTS_BASE))
        assertEquals(listOf("gptsovits-voice"), ResourcePage.anchors(DownloadNetHint.TOPIC_TTS_VOICE))
        assertEquals(emptyList<String>(), ResourcePage.anchors(DownloadNetHint.TOPIC_GENERIC))
    }

    @Test fun ambiguousEntries() {
        for (t in listOf(DownloadNetHint.TOPIC_MODEL, DownloadNetHint.TOPIC_FILE)) {
            assertEquals(listOf("rvc-voice"), ResourcePage.anchors(t, true))
            assertEquals(listOf("rvc-base", "rvc-voice"), ResourcePage.anchors(t, false))
            assertEquals(listOf("rvc-voice", "rvc-base"), ResourcePage.anchors(t, null))
        }
        assertEquals(listOf("gptsovits-base", "gptsovits-voice"), ResourcePage.anchors(DownloadNetHint.TOPIC_TTS))
    }

    @Test fun refinedThenAnchored() {
        // 下载中按正在下的文件细化后再选锚点（与弹窗同一路径：DownloadTopic.refine → ResourcePage.anchors）
        assertEquals(listOf("rvc-base"), ResourcePage.anchors(DownloadTopic.refine(DownloadNetHint.TOPIC_MODEL, "hubert_dyn8.onnx"), true))
        assertEquals(listOf("rvc-voice"), ResourcePage.anchors(DownloadTopic.refine(DownloadNetHint.TOPIC_FILE, "atri_net_g_t1024_q8.onnx"), false))
        assertEquals(listOf("gptsovits-voice"), ResourcePage.anchors(DownloadTopic.refine(DownloadNetHint.TOPIC_TTS, "ref/zh_female.refbin")))
        assertEquals(listOf("gptsovits-base"), ResourcePage.anchors(DownloadTopic.refine(DownloadNetHint.TOPIC_TTS, "t2s_decoder.onnx")))
    }

    /** test13：虚拟声卡类目锚点与官网 site/resources 的 id 一致 */
    @Test fun vscAnchor() {
        assertEquals("vsc", ResourcePage.VSC)
        assertEquals("https://micmask.taocrypt.com/resources/?r=vsc#vsc", ResourcePage.url(ResourcePage.VSC))
    }
}
