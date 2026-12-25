package com.taocrypt.micmask

import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import micmask.core.RvcConfig
import micmask.core.Wav
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class UiState(
    val modelDir: String = "",
    val modelItems: List<ModelStore.Item> = emptyList(),
    val modelsReady: Boolean = false,

    // ---- 首次启动从 APK 内解包模型（全量包才有事做） ----
    val importing: Boolean = false,
    val importDone: Int = 0,
    val importTotal: Int = 0,
    val importName: String = "",
    val engineLoaded: Boolean = false,

    val loadingEngine: Boolean = false,
    val engineLog: String = "",

    val srcName: String? = null,
    val srcInfo: String? = null,

    val busy: Boolean = false,
    val stage: String = "",
    val progress: Float = 0f,

    val resultFile: File? = null,
    /** 文件变声：点开始变声后为 true（转换中+完成后保持，用于 file_result 推荐位）；换输入/失败时清掉 */
    val fileVcStarted: Boolean = false,
    val resultDisplay: String? = null,
    val resultSeconds: Float = 0f,
    val elapsedMs: Long = 0L,

    val error: String? = null,
    val toast: String? = null,
    /** test19：从文件导入失败（选了文件但无效）→ 弹窗（标题, 原因），与 kX 导入同一处理；null = 不显示 */
    val importFail: Pair<String, String>? = null,

    // ---------------------------------------------------------------- 录音
    val recording: Boolean = false,
    val recElapsedMs: Long = 0L,
    /** 0..1 实时电平 */
    val recLevel: Float = 0f,
    /** 0..1 本次录音峰值电平，贴 1 说明可能削波 */
    val recPeakLevel: Float = 0f,
    val recSampleRate: Int = 0,
    /** 最近一次录音落盘的 wav（原始采样率） */
    val recFile: File? = null,
    val recSeconds: Float = 0f,
    val recCount: Int = 0,

    // ---------------------------------------------------------------- 合成（GPT-SoVITS）
    val ttsDir: String = "",
    val ttsModelItems: List<TtsAssetStore.Item> = emptyList(),
    val ttsReady: Boolean = false,
    val ttsMissing: List<String> = emptyList(),
    /** 已就绪的情绪参考特征（joy/sad/angry/calm 的子集） */
    val ttsRefsReady: List<String> = emptyList(),
    /** 当前选中的情绪 */
    val ttsEmotion: String = "calm",

    val ttsText: String = "",
    val ttsRefText: String = "",
    val ttsLang: String = "zh",
    val ttsSpeed: Float = 1.0f,
    val ttsTemperature: Float = 1.0f,
    val ttsTopK: Int = 15,
    val ttsTopP: Float = 1.0f,
    val ttsRepetition: Float = 1.35f,
    /** 选用的参考音频（未指定时用录音目录里最新的一条） */
    val ttsRefFile: File? = null,
    val ttsRefName: String? = null,

    val ttsBusy: Boolean = false,
    val ttsStage: String = "",
    val ttsProgress: Float = 0f,
    val ttsResultFile: File? = null,
    val ttsResultSeconds: Float = 0f,
    val ttsElapsedMs: Long = 0L,
    val ttsLog: String = "",

    /** 合成指标（对齐 PC 管线，便于 A/B） */
    val ttsArSteps: Int = 0,
    val ttsMsPerStep: Double = 0.0,
    val ttsRms: Float = 0f,

    /** 常用语音收藏（最多 10 条，LFU 淘汰）。合成耗时长，留一份便于复用。 */
    val library: List<TtsLibrary.Entry> = emptyList(),

    // 参数
    val pitchShift: Float = 0f,
    val indexRate: Float = 0.3f,
    val protect: Float = 0.33f,
    val sid: Int = 0,
    val overlap: Int = 64,
    val useIndex: Boolean = true,
    /** 0 = 跟随 ORT 默认线程数（与 PC 基准一致；显式设值会改变 INT8 图的数值，见 VcEngine.load 注释） */
    val threads: Int = 0,

    // ---------------- QQ 语音代发 ----------------
    /** 总开关：允许在 QQ 录音时自动外放语音 */
    val qqAutoSend: Boolean = false,
    /** 无障碍服务是否已在系统设置里开启（开启只能在设置里手动做） */
    val qqWatchEnabled: Boolean = false,
    /** 当前待发送的语音文件名（null = 还没有） */
    val qqPendingName: String? = null,
    /** 是否正在外放 */
    val qqPlaying: Boolean = false,
    /** 音频路由：耳机（已证伪）还是手机外放（默认，唯一可行） */
    val qqHeadsetMode: Boolean = false,
    /** 悬浮小窗是否已开启（服务在跑） */
    val qqFloating: Boolean = false,
    /** 当前是否插着/连着耳机 */
    val qqHeadsetOn: Boolean = false,
    /** 当前耳机名 */
    val qqHeadsetName: String = "",
    /** 实际输出设备名（排查用） */
    val qqLastOutput: String = "",
    /** 上次播放是否因为连着耳机而没真正外放（QQ 会录成静音） */
    val qqBlockedByHeadset: Boolean = false,
    /** 测试版：Shizuku 注入模式（不外放，直接接管目标 App 麦克风） */
    val qqInjectMode: Boolean = false,
    val qqSelfTesting: Boolean = false,
    val liveOn: Boolean = false,
    val liveSemis: Float = 0f,
    val liveAi: Boolean = true,
    /** true=通话模式（系统回声消除+降噪，外放不串音）；false=原始麦克风（音质优先，建议戴耳机） */
    val liveAec: Boolean = true,
    /** 本机性能测试结果（空=还没测） */
    val liveBench: String = "",
    /** 文件变声页：正在读取/解码选中的音频（显示在输入卡片里），值为文件名 */
    val srcLoading: String? = null,
    /** 热切换音色时 shell 引擎当前阶段（显示在音色列表项上），空=没在切换 */
    val voiceStage: String = "",
    /** 变声中热切换音色：新音色还没真正生效前记在这里，状态行仍显示旧音色 */
    val voicePending: String = "",
    val liveVoices: List<String> = emptyList(),
    /** 置顶的本地音色 */
    val voicePins: Set<String> = emptySet(),
    /** 有单独配置的音色（本地音色列表显示「已配置」标签），见 VoiceCfg；总开关关着时为空 */
    val voiceCfgs: Set<String> = emptySet(),
    /** 音色独立配置总开关（VoiceCfg.KEY_ENABLED，默认关） */
    val voiceCfgOn: Boolean = false,
    /** 导入的音色包带配置、但本机该音色已有配置：等用户选「覆盖 / 保留本机」的音色 id */
    val vcfgImportAsk: List<String> = emptyList(),
    /** 关闭的音效包（不在悬浮窗显示） */
    val packsOff: Set<String> = emptySet(),
    val liveVoice: String = "",
    val liveBenching: Boolean = false,
    /** 性能测试结束弹窗内容（null = 不弹） */
    val benchDialog: String? = null,
    /** 性能测试主测速已出结果、线程寻优在后台跑 */
    val benchTuning: Boolean = false,
    /** 缺基础模型（HuBERT/RMVPE）提示弹窗：只导入了自己的音色、没从仓库下过任何音色时出现（alpha.7） */
    val baseMissDialog: Boolean = false,
    /** alpha.11：当前是 MeanVC2 声纹音色但实时套装缺文件 → 开始前弹窗（缺的文件名，空 = 不弹） */
    val mv2MissDialog: List<String> = emptyList(),
    /** 外放回音提示弹窗（每次变声最多一次，可「不再提示」） */
    val echoAsk: Boolean = false,
    /** 外放时打开耳返的确认弹窗 */
    val monSpeakerAsk: Boolean = false,
    /** alpha.32：这台手机的系统不允许 shell（Shizuku / adb）注入麦克风的说明弹窗 */
    val shellNoRouteAsk: Boolean = false,
    /** 2.1.4：模块防卡开机自救——要显示的自救记录（非 null = 弹「上次开机异常」对话框） */
    val moduleRescue: com.taocrypt.micmask.inject.ModuleRescueInfo.Rescue? = null,
    /** 2.1.4：模块当前状态 normal / soft / partial / hard（没装 2.1.4 起的模块为 ""） */
    val moduleMode: String = "",
    /** alpha.32：这台手机装的是第三方 Shizuku 兼容版（它的启动器会把注入进程带崩，自启也不行）的说明弹窗 */
    val shizukuCompatAsk: Boolean = false,
    val logMsg: String = "",
    val liveMsg: String = "",
    /** 状态行性能摘要与展开明细（实时 AI 变声中） */
    val livePerf: String = "",
    val livePerfDetail: String = "",
    /** latency-help：状态行「流畅 / 偏慢」（null = 没有推理数据）与是否显示延迟数字（高级设置「显示延迟数值」） */
    val livePerfFluent: Boolean? = null,
    val showLatNum: Boolean = true,
    val qqSelfTest: String = "",
    /** 注入目标包名 */
    val qqInjectTarget: String = com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET,
    /** Shizuku 状态文字 */
    val qqShizuku: String = "",
    /** 注入最近状态 */
    val qqInjectMsg: String = "",

    // ---------------- v2：在线模型仓库 ----------------
    val repoUrl: String = "",
    /** 多个模型仓库（按顺序合并，同名音色/文件以靠前的仓库为准），含备注名与开关 */
    val repos: List<RepoEntry> = emptyList(),
    val repoModels: List<com.taocrypt.micmask.repo.ModelRepo.RModel> = emptyList(),
    /** 模型仓库清单顶层 previewSource（试听原声），没有为 null */
    val repoPreviewSource: com.taocrypt.micmask.repo.VoicePreview.Source? = null,
    val repoLoading: Boolean = false,
    val repoMsg: String = "",
    /** 本次运行里最近一次获取模型列表成功拿到的音色数（>0 时设置页「模型仓库」显示醒目完成提示；开始新的获取时清零） */
    val repoDoneCount: Int = 0,
    /** 最近一次获取模型仓库成功（含部分仓库失败、仓库为空）；加载中/全部失败/未配置为 false（alpha92 repo_list 推荐位用） */
    val repoOk: Boolean = false,
    /** AI 页模型仓库分类 tab：female / male / other */
    val repoTab: String = "female",
    /** AI 页模型仓库：搜索词、只看某个仓库（地址，空 = 全部） */
    val repoQuery: String = "",
    val repoFilter: String = "",
    /** 正在下载的音色 id（null=空闲） */
    val dlId: String? = null,
    val dlProgress: Float = 0f,
    val dlName: String = "",
    /** 外放模式：没有 Shizuku 授权时，变声与语音包改为扬声器外放，声卡禁用 */
    val speakerMode: Boolean = false,
    /** 用户选了普通模式（不走 Shizuku） */
    val forceNormal: Boolean = false,
    /** 运行模式选了 ROOT（不经 Shizuku，su 执行） */
    val rootMode: Boolean = false,
    /** 系统权限模式生效中（App 已是 priv-app 且用户选了它） */
    val privMode: Boolean = false,
    /** App 自身已被授予 MODIFY_AUDIO_ROUTING（装了系统权限模块）；为 false 时界面不显示系统权限模式 */
    val privAvail: Boolean = false,
    /** 进程内供音（模块 Zygisk 部分）可用：MICMASK_ZYGISK 环境变量 + /dev/micmask 共享通道 */
    val zygAvail: Boolean = false,
    /** 用户开启了进程内供音 */
    val zygMode: Boolean = false,
    /** 进程内供音的目标应用白名单 */
    val zygTargets: Set<String> = emptySet(),
    /** round10：分享进来的普通音频，等用户选「文件变声 / 加入音效包」 */
    val shareAudioAsk: List<Uri> = emptyList(),
    /** round10：白名单里正在运行、加入白名单前就已启动的应用（需重启才生效） */
    val zygRestart: List<String> = emptyList(),
    /** 录播（外放模式）：转换中 / 进度 / 结果 */
    val clipBusy: Boolean = false,
    val clipStage: String = "",
    val clipProgress: Float = 0f,
    val clipFile: File? = null,
    val clipSeconds: Float = 0f,
    /** 仓库里 TTS 文件总大小（0=仓库没有 TTS） */
    val repoTtsSize: Long = 0L,
    /** 合成参数页面的高级参数展开 */
    val ttsAdvanced: Boolean = false,
    /** 耳返 / 实时试听 */
    val liveMonitor: Boolean = false,
    /** 效果链参数（FxChain.P_*）与当前预设名 */
    val fx: List<Float> = com.taocrypt.micmask.inject.FxChain.neutral().toList(),
    val fxPreset: String = "原声",
    /** 0=AI 1=音调 2=声卡：三种模式各自独立（音调、效果参数互不影响） */
    val liveMode: Int = 0,
    val pitchSemis: Float = 0f,
    val aiSemis: Float = 0f,
    /** 输出音量增益 dB（实时变声），AI / 普通各一份 */
    val aiGain: Float = 0f,
    val pitchGain: Float = 0f,
    /** AI 实时高级：档位 0 自动/1 标准/2 省电、静音门限 dB、特征/合成线程 */
    val aiTier: Int = 0,
    val aiGate: Float = LiveRvc.GATE_DB,
    val aiFeatTh: Int = 3,
    val aiSynTh: Int = 4,
    val liveFloat: Boolean = false,
    val fxCard: List<Float> = com.taocrypt.micmask.inject.FxChain.neutral().toList(),
    val fxCardPreset: String = "原声",
    /** 声卡末端可选 JamesDSP 引擎设置 */
    val jdsp: com.taocrypt.micmask.inject.JdspCfg = com.taocrypt.micmask.inject.JdspCfg(),
    /** 注入进程报的超时自动旁路模块位（inject.OverrunGuard.BIT_*）；0 = 没有 */
    val fxAutoOff: Int = 0,
    /** 最近一次 JamesDSP 预设导入的逐项结果（声卡页显示，点「知道了」清掉） */
    val jdspImport: List<JdspPresetImport.Item>? = null,
    /** feat/kx-rack：声卡「kX 机架」总开关、已保存的几套、当前那套 id 与它的逐插件结果、导入后的一次性结果清单 */
    val kxOn: Boolean = false,
    val kxRacks: List<com.taocrypt.micmask.kx.KxStore.Entry> = emptyList(),
    val kxCur: String = "",
    val kxItems: List<com.taocrypt.micmask.kx.KxStore.Item> = emptyList(),
    val kxJustImported: Boolean = false,
    /** kX 机架总增益估计（dB，NaN = 未算）与「增益过高」；kxRev 每次参数变化 +1（悬浮调音台据此重画） */
    val kxGainDb: Float = Float.NaN,
    val kxGainHigh: Boolean = false,
    val kxRev: Int = 0,
    /** 当前那套是旧存档（没有导入副本：「恢复导入值」恢复到首次用本版载入时的值） */
    val kxLegacyOrig: Boolean = false,
    /** kX 悬浮调音台开关；.mkxs 皮肤列表、当前皮肤 id（空 = 内置默认）、低功耗（动态背景只显示首帧） */
    val kxMixer: Boolean = false,
    val skins: List<com.taocrypt.micmask.skin.SkinStore.Info> = emptyList(),
    val skinCur: String = "",
    val skinLowPower: Boolean = false,
    /** test12：机架 / 皮肤列表里置顶的 id（列表本身已按置顶 + 手动顺序排好） */
    val kxRackPins: Set<String> = emptySet(),
    val skinPins: Set<String> = emptySet(),
    /** test13 调音台（ConsoleMix.P_*）与伴奏：来源 0 关 / 1 抓取 / 2 导入；导入文件显示名、时长；解码进度（-1 = 没在解码）；循环、音量；抓取目标包名（空 = 全部媒体） */
    val mix: List<Float> = com.taocrypt.micmask.inject.ConsoleMix.defaults().toList(),
    val accSrc: Int = 0,
    /** test19：「防止伴奏被打断」（Prefs acc_focus_guard，默认关）：伴奏抓取时让开麦的目标 App 不再抢音频焦点 */
    val accFocusGuard: Boolean = false,
    /** test19：实验「关闭对方录音的系统降噪 / 回声消除」（Prefs acc_preproc_off，默认关） */
    val accPreprocOff: Boolean = false,
    val accName: String = "",
    val accLenMs: Int = 0,
    val accDecoding: Float = -1f,
    val accLoop: Boolean = false,
    /** test14：导入伴奏播放列表、当前首 id、循环方式（AccLoop）；accName / accLenMs / accLoop 由当前首与方式推出 */
    val accItems: List<AccItem> = emptyList(),
    val accCur: String = "",
    val accLoopMode: Int = AccLoop.ONE,
    /** test14：调音台悬浮窗开着 */
    val consoleFloat: Boolean = false,
    val accVol: Float = 1f,
    val accCapPkgs: List<String> = emptyList(),
    /** after-211：AI 实时变声的后期效果来源（AiPostFx.NONE/NORMAL/CARD）与悬浮窗开关回到的上次来源 */
    val aiPostFx: Int = 0,
    val aiPostFxLast: Int = 1,
    /** 用户自存预设：mode(1/2) → 列表 */
    val userPresets: Map<Int, List<UserPreset>> = emptyMap(),
    /** 录制预览倒计时（秒，0=空闲） */
    val previewLeft: Int = 0,
    /** 录制预览阶段：0 空闲 1 录制中 2 转换中（等变声尾巴） 3 播放中；previewLeft 在 3 时是剩余秒数 */
    val previewPhase: Int = 0,
    /** 变声页当前显示 0=AI 1=音调 */
    val voiceTab: Int = 0,
    // ---------------- 语音包 ----------------
    val sounds: List<SoundBoard.Sound> = emptyList(),
    val repoSounds: List<com.taocrypt.micmask.repo.ModelRepo.RSound> = emptyList(),
    /** 正在播放的素材 id */
    val sfxPlaying: String? = null,
    val sfxGain: Float = 0.8f,
    val sfxLoop: Boolean = false,
    /** 正在播放的这个是只外放（悬浮窗长按 / 外放模式），不是送进麦克风 */
    val sfxViaSpeaker: Boolean = false,
    /** 送音时同时外放（本机扬声器 / 当前输出）：音效包、本地音频各一个开关，默认关 */
    val sfxMonFx: Boolean = false,
    val sfxMonLocal: Boolean = false,
    /** 导入/下载中提示（空=空闲） */
    val sfxBusy: String = "",
    /** round6：正在下载的仓库素材 id 与进度（-1 = 未知大小 / 未开始） */
    val sfxDlId: String? = null,
    val sfxDlPct: Int = -1,
    /** 语音页分类 0=效果包 1=本地音频 */
    val sfxTab: Int = 0,
    /** 音效多选：null = 未在多选 */
    val sfxSel: Set<String>? = null,
    /** 多选条点「重命名」→ 对应分组的卡片弹编辑框 */
    val sfxRename: String? = null,
    /** 页面内试听中的素材 id（走扬声器） */
    val sfxPreview: String? = null,
    /** 预设/效果包 卡片网格（true）或列表 */
    val gridLayout: Boolean = true,
)

private typealias FxChain = com.taocrypt.micmask.inject.FxChain
const val GAIN_MIN = -24f
const val GAIN_MAX = 24f

class MainViewModel(app: Application) : AndroidViewModel(app) {

    companion object {
        /** phone15：音色导出包里的说明文件名 */
        const val VOICE_MANIFEST = "micmask-voice.json"
        /** 测速配置口径代号（与 RvcCalSettings 的 s3 / RvcTuner.CAL_LOGIC_PINNED 同步变）；变了启动时清一次旧测速摘要 */
        const val CAL_EPOCH = "s3-cal2"
        /** latency-help：高级设置「显示延迟数值」 */
        const val KEY_SHOW_LAT_NUM = "show_latency_num"
        /** 文件变声最长时长（秒）：整段推理内存随时长涨，超了解码前就拦 */
        const val MAX_FILE_SEC = 600
        /** round10 分享分流：模型文件（与原模型导入识别的一致）/ 普通音频 / 其它已知非音频后缀 */
        val SHARE_MODEL_EXT = setOf("onnx", "zip", "index", "bin", "pth")
        val SHARE_AUDIO_EXT = setOf("mp3", "wav", "m4a", "ogg", "oga", "opus", "flac", "aac", "amr", "wma", "3gp", "3ga", "mp4", "webm", "mka", "aif", "aiff", "caf", "slk", "silk")
        val SHARE_KNOWN_OTHER = setOf("txt", "json", "pdf", "apk", "jpg", "jpeg", "png", "gif", "webp", "doc", "docx", "7z", "rar")
        /** 结果历史保留条数（App 内副本，LRU） */
        const val MAX_RESULTS = 30
        @Volatile var current: MainViewModel? = null
        /** 不内置任何模型仓库：用户在设置里填自己有权使用的仓库 */
        const val DEFAULT_REPO = ""
        /** 仓库列表：新键 repos（JSON），没有就沿用 alpha41 的 repoUrls 或更早的单个 repoUrl */
        fun loadRepos(ctx: android.content.Context): List<RepoEntry> {
            val sp = Prefs.main(ctx)
            sp.getString("repos", null)?.let { js -> runCatching {
                val a = org.json.JSONArray(js)
                return (0 until a.length()).map { a.getJSONObject(it) }
                    .map { RepoEntry(it.optString("url"), it.optString("name"), it.optBoolean("on", true)) }.filter { it.url.isNotBlank() }
            } }
            val l = sp.getString("repoUrls", null)?.split('\n') ?: listOf(sp.getString("repoUrl", null).orEmpty())
            return l.map { it.trim() }.filter { it.isNotEmpty() }.distinct().map { RepoEntry(it) }
        }
        /**
         * 无障碍**自动**触发时的外放时长（秒）。
         *
         * 手动操作一律「点一次播一次」（[playPendingNow]），不用这个值。
         * 只有无障碍自动触发时才需要它：那时用户可能还没切到 QQ，
         * 得让声音多留一会儿才来得及按住说话。
         */
        const val QQ_LOOP_SEC = 12
    }

    private val ctx: Context get() = getApplication()

    /** 测速结果归属（#29）：换音色 / 开停变声后迟到的测速结果丢弃 */
    private val bench = BenchOwnership()
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state.asStateFlow()

    private var engine: VcEngine? = null
    private var ttsEngine: TtsEngine? = null
    private var pendingSrc: Uri? = null
    private var pending16k: FloatArray? = null
        set(v) { field = v; _srcWave.value = v?.let { AudioIo.waveOf(it) } }
    /** 文件变声输入的波形缩略图 */
    private val _srcWave = MutableStateFlow<FloatArray?>(null)
    val srcWave: StateFlow<FloatArray?> = _srcWave.asStateFlow()

    private val recorder = Recorder(app)

    private val prefs = Prefs.main(ctx)

    init {
        calEpochCleanup()
        // 外部数据目录存在但写不进（属主错乱）：每次启动记一行日志，提示只给一次
        Thread({ runCatching { ExtDirCheck.onAppStart(ctx)?.let { msg ->
            // 直接弹系统长 Toast（不走 state.toast：初始化期间别处整体 copy 状态可能把它覆盖掉，而提示只给一次）
            android.os.Handler(android.os.Looper.getMainLooper()).post { android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_LONG).show() }
        } }.onFailure { L.w("外部数据目录检查失败：${it.javaClass.simpleName}: ${it.message}") } }, "ext-dir-check").start()
        // uiround2：快捷设置磁贴「实时变声」随变声开关同步亮暗
        viewModelScope.launch {
            var last: Boolean? = null
            state.collect { st -> if (st.liveOn != last) { last = st.liveOn; LiveTileService.requestUpdate(ctx) } }
        }
        // 传音：接收端注入沿用实时变声的目标应用与录音源
        com.taocrypt.micmask.link.LinkHub.init(ctx)
        com.taocrypt.micmask.link.LinkHub.vcEngineFactory = { linkVcEngine() }
        // P3 快捷录音：悬浮窗录完交回的文件按调用方处理
        viewModelScope.launch { QuickRec.result.collect { r -> if (r != null) { QuickRec.result.value = null; onQuickRec(r) } } }
        // 协议修订 2（E8）：已配对设备（电脑）查看 / 切换本机音色（手机开关「允许已配对设备切换本机音色」默认关，关时根本到不了这里）
        com.taocrypt.micmask.link.LinkHub.voiceCtl = linkVoiceCtl()
        // 第 6 轮：节点「降噪跟随本机」；请求方把本机声纹门限交给节点
        com.taocrypt.micmask.link.LinkHub.localDenoise = { aiDnIn() }
        com.taocrypt.micmask.link.LinkHub.vcVoiceprint = {
            val d = if (vpOn()) Voiceprint.load(ctx) else null
            d?.let { com.taocrypt.micmask.link.MmVcVp(true, vpThr(), it.emb) }
        }
        com.taocrypt.micmask.link.LinkHub.targetProvider = {
            liveTarget() to (if (_state.value.liveAec) android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION else android.media.MediaRecorder.AudioSource.MIC)
        }
        // 开始实时变声时引擎会测速/读缓存，把结果记到当前音色上（自动降档的临时结果不记）。
        // 每次开始（含传音接收）取一个按会话盖章的回调：停止 / 重开后上一会话迟到的摘要不再写（#29）
        com.taocrypt.micmask.inject.MicInjector.benchReporter = {
            val stamp = bench.snapshot()
            val report: (String) -> Unit = { r ->
                bench.publishSession(stamp) {
                    val v = _state.value.liveVoice
                    // 「声码器准备中」是热切换音色后的临时摘要（ORT 整图先出声），等 NEON/NPU 换上后的最终摘要再记
                    if (v.isNotEmpty() && !r.contains("自动") && !r.contains("准备中") && _state.value.voicePending.isEmpty()) {
                        ctx.getSharedPreferences("live", 0).edit().putString("bench_$v", r).apply()
                        _state.value = _state.value.copy(liveBench = r)
                    }
                }
            }
            report
        }
        // round7 R1：注入进程报推理加载卡住 → 重启注入进程并重新开始 AI 变声（只自动重来一次，连续卡住就停下提示）
        com.taocrypt.micmask.inject.MicInjector.onEngineStuck = {
            if (_state.value.liveOn && _state.value.liveAi) {
                val again = System.currentTimeMillis() - lastStuckMs < 120_000L
                lastStuckMs = System.currentTimeMillis()
                L.w("UI 推理加载卡住：重启注入进程${if (again) "（2 分钟内第二次，不再自动重开变声）" else "并重新开始变声"}")
                _state.value = _state.value.copy(liveOn = false, liveMsg = tr("推理卡住，正在重启注入服务…"))
                Thread {
                    com.taocrypt.micmask.inject.MicInjector.recycleStuck(ctx, "推理加载卡住，App 自动重启注入进程")
                    android.os.Handler(android.os.Looper.getMainLooper()).post {
                        LiveService.stop(ctx)
                        if (!again && !_state.value.liveOn) toggleLive()
                        else _state.value = _state.value.copy(liveMsg = tr("推理多次卡住，已停止：请在设置里「停止注入」后重试，并导出日志反馈"))
                    }
                }.start()
            }
        }
        // alpha.32：shell 没有 MODIFY_AUDIO_ROUTING（ROM 不允许 Shizuku / adb 注入）→ 弹说明；之后同设备同模式点开始直接弹，不再启动注入
        com.taocrypt.micmask.inject.MicInjector.onShellNoRoute = {
            _state.value = _state.value.copy(shellNoRouteAsk = true)
        }
        // alpha.32：第三方 Shizuku 兼容版。刚识别到 → 提示再点一次（下次改用自启）；自启也不行 → 弹说明
        com.taocrypt.micmask.inject.MicInjector.onShizukuCompat = { blocked ->
            _state.value = if (blocked) _state.value.copy(shizukuCompatAsk = true)
                else _state.value.copy(liveMsg = tr("检测到第三方 Shizuku 兼容版：已改用自启方式启动注入进程，请再点一次开始"))
        }
        // 外放回音（两台外放、同时开麦 → 对方声音被收进麦克风再变声送回、越来越尖）：每次变声最多提示一次，可「不再提示」
        // 注入进程把太慢的重模块自动旁路了（RNNoise / 15 段 EQ / JamesDSP / AI 输入降噪）：界面在对应模块旁提示
        com.taocrypt.micmask.inject.MicInjector.onFxAutoOff = { bits -> _state.value = _state.value.copy(fxAutoOff = bits) }
        com.taocrypt.micmask.inject.MicInjector.onEchoRisk = {
            if (prefs.getBoolean("echo_hint_off", false)) L.i("UI 外放回音提示：已设「不再提示」，不弹")
            else {
                L.i("UI 外放回音提示")
                // 弹窗只在 App 前台可见；Toast 在悬浮窗 / 后台也能看到
                _state.value = _state.value.copy(echoAsk = true, toast = tr("外放回音：对方声音被麦克风收进去再变声送回（越来越尖）。请戴耳机，或关闭耳返、调高静音门限"))
            }
        }
        // round7 N14：模型文件损坏（ORT 解析失败）→ 本机这份改名 .bad，基础模型弹「缺基础模型」引导重新下载
        com.taocrypt.micmask.inject.MicInjector.onModelCorrupt = { name ->
            val f = ModelStore.locate(ctx, name)
            val ok = f?.let { runCatching { it.renameTo(File(it.path + ".bad")) }.getOrDefault(false) } ?: false
            L.w("UI 模型文件损坏：$name ${if (f == null) "（本机找不到这个文件）" else if (ok) "已改名 ${f.name}.bad" else "改名失败"}")
            val base = name == ModelStore.HUBERT || name == ModelStore.RMVPE
            _state.value = _state.value.copy(toast = tr("模型文件损坏：{0}，请从模型仓库重新下载", name), baseMissDialog = base || _state.value.baseMissDialog)
            runCatching { refreshModels() }
        }
        com.taocrypt.micmask.inject.MicInjector.forceNormal = prefs.getBoolean("force_normal", false)
        com.taocrypt.micmask.inject.MicInjector.rootMode = prefs.getBoolean("root_mode", false)
        val privAvail = com.taocrypt.micmask.inject.MicInjector.privGranted(ctx)
        if (privAvail) {
            // 第一次检测到系统权限（刚刷模块）且没选普通模式：自动切到系统权限模式；之后以用户选择为准
            if (!prefs.contains("priv_mode") && !com.taocrypt.micmask.inject.MicInjector.forceNormal) {
                prefs.edit().putBoolean("priv_mode", true).apply()
                L.i("检测到系统权限（MODIFY_AUDIO_ROUTING 已授予），自动启用系统权限模式")
            }
            com.taocrypt.micmask.inject.MicInjector.privMode = prefs.getBoolean("priv_mode", false) && !com.taocrypt.micmask.inject.MicInjector.forceNormal
        }
        if (com.taocrypt.micmask.inject.MicInjector.rootMode && !com.taocrypt.micmask.inject.MicInjector.forceNormal && !com.taocrypt.micmask.inject.MicInjector.privMode)
            Thread { com.taocrypt.micmask.inject.MicInjector.checkRoot(); android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() } }.start()
        // 进程内供音（模块 Zygisk 部分）：第一次检测到可用自动开启（白名单默认空，选了目标应用才真正生效）；之后以用户选择为准
        val zygAvail = com.taocrypt.micmask.inject.MicInjector.zygAvailable()
        if (zygAvail && !prefs.contains("zyg_mode")) {
            prefs.edit().putBoolean("zyg_mode", true).apply()
            L.i("检测到 MicMask 模块的进程内供音（Zygisk ${com.taocrypt.micmask.inject.MicInjector.zygiskVersion()}），自动开启；选择目标应用后生效")
        }
        com.taocrypt.micmask.inject.MicInjector.zygMode = prefs.getBoolean("zyg_mode", false)
        com.taocrypt.micmask.inject.MicInjector.zygTargets = prefs.getStringSet("zyg_targets", emptySet())?.toSet() ?: emptySet()
        com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch?.let { L.w("MicMask 模块：$it（status: ${com.taocrypt.micmask.inject.ShmSink.status().replace('\n', ' ')}）") }
        if (com.taocrypt.micmask.inject.MicInjector.zygMode && !zygAvail) L.w("进程内供音已开启但不可用：${com.taocrypt.micmask.inject.MicInjector.zygUnavailableWhy()}，变声时回退 AudioPolicy 注入")
        if (zygAvail) Thread { com.taocrypt.micmask.inject.MicInjector.pushZygTargets()?.let { L.w("进程内供音：同步白名单失败：$it") } }.start()
        // round11：旧版选的白名单没有「加入时刻」→ 记为 0（时刻未知，按已生效处理，不提示重启；只有之后新加入且未接入的目标才提示）
        run { val m = zygAddedAt(); val miss = com.taocrypt.micmask.inject.MicInjector.zygTargets - m.keys; if (miss.isNotEmpty()) { miss.forEach { m[it] = 0L }; saveZygAddedAt(m) } }
        _state.value = _state.value.copy(zygAvail = zygAvail, zygMode = com.taocrypt.micmask.inject.MicInjector.zygMode, zygTargets = com.taocrypt.micmask.inject.MicInjector.zygTargets)
        // 2.1.4：本机所有桌面（HOME）应用 → 进程内供音硬拒绝；模块防卡开机自救：有没读过的自救事件就弹提示
        runCatching {
            val home = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
            com.taocrypt.micmask.inject.ZygDeny.homePkgs = ctx.packageManager.queryIntentActivities(home, android.content.pm.PackageManager.MATCH_ALL)
                .map { it.activityInfo.packageName }.filter { it != ctx.packageName }.toSet()
        }
        com.taocrypt.micmask.inject.ZygDeny.rejected(com.taocrypt.micmask.inject.MicInjector.zygTargets).takeIf { it.isNotEmpty() }
            ?.let { L.w("进程内供音：白名单里有关键系统进程，模块不会加载：${it.joinToString()}") }
        runCatching {
            val mm = com.taocrypt.micmask.inject.ModuleRescue.mode(ctx)
            _state.value = _state.value.copy(moduleMode = mm, moduleRescue = com.taocrypt.micmask.inject.ModuleRescue.pending(ctx))
            if (mm.isNotEmpty() && mm != "normal") L.w("MicMask 模块当前状态：$mm（防卡开机自救已降级，可在「设置 → 运行模式 → 模块自救」恢复）")
        }
        // round11：开着进程内供音、模块却与 App 不一致 → 启动时提示一次
        if (com.taocrypt.micmask.inject.MicInjector.zygMode) com.taocrypt.micmask.inject.MicInjector.zygModuleMismatch?.let { _state.value = _state.value.copy(toast = it) }
        com.taocrypt.micmask.inject.MicInjector.recCompat = prefs.getBoolean("rec_compat", false)
        com.taocrypt.micmask.inject.MicInjector.loadScope(prefs)
        // exitstuck：上一个 App 进程（被一键清理 / 强停）留下的注入进程是孤儿，启动时检查并清理
        com.taocrypt.micmask.inject.MicInjector.startupSweep(ctx)
        _state.value = _state.value.copy(forceNormal = com.taocrypt.micmask.inject.MicInjector.forceNormal, rootMode = com.taocrypt.micmask.inject.MicInjector.rootMode,
            privMode = com.taocrypt.micmask.inject.MicInjector.privMode, privAvail = privAvail)
        // Toast 由 ViewModel 直接用系统 Toast 弹出：App 在后台（悬浮窗操作）时也能看到
        viewModelScope.launch {
            _state.collect { st -> st.toast?.let { msg ->
                android.widget.Toast.makeText(ctx, msg, android.widget.Toast.LENGTH_SHORT).show()
                _state.value = _state.value.copy(toast = null)
            } }
        }
        _state.value = _state.value.copy(liveAec = ctx.getSharedPreferences("live", 0).getBoolean("aec", true), liveBench = "", accFocusGuard = prefs.getBoolean("acc_focus_guard", false), accPreprocOff = prefs.getBoolean("acc_preproc_off", false),
            repos = loadRepos(ctx), repoUrl = loadRepos(ctx).firstOrNull { it.on }?.url ?: DEFAULT_REPO)
        refreshVoices()
        migrateRoutingOnce()
        runCatching { restoreLiveFloat() }
        runCatching { restoreKxMixer() }
        // 旧的独立悬浮球（FloatingPlayService）已并入变声悬浮窗：升级后若还开着就关掉
        runCatching { if (FloatingPlayService.running) FloatingPlayService.toggle(ctx, false) }

        val s = _state.value
        _state.value = s.copy(
            pitchShift = readPitchPref(),
            indexRate = prefs.getFloat("indexRate", 0.3f),
            protect = prefs.getFloat("protect", 0.33f),
            sid = prefs.getInt("sid", 0),
            overlap = prefs.getInt("overlap", 64),
            useIndex = prefs.getBoolean("useIndex", true),
            threads = prefs.getInt("threads", 0),
            ttsLang = prefs.getString("ttsLang", "zh") ?: "zh",
            ttsSpeed = prefs.getFloat("ttsSpeed", 1.0f),
            ttsTemperature = prefs.getFloat("ttsTemperature", 1.0f),
            ttsTopK = prefs.getInt("ttsTopK", 15),
            ttsTopP = prefs.getFloat("ttsTopP", 1.0f),
            ttsRepetition = prefs.getFloat("ttsRepetition", 1.35f),
            qqAutoSend = prefs.getBoolean("qqAutoSend", false),
            // 默认外放：耳机通路已实测证伪（耳机麦收不到喇叭声）
            qqHeadsetMode = prefs.getBoolean("qqHeadsetMode", false),
        )
        // bind() 会先从 qq_pending.txt 恢复「上次待发送的语音」，
        // 再用 prefs 里的开关覆盖 armed（prefs 是开关的唯一真源）。
        VoiceSender.bind(ctx)
        VoiceSender.setArmedState(_state.value.qqAutoSend)
        // bind() 可能从磁盘恢复了上次合成的待发语音 → 同步进 UI，
        // 否则界面会显示「还没有待发送语音」但内部其实有（按钮点了没反应）。
        _state.value = _state.value.copy(qqPendingName = VoiceSender.pendingFile?.name)
        // ⚠️ 必须订阅播放状态：循环播放是 Handler 定时自动停的，
        // 不回调的话 UI 会一直停在「正在外放中」，「开始代发」按钮也就一直点不动。
        VoiceSender.injectTarget = prefs.getString("qqInjectTarget", null)
            ?: com.taocrypt.micmask.inject.MicInjector.DEFAULT_TARGET
        VoiceSender.applyRoute(
            if (prefs.getBoolean("qqInjectMode", false)) VoiceSender.Route.INJECT
            else if (prefs.getBoolean("qqHeadsetMode", false)) VoiceSender.Route.HEADSET
            else VoiceSender.Route.SPEAKER
        )
        _state.value = _state.value.copy(
            qqInjectMode = prefs.getBoolean("qqInjectMode", false),
            qqInjectTarget = VoiceSender.injectTarget,
        )
        refreshInjectState()
        _state.value = _state.value.copy(qqFloating = FloatingPlayService.running)
        refreshHeadsetState()
        VoiceSender.onState = { st ->
            viewModelScope.launch(kotlinx.coroutines.Dispatchers.Main.immediate) {
                _state.value = _state.value.copy(
                    qqPlaying = st == VoiceSender.State.PLAYING,
                    qqPendingName = VoiceSender.pendingFile?.name,
                    // 播放开始/结束时再读一次设备名：getRoutedDevice() 是异步解析的，
                    // 同步读会拿到「未知」。
                    qqLastOutput = VoiceSender.lastOutputName,
                    qqBlockedByHeadset = VoiceSender.lastBlockedByHeadset,
                    qqHeadsetOn = VoiceSender.hasHeadset(ctx),
                    qqHeadsetName = VoiceSender.headsetName(ctx),
                    qqInjectMsg = VoiceSender.injectMessage,
                )
            }
        }
        refreshModels()
        refreshTtsModels()
        refreshLibrary()
        // 全量包：首次启动把 APK 里的模型解包到工作目录，用户装完即用。
        // 轻量包 assets 里没有 models/，这里会立刻返回。
        startAutoImport()
        restoreLastRecording()
        autoRunIfRequested()
        loopTestIfRequested()
        ttsAutoRunIfRequested()
        viewModelScope.launch {
            recorder.state.collect { r ->
                _state.value = _state.value.copy(
                    recording = r.recording,
                    recElapsedMs = r.elapsedMs,
                    recLevel = r.level,
                    recPeakLevel = r.peakLevel,
                    recSampleRate = r.sampleRate,
                )
            }
        }
    }

    /**
     * 一次性路由迁移（版本 2）。
     *
     * 背景：v1 的默认路由是 `qqHeadsetMode = true`（"耳机当虚拟麦"），
     * 但那条路后来被实测**证伪**（耳机麦收不到喇叭声 → QQ 录成静音）。
     * 而 `getBoolean(key, false)` 遇到已存在的 key 会直接读旧值 `true`，
     * 于是**老用户升级后仍然停在已废弃的耳机模式上**，表现为"QQ 里什么声音都没有"。
     *
     * 这里做一次硬迁移：只在首次跑到 v2 时把路由重置为外放。
     * 之后用户手动改回耳机也尊重（但会在 UI 上看到"此模式 QQ 会录成静音"的警告）。
     */
    private fun migrateRoutingOnce() {
        val v = prefs.getInt("routeMigrated", 0)
        if (v >= 2) return
        prefs.edit()
            .putBoolean("qqHeadsetMode", false)
            .putInt("routeMigrated", 2)
            .apply()
        L.i("路由迁移 v1->v2：qqHeadsetMode 强制置为 false（外放），原值=$v")
    }

    // ------------------------------------------------ 首次启动自动导入模型

    /**
     * 把 APK 里打包的模型解包到外部私有目录。
     *
     * 放在后台 IO 线程 —— 910 MB 的拷贝，UI 线程会直接 ANR。
     * 已存在且大小一致的文件会跳过，所以第二次启动是一瞬间的事。
     */
    private fun startAutoImport() {
        if (!ModelStore.hasBundledModels(ctx) && !TtsAssetStore.hasBundledModels(ctx)) return
        if (_state.value.importing) return

        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = 0, importName = tr("正在准备…"))
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    val n1 = ModelStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                    val n2 = TtsAssetStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                    n1 + n2
                }.getOrElse { t ->
                    L.w("自动导入模型失败：${t.message}")
                    -1
                }
            }
            L.i("自动导入完成：copied=$copied")
            _state.value = _state.value.copy(importing = false, importName = "")
            refreshModels()
            refreshTtsModels()
            if (copied > 0) {
                _state.value = _state.value.copy(toast = tr("模型已自动导入完成（{0} 个文件）", copied))
            } else if (copied < 0) {
                _state.value = _state.value.copy(error = tr("模型自动导入失败，请检查存储空间后重试"))
            }
        }
    }

    /**
     * 从手机里选模型导入：可以选模型 zip 包，也可以直接多选那几个 .onnx/.bin。
     * 只认 ModelStore 里的四个文件名，写到内部私有目录（先写 .part 再改名）。
     */
    private var compat = 0
    private val importAliases = java.util.concurrent.ConcurrentHashMap<String, String>()
    /** 导入包里带的音色配置（音色 id → 配置）；导入完按 vcfgImportDone 处理 */
    private val importCfgs = java.util.concurrent.ConcurrentHashMap<String, VoiceTune>()
    /** 等用户决定覆盖与否的导入配置 */
    private val importCfgPending = java.util.concurrent.ConcurrentHashMap<String, VoiceTune>()
    private var compatErr: String? = null
    private var pthOk = 0
    private var idxOk = 0
    /** 本次导入每个 .index 实际保留的条数，拼进导入完成提示 */
    private val idxNotes = mutableListOf<String>()
    private var mv2b = Mv2Batch()
    private var srb = SrBatch()
    fun importModelFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importing) return
        val known0 = (ModelStore.required + ModelStore.optional + ModelStore.FCPE).toSet()
        // phone15：音色的检索索引（<音色>_stream_index.bin）也认，导出包里带着它（以前只能经 .index 转换得到）
        val known = object : AbstractSet<String>() { override val size get() = known0.size; override fun iterator() = known0.iterator(); override fun contains(element: String) = element in known0 || ModelStore.VOICE_RE.matches(element) || ModelStore.INDEX_RE.matches(element) || ModelStore.MV2_RE.matches(element) }
        // 浏览器/网盘重复下载会把文件改名成「hubert_dyn8 (1).onnx」「rmvpe_q8-1.onnx」等，按基础文件名认回来
        val dupSuffix = Regex("""(?:\s*[（(]\d{1,3}[)）]|[-_ ]\d{1,3}|\s+copy)$""", RegexOption.IGNORE_CASE)
        fun canon(name: String): String {
            if (name in known) return name
            val ext = name.substringAfterLast('.', "")
            val stem = name.substringBeforeLast('.')
            val cand = (stem.replace(dupSuffix, "") + if (ext.isEmpty()) "" else ".$ext").trim()
            return known0.firstOrNull { it.equals(cand, ignoreCase = true) || it.equals(name, ignoreCase = true) }
                ?.also { if (it != name) L.i("导入：$name 按 $it 识别") } ?: name
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = known.size, importName = tr("正在读取…"))
            val result = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val dir = ModelStore.internalDir(ctx).also { it.mkdirs() }
                    var n = 0
                    compat = 0; compatErr = null; pthOk = 0; idxOk = 0; idxNotes.clear(); importAliases.clear(); importCfgs.clear()
                    val pthVids = ArrayList<String>(); val indexUris = ArrayList<Pair<Uri, String>>(); var pthTried = 0
                    mv2b = Mv2Batch()   // round5：MeanVC2 文件（实时套装 / 说话人编码器）也认
                    srb = SrBatch()     // 高频补全模型（lavasr_v2.fp16/int8.onnx、novasr.onnx）也认，按内置表校验 size + sha256
                    val mv2Tick = { nm: String, nb: Long -> _state.value = _state.value.copy(importName = "$nm · ${nb shr 20} MB") }
                    fun save(name: String, input: java.io.InputStream) {
                        _state.value = _state.value.copy(importName = name)
                        val dst = File(dir, name)
                        writeAtomic(dst) { tmp ->
                            tmp.outputStream().use { input.copyTo(it, 1 shl 20) }
                            if (name.endsWith(".onnx", true)) ModelCheck.onnxProblem(tmp)?.let { why ->
                                L.w("导入：$name 校验失败（$why，${tmp.length()} 字节）")
                                throw java.io.IOException(tr("{0} 文件不完整或已损坏，请从模型仓库重新下载", name))
                            }
                            // MeanVC2 声纹音色（导出包里的 <音色>_mv2.emb）：必须是 256 个数，否则不收
                            if (ModelStore.MV2_RE.matches(name)) runCatching { MeanVc2Live.readEmb(tmp) }.onFailure { why ->
                                L.w("导入：$name 不是有效的声纹文件（${why.message}）")
                                throw java.io.IOException(tr("{0} 不是有效的声纹文件", name))
                            }
                        }
                        ModelStore.dropExternal(ctx, name, "导入")
                        n++
                        _state.value = _state.value.copy(importDone = n)
                    }
                    for (u in uris) {
                        val disp = queryName(u) ?: u.lastPathSegment.orEmpty()
                        val base = canon(disp.substringAfterLast('/'))
                        if (base.lowercase().endsWith(".zip")) {
                            ctx.contentResolver.openInputStream(u)!!.use { raw ->
                                java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                    while (true) {
                                        val e = z.nextEntry ?: break
                                        val en = canon(e.name.substringAfterLast('/'))
                                        if (!e.isDirectory && en == VOICE_MANIFEST) {
                                            // phone15：音色导出包的说明文件 → 记下显示名，导入完套上（本机已起过名的不覆盖）
                                            runCatching {
                                                val j = org.json.JSONObject(String(z.readBytes().let { b -> if (b.size > 65536) b.copyOf(65536) else b }, Charsets.UTF_8))
                                                val vid = j.optString("voice"); val nm = j.optString("name")
                                                if (vid.isNotBlank() && nm.isNotBlank()) importAliases[vid] = nm
                                                // 音色独立配置：导出包可带该音色的配置（config 字段，旧版导出包没有）
                                                if (vid.isNotBlank()) j.optJSONObject("config")?.let { c -> VoiceCfg.decode(c.toString())?.let { importCfgs[vid] = it } }
                                            }
                                        } else if (!e.isDirectory && en in known) save(en, z)
                                        else if (!e.isDirectory && mv2ImportEntry(e.name, z, mv2b, mv2Tick)) { n++; _state.value = _state.value.copy(importDone = n) }
                                        else if (!e.isDirectory && srImportEntry(e.name, z, srb, mv2Tick)) { n++; _state.value = _state.value.copy(importDone = n) }
                                    }
                                }
                            }
                        } else if (base in known) {
                            ctx.contentResolver.openInputStream(u)!!.use { save(base, it) }
                        } else if (Mv2Import.identify(disp) != null) {
                            ctx.contentResolver.openInputStream(u)!!.use { mv2ImportEntry(disp, it, mv2b, mv2Tick) }
                            n++; _state.value = _state.value.copy(importDone = n)
                        } else if (Mv2Import.identifySr(disp) != null) {
                            // 高频补全模型：要在兼容模式（任意 .onnx）之前认出来
                            ctx.contentResolver.openInputStream(u)!!.use { srImportEntry(disp, it, srb, mv2Tick) }
                            n++; _state.value = _state.value.copy(importDone = n)
                        } else if (base.lowercase().endsWith(".onnx")) {
                            // 兼容模式：w-okada voice-changer 导出的 RVC ONNX，先落盘检查再改名成 <音色>_stream_compat.onnx
                            val tmp = File(dir, "compat_import.part")
                            _state.value = _state.value.copy(importName = base)
                            ctx.contentResolver.openInputStream(u)!!.use { i -> tmp.outputStream().use { i.copyTo(it, 1 shl 20) } }
                            val why = ModelStore.checkCompatOnnx(tmp)
                            if (why != null) { tmp.delete(); L.w("兼容导入 $base 失败：$why"); compatErr = "$base：$why"; continue }
                            val vid = base.substringBeforeLast('.').replace(Regex("[^\\p{L}\\p{N}-]+"), "_").replace("_stream", "").trim('_').ifEmpty { "compat" }
                            val dst = File(dir, "${vid}_stream_compat.onnx")
                            dst.delete()
                            if (!tmp.renameTo(dst)) throw java.io.IOException(tr("改名失败：{0}", dst.name))
                            L.i("兼容模式导入 $base → ${dst.name}")
                            n++; compat++
                            _state.value = _state.value.copy(importDone = n)
                        } else if (base.lowercase().endsWith(".pth")) {
                            // 手机直接导入 RVC .pth：模板 + 权重配方 + 校准量化（PthConvert），生成标准档/省电档两个流式模型
                            pthTried++
                            val why = runCatching { PthConvert.run(ctx, u, base) { s -> _state.value = _state.value.copy(importName = "$base · $s") } }
                                .fold({ n += 2; pthOk++; pthVids += it; _state.value = _state.value.copy(importDone = n); null }, { L.e("pth 导入 $base 失败", it); it.message ?: it.toString() })
                            if (why != null) compatErr = "$base：$why"
                        } else if (base.lowercase().endsWith(".index")) {
                            indexUris += u to base   // 等 .pth 都转完再配对音色
                        } else {
                            L.w("跳过不认识的文件：$base")
                        }
                    }
                    for ((u, base) in indexUris) {
                        if (pthTried > 0 && pthVids.isEmpty()) continue   // 同批的 .pth 失败了，索引不要挂到别的音色上；错误已由 .pth 报出
                        val v = IndexConvert.pickVoice(ctx, base, pthVids)
                        if (v == null) { compatErr = listOfNotNull(compatErr, tr("{0}：不知道属于哪个音色，请和 .pth 一起导入，或把文件名改成含音色名", base)).joinToString("；"); continue }
                        _state.value = _state.value.copy(importName = tr("{0} · 转换检索索引", base))
                        runCatching { IndexConvert.run(ctx, u, v) }
                            .onSuccess { inf -> n++; idxOk++; _state.value = _state.value.copy(importDone = n)
                                idxNotes += if (inf.memCapped) tr("{0} 保留 {1} / {2} 条（本机内存只够这么多）", base, inf.kept, inf.ntotal)
                                    else tr("{0} 保留 {1} / {2} 条", base, inf.kept, inf.ntotal) }
                            .onFailure { L.e("index 导入 $base 失败", it); compatErr = listOfNotNull(compatErr, "$base：${it.message}").joinToString("；") }
                    }
                    n
                }
            }
            _state.value = _state.value.copy(importing = false, importName = "")
            val mv2Note = kotlinx.coroutines.withContext(Dispatchers.IO) { mv2BatchMsg(mv2b) }
            val srNote = srBatchMsg(srb)
            for ((vid, nm) in importAliases) if (vid in ModelStore.voices(ctx) && ctx.getSharedPreferences("live", 0).getString("alias_$vid", null).isNullOrBlank()) {
                ModelStore.setVoiceAlias(ctx, vid, nm); L.i("导入：音色 $vid 显示名 → $nm（来自导出包）")
            }
            vcfgImportDone()

            refreshModels()
            if (result.isSuccess && baseMissing()) { L.w("导入后仍缺基础模型（HuBERT/RMVPE），提示添加官方仓库"); _state.value = _state.value.copy(baseMissDialog = true) }
            _state.value = _state.value.copy(
                toast = result.fold(
                    { when {
                        idxOk > 0 && pthOk == 0 -> tr("已导入 {0} 个检索索引，在 AI 页「高级」可调检索比例", idxOk) + idxNotes.joinToString("") { "；$it" } + (compatErr?.let { "；" + tr("无法导入：{0}", it) } ?: "")
                        pthOk > 0 -> (if (idxOk > 0) tr("已从 .pth 生成 {0} 个音色（含检索索引）", pthOk) + idxNotes.joinToString("") { "；$it" } else tr("已从 .pth 生成 {0} 个音色（标准档+省电档）；没带 .index，检索功能不可用", pthOk)) + (compatErr?.let { "；" + tr("无法导入：{0}", it) } ?: "")
                        compat > 0 -> tr("已按兼容模式导入 {0} 个音色：录音变声可用，实时较慢只建议高性能机；用 convert_rvc.py 转成流式版会快很多", compat)
                        it > 0 -> tr("已导入 {0} 个模型文件", it)
                        compatErr != null -> tr("无法导入：{0}", compatErr)
                        else -> tr("没找到模型文件（要选模型 zip 或那几个 .onnx/.bin）")
                    } },
                    { L.e("模型导入失败", it); tr("模型导入失败：{0}", it.message) },
                ).let { t ->
                    // MeanVC2 / 高频补全文件有自己的提示；本次只导入了这两类时只显示它们的提示
                    val notes = listOfNotNull(mv2Note, srNote)
                    val own = mv2b.ok.size + mv2b.errs.size + (if (mv2b.spkNoConsent) 1 else 0) + srb.ok.size + srb.errs.size
                    if (notes.isEmpty()) t else if (result.getOrNull() == own) notes.joinToString("；") else "$t；${notes.joinToString("；")}"
                }
            )
        }
    }

    private fun queryName(u: Uri): String? = runCatching {
        ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()

    /** 设置页「重新导入模型」入口：清掉半截文件后再跑一次 */
    fun reimportModels() {
        if (_state.value.importing) return
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0,
                importTotal = 0, importName = tr("正在准备…"))
            val copied = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                runCatching {
                    ModelStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    } + TtsAssetStore.ensureExtractedFromAssets(ctx) { d, t, n ->
                        _state.value = _state.value.copy(
                            importDone = d, importTotal = t, importName = n)
                    }
                }.getOrElse { -1 }
            }
            _state.value = _state.value.copy(importing = false, importName = "")
            refreshModels()
            refreshTtsModels()
            _state.value = _state.value.copy(
                toast = if (copied > 0) tr("已导入 {0} 个模型文件", copied) else tr("模型已是最新")
            )
        }
    }

    fun refreshModels() {
        val dir = ModelStore.modelDir(ctx)
        runCatching { refreshVoices() }
        val st = ModelStore.status(ctx)
        L.i("models dir=${dir.absolutePath} ready=${st.ready} " +
            st.items.joinToString(", ") { "${it.name}=${if (it.present) "${it.sizeBytes / 1048576}MB" else "缺"}" })
        _state.value = _state.value.copy(
            modelDir = dir.absolutePath,
            modelItems = st.items,
            modelsReady = st.ready,
        )
    }

    fun setPitch(v: Float) {
        val x = (Math.round(v.coerceIn(-24f, 24f) * 10f) / 10f)
        prefs.edit().putFloat("pitch", x).apply(); _state.value = _state.value.copy(pitchShift = x)
    }
    /** 文件变调 pref：旧版存 Int，新版存 Float；读到旧整数值时原样迁移为浮点 */
    private fun readPitchPref(): Float {
        val raw = prefs.all["pitch"]
        return when (raw) {
            is Float -> raw
            is Int -> raw.toFloat().also { prefs.edit().remove("pitch").putFloat("pitch", it).apply() }
            is Long -> raw.toFloat().also { prefs.edit().remove("pitch").putFloat("pitch", it).apply() }
            else -> 0f
        }.coerceIn(-24f, 24f)
    }
    fun setIndexRate(v: Float) { prefs.edit().putFloat("indexRate", v).apply(); _state.value = _state.value.copy(indexRate = v) }
    fun setProtect(v: Float) { prefs.edit().putFloat("protect", v).apply(); _state.value = _state.value.copy(protect = v) }
    fun setSid(v: Int) { prefs.edit().putInt("sid", v).apply(); _state.value = _state.value.copy(sid = v) }
    fun setOverlap(v: Int) { prefs.edit().putInt("overlap", v).apply(); _state.value = _state.value.copy(overlap = v) }
    fun setUseIndex(v: Boolean) { prefs.edit().putBoolean("useIndex", v).apply(); _state.value = _state.value.copy(useIndex = v) }
    /** 文件变声参数恢复默认（变调/检索/保护/说话人/重叠/线程） */
    fun resetFileParams() {
        prefs.edit().remove("pitch").remove("indexRate").remove("protect").remove("sid").remove("overlap").remove("useIndex").remove("threads").apply()
        _state.value = _state.value.copy(pitchShift = 0f, indexRate = 0.3f, protect = 0.33f, sid = 0, overlap = 64, useIndex = true, threads = 0)
    }
    fun setThreads(v: Int) { prefs.edit().putInt("threads", v).apply(); _state.value = _state.value.copy(threads = v) }

    // ------------------------------------------------ QQ 语音代发

    /** 开关「QQ 录音时自动外放」。无障碍服务必须另外在系统设置里手动开启。 */
    fun setQqAutoSend(v: Boolean) {
        prefs.edit().putBoolean("qqAutoSend", v).apply()
        VoiceSender.setArmedState(v)
        _state.value = _state.value.copy(qqAutoSend = v)
        L.i("QQ 语音代发 = $v（无障碍服务 running=${QqWatchService.running}）")
    }

    /**
     * 刷新无障碍服务开启状态（从设置页返回时调用）。
     *
     * 用 Settings.Secure 查系统设置，而不是只看 QqWatchService.running：
     * 后者是进程内静态标志，App 进程被系统回收后重新打开时会是 false，
     * 于是界面明明开着无障碍却显示「未开启」。
     */
    fun refreshQqWatchState() {
        val on = isQqWatchEnabled() || QqWatchService.running
        if (on && _state.value.qqAutoSend) VoiceSender.armed = true
        _state.value = _state.value.copy(
            qqWatchEnabled = on,
            qqPendingName = VoiceSender.pendingFile?.name,
            qqPlaying = VoiceSender.isPlaying,
        )
    }

    /** 系统「无障碍」列表里是否启用了本服务的 QQ 监听 */
    private fun isQqWatchEnabled(): Boolean {
        val want = ctx.packageName + "http://x/" + QqWatchService::class.java.name
        val want2 = ctx.packageName + "/" + QqWatchService::class.java.name
        val flat = runCatching {
            android.provider.Settings.Secure.getString(
                ctx.contentResolver,
                android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        }.getOrNull()
        if (flat.isNullOrBlank()) return false
        val hit = flat.split(":").any { it.equals(want2, ignoreCase = true) || it.equals(want, ignoreCase = true) }
        L.i("无障碍列表：$flat -> hit=$hit")
        return hit
    }

    /** 把刚合成好的音频设为「待发送」 */
    fun armQqPending(file: File) {
        VoiceSender.arm(file)
        _state.value = _state.value.copy(qqPendingName = file.name)
    }

    /** 刷新耳机检测结果（插拔耳机 / 连断蓝牙后调用） */
    fun refreshHeadsetState() {
        _state.value = _state.value.copy(
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqHeadsetName = VoiceSender.headsetName(ctx),
        )
    }

    // ---------------- 测试版：Shizuku 麦克风注入 ----------------

    fun refreshInjectState() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val txt = when {
            inj.privMode -> tr("系统权限模式（App 自带音频路由权限）") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "")
            inj.rootMode -> if (inj.rootOk) tr("Root 已授权") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "") else tr("Root 未授权（在 Magisk / KernelSU / APatch 里允许 MicMask）")
            !inj.shizukuRunning() -> tr("Shizuku 未运行（先装 Shizuku 并用无线调试启动）")
            !inj.shizukuPermitted() -> tr("Shizuku 已运行，未授权本 App")
            else -> tr("Shizuku 已授权") + (if (inj.binder != null) tr("，注入服务：") + inj.ping() else "")
        }
        // round5：目标可带用户（包名@userId）
        val uids = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.qqInjectTarget)
            .joinToString { t -> val tg = inj.resolveTargets(ctx, t); if (tg.uids.isEmpty()) tr("{0} 未安装", t) else "uid=" + tg.uids.joinToString("/") }
        _state.value = _state.value.copy(
            speakerMode = !inj.shizukuGranted(),
            qqShizuku = txt + tr("\n目标：{0}", uids) + "\nAndroid ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT}) ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}",
            qqInjectMsg = VoiceSender.injectMessage,
        )
    }

    fun toast(msg: String) { _state.value = _state.value.copy(toast = msg) }
    /** test19：导入失败弹窗（各「从文件导入」入口统一用：机架、皮肤、预设、JamesDSP 预设、脚本、伴奏、音效） */
    fun importFailed(title: String, reason: String) { _state.value = _state.value.copy(importFail = title to reason) }
    fun dismissImportFail() { _state.value = _state.value.copy(importFail = null) }

    /** 无条件停止（悬浮窗/通知用）：不看状态，一律下发 DISARM */
    fun stopAll() {
        bench.sessionChanged()
        statLiveEnd()
        stopSoundLocal(); stopPreview()
        // 用户停止：顺带清掉其他（孤儿）注入进程；没连上注入服务时（如 App 被清理后重开）结束所有注入进程
        com.taocrypt.micmask.inject.MicInjector.stopLive(ctx)
        LiveService.stop(ctx)
        SpeakerSfx.stopSfx()
        _state.value = _state.value.copy(liveOn = false, liveMsg = tr("已停止"), sfxPlaying = null)
        L.i("UI 停止（悬浮窗）")
    }

    /** 当前是否走外放模式（无 Shizuku 授权） */
    fun speakerMode(): Boolean = !com.taocrypt.micmask.inject.MicInjector.shizukuGranted().also { g ->
        if (_state.value.speakerMode == g) _state.value = _state.value.copy(speakerMode = !g)
    }

    // ---------------- 传音「为对方变声」（第 5 轮推理节点）----------------
    /**
     * App 进程里按当前音色与 AI 设置跑一份流式 RVC（同录播的 clipEngine 做法），输入是对方发来的原声，输出交给 LinkHub 匀速回传。
     * 没有音色时返回 null。每次请求新建一个引擎，结束时释放（不常驻内存）。
     */
    private fun linkVoiceCtl() = object : com.taocrypt.micmask.link.LinkHub.VoiceCtl {
        override fun list(): List<com.taocrypt.micmask.link.MmVoiceItem> {
            val cur = ModelStore.currentVoice(ctx) ?: ""
            val cfgs = _state.value.voiceCfgs
            return orderVoices(ModelStore.voices(ctx)).map { v ->
                com.taocrypt.micmask.link.MmVoiceItem(v, ModelStore.voiceLabel(ctx, v), com.taocrypt.micmask.link.VoiceRemote.itemFlags(v, v == ModelStore.DEFAULT_VOICE, v in cfgs, cur))
            }
        }
        override fun current(): Pair<String, String> = (ModelStore.currentVoice(ctx) ?: "").let { it to (if (it.isEmpty()) "" else ModelStore.voiceLabel(ctx, it)) }
        // setLiveVoice 在这三种情况下静默不做，必须先判成「忙」
        override fun busy(): Boolean = _state.value.liveBenching || voiceSwitching || threadTune.isActive || _state.value.voicePending.isNotEmpty()
        override fun live(): Boolean = com.taocrypt.micmask.inject.MicInjector.liveOn && _state.value.liveAi
        override fun switch(id: String, done: (Int) -> Unit) {
            val posted = java.util.concurrent.CountDownLatch(1)
            android.os.Handler(android.os.Looper.getMainLooper()).post { try { setLiveVoice(id) } finally { posted.countDown() } }
            Thread({
                runCatching { posted.await(5, java.util.concurrent.TimeUnit.SECONDS) }
                // 热切换：等 voiceSwitching / voicePending 清掉（setLiveVoice 失败时自己退回旧音色）；非热切换在主线程里已同步完成
                val t0 = System.currentTimeMillis()
                while ((voiceSwitching || _state.value.voicePending.isNotEmpty()) && System.currentTimeMillis() - t0 < 75_000) Thread.sleep(100)
                done(if ((ModelStore.currentVoice(ctx) ?: "") == id) com.taocrypt.micmask.link.MmVoiceInfo.R_OK else com.taocrypt.micmask.link.MmVoiceInfo.R_FAILED)
            }, "link-voice-switch").start()
        }
    }

    private fun linkVcEngine(): com.taocrypt.micmask.link.LinkHub.VcEngine? {
        val voice = ModelStore.currentVoice(ctx) ?: return null
        val tu = _state.value
        val e = LiveRvc { canon -> ModelStore.engineLocate(ctx, voice, canon) }
        e.pickCache = File(ctx.filesDir, "pick_node_$voice.txt")
        e.tune(tu.aiTier, tu.aiGate, tu.aiFeatTh, tu.aiSynTh); e.setVocoder(aiTuneVoc())
        e.indexRate = aiIndex(); e.protect = aiProtect(); e.rmsFollow = aiRms(); e.formant = aiFormant(); e.formantAlgo = aiFormantAlgo(); e.phaseLock = aiPhaseLock()
        e.semis = prefs.getFloat("ai_semis", 0f)
        return object : com.taocrypt.micmask.link.LinkHub.VcEngine {
            private val inq = java.util.ArrayDeque<ShortArray>()
            /** 每个排队块结束处的请求方位置（与 inq 一一对应） */
            private val inqPos = java.util.ArrayDeque<Int>()
            private var inN = 0
            /** 已拉取样本计数 → 请求方位置（每次拉取一条：[拉取计数终点, 请求方位置终点]），打点对齐用 */
            private val pullMap = java.util.ArrayDeque<LongArray>()
            private var pulled = 0L
            @Volatile private var pushed = 0L
            @Volatile private var lastPushStart = 0L
            override var onBlock: ((Long, Long, Long, Long, Boolean, Long) -> Unit)? = null
            private fun reqOf(x: Long): Long? = synchronized(inq) {
                for (e in pullMap) if (e[0] >= x) return e[1] - (e[0] - x)
                null
            }
            @Volatile private var blk = 300
            @Volatile private var started = false
            override val voice: String = voice
            override val lagMs: Int get() = e.lagMs.toInt()
            override val blockMs: Int get() = blk
            override fun start(onStage: (String) -> Unit, out: (ShortArray) -> Unit) {
                e.onConfig = { b -> blk = b }
                e.io = object : LiveRvc.Io {
                    override fun pull(max: Int): ShortArray = synchronized(inq) {
                        if (inN == 0) return ShortArray(0)
                        val n = minOf(max, inN); val o = ShortArray(n); var k = 0
                        var endPos = 0L
                        while (k < n) { val h = inq.peekFirst() ?: break
                            val hp = inqPos.peekFirst() ?: 0
                            val m = minOf(h.size, n - k); System.arraycopy(h, 0, o, k, m); k += m
                            endPos = (hp.toLong() and 0xffffffffL) - (h.size - m)
                            if (m == h.size) { inq.removeFirst(); inqPos.removeFirst() } else { inq.removeFirst(); inq.addFirst(h.copyOfRange(m, h.size)) } }
                        inN -= k; pulled += k
                        pullMap.addLast(longArrayOf(pulled, endPos)); while (pullMap.size > 400) pullMap.removeFirst()
                        if (k == n) o else o.copyOf(k)
                    }
                    override fun push(pcm: ShortArray) { lastPushStart = pushed; pushed += pcm.size; out(pcm) }
                }
                e.blockTrace = { inEnd, len, _, t0, t1, gated ->
                    val a = reqOf(inEnd - len); val b = reqOf(inEnd)
                    if (a != null && b != null) {
                        val nowMs = System.currentTimeMillis(); val nowNs = System.nanoTime()
                        onBlock?.invoke(a, b, nowMs - (nowNs - t0) / 1_000_000, nowMs - (nowNs - t1) / 1_000_000, gated, lastPushStart)
                    }
                }
                e.load({ m -> onStage(m) })
                blk = e.BLOCK * 10
                synchronized(inq) { inq.clear(); inqPos.clear(); inN = 0; pullMap.clear(); pulled = 0 }   // 加载期间攒的原声丢掉，从现在开始实时处理
                started = true
                e.start()
                L.i("传音：为对方变声 引擎开始：音色 $voice 档位 ${tu.aiTier} 块 ${blk}ms ${e.benchSummary}")
            }
            override fun feed(pcm: ShortArray, endPos: Int) { if (!started) return; synchronized(inq) { inq.addLast(pcm.copyOf()); inqPos.addLast(endPos); inN += pcm.size; while (inN > LiveRvc.SR) { inN -= inq.removeFirst().size; inqPos.removeFirst() } } }
            override fun stop() { started = false; e.blockTrace = null; runCatching { e.stop() }; runCatching { e.release() } }
            override fun configure(denoise: Boolean, gateOn: Boolean, vp: com.taocrypt.micmask.link.MmVcVp?): String {
                e.denoiseIn = denoise; e.denoiseAlgo = aiDnAlgo(); e.denoiseDry = aiDnDry() / 100f
                e.gateDb = if (gateOn) tu.aiGate.coerceIn(-80f, LiveRvc.GATE_MAX) else -80f
                val vpOk = vp != null && vp.emb.size == SpeakerEmbedder.DIM && Voiceprint.modelReady(ctx)
                e.voiceprint(vpOk, vp?.thr ?: SpeakerGate.DEFAULT_THR, if (vpOk) vp!!.emb else null)
                return "降噪 ${if (denoise) "开" else "关"} · 静音门限 ${if (gateOn) "${"%.0f".format(e.gateDb)} dB（静音块不推理，直接回静音）" else "关（每块都推理）"} · " +
                    when { vp == null -> "声纹门限 关（对方没开或本机关了「用对方的声纹」）"; !Voiceprint.modelReady(ctx) -> "声纹门限 跳过（本机没下载声纹模型）"
                        vp.emb.size != SpeakerEmbedder.DIM -> "声纹门限 跳过（声纹维度 ${vp.emb.size} 不符）"; else -> "声纹门限 用对方声纹，阈值 ${"%.2f".format(vp.thr)}" }
            }
        }
    }

    // ---------------- 录播（外放模式）：按住录一句 → 松手转换 → 设为悬浮球待发送 ----------------
    private var clipEngine: LiveRvc? = null
    private var clipEngineVoice: String? = null

    fun clipStart() {
        if (_state.value.clipBusy || _state.value.recording) return
        startRecording()
    }

    fun clipCancel() = cancelRecording()

    /** mode 0=AI 音色，1=音调（变调 + 音调页效果） */
    /** @param autoPlay 主页松手直接外放；悬浮窗传 false，改为手动点播放 */
    fun clipStop(mode: Int, autoPlay: Boolean = true) {
        if (!_state.value.recording) return
        val r = recorder.stop()
        _state.value = _state.value.copy(recording = false, recElapsedMs = 0L, recLevel = 0f)
        if (r == null) { _state.value = _state.value.copy(toast = tr("太短了，按住多说一会儿")); return }
        clipRaw = r.file.absolutePath; clipSigDone = null
        clipConvert(mode, autoPlay, again = false)
    }

    // 录播原声：保留最近一次录音，切换音色/预设后可直接重新转换，不用重录
    private var clipRaw: String? = null
    private var clipSigDone: String? = null

    /** 当前转换参数的签名：AI=音色+音高+档位，普通=音调+效果 */
    private fun clipSig(mode: Int): String {
        val st = _state.value
        return if (mode == 0) "0|${ModelStore.currentVoice(ctx)}|${prefs.getFloat("ai_semis", 0f)}|${st.aiTier}|${st.aiGate}|${st.aiFeatTh}|${st.aiSynTh}|${aiIndex()}"
        else "1|${st.pitchSemis}|${st.fx.joinToString(",")}"
    }

    private fun clipStale(mode: Int): Boolean =
        clipRaw?.let { File(it).exists() } == true && clipSig(mode) != clipSigDone

    /** 悬浮窗切换音色/预设后调用：有原声且参数变了就重新转换（不自动外放） */
    fun clipReconvertIfStale(mode: Int) {
        val st = _state.value
        if (st.clipBusy || st.recording || st.qqPlaying || !clipStale(mode)) return
        clipConvert(mode, autoPlay = false, again = true)
    }

    /** 悬浮窗 ▶：参数变了先按当前音色/预设重新转换再播，否则直接播 */
    fun clipPlay(mode: Int) {
        val st = _state.value
        if (st.clipBusy || st.recording) return
        if (clipStale(mode)) clipConvert(mode, autoPlay = true, again = true) else playPendingNow()
    }

    private fun clipConvert(mode: Int, autoPlay: Boolean, again: Boolean) {
        val raw = clipRaw ?: return
        val sig = clipSig(mode)
        val st0 = _state.value
        _state.value = st0.copy(clipBusy = true, clipStage = tr("读取录音"), clipProgress = 0f)
        viewModelScope.launch {
            val res = kotlinx.coroutines.withContext(Dispatchers.Default) {
                runCatching {
                    val x = SoundBoard.decode(null, raw)
                    val y: ShortArray = if (mode == 0) {
                        val voice = ModelStore.currentVoice(ctx) ?: throw IllegalStateException(tr("还没有音色，先在变声页下载"))
                        val tu = _state.value
                        // 档位/线程变了要换新引擎（release 后执行器不可复用）
                        clipEngine?.let { if (clipEngineVoice == voice && (it.tune(tu.aiTier, tu.aiGate, tu.aiFeatTh, tu.aiSynTh) or it.setVocoder(aiTuneVoc()))) { it.release(); clipEngine = null } }
                        val e = clipEngine?.takeIf { clipEngineVoice == voice } ?: run {
                            clipEngine?.release()
                            LiveRvc { canon -> ModelStore.engineLocate(ctx, voice, canon) }
                                .also { it.pickCache = File(ctx.filesDir, "pick_clip_$voice.txt"); it.tune(tu.aiTier, tu.aiGate, tu.aiFeatTh, tu.aiSynTh); it.setVocoder(aiTuneVoc()); clipEngine = it; clipEngineVoice = voice }
                        }
                        e.indexRate = aiIndex(); e.protect = aiProtect(); e.setVocoder(aiTuneVoc())
                        e.rmsFollow = aiRms(); e.formant = aiFormant(); e.formantAlgo = aiFormantAlgo()
                        if (e.phaseLock != aiPhaseLock()) { e.phaseLock = aiPhaseLock(); e.release() }
                        e.semis = prefs.getFloat("ai_semis", 0f)
                        // 高频补全（默认关）：声纹音色录播转换时整段补到 48 kHz 全频带
                        e.bweOffline = if (ModelStore.isMv2(ctx, voice)) BweSr.offlineFiles(ctx) else null
                        _state.value = _state.value.copy(clipStage = tr("加载模型"))
                        e.load({ m -> _state.value = _state.value.copy(clipStage = m) })
                        _state.value = _state.value.copy(clipStage = tr("AI 变声"))
                        e.offline(x) { p -> _state.value = _state.value.copy(clipProgress = p) }
                    } else {
                        _state.value = _state.value.copy(clipStage = tr("变调"))
                        val sh = com.taocrypt.micmask.inject.PitchShifter(SoundBoard.SR)
                        val ratio = Math.pow(2.0, st0.pitchSemis / 12.0).toFloat()
                        val fx = com.taocrypt.micmask.inject.FxChain(SoundBoard.SR).also { it.set(st0.fx.toFloatArray()) }
                        val out = ShortArray(x.size); val hop = SoundBoard.SR / 100; val buf = FloatArray(hop)
                        var i = 0
                        while (i < x.size) {
                            val n = minOf(hop, x.size - i)
                            for (k in 0 until n) { val v = x[i + k] / 32768f; buf[k] = if (ratio == 1f) v else sh.process(v, ratio) }
                            for (k in n until hop) buf[k] = 0f
                            fx.process(buf, hop)
                            for (k in 0 until n) out[i + k] = (buf[k].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                            i += n; if (i % (hop * 50) == 0) _state.value = _state.value.copy(clipProgress = i.toFloat() / x.size)
                        }
                        fx.release()
                        out
                    }
                    val dir = File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "clips").also { it.mkdirs() }
                    dir.listFiles()?.sortedByDescending { it.lastModified() }?.drop(9)?.forEach { it.delete() }
                    val f = File(dir, "clip_${System.currentTimeMillis()}.wav")
                    var pk = 1e-6f; for (v in y) pk = maxOf(pk, kotlin.math.abs(v / 32768f))
                    micmask.core.Wav.write(f, FloatArray(y.size) { y[it] / 32768f }, SoundBoard.SR, peak = minOf(0.95f, pk))
                    f to y.size / SoundBoard.SR.toFloat()
                }
            }
            res.onSuccess { (f, sec) ->
                clipSigDone = sig
                BeaconHub.event("normal_record", mapOf("ai" to (mode == 0), "sec" to sec.toInt()))
                if (mode == 0) BeaconHub.event("ai_start", mapOf("tier" to _state.value.aiTier, "mode" to "normal"))
                armQqPending(f)
                L.i("录播 ${if (mode == 0) "AI" else "普通"} → ${f.name} %.1fs".format(sec))
                // 松手转换完直接外放（不再需要单独的悬浮球/外放按钮）
                if (autoPlay) runCatching { playPendingNow() }
                _state.value = _state.value.copy(clipBusy = false, clipStage = "", clipFile = f, clipSeconds = sec,
                    toast = when {
                        autoPlay -> tr("转换完成，正在外放")
                        again -> tr("已按当前音色重新转换，点 ▶ 播放")
                        else -> tr("转换完成，点 ▶ 播放")
                    })
            }.onFailure {
                L.e("录播转换失败", it)
                _state.value = _state.value.copy(clipBusy = false, clipStage = "", toast = tr("转换失败：{0}", it.message))
            }
        }
    }

    // ---------------- 匿名统计（Beacon，未同意时空操作） ----------------
    private var liveStatAt = 0L
    private var liveStatSeq = 0

    /** ai_start：等 shell 报出录音路径（最多 15 秒）再发，取不到就不带 recPath */
    private fun statLiveStart() {
        liveStatAt = System.currentTimeMillis()
        val seq = ++liveStatSeq
        val tier = _state.value.aiTier
        val inj = com.taocrypt.micmask.inject.MicInjector
        inj.recPathNow = ""
        viewModelScope.launch {
            var n = 0
            while (n < 60 && inj.recPathNow.isEmpty() && seq == liveStatSeq) { kotlinx.coroutines.delay(250); n++ }
            BeaconHub.event("ai_start", buildMap {
                put("tier", tier); put("mode", "shizuku")
                putAll(socProps())
                inj.recPathNow.takeIf { it.isNotEmpty() }?.let { put("recPath", it) }
            })
        }
    }

    /** SoC 信息（统计用，定默认档位）：Android 12+ 有 SOC_MANUFACTURER/SOC_MODEL，否则只有 Build.HARDWARE；另带 CPU 核数 */
    private fun socProps(): Map<String, Any> = buildMap {
        if (android.os.Build.VERSION.SDK_INT >= 31) {
            android.os.Build.SOC_MODEL.takeIf { it.isNotBlank() && it != android.os.Build.UNKNOWN }?.let { put("soc", it) }
            android.os.Build.SOC_MANUFACTURER.takeIf { it.isNotBlank() && it != android.os.Build.UNKNOWN }?.let { put("socVendor", it) }
        }
        put("hw", android.os.Build.HARDWARE)
        put("cores", Runtime.getRuntime().availableProcessors())
    }

    /**
     * 推理耗时（统计用）：从 shell 引擎的测速摘要（bench=）和最近一次运行状态（eng=）里抽数字。
     * bench 形如「[兼容模式·]标准档：每步 300ms · 特征 68ms · 合成 115ms · 负载 61%」或「省电档(自动)：每步 500ms」；
     * eng 形如「特征 70ms / 合成 120ms（预算 300ms）· 丢块 2」。取不到的字段不带。
     */
    private fun benchProps(bench: String, eng: String): Map<String, Any> = buildMap {
        fun num(src: String, re: String) = Regex(re).find(src)?.groupValues?.get(1)?.toIntOrNull()
        num(bench, "每步 (\\d+)ms")?.let { put("stepMs", it) }
        num(bench, "特征 (\\d+)ms")?.let { put("featMs", it) }
        num(bench, "合成 (\\d+)ms")?.let { put("synMs", it) }
        num(bench, "负载 (\\d+)%")?.let { put("loadPct", it) }
        if ("自动" in bench) put("autoDown", 1)
        if ("兼容模式" in bench) put("compat", 1)
        num(eng, "特征 (\\d+)ms")?.let { put("featLastMs", it) }
        num(eng, "合成 (\\d+)ms")?.let { put("synLastMs", it) }
        num(eng, "丢块 (\\d+)")?.let { put("dropped", it) }
    }

    /** ai_stop：时长（秒）、断流次数（shell 状态 under=，取不到不带）；同一次只发一回 */
    private fun statLiveEnd() {
        val t0 = liveStatAt
        if (t0 == 0L) return
        liveStatAt = 0L; liveStatSeq++
        val inj = com.taocrypt.micmask.inject.MicInjector
        val under = inj.underNow
        val bench = inj.benchNow; val eng = inj.engState
        BeaconHub.event("ai_stop", buildMap {
            put("sec", ((System.currentTimeMillis() - t0) / 1000L).coerceAtLeast(0L))
            if (under >= 0) put("underruns", under)
            putAll(socProps())
            putAll(benchProps(bench, eng))
        })
    }

    @Volatile private var lastStuckMs = 0L
    fun toggleLive() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        // 传音接收正在注入时麦克风被它占用（MicInjector.liveOn 也是 true），不能当成「停止变声」处理
        if (com.taocrypt.micmask.link.LinkHub.rxInjecting && !_state.value.liveOn) {
            L.w("UI 开始变声被拒：传音接收正在注入")
            _state.value = _state.value.copy(toast = tr("传音接收正在注入，请先在「传音」页关闭接收"))
            return
        }
        if (!inj.liveOn && !_state.value.liveOn && speakerMode()) {
            L.w("UI 开始变声被拒：未授权 Shizuku / 外放录播模式")
            _state.value = _state.value.copy(toast = if (_state.value.liveMode == 2) tr("外放模式下声卡不可用（需要 Shizuku）") else tr("未授权 Shizuku：当前为录播模式，在变声页按住按钮录一句"))
            return
        }
        if (inj.liveOn || _state.value.liveOn) {
            bench.sessionChanged()
            statLiveEnd()
            // 停止变声时音效 / 本地音频一起停：以前只清了界面状态，「送音时同时外放」那一份还在扬声器里接着放
            stopSoundLocal(); runCatching { inj.stopSfx() }; SpeakerSfx.stopSfx()
            inj.stopLive(ctx)
            // 推理在 shell 进程，随 DISARM 停止
            LiveService.stop(ctx)
            _state.value = _state.value.copy(liveOn = false, liveMsg = tr("已停止"))
            return
        }
        // Beacon 阻断公告（停服维护等）生效期间不允许开始新的变声；已在变声中的不打断，停止后再弹阻断弹窗
        com.taocrypt.micmask.BeaconHub.blockingNotice()?.let { n ->
            L.i("阻断公告 #${n.id} 生效中，不开始变声")
            _state.value = _state.value.copy(toast = tr("暂停使用：{0}", n.title.ifBlank { tr("公告") }))
            return
        }
        // alpha.32：已记住这台手机的 shell 没有音频路由权限（同设备 + 同授权模式 + 同版本）→ 直接弹说明，不启动注入，日志只记这一行
        if (inj.shellRouteBlocked(ctx)) {
            L.i("UI 开始变声被拒：已记住本机系统不允许 shell 注入麦克风（${inj.routeGateMode()}），直接弹说明")
            _state.value = _state.value.copy(liveMsg = tr("启动失败：{0}", tr("这台手机的系统不允许 Shizuku / adb 注入麦克风")), shellNoRouteAsk = true)
            return
        }
        // alpha.32：已记住本机是第三方 Shizuku 兼容版且自启也不行 → 直接弹说明，不启动注入，日志只记这一行
        if (inj.shizukuCompatBlocked(ctx)) {
            L.i("UI 开始变声被拒：已记住本机装的是第三方 Shizuku 兼容版（自启也不行），直接弹说明")
            _state.value = _state.value.copy(liveMsg = tr("启动失败：{0}", tr("当前 Shizuku 不是官方版")), shizukuCompatAsk = true)
            return
        }
        // 2.1.1：性能测试的线程寻优还在后台跑 → 不和测速抢注入进程：请求停止寻优，测完手上这一组后自动开始
        if (threadTune.deferStart()) {
            L.i("UI 开始变声：线程寻优进行中，先结束寻优再开始")
            _state.value = _state.value.copy(liveMsg = tr("正在结束后台线程寻优，测完当前这组后自动开始变声…"))
            return
        }
        val src = if (_state.value.liveAec) android.media.MediaRecorder.AudioSource.VOICE_COMMUNICATION else android.media.MediaRecorder.AudioSource.MIC
        // 传音发送中用的是 App 自己录的麦：先放掉，变声起来后改从 shell 取点
        com.taocrypt.micmask.link.LinkHub.onLiveStarting()
        if (!scopeAuto() && whitelist().isEmpty()) L.i("UI 白名单为空：只做本机试听（目标=自身）")
        Thread { runCatching { com.taocrypt.micmask.inject.MicInjector.auditPlayAudio() } }.start()
        com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrNull(_state.value.liveMode)
        if (_state.value.liveMode == 0 && (aiVocoder() == 3 || aiHubNpu()) && npuArch() != null && !npuInstalled()) L.w("UI 开始实时变声：已选 NPU，但 NPU 组件不在（可能被清理软件删除），本次用 CPU；请在 AI 页「高级」重新下载")
        L.i("UI 开始实时变声：模式=${com.taocrypt.micmask.inject.MicInjector.modeLabel} 录音=${if (_state.value.liveAec) "通话(回声消除)" else "原始麦克风"} 半音=${_state.value.liveSemis} 目标=${if (scopeAuto()) "自动识别" else _state.value.qqInjectTarget}")
        bench.sessionChanged()
        _state.value = _state.value.copy(liveOn = true, liveMsg = tr("启动中…"))
        val cb: (String) -> Unit = { msg ->
            val ended = msg.startsWith("已停止") || msg.contains("失败") || msg.startsWith("缺") || msg.startsWith("没找到") || msg.contains("Shizuku") ||
                msg.startsWith("Stopped") || msg.contains("fail", true) || msg.startsWith("Missing") || msg.startsWith("Not found") || msg.startsWith("Couldn't find")
            _state.value = _state.value.copy(liveOn = inj.liveOn || !ended, liveMsg = msg,
                livePerf = if (ended) "" else inj.perfLine, livePerfDetail = if (ended) "" else inj.perfDetail, livePerfFluent = if (ended) null else inj.perfFluent)
            if (ended && !inj.liveOn) statLiveEnd()
            if (ended && !inj.liveOn && !_state.value.liveAi) LiveService.stop(ctx)
        }
        if (_state.value.liveAi) {
            if (!LiveRvc.modelPresent(ctx)) {
                L.w("开始 AI 变声：缺流式合成器模型（没有可用音色），不启动")   // round7 N14：拒绝启动也落日志
                _state.value = _state.value.copy(liveOn = false, liveMsg = tr("缺流式合成器模型，请先在模型页下载或导入实时模型包"))
                return
            }
            // alpha.11：按引擎各查各的。声纹音色只要 MeanVC2 实时套装（5 个文件齐全，不用 HuBERT/RMVPE）；RVC 音色只要 RVC 基础模型
            if (!engineModelsOk(liveVoiceMv2(), "开始 AI 变声")) return
            LiveService.onStop = { stopAll() }
            L.i("开始 AI 变声：后期效果=${aiPostFxDesc()}")
            LiveService.start(ctx, liveTarget(), _state.value.liveSemis, src, cb)
            statLiveStart()
        } else {
            LiveService.onStop = { stopAll() }
            // round7 N12：等注入真正进入 LIVE 再挂前台通知。以前先 notifyOnly，注入几毫秒内失败（目标选了系统电话等）→
            // 服务还没 startForeground 就被 stop，Android 12+ 抛 ForegroundServiceDidNotStartInTimeException 闪退
            var fgDone = false
            // round7 N13：普通变声半音 0 且没开音效 = 原声（用户以为「没效果」），开始时提示一次并落日志
            val fxNow = activeFx()
            if (_state.value.liveMode == 1 && _state.value.liveSemis == 0f && fxNow.contentEquals(FxChain.neutral().also { it[FxChain.P_OUT] = fxNow[FxChain.P_OUT] })) {
                L.i("UI 普通变声：半音 0 且没开音效，输出就是原声")
                _state.value = _state.value.copy(toast = tr("半音为 0 且没开音效：声音不会变化"))
            }
            inj.startLive(ctx, liveTarget(), _state.value.liveSemis,
                src, external = false) { msg ->
                if (!fgDone && inj.liveOn) { fgDone = true; android.os.Handler(android.os.Looper.getMainLooper()).post { LiveService.notifyOnly(ctx) } }
                cb(msg)
            }
        }
        viewModelScope.launch {
            repeat(60) { if (inj.liveOn) { kotlinx.coroutines.delay(600); sendFx(); return@launch }; kotlinx.coroutines.delay(250) }
        }
        if (_state.value.liveMonitor) viewModelScope.launch {
            repeat(60) { if (inj.liveOn) { kotlinx.coroutines.delay(800); if (_state.value.liveMonitor) inj.setMonitor(true) else L.i("UI 耳返：开播后已被关掉，不再补开"); return@launch }; kotlinx.coroutines.delay(250) }
        }
    }

    /** 白名单为空时用自身包名占位，变声只用于本机试听/耳返 */
    private fun liveTarget(): String = _state.value.qqInjectTarget.ifBlank { ctx.packageName }


    // ---------------- 自定义预设：存 prefs JSON；分享为文本分享码 ----------------
    private fun loadUserPresets(mode: Int): List<UserPreset> = UserPreset.listFromJson(prefs.getString("user_presets_$mode", "[]"))
    private fun saveUserPresets(mode: Int, l: List<UserPreset>) {
        prefs.edit().putString("user_presets_$mode", UserPreset.listToJson(l)).apply()
        _state.value = _state.value.copy(userPresets = _state.value.userPresets + (mode to l))
    }
    /** 同名时自动追加版本号：名字 → 名字 (2) → 名字 (3)…，不覆盖已有预设 */
    private fun uniquePresetName(mode: Int, want: String, except: String? = null): String {
        val taken = _state.value.userPresets[mode].orEmpty().map { it.name }.filter { it != except }.toSet()
        if (want !in taken) return want
        val base = Regex("^(.*?) \\((\\d+)\\)$").matchEntire(want)?.groupValues?.get(1) ?: want
        var n = 2
        while ("$base ($n)" in taken) n++
        return "$base ($n)"
    }
    fun saveCurrentPreset(mode: Int, name: String) {
        val st = _state.value
        val p = UserPreset(uniquePresetName(mode, name.trim().ifEmpty { tr("我的预设") }), mode, if (mode == 1) st.pitchSemis else 0f, if (mode == 2) st.fxCard else st.fx,
            if (mode == 2) runCatching { captureCard() }.onFailure { L.e("保存预设：记录声卡附加状态失败", it) }.getOrNull() else null)
        saveUserPresets(mode, st.userPresets[mode].orEmpty() + p)
        if (mode == 2) _state.value = _state.value.copy(fxCardPreset = p.name) else _state.value = _state.value.copy(fxPreset = p.name)
        _state.value = _state.value.copy(toast = tr("已保存「{0}」", p.name))
    }
    fun deleteUserPreset(mode: Int, name: String) = saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().filter { it.name != name })
    fun renameUserPreset(mode: Int, old: String, new: String) {
        if (new.isBlank()) return
        val nm = uniquePresetName(mode, new.trim(), except = old)
        saveUserPresets(mode, _state.value.userPresets[mode].orEmpty().map { if (it.name == old) it.copy(name = nm) else it })
    }
    fun applyUserPreset(p: UserPreset) { applyUserPreset(p, null) }
    /** [ext]：.mvscp（旧 .mkx）里带来的外部文件（包内路径 → 内容）；null = 本机预设 / 文本码 */
    private fun applyUserPreset(p: UserPreset, ext: Map<String, ByteArray>?) {
        if (p.mode == 1) setPitchSemis(p.semis)
        if (p.mode == 2) {
            // 先恢复模块卡备份，再写参数（fx 决定模块开关），然后 JamesDSP 与 kX（kX 在后台线程做，涉及读写机架文件）
            val card = p.card ?: CardExtra.DEFAULT
            prefs.edit().apply { prefs.all.keys.filter { it.startsWith("fxmod_") }.forEach { remove(it) }; card.modBak.forEach { (k, v) -> putString(k, v) } }.apply()
            applyFxPreset(p.mode, p.name, p.fx.toFloatArray())
            // test13：旧预设没有调音台 → 保持不变；test20：回荡是调音台自己的设置，不随预设变
            card.mix?.let { setMixAll(com.taocrypt.micmask.inject.ConsoleMix.keepEcho(it.toFloatArray(), _state.value.mix.toFloatArray()).toList()) }
            Thread {
                val missing = ArrayList<String>()
                runCatching { applyCardJdsp(card, ext, missing) }.onFailure { L.e("套用预设：JamesDSP 失败", it) }
                runCatching { applyCardKx(card, ext, missing) }.onFailure { L.e("套用预设：kX 失败", it); kxMixerOff() }
                if (missing.isNotEmpty()) _state.value = _state.value.copy(toast = tr("缺少外部文件 {0}，已关闭该模块", missing.joinToString("、")))
            }.start()
            return
        }
        applyFxPreset(p.mode, p.name, p.fx.toFloatArray())
    }
    private fun kxMixerOff() { kxStore.on = false; _state.value = _state.value.copy(kxOn = false); runCatching { syncKx() }; android.os.Handler(android.os.Looper.getMainLooper()).post { kxMixerFollow(false, false) } }

    // ———— test12：预设 v2（docs/preset-spec.md）————
    private val presetExtDir get() = java.io.File(ctx.filesDir, "presets/ext").apply { mkdirs() }
    private val liveprogDir get() = java.io.File(ctx.filesDir, "jdsp/liveprog").apply { mkdirs() }

    /** 记下当前声卡的附加状态：模块备份、JamesDSP（含 Liveprog 正文）、kX 开关与当前机架（机架 JSON 按 sha256 存一份到私有目录，机架被删了也能套回） */
    private fun captureCard(): CardExtra {
        val st = _state.value
        val bak = prefs.all.filter { (k, v) -> k.startsWith("fxmod_") && v is String }.mapValues { it.value as String }
        val jdsp = st.jdsp.toJson()
        val files = ArrayList<ExtFile>()
        if (st.jdsp.liveOn && st.jdsp.live.isNotBlank()) {
            val b = st.jdsp.live.toByteArray()
            files += ExtFile(CardExtra.KIND_LIVE, "liveprog/" + PresetMkx.safeName(st.jdsp.liveName.ifBlank { "liveprog.eel" }), st.jdsp.liveName.ifBlank { "liveprog.eel" }, PresetMkx.sha256(b), b.size.toLong())
        }
        var ref: KxRef? = null
        val cur = kxStore.current
        val rj = if (cur.isEmpty()) null else synchronized(kxLock) { kxEditRack(cur)?.toJson() }
        if (rj != null) {
            val b = rj.toByteArray(); val sha = PresetMkx.sha256(b)
            java.io.File(presetExtDir, "$sha.kxrack").takeIf { !it.isFile }?.writeBytes(b)
            val name = st.kxRacks.firstOrNull { it.id == cur }?.name ?: "kX"
            val path = "kx/" + PresetMkx.safeName(name) + com.taocrypt.micmask.kx.KxStore.RACK_EXT
            ref = KxRef(name, KxRef.rackSig(rj), path, KxRef.stateOf(rj), com.taocrypt.micmask.kx.KxPins.format(com.taocrypt.micmask.kx.KxPins.get(prefs, cur)))
            files += ExtFile(CardExtra.KIND_KX, path, name + com.taocrypt.micmask.kx.KxStore.RACK_EXT, sha, b.size.toLong())
        }
        return CardExtra(bak, jdsp, kxStore.on && cur.isNotEmpty(), ref, files, st.mix)
    }

    /** JamesDSP：v1 预设（没有 jdsp）= 关闭 JamesDSP、其余参数不动；Liveprog 正文缺失时按 sha256 找本机副本，找不到关掉 Liveprog */
    private fun applyCardJdsp(card: CardExtra, ext: Map<String, ByteArray>?, missing: MutableList<String>) {
        var j = card.jdsp ?: run { setJdsp(_state.value.jdsp.copy(on = false)); return }
        val lf = card.files.firstOrNull { it.kind == CardExtra.KIND_LIVE }
        if (CardExtra.liveOn(j) && CardExtra.liveText(j).isBlank()) {
            val text = lf?.let { f -> resolveLive(f, ext) }
            j = if (text != null) CardExtra.patchLive(j, true, text, null) else { missing += (lf?.name ?: CardExtra.liveName(j).ifBlank { "Liveprog" }); CardExtra.patchLive(j, false, null, null) }
        } else if (lf != null && ext?.get(lf.path) != null) saveLiveCopy(lf.name, ext.getValue(lf.path))
        setJdsp(com.taocrypt.micmask.inject.JdspCfg.fromJson(j))
    }
    /** 找 Liveprog 正文：包里带的（解到私有目录 jdsp/liveprog/，同名追加 (2)）→ 当前 JamesDSP 里同 sha256 的 → 私有目录里同 sha256 的 */
    private fun resolveLive(f: ExtFile, ext: Map<String, ByteArray>?): String? {
        ext?.get(f.path)?.let { b -> saveLiveCopy(f.name, b); return String(b, Charsets.UTF_8) }
        val curLive = _state.value.jdsp.live
        if (curLive.isNotBlank() && PresetMkx.sha256(curLive.toByteArray()) == f.sha256) return curLive
        liveprogDir.listFiles()?.firstOrNull { it.isFile && it.length() == f.size && PresetMkx.sha256(it.readBytes()) == f.sha256 }?.let { return it.readText() }
        return null
    }
    private fun saveLiveCopy(name: String, b: ByteArray) {
        val d = liveprogDir; val sha = PresetMkx.sha256(b)
        if (d.listFiles()?.any { it.isFile && it.length() == b.size.toLong() && PresetMkx.sha256(it.readBytes()) == sha } == true) return
        val base = PresetMkx.safeName(name.ifBlank { "liveprog.eel" })
        val stem = base.substringBeforeLast('.'); val ext = base.substringAfterLast('.', "").let { if (it.isEmpty()) "" else ".$it" }
        var n = base; var k = 2; while (java.io.File(d, n).exists()) n = "$stem ($k)$ext".also { k++ }
        java.io.File(d, n).writeBytes(b)
    }

    /**
     * kX：v1 预设 / 没有机架引用 = 关闭 kX。有引用时：本机有同结构（[KxRef.sig]）的机架就选它；否则用包里带的或本机按 sha256 存的副本导入成新的一套
     * （同名追加 (2)）；都没有 = 缺少外部文件，关闭 kX。选好后把插件参数、旁路与固定到首页写回，再按预设开 / 关 kX（悬浮调音台跟随）。
     */
    private fun applyCardKx(card: CardExtra, ext: Map<String, ByteArray>?, missing: MutableList<String>) {
        val ref = card.kx
        if (ref == null) { if (kxStore.on) kxMixerOff(); return }
        val f = card.files.firstOrNull { it.kind == CardExtra.KIND_KX && it.path == ref.file } ?: card.files.firstOrNull { it.kind == CardExtra.KIND_KX }
        var id = kxStore.list().firstOrNull { e -> runCatching { kxStore.rackJson(e.id)?.let { KxRef.rackSig(it) } == ref.sig }.getOrDefault(false) }?.id
        if (id == null) {
            val bytes = f?.let { ff -> ext?.get(ff.path) ?: java.io.File(presetExtDir, ff.sha256 + ".kxrack").takeIf { it.isFile }?.readBytes()?.takeIf { PresetMkx.sha256(it) == ff.sha256 } }
            if (bytes != null) {
                id = kxStore.importJson(bytes, ref.name)
                if (ext != null) java.io.File(presetExtDir, PresetMkx.sha256(bytes) + ".kxrack").takeIf { !it.isFile }?.writeBytes(bytes)
            }
        }
        if (id == null) { missing += (f?.name ?: (ref.name + com.taocrypt.micmask.kx.KxStore.RACK_EXT)); kxMixerOff(); kxRefresh(); return }
        synchronized(kxLock) {
            kxStore.current = id
            val r = kxEditRack(id)
            if (r != null) {
                for (s0 in ref.state) { val sl = r.slot(s0.pgm) ?: continue
                    s0.params.copyInto(sl.params, 0, 0, minOf(s0.params.size, sl.params.size))
                    if (sl.status != com.taocrypt.micmask.kx.KxRack.SKIP) sl.mode = s0.mode }
                kxStore.save(id, r)
                kxLive = null; kxLoadedId = ""
            }
            com.taocrypt.micmask.kx.KxPins.put(prefs, id, com.taocrypt.micmask.kx.KxPins.parse(ref.pins))
        }
        kxStore.on = card.kxOn
        kxRefresh()
        _state.value = _state.value.copy(kxRev = _state.value.kxRev + 1)
        runCatching { syncKx() }
        android.os.Handler(android.os.Looper.getMainLooper()).post { kxMixerFollow(card.kxOn, ask = card.kxOn) }
    }

    /** 分享预设：[pack] = false 文本码（系统分享文字）；true 打包 .mvscp（preset.json + files/，FileProvider 分享） */
    fun sharePreset(p: UserPreset, pack: Boolean = false) {
        if (!pack || p.card?.hasExternal != true) {
            val code = p.toShareCode()
            val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
                .putExtra(android.content.Intent.EXTRA_TEXT, tr("【{0}预设·{1}】复制整段后在 App 里点「导入」\n{2}", if (p.mode == 2) tr("声卡场景") else tr("声线"), p.name, code))
            ctx.startActivity(android.content.Intent.createChooser(i, tr("分享预设")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        Thread {
            runCatching {
                val card = p.card
                val files = LinkedHashMap<String, ByteArray>()
                for (f in card.files) when (f.kind) {
                    CardExtra.KIND_LIVE -> CardExtra.liveText(card.jdsp).takeIf { it.isNotEmpty() }?.toByteArray()?.let { files[f.path] = it }
                    CardExtra.KIND_KX -> java.io.File(presetExtDir, f.sha256 + ".kxrack").takeIf { it.isFile }?.readBytes()?.let { files[f.path] = it }
                }
                val lost = card.files.filter { it.path !in files }
                if (lost.isNotEmpty()) L.w("打包预设：本机找不到 ${lost.joinToString { it.name }}，按文本引用写入")
                // 打包时 jdsp 里的 Liveprog 正文改由 files/ 携带
                val bytes = PresetMkx.pack(p.copy(card = card.copy(jdsp = card.jdsp?.let { j -> if (files.keys.any { it.startsWith("liveprog/") }) CardExtra.stripLive(j) else j })), files)
                val d = java.io.File(ctx.cacheDir, "presetshare").apply { deleteRecursively(); mkdirs() }
                val out = java.io.File(d, PresetMkx.safeName(p.name) + PresetMkx.EXT).apply { writeBytes(bytes) }
                shareFiles(listOf(out), PresetMkx.MIME)
            }.onFailure { L.e("打包预设失败", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }
    /** 分享模型仓库：系统分享面板，文字格式见 RepoShare */
    fun shareRepo(r: RepoEntry) {
        val i = android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain")
            .putExtra(android.content.Intent.EXTRA_TEXT, com.taocrypt.micmask.repo.RepoShare.format(r.name, r.url, I18n.english))
        ctx.startActivity(android.content.Intent.createChooser(i, tr("分享模型仓库")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun copyRepo(r: RepoEntry) {
        ctx.getSystemService(android.content.ClipboardManager::class.java)
            ?.setPrimaryClip(android.content.ClipData.newPlainText("MicMask", com.taocrypt.micmask.repo.RepoShare.format(r.name, r.url, I18n.english)))
        _state.value = _state.value.copy(toast = tr("已复制"))
    }
    /** 添加仓库弹窗打开时读剪贴板，判断要不要自动填（规则见 RepoShare.clipFill） */
    fun repoClipFill(): com.taocrypt.micmask.repo.RepoShare.Fill {
        val text = runCatching { ctx.getSystemService(android.content.ClipboardManager::class.java)?.primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString() }.getOrNull()
        return com.taocrypt.micmask.repo.RepoShare.clipFill(text, _state.value.repos.map { it.url })
    }
    /** 从剪贴板导入；返回导入到的模式（失败 -1） */
    fun importPresetFromClipboard(): Int {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
        val text = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString().orEmpty()
        return importPresetText(text, tr("剪贴板里没有预设分享码"))
    }
    /** 「从文件导入」：zip 开头的按 .mvscp / 旧 .mkx 预设包导入（看内容不看后缀），其余按含分享码的文本文件读 */
    fun importPresetFromUri(u: android.net.Uri) {
        Thread {
            val bytes = runCatching { ctx.contentResolver.openInputStream(u)!!.use { ins ->
                val bo = java.io.ByteArrayOutputStream(); val buf = ByteArray(8192)
                while (true) { val n = ins.read(buf); if (n < 0) break; bo.write(buf, 0, n); require(bo.size() <= PresetMkx.MAX_PACKAGE) { "too large" } }
                bo.toByteArray() } }.getOrNull()
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                when {
                    bytes == null -> importFailed(tr("导入预设失败"), tr("读取文件失败"))
                    PresetMkx.isZip(bytes) -> importPresetMkx(bytes)
                    else -> importPresetText(String(bytes, Charsets.UTF_8), tr("文件里没有预设分享码"), asDialog = true)
                }
            }
        }.start()
    }
    /** .mvscp / .mkx：整包校验（大小 / zip slip / sha256，见 PresetMkx.unpack）后按预设导入，外部文件在套用时解到私有目录重新绑定 */
    private fun importPresetMkx(bytes: ByteArray) {
        val u = runCatching { PresetMkx.unpack(bytes) }.getOrElse { e ->
            L.w("导入预设包失败：${e.message}")
            importFailed(tr("导入预设失败"), tr("导入预设包失败：{0}", (e as? PresetMkx.MkxError)?.let { tr(it.key, *it.args) } ?: tr("预设包格式不对")))
            return
        }
        val p = u.preset.copy(name = uniquePresetName(u.preset.mode, u.preset.name))
        // 本机保存的预设也要能再次套回：带来的机架副本按 sha256 存进私有目录；Liveprog 正文内联回 jdsp
        var card = p.card
        if (card != null) {
            u.files.forEach { (path, b) -> card!!.files.firstOrNull { it.path == path && it.kind == CardExtra.KIND_KX }?.let { java.io.File(presetExtDir, it.sha256 + ".kxrack").takeIf { f -> !f.isFile }?.writeBytes(b) } }
            card.files.firstOrNull { it.kind == CardExtra.KIND_LIVE }?.let { lf -> u.files[lf.path]?.let { b -> card = card!!.copy(jdsp = card!!.jdsp?.let { j -> CardExtra.patchLive(j, CardExtra.liveOn(j), String(b, Charsets.UTF_8), null) }) } }
        }
        val p2 = p.copy(card = card)
        saveUserPresets(p2.mode, _state.value.userPresets[p2.mode].orEmpty() + p2)
        applyUserPreset(p2, u.files)
        _state.value = _state.value.copy(toast = tr("已导入「{0}」到{1}", p2.name, if (p2.mode == 2) tr("声卡") else tr("普通变声")))
    }
    private fun importPresetText(text: String, none: String, asDialog: Boolean = false): Int {
        val p0 = UserPreset.fromShareCode(text)
        if (p0 == null) { if (asDialog) importFailed(tr("导入预设失败"), none) else _state.value = _state.value.copy(toast = none); return -1 }
        val p = p0.copy(name = uniquePresetName(p0.mode, p0.name))
        saveUserPresets(p.mode, _state.value.userPresets[p.mode].orEmpty() + p)
        applyUserPreset(p)
        _state.value = _state.value.copy(toast = tr("已导入「{0}」到{1}", p.name, if (p.mode == 2) tr("声卡") else tr("普通变声")))
        return p.mode
    }


    /**
     * test17：内置效果预设「炸房」改名为「炸麦」（参数不变）。旧设置里选着「炸房」（且用户自己没有同名自定义预设）时只把预设名改成「炸麦」，
     * 保存的参数原样不动，照常生效、界面照常高亮。
     */
    private fun migrateRenamedPresets() {
        val renamed = mapOf("炸房" to "炸麦")
        for ((mode, nameKey) in listOf(2 to "fx_card_preset", 1 to "fx_preset")) {
            val n = prefs.getString(nameKey, null) ?: continue
            val to = renamed[n] ?: continue
            if (loadUserPresets(mode).any { it.name == n }) continue
            prefs.edit().putString(nameKey, to).apply()
            L.i("效果预设「$n」已改名为「$to」（$nameKey）")
        }
    }
    private fun loadFx(key: String): List<Float> {
        val raw = prefs.getString(key, null) ?: return com.taocrypt.micmask.inject.FxChain.neutral().toList()
        val a = raw.split(',').mapNotNull { it.toFloatOrNull() }
        // feat/soundcard-dsp：参数从 17 项扩到 FxChain.N 项，旧设置补齐新项的默认值（不再整个丢掉）
        return if (a.size >= 17) com.taocrypt.micmask.inject.FxChain.pad(a.toFloatArray()).toList() else com.taocrypt.micmask.inject.FxChain.neutral().toList()
    }
    /** 当前模式该用的效果参数：AI 按「后期效果」（默认无 = 中性），音调用音色参数，声卡用机架参数 */
    fun activeFx(st: UiState = _state.value): FloatArray = when (st.liveMode) {
        1 -> st.fx.toFloatArray().also { it[FxChain.P_OUT] += st.pitchGain }
        2 -> st.fxCard.toFloatArray()
        else -> AiPostFx.compose(st.aiPostFx, st.aiGain, st.fx.toFloatArray(), st.fxCard.toFloatArray())
    }
    /** 送效果参数给注入进程；AI 模式顺带带上后期来源（注入进程据此写日志） */
    private fun sendFx(st: UiState = _state.value) {
        com.taocrypt.micmask.inject.MicInjector.setFx(activeFx(st), if (st.liveMode == 0) st.aiPostFx else -1,
            if (st.liveMode == 2 || (st.liveMode == 0 && st.aiPostFx == AiPostFx.CARD)) st.jdsp else null)
        syncKx(st)
        syncMix(st)
    }

    // ------------------------------------------------------------------ test13：调音台 / 伴奏
    private val accDir get() = java.io.File(ctx.filesDir, "acc").apply { mkdirs() }
    /** test14：当前首的解码文件（列表空 / 文件丢了 = 不存在的路径） */
    private val accFile get() = accFileOf(_state.value.accCur)
    private fun accFileOf(id: String) = java.io.File(accDir, if (id.isEmpty()) "none.pcm" else "$id.pcm")
    private fun initMix() {
        val raw = prefs.getString("mix_cfg", null)?.split(',')?.mapNotNull { it.toFloatOrNull() }?.toFloatArray()
        // test14：旧版只有一首 current.pcm → 迁移成列表第一首
        val legacy = java.io.File(accDir, "current.pcm")
        if (legacy.isFile && prefs.getString("acc_list", null) == null) {
            val id = AccList.newId(System.currentTimeMillis(), 0)
            if (legacy.renameTo(java.io.File(accDir, "$id.pcm"))) prefs.edit().putString("acc_list", AccList.encode(listOf(AccItem(id, prefs.getString("acc_name", "").orEmpty().ifEmpty { "1" }, prefs.getInt("acc_len_ms", 0)))))
                .putString("acc_cur", id).putInt("acc_loop_mode", if (prefs.getBoolean("acc_loop", false)) AccLoop.REPEAT_ONE else AccLoop.ONE).apply()
        }
        val items = AccList.decode(prefs.getString("acc_list", null)).filter { accFileOf(it.id).isFile }
        val cur = prefs.getString("acc_cur", "").orEmpty().takeIf { c -> items.any { it.id == c } } ?: items.firstOrNull()?.id.orEmpty()
        val mode = AccLoop.clamp(prefs.getInt("acc_loop_mode", AccLoop.ONE))
        _state.value = _state.value.copy(mix = migrateEcho(raw).toList(), accSrc = prefs.getInt("acc_src", 0).coerceIn(0, 2),
            accVol = prefs.getFloat("acc_vol", 1f),
            accCapPkgs = prefs.getString("acc_cap_pkgs", "").orEmpty().split(',').filter { it.isNotBlank() })
        setAccList(items, cur, mode, persist = false)
        _state.value = _state.value.copy(consoleFloat = ConsoleFloatService.running || (prefs.getBoolean("cm_float", false) && canFloat()))
        if (prefs.getBoolean("cm_float", false) && canFloat() && !ConsoleFloatService.running && !CrashGuard.safeMode) ConsoleFloatService.toggle(ctx, true)
    }
    /**
     * test20：回荡从 FxChain 回声改成独立单元，旧设置迁移一次：test19 回荡开着（某页的回声 = test19 按程度写的值）→ 新单元开、程度不变，
     * 那一页的 FxChain 回声还原（test19 没留开启前的记录 → 湿声 / 反馈置 0）；程度从 cm_echo_amt 搬进调音台参数。用户自己调的回声不动。
     */
    private fun migrateEcho(raw: FloatArray?): FloatArray {
        val CM = com.taocrypt.micmask.inject.ConsoleMix
        val m = CM.pad(raw)
        // test20：音效送耳返默认 -60（关）→ 0 dB；旧设置还是 -60（没改过）就迁移成 0，用户改成别的值的保留（只做一次）
        if (!prefs.getBoolean("mix_sfxmon20", false)) {
            val i = CM.idx(CM.CH_SFX, CM.O_MON)
            if (raw != null && raw.size > i && m[i] <= CM.OFF_DB) { m[i] = 0f; L.i("调音台迁移（test20）：音效送耳返 -60 dB（旧默认）→ 0 dB") }
            prefs.edit().putString("mix_cfg", m.joinToString(",")).putBoolean("mix_sfxmon20", true).apply()
        }
        if (prefs.getBoolean(ConsoleEcho.MIG_KEY, false)) return m
        val st = _state.value
        val g = ConsoleEcho.migrate(prefs.getFloat(ConsoleEcho.AMT_KEY, ConsoleEcho.DEFAULT), st.fx, st.fxCard)
        m[CM.P_ECHO_AMT] = g.amt; m[CM.P_ECHO_ON] = if (g.echoOn) 1f else 0f
        val e = prefs.edit().putString("mix_cfg", m.joinToString(",")).putBoolean(ConsoleEcho.MIG_KEY, true)
        g.fx?.let { e.putString("fx", it.joinToString(",")); _state.value = _state.value.copy(fx = it) }
        g.fxCard?.let { e.putString("fx_card", it.joinToString(",")); _state.value = _state.value.copy(fxCard = it) }
        e.apply()
        L.i("回荡迁移（test20）：${if (g.echoOn) "原回荡开着 → 新回荡单元开，程度 ${ConsoleEcho.pct(g.amt)}%" else "原回荡未开"}" +
            (if (g.fx != null) "；还原普通页回声" else "") + (if (g.fxCard != null) "；还原声卡页回声" else ""))
        if (g.fx != null) pushIfActive(1)
        if (g.fxCard != null) pushIfActive(2)
        return m
    }
    /** 更新列表状态（并推出 accName / accLenMs / accLoop）；[persist] 写 Prefs */
    private fun setAccList(items: List<AccItem>, cur: String, mode: Int, persist: Boolean = true) {
        val c = items.firstOrNull { it.id == cur }
        _state.value = _state.value.copy(accItems = items, accCur = c?.id.orEmpty(), accLoopMode = mode,
            accName = c?.name.orEmpty(), accLenMs = c?.lenMs ?: 0, accLoop = mode == AccLoop.REPEAT_ONE)
        if (persist) prefs.edit().putString("acc_list", AccList.encode(items)).putString("acc_cur", c?.id.orEmpty()).putInt("acc_loop_mode", mode).apply()
    }
    private val mixExec = java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "mix-ui").apply { isDaemon = true } }
    /** 抓取目标 uid（主空间） */
    private fun accCapUids(pkgs: List<String>): IntArray = pkgs.mapNotNull { runCatching { ctx.packageManager.getApplicationInfo(it, 0).uid }.getOrNull() }.toIntArray()
    /** 注入会话开始（sendFx）时整套下发一次：参数、导入的伴奏、来源；之后各项单独下发 */
    private fun syncMix(st: UiState = _state.value) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!inj.liveOn || inj.mixSig != 0) return
        inj.mixSig = 1
        mixExec.execute {
            runCatching {
                // test16：开始变声 → 先停掉 App 内的本地预览（两边不同时出声），在播就让注入进程从同一位置接着播
                val handPos = AccPreview.handoff(accFile.path)
                if (!inj.mixSet(st.mix.toFloatArray())) { L.w("调音台：注入进程不支持（旧版本），跳过"); return@runCatching }
                if (accFile.isFile) { inj.accLoad(accFile); inj.accCtl(4, if (st.accLoopMode == AccLoop.REPEAT_ONE) 1f else 0f); inj.accCtl(5, st.accVol)
                    if (handPos != null && st.accSrc == 2) { inj.accCtl(3, handPos.toFloat()); inj.accCtl(1); accWasPlaying = true; L.i("伴奏预览 → 注入进程接着播（${handPos}ms）") } }
                if (st.accSrc != 0) inj.accSource(st.accSrc, accCapUids(st.accCapPkgs), accCapMode())?.let { e -> L.w("伴奏来源下发失败：$e"); _state.value = _state.value.copy(toast = tr("伴奏抓取失败：{0}", e)) }
                // test19：开关状态每次开始变声都下发（注入进程据此 + 伴奏来源 = 抓取才生效）
                inj.focusGuard(_state.value.accFocusGuard)
                inj.preprocOff(_state.value.accPreprocOff)
            }.onFailure { L.w("调音台下发失败：${it.message}") }
        }
    }
    fun setMix(i: Int, v: Float) {
        val m = _state.value.mix.toMutableList(); if (i !in m.indices || m[i] == v) return
        m[i] = v; setMixAll(m)
    }
    /** test20：当前 SpeakerSfx 在做「变声中、耳返关时的送麦时外放」（增益跟调音台音效耳返增益走） */
    @Volatile private var sfxLocalMon = false
    fun setMixAll(m: List<Float>) {
        val a = com.taocrypt.micmask.inject.ConsoleMix.pad(m.toFloatArray())
        _state.value = _state.value.copy(mix = a.toList())
        if (sfxLocalMon && _state.value.sfxPlaying != null) SpeakerSfx.setSfxGain(SfxMonitorRule.localGain(_state.value.sfxGain, true, com.taocrypt.micmask.inject.ConsoleMix.SfxMon.gain(a)))
        prefs.edit().putString("mix_cfg", a.joinToString(",")).apply()
        mixExec.execute { runCatching { com.taocrypt.micmask.inject.MicInjector.mixSet(a) } }
    }
    /** 调音台「恢复默认」：回荡（开关 / 程度 / 位置 / 耳返也加）保持不变（test20，judgment） */
    fun resetMix() = setMixAll(com.taocrypt.micmask.inject.ConsoleMix.keepEcho(com.taocrypt.micmask.inject.ConsoleMix.defaults(), _state.value.mix.toFloatArray()).toList())
    fun mixMeter(): com.taocrypt.micmask.inject.MixMeter? = com.taocrypt.micmask.inject.MicInjector.mixMeter()
    fun setAccSrc(src: Int) {
        _state.value = _state.value.copy(accSrc = src); prefs.edit().putInt("acc_src", src).apply()
        L.i("UI 伴奏来源 → $src")
        if (src != 2) { AccPreview.unload(); accWasPlaying = false }
        pushAccSrc()
    }
    private fun pushAccSrc() {
        val st = _state.value
        mixExec.execute {
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (!inj.liveOn) return@execute
            inj.accSource(st.accSrc, accCapUids(st.accCapPkgs), accCapMode())?.let { e -> _state.value = _state.value.copy(toast = tr("伴奏抓取失败：{0}", e)) }
        }
    }
    /** test19：「防止伴奏被打断」开 / 关（设置 → 变声设置 与 调音台伴奏区同步）；变声中立即下发 */
    fun setAccFocusGuard(on: Boolean) {
        if (on == _state.value.accFocusGuard) return
        _state.value = _state.value.copy(accFocusGuard = on); prefs.edit().putBoolean("acc_focus_guard", on).apply()
        L.i("UI 防止伴奏被打断 → ${if (on) "开" else "关"}")
        mixExec.execute { val inj = com.taocrypt.micmask.inject.MicInjector; if (inj.liveOn) inj.focusGuard(on) }
    }
    fun setAccPreprocOff(on: Boolean) {
        if (on == _state.value.accPreprocOff) return
        _state.value = _state.value.copy(accPreprocOff = on); prefs.edit().putBoolean("acc_preproc_off", on).apply()
        L.i("UI 关闭对方录音的系统降噪 / 回声消除（实验）→ ${if (on) "开" else "关"}")
        mixExec.execute { val inj = com.taocrypt.micmask.inject.MicInjector; if (inj.liveOn) inj.preprocOff(on) }
    }
    /** test14：伴奏抓取方式（AccCapMode：0 自动 / 1 scrcpy 方式 / 2 Quve 方式） */
    fun accCapMode(): Int = com.taocrypt.micmask.inject.AccCapMode.clamp(prefs.getInt("acc_cap_mode", 0))
    fun setAccCapMode(m: Int) {
        val v = com.taocrypt.micmask.inject.AccCapMode.clamp(m)
        if (v == accCapMode()) return
        prefs.edit().putInt("acc_cap_mode", v).apply()
        L.i("UI 伴奏抓取方式 → ${when (v) { 1 -> "scrcpy"; 2 -> "quve"; else -> "auto" }}")
        if (_state.value.accSrc == 1) pushAccSrc()
    }
    fun setAccCapPkgs(pkgs: List<String>) {
        _state.value = _state.value.copy(accCapPkgs = pkgs); prefs.edit().putString("acc_cap_pkgs", pkgs.joinToString(",")).apply()
        if (_state.value.accSrc == 1) pushAccSrc()
    }
    /** test14：导入伴奏（可多选）：逐首解码成 48k 单声道 s16le 加到列表末尾；列表原来是空的就选中第一首并（注入中）载入 */
    fun importAcc(u: android.net.Uri) = importAccs(listOf(u))
    fun importAccs(uris: List<android.net.Uri>) {
        if (uris.isEmpty() || _state.value.accDecoding >= 0f) return
        _state.value = _state.value.copy(accDecoding = 0f)
        Thread {
            val added = ArrayList<AccItem>(); val failed = ArrayList<String>()
            uris.forEachIndexed { k, u ->
                val name = runCatching { AudioIo.displayName(ctx, u) }.getOrNull() ?: u.lastPathSegment.orEmpty()
                runCatching {
                    var last = 0L
                    val id = AccList.newId(System.currentTimeMillis(), k)
                    val tmp = java.io.File(accDir, "decoding.pcm")
                    val r = AccDecode.decode(ctx, u, tmp) { f -> val now = android.os.SystemClock.uptimeMillis(); if (now - last > 200) { last = now; _state.value = _state.value.copy(accDecoding = (k + f) / uris.size) } }
                    val dst = accFileOf(id); dst.delete()
                    if (!tmp.renameTo(dst)) throw IllegalStateException("rename")
                    val ms = (r.samples * 1000 / AccDecode.SR).toInt()
                    val it = AccItem(id, name, ms)
                    added += it
                    val st = _state.value
                    setAccList(st.accItems + it, st.accCur.ifEmpty { id }, st.accLoopMode)
                    L.i("伴奏导入：$name ${ms}ms（${k + 1}/${uris.size}）")
                }.onFailure { e -> failed += name; L.w("伴奏导入失败（$name）：${e.message}") }
            }
            val st = _state.value
            val allFail = failed.isNotEmpty() && added.isEmpty()
            _state.value = st.copy(accDecoding = -1f, toast = when {
                allFail -> null
                failed.isNotEmpty() -> tr("已导入 {0} 首，{1} 首失败", added.size, failed.size)
                added.size == 1 -> tr("已导入伴奏「{0}」", added[0].name)
                else -> tr("已导入 {0} 首伴奏", added.size)
            })
            // test19：全部失败 = 选的文件无效 → 弹窗（同其他「从文件导入」）
            if (allFail) importFailed(tr("导入伴奏失败"), tr("伴奏导入失败：{0}", failed.joinToString("、")))
            // 原来没有当前首（列表空）→ 刚选中的第一首载入注入进程
            if (added.isNotEmpty() && added.any { it.id == st.accCur } && st.accItems.size == added.size) accLoadCur(play = false)
        }.start()
    }
    /** 把当前首交给注入进程（[play] = 载入后开始播放） */
    private fun accLoadCur(play: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val f = accFile; val st = _state.value
        if (!inj.liveOn) {
            // test16：没在变声 → App 内本地预览（已在预览或要求播放时才载入；只 mmap，同步做）
            if (!f.isFile) { AccPreview.unload(); return }
            if (play || AccPreview.loaded) {
                if (AccPreview.load(f)) { AccPreview.vol = st.accVol; AccPreview.looping = st.accLoopMode == AccLoop.REPEAT_ONE; if (play) AccPreview.play() }
            }
            return
        }
        mixExec.execute {
            if (f.isFile) { inj.accLoad(f); inj.accCtl(4, if (st.accLoopMode == AccLoop.REPEAT_ONE) 1f else 0f); inj.accCtl(5, st.accVol); if (play) inj.accCtl(1) }
            else inj.accLoad(null)
        }
    }
    /** 切到列表里的某一首；[play] null = 保持原来的播放 / 暂停状态 */
    fun selectAcc(id: String, play: Boolean? = null) {
        val st = _state.value
        if (st.accItems.none { it.id == id }) return
        val wasPlaying = accWasPlaying
        setAccList(st.accItems, id, st.accLoopMode)
        L.i("伴奏切换 → ${st.accItems.first { it.id == id }.name}")
        accLoadCur(play ?: wasPlaying)
    }
    /** 上一首 / 下一首（绕回） */
    fun stepAcc(dir: Int) { val st = _state.value; AccList.step(st.accItems, st.accCur, dir)?.let { selectAcc(it) } }
    fun removeAcc(id: String) {
        val st = _state.value
        val next = AccList.afterRemove(st.accItems, st.accCur, id)
        val items = st.accItems.filter { it.id != id }
        accFileOf(id).delete()
        val curChanged = next != st.accCur
        setAccList(items, next, st.accLoopMode)
        if (curChanged) accLoadCur(play = false)
    }
    fun clearAcc() {
        mixExec.execute { com.taocrypt.micmask.inject.MicInjector.accLoad(null); AccPreview.unload() }
        _state.value.accItems.forEach { accFileOf(it.id).delete() }
        prefs.edit().remove("acc_name").remove("acc_len_ms").apply()
        setAccList(emptyList(), "", _state.value.accLoopMode)
    }
    /** 循环方式：播完停 → 单曲循环 → 列表循环 */
    fun setAccLoopMode(m: Int) {
        val v = AccLoop.clamp(m); val st = _state.value
        setAccList(st.accItems, st.accCur, v)
        AccPreview.looping = v == AccLoop.REPEAT_ONE
        mixExec.execute { com.taocrypt.micmask.inject.MicInjector.accCtl(4, if (v == AccLoop.REPEAT_ONE) 1f else 0f) }
    }
    /** 播放控制：0 卸载 1 播放 2 暂停 3 跳转（ms）4 循环 5 音量 */
    fun accCtl(cmd: Int, v: Float = 0f) {
        when (cmd) {
            4 -> { setAccLoopMode(if (v > 0.5f) AccLoop.REPEAT_ONE else AccLoop.ONE); return }
            5 -> { _state.value = _state.value.copy(accVol = v); prefs.edit().putFloat("acc_vol", v).apply() }
            1 -> accWasPlaying = true
            2 -> accWasPlaying = false
        }
        // test16：没在变声（注入进程没在跑）时，导入伴奏在 App 内本地预览播放；变声中照旧交给注入进程
        if (!com.taocrypt.micmask.inject.MicInjector.liveOn) {
            if (cmd == 5) AccPreview.vol = v
            if (_state.value.accSrc == 2) accPreviewCtl(cmd, v)   // 同步做（只 mmap，很快），列表监视线程立刻能看到状态
            return
        }
        mixExec.execute { com.taocrypt.micmask.inject.MicInjector.accCtl(cmd, v) }
    }
    private fun accPreviewCtl(cmd: Int, v: Float) {
        val st = _state.value; val f = accFile
        if (cmd == 0) { AccPreview.unload(); return }
        if (cmd == 2) { AccPreview.pause(); return }
        if (cmd != 1 && cmd != 3) return
        if (!f.isFile || !AccPreview.load(f)) { if (cmd == 1) { accWasPlaying = false; _state.value = _state.value.copy(toast = tr("伴奏预览播放失败")) }; return }
        AccPreview.vol = st.accVol; AccPreview.looping = st.accLoopMode == AccLoop.REPEAT_ONE
        if (cmd == 3) AccPreview.seekMs(v.toInt()) else { AccPreview.play(); L.i("伴奏本地预览播放：${st.accName}") }
    }
    /** test16：调音台卡 / 悬浮窗显示的伴奏播放状态：变声中取注入进程电平应答 [mt]，否则取 App 内本地预览（没载入为 null） */
    fun accPlay(mt: com.taocrypt.micmask.inject.MixMeter?): AccPlay? =
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) mt?.let { AccPlay(it.playing, it.posMs, it.lenMs) } else AccPreview.state()
    /** test14：列表循环的「播完接下一首」——导入伴奏在播时每 400 ms 看一次电平应答，自然播完就切下一首并播放 */
    @Volatile private var accWasPlaying = false
    private val accWatch = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "acc-list").apply { isDaemon = true } }.apply {
        scheduleWithFixedDelay({
            runCatching {
                val st = _state.value
                val inj = com.taocrypt.micmask.inject.MicInjector
                if (st.accSrc != 2 || st.accItems.isEmpty()) { accWasPlaying = false; return@runCatching }
                if (!accWasPlaying) return@runCatching
                // test16：没在变声时看 App 内本地预览
                val mt = (if (inj.liveOn) inj.mixMeter()?.let { AccPlay(it.playing, it.posMs, it.lenMs) } else AccPreview.state()) ?: run { if (!inj.liveOn) accWasPlaying = false; return@runCatching }
                if (AccList.endedNaturally(accWasPlaying, mt.playing, mt.posMs, mt.lenMs)) {
                    accWasPlaying = false
                    AccList.afterEnd(st.accItems, st.accCur, st.accLoopMode)?.let { id -> selectAcc(id, play = true); accWasPlaying = true }
                } else if (!mt.playing && mt.lenMs > 0) accWasPlaying = false
            }
        }, 1000L, 400L, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    // ------------------------------------------------------------------ kX 机架（feat/kx-rack）
    private val kxStore by lazy { com.taocrypt.micmask.kx.KxStore(ctx) }
    private val kxLock = Any()
    /** 注入进程里正在跑的那套：0 = 没有 */
    private fun kxWanted(st: UiState) = st.kxOn && st.kxCur.isNotEmpty() && (st.liveMode == 2 || (st.liveMode == 0 && st.aiPostFx == AiPostFx.CARD))
    /** 当前那套的可编辑副本（悬浮调音台改参数改的就是它）与对应的运行时差分器；都只在 kxLock 内访问 */
    private var kxEdit: com.taocrypt.micmask.kx.KxRack? = null
    private var kxEditId = ""
    private var kxLive: com.taocrypt.micmask.kx.KxLive? = null
    /** 注入进程里正在跑的是哪一套（与 kxLive 同源）；注入重启时 MicInjector.kxSig 清零即视为没有 */
    private var kxLoadedId = ""
    private val kxExec = java.util.concurrent.Executors.newSingleThreadScheduledExecutor { r -> Thread(r, "kx-ui").apply { isDaemon = true } }
    private var kxSaveF: java.util.concurrent.ScheduledFuture<*>? = null

    private fun kxEditRack(id: String): com.taocrypt.micmask.kx.KxRack? {
        if (id.isEmpty()) return null
        if (kxEditId != id || kxEdit == null) { kxEdit = kxStore.load(id); kxEditId = id; kxLive = null; kxLoadedId = "" }
        return kxEdit
    }
    /** 把当前机架同步到注入进程（只在声卡模式或 AI 后期套声卡时生效；同一套已载入时只改开关，参数走差分命令）。可在任意非主线程调用 */
    private fun syncKx(st: UiState = _state.value) { synchronized(kxLock) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (!inj.liveOn) return
        if (!kxWanted(st)) { if (inj.kxSig != 0) { inj.kx(1, null); inj.kxSig = 0; kxLoadedId = "" }; return }
        val rack = kxEditRack(st.kxCur) ?: return
        if (inj.kxSig != 0 && kxLoadedId == st.kxCur && kxLive != null) return
        val live = runCatching { com.taocrypt.micmask.kx.KxLive(rack) }.getOrNull() ?: return
        val img = live.compiled.image
        val ok = inj.kx(1, img) == 1
        if (ok) {
            inj.kx(3, intArrayOf(1)); inj.kxSig = com.taocrypt.micmask.kx.KxStore.sig(img); kxLive = live; kxLoadedId = st.kxCur
            L.i("UI kX 机架：已载入（${img.size} 字，${rack.slots.size} 个插件）")
        } else L.w("UI kX 机架：注入进程载入失败")
    } }

    /** 悬浮调音台读当前那套（同一对象，改参数请走 [setKxParam] / [setKxMode]） */
    fun kxRack(): com.taocrypt.micmask.kx.KxRack? = synchronized(kxLock) { kxEditRack(_state.value.kxCur) }

    /** 改一个插件参数：差分命令即时下发注入进程，存盘与增益估计防抖 */
    fun setKxParam(pgm: Int, idx: Int, v: Int) = kxEdit { live, rack -> if (live != null) live.setParam(pgm, idx, v) else { rack.slot(pgm)?.params?.let { if (idx in it.indices) it[idx] = v }; IntArray(0) } }
    /** 插件运行方式：0 运行 / 1 旁路 / 2 静音 */
    fun setKxMode(pgm: Int, mode: Int) = kxEdit { live, rack -> if (live != null) live.setMode(pgm, mode) else { rack.slot(pgm)?.takeIf { it.status != com.taocrypt.micmask.kx.KxRack.SKIP }?.mode = mode; IntArray(0) } }
    /**
     * 恢复参数：[defaults] = false 恢复导入值，true 恢复插件默认值（kX 源码默认参数 / 微码初值；没有来源的插件不动）；
     * [pgm] = null 整套。正在跑时只下发差分命令（不整套重载）。
     */
    fun restoreKx(pgm: Int?, defaults: Boolean) = kxEdit(toast = if (defaults) tr("已恢复插件默认值") else tr("已恢复导入值")) { live, rack ->
        if (live != null) { if (defaults) live.restoreDefaults(pgm) else live.restoreImported(pgm) }
        else {
            for (s in rack.slots) { if (pgm != null && s.pgm != pgm) continue
                (if (defaults) s.defaults else s.orig)?.let { t -> t.copyInto(s.params, 0, 0, minOf(t.size, s.params.size)) } }
            IntArray(0)
        }
    }
    private fun kxEdit(toast: String? = null, f: (com.taocrypt.micmask.kx.KxLive?, com.taocrypt.micmask.kx.KxRack) -> IntArray) {
        kxExec.execute {
            runCatching {
                val inj = com.taocrypt.micmask.inject.MicInjector
                var kxItemsNew: List<com.taocrypt.micmask.kx.KxStore.Item>? = null
                synchronized(kxLock) {
                    val id = _state.value.kxCur
                    val rack = kxEditRack(id) ?: return@execute
                    val live = if (inj.liveOn && inj.kxSig != 0 && kxLoadedId == id) kxLive else null
                    val cmds = f(live, rack)
                    if (live == null) kxLive = null   // 没在跑：下次 syncKx 按新参数整套载入
                    if (cmds.isNotEmpty()) inj.kx(2, cmds)
                    kxItemsNew = kxStore.items(rack)
                }
                _state.value = _state.value.copy(kxRev = _state.value.kxRev + 1, kxItems = kxItemsNew ?: _state.value.kxItems, toast = toast ?: _state.value.toast)
                kxSaveF?.cancel(false)
                kxSaveF = kxExec.schedule({ runCatching { kxSaveAndGain() }.onFailure { L.e("kX 机架：保存参数失败", it) } }, 500, java.util.concurrent.TimeUnit.MILLISECONDS)
            }.onFailure { L.e("kX 机架：改参数失败", it) }
        }
    }
    private fun kxSaveAndGain() {
        val (id, img) = synchronized(kxLock) {
            val r = kxEdit ?: return
            kxStore.save(kxEditId, r)
            kxEditId to runCatching { r.compile().image }.getOrNull()
        }
        kxGain(id, img)
    }
    /** 机架总增益估计（参考引擎离线跑测试信号），结果写进状态给 kX 卡 / 悬浮调音台提示 */
    private fun kxGain(id: String, img: IntArray?) {
        val g = img?.let { runCatching { com.taocrypt.micmask.kx.KxUi.estimateGain(it) }.getOrNull() }
        if (_state.value.kxCur != id) return
        _state.value = _state.value.copy(kxGainDb = g?.db?.toFloat() ?: Float.NaN, kxGainHigh = g?.high == true)
        if (g?.high == true) L.i("UI kX 机架：估计总增益 ${"%.1f".format(g.db)} dB、削波 ${"%.1f".format(g.clip * 100)}%，已在 kX 卡提示")
    }
    /** 切到上一套 / 下一套（悬浮调音台） */
    fun stepKx(d: Int) {
        val l = _state.value.kxRacks; if (l.isEmpty()) return
        val i = l.indexOfFirst { it.id == _state.value.kxCur }
        selectKx(l[((if (i < 0) 0 else i) + d).mod(l.size)].id)
    }

    // ———— test12：机架 / 皮肤列表的手动顺序与置顶（ListArrange，记在 Prefs kx_rack_order / kx_rack_pins、skin_order / skin_pins）————
    private fun <T> arranged(key: String, l: List<T>, id: (T) -> String): Pair<List<T>, List<String>> {
        val pins = ListArrange.decode(prefs.getString(key + "_pins", null))
        val ord = ListArrange.arrange(l.map(id), ListArrange.decode(prefs.getString(key + "_order", null)), pins)
        val by = l.associateBy(id)
        return ord.mapNotNull { by[it] } to pins.filter { it in by }
    }
    private fun saveArr(key: String, r: Pair<List<String>, List<String>>) {
        prefs.edit().putString(key + "_order", ListArrange.encode(r.first)).putString(key + "_pins", ListArrange.encode(r.second)).apply()
    }
    fun moveKxRack(from: Int, to: Int) { val l = _state.value.kxRacks.map { it.id }; saveArr("kx_rack", ListArrange.move(l, l.filter { it in _state.value.kxRackPins }, from, to)); Thread { kxRefresh() }.start() }
    fun pinKxRack(id: String) { val l = _state.value.kxRacks.map { it.id }; saveArr("kx_rack", ListArrange.togglePin(l, l.filter { it in _state.value.kxRackPins }, id)); Thread { kxRefresh() }.start() }
    fun moveSkin(from: Int, to: Int) { val l = _state.value.skins.map { it.id }; saveArr("skin", ListArrange.move(l, l.filter { it in _state.value.skinPins }, from, to)); Thread { skinRefresh() }.start() }
    fun pinSkin(id: String) { val l = _state.value.skins.map { it.id }; saveArr("skin", ListArrange.togglePin(l, l.filter { it in _state.value.skinPins }, id)); Thread { skinRefresh() }.start() }
    fun deleteKxMany(ids: Collection<String>) {
        Thread {
            synchronized(kxLock) { if (kxEditId in ids) { kxEdit = null; kxEditId = ""; kxLive = null; kxLoadedId = "" } }
            ids.forEach { kxStore.delete(it) }; kxRefresh(); runCatching { syncKx() }
        }.start()
    }
    /** 机架导出：每套存成 <名字>.kxrack（就是保存的 JSON，含当前参数、旁路与导入副本），可在「导入 .kx」里导回 */
    fun shareKxRacks(ids: Collection<String>) {
        Thread {
            runCatching {
                val files = kxStore.exportFiles(ids.toList(), java.io.File(ctx.cacheDir, "kxshare"))
                shareFiles(files, "application/json")
            }.onFailure { L.e("导出机架失败", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }
    private fun shareFiles(files: List<java.io.File>, mime: String) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", it) })
        val i = if (uris.size == 1) android.content.Intent(android.content.Intent.ACTION_SEND).putExtra(android.content.Intent.EXTRA_STREAM, uris[0]).putExtra(android.content.Intent.EXTRA_TITLE, files[0].name)
            else android.content.Intent(android.content.Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(android.content.Intent.EXTRA_STREAM, uris)
        i.type = mime; i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        i.clipData = android.content.ClipData.newRawUri(files[0].name, uris[0]).also { c -> uris.drop(1).forEach { c.addItem(android.content.ClipData.Item(it)) } }
        ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
    }
    fun deleteSkins(ids: Collection<String>) { Thread { ids.forEach { if (it != com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID) skinStore.delete(it) }; skinRefresh() }.start() }
    fun shareSkins(ids: Collection<String>) {
        Thread {
            runCatching { shareFiles(skinStore.shareFiles(ids.toList()), com.taocrypt.micmask.skin.SkinStore.SHARE_MIME) }
                .onFailure { L.e("分享皮肤失败", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }
    /** 皮肤改名：改 manifest 的 name 后按原 id 重新打包保存（走整包校验），不改变当前启用的皮肤 */
    fun renameSkin(id: String, name: String) {
        val n = name.trim().take(64); if (n.isEmpty() || id == com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID) return
        Thread {
            runCatching {
                val cur = skinStore.current
                val d = com.taocrypt.micmask.skin.SkinDoc.fromPackage(skinStore.packageBytes(id) ?: return@runCatching)
                d.name = n
                skinStore.import(d.build().first)
                skinStore.current = cur
                skinRefresh()
            }.onFailure { e -> L.e("皮肤改名失败", e); _state.value = _state.value.copy(toast = (e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: tr("保存皮肤失败")) }
        }.start()
    }

    private fun kxRefresh(justImported: Boolean = false) {
        val (list, kxPins) = arranged("kx_rack", kxStore.list()) { it.id }
        var cur = kxStore.current
        if (list.none { it.id == cur }) { cur = list.firstOrNull()?.id.orEmpty(); kxStore.current = cur }
        val loaded = synchronized(kxLock) { kxEditRack(cur) }
        val items = loaded?.let { kxStore.items(it) } ?: emptyList()
        _state.value = _state.value.copy(kxOn = kxStore.on, kxRacks = list, kxRackPins = kxPins.toSet(), kxCur = cur, kxItems = items, kxLegacyOrig = loaded?.legacyOrig == true, kxJustImported = justImported, kxGainDb = Float.NaN, kxGainHigh = false)
        if (cur.isNotEmpty()) kxExec.execute { runCatching { kxGain(cur, synchronized(kxLock) { kxEditRack(cur)?.let { r -> runCatching { r.compile().image }.getOrNull() } }) } }
    }
    fun initKx() { Thread { runCatching { kxRefresh() }.onFailure { L.e("kX 机架：读取保存的机架失败", it) }
        // test23：重启 App 后 kX 开着但悬浮窗没出来——机架列表读完（kxCur 确定）后再按 kX 总开关补一次（已显示则不重复）
        android.os.Handler(android.os.Looper.getMainLooper()).post { runCatching { ensureKxMixer("启动") } } }.start() }
    /** kX 总开关开着、有悬浮窗权限、悬浮窗却没在：补开（启动读完机架后 / 回到前台时）。重复调用安全：服务已加窗时 show 不会再加 */
    private fun ensureKxMixer(why: String) {
        if (CrashGuard.safeMode || !kxStore.on || KxMixerService.running || !canFloat()) return
        L.i("kX机架悬浮窗：$why 时未显示，按 kX 总开关恢复（当前机架=${kxStore.current.ifEmpty { "无" }}）")
        kxMixerFollow(true, ask = false)
    }
    /**
     * test12：kX 总开关同时管悬浮调音台——开 = 启动 KxMixerService（没有悬浮窗权限时推出授权页，授权回来 [refreshLiveFloat] 自动打开），
     * 关 = 一并关闭调音台。浮窗上的最小化只收成侧边方块，不走这里。
     */
    fun setKxOn(on: Boolean) {
        kxStore.on = on; _state.value = _state.value.copy(kxOn = on)
        Thread { runCatching { syncKx() } }.start()
        kxMixerFollow(on, ask = true)
    }
    @Volatile private var kmWaitPerm = false
    private fun kxMixerFollow(on: Boolean, ask: Boolean) {
        if (!on) { kmWaitPerm = false; if (KxMixerService.running) KxMixerService.toggle(ctx, false); _state.value = _state.value.copy(kxMixer = false); return }
        if (CrashGuard.safeMode) return
        if (canFloat()) { kmWaitPerm = false; if (!KxMixerService.running) KxMixerService.toggle(ctx, true); _state.value = _state.value.copy(kxMixer = true) }
        else if (ask) { kmWaitPerm = true; _state.value = _state.value.copy(toast = tr("kX机架悬浮窗需要「显示在其他应用上层」权限，授权后自动打开")); requestFloatPermission() }
    }
    fun selectKx(id: String) {
        Thread { kxStore.current = id; kxRefresh(); runCatching { syncKx() } }.start()
    }
    fun deleteKx(id: String) {
        Thread { synchronized(kxLock) { if (kxEditId == id) { kxEdit = null; kxEditId = ""; kxLive = null; kxLoadedId = "" } }; kxStore.delete(id); kxRefresh(); runCatching { syncKx() } }.start()
    }
    /** test13：机架单项菜单「复制」：当前那套以内存编辑副本为准 */
    fun copyKxRack(id: String) {
        Thread {
            runCatching {
                val r = synchronized(kxLock) { if (kxEditId == id && kxEdit != null) kxEdit!! else kxStore.load(id) } ?: return@runCatching
                kxStore.copy(r, tr("{0}（副本）", r.name).take(48))
                kxRefresh()
                _state.value = _state.value.copy(toast = tr("已复制"))
            }.onFailure { L.e("kX 机架：复制失败", it) }
        }.start()
    }
    /** test13：机架单项菜单「整套恢复导入值」：不是当前那套就先设为当前 */
    fun restoreKxRack(id: String) {
        if (id == _state.value.kxCur) { restoreKx(null, false); return }
        Thread { kxStore.current = id; kxRefresh(); runCatching { syncKx() }; restoreKx(null, false) }.start()
    }
    /** 机架改名（显示名存在该套 JSON 里；当前正在编辑的那套直接改内存副本再存） */
    fun renameKx(id: String, name: String) {
        val n = name.trim().take(48); if (n.isEmpty() || id.isEmpty()) return
        Thread {
            runCatching {
                synchronized(kxLock) {
                    val r = if (kxEditId == id && kxEdit != null) kxEdit!! else kxStore.load(id) ?: return@runCatching
                    r.name = n; kxStore.save(id, r)
                }
                kxRefresh()
            }.onFailure { L.e("kX 机架：改名失败", it) }
        }.start()
    }
    /** 声卡页「固定到首页」：pin = true 固定到第一个空格（满了返回 false），false 取消固定；kxRev +1 让悬浮调音台重读 */
    fun setKxPin(pgm: Int, idx: Int, pin: Boolean): Boolean {
        val id = _state.value.kxCur; if (id.isEmpty()) return false
        val p = com.taocrypt.micmask.kx.KxPins.get(prefs, id)
        val at = com.taocrypt.micmask.kx.KxPins.indexOf(p, pgm, idx)
        if (pin) {
            if (at >= 0) return true
            val free = com.taocrypt.micmask.kx.KxPins.firstFree(p); if (free < 0) return false
            p[free] = pgm to idx
        } else { if (at < 0) return true; p[at] = null }
        com.taocrypt.micmask.kx.KxPins.put(prefs, id, p)
        _state.value = _state.value.copy(kxRev = _state.value.kxRev + 1)
        return true
    }
    fun kxPins(): Array<Pair<Int, Int>?> = com.taocrypt.micmask.kx.KxPins.get(prefs, _state.value.kxCur)
    /** 声卡页状态行：注入进程的 kX 电平 / 负载 / 延迟（binder 调用，别在主线程） */
    fun kxMeter(): FloatArray? = com.taocrypt.micmask.inject.MicInjector.kxMeter()
    fun clearKxImport() { _state.value = _state.value.copy(kxJustImported = false) }
    /** 导入 kX「保存设置」文件（.kx）：存成新的一套并设为当前，结果清单显示在 kX 机架卡里 */
    fun importKx(u: android.net.Uri) {
        Thread {
            runCatching {
                val name = runCatching { ctx.contentResolver.query(u, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()
                    ?: u.lastPathSegment.orEmpty()
                val bytes = ctx.contentResolver.openInputStream(u)!!.use { s ->
                    val b = java.io.ByteArrayOutputStream(); val buf = ByteArray(16384); var t = 0
                    while (true) { val n = s.read(buf); if (n < 0) break; t += n; require(t <= com.taocrypt.micmask.kx.KxFile.MAX_BYTES) { "too large" }; b.write(buf, 0, n) }
                    b.toByteArray()
                }
                if (com.taocrypt.micmask.kx.KxStore.looksLikeRackJson(bytes)) kxStore.importJson(bytes, name) else kxStore.import(bytes, name)
            }.onSuccess {
                kxRefresh(justImported = true)
                val c = _state.value.kxItems.groupingBy { it.status }.eachCount()
                L.i("UI 导入 kX 机架：已支持 ${c[0] ?: 0}、近似 ${c[1] ?: 0}、跳过 ${c[2] ?: 0}")
                runCatching { syncKx() }
            }.onFailure { e ->
                L.e("导入 kX 机架失败", e)
                importFailed(tr("导入机架失败"), tr("不是可识别的 kX 设置文件（需要 kX 调音台「保存设置」导出的 .kx）"))
            }
        }.start()
    }
    // ———— kX 悬浮调音台与 .mkxs 皮肤 ————
    private val skinStore by lazy { com.taocrypt.micmask.skin.SkinStore(ctx) }
    /** test12 起悬浮调音台跟随 kX 总开关（旧的独立开关 km_on 只在首次启动时清掉，之后忽略）；保留给浮窗长按小球 = 关 kX */
    fun setKxMixer(on: Boolean) = setKxOn(on)
    /** test14：调音台单独的悬浮窗（ConsoleFloatService），记在 cm_float；没有悬浮窗权限时推出授权页，授权回来自动打开 */
    @Volatile private var cmWaitPerm = false
    fun setConsoleFloat(on: Boolean) {
        prefs.edit().putBoolean("cm_float", on).apply()
        if (!on) { cmWaitPerm = false; if (ConsoleFloatService.running) ConsoleFloatService.toggle(ctx, false); _state.value = _state.value.copy(consoleFloat = false); return }
        if (CrashGuard.safeMode) return
        if (canFloat()) { cmWaitPerm = false; if (!ConsoleFloatService.running) ConsoleFloatService.toggle(ctx, true); _state.value = _state.value.copy(consoleFloat = true) }
        else { cmWaitPerm = true; _state.value = _state.value.copy(toast = tr("悬浮调音台需要「显示在其他应用上层」权限，授权后自动打开")); requestFloatPermission() }
    }
    private fun restoreKxMixer() {
        if (CrashGuard.safeMode) return
        if (prefs.contains("km_on")) prefs.edit().remove("km_on").apply()
        if (kxStore.on && kxStore.current.isNotEmpty()) kxMixerFollow(true, ask = false)
        L.i("kX机架悬浮窗：启动恢复 kX=${kxStore.on} 机架=${kxStore.current.ifEmpty { "无" }} 权限=${canFloat()} 已显示=${KxMixerService.running}")
    }
    private fun skinRefresh() {
        val (l, sp) = arranged("skin", runCatching { skinStore.list() }.getOrDefault(emptyList())) { it.id }
        var cur = skinStore.current
        if (cur.isNotEmpty() && l.none { it.id == cur }) { cur = ""; skinStore.current = "" }
        _state.value = _state.value.copy(skins = l, skinPins = sp.toSet(), skinCur = cur, skinLowPower = skinStore.lowPower)
    }
    fun initSkins() { Thread { runCatching { skinRefresh() } }.start() }
    /** 导入 .mkxs：整包校验（大小 / 条目 / 路径 / 图片 / 视频 / 字体 / 脚本），不过就整包拒收并提示原因 */
    fun importSkin(u: android.net.Uri) {
        Thread {
            runCatching {
                val bytes = ctx.contentResolver.openInputStream(u)!!.use { s ->
                    val b = java.io.ByteArrayOutputStream(); val buf = ByteArray(65536); var t = 0L
                    while (true) { val n = s.read(buf); if (n < 0) break; t += n
                        if (t > com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE) throw com.taocrypt.micmask.skin.SkinError("皮肤包过大（上限 {0} MB）", com.taocrypt.micmask.skin.SkinPackage.MAX_PACKAGE shr 20)
                        b.write(buf, 0, n) }
                    b.toByteArray()
                }
                skinStore.import(bytes)
            }.onSuccess { id ->
                L.i("UI 导入皮肤：$id"); skinRefresh()
                _state.value = _state.value.copy(toast = tr("皮肤已导入并启用"))
            }.onFailure { e ->
                L.w("导入皮肤失败：${e.message}")
                val msg = (e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: tr("不是有效的 .mkxs 皮肤包")
                importFailed(tr("导入皮肤失败"), msg)
            }
        }.start()
    }
    // ———— App 内皮肤编辑器 ————
    /** 编辑器用：皮肤原包（[id] 空 = 内置默认） */
    fun skinBytes(id: String): ByteArray? = runCatching { skinStore.packageBytes(id) }.getOrNull()
    fun skinIds(): Set<String> = runCatching { skinStore.ids() }.getOrDefault(emptySet())
    /** 保存编辑器产物：走与导入同一套整包校验，存为皮肤并启用。返回错误文字（null = 成功） */
    fun saveEditedSkin(bytes: ByteArray): String? = runCatching { skinStore.import(bytes) }.fold(
        onSuccess = { id -> L.i("UI 皮肤编辑器：保存 $id（${bytes.size} 字节）"); skinRefresh(); null },
        onFailure = { e -> (e as? com.taocrypt.micmask.skin.SkinError)?.let { tr(it.key, *it.args) } ?: (e.message ?: tr("保存皮肤失败")) })
    fun selectSkin(id: String) { Thread { skinStore.current = if (id == com.taocrypt.micmask.skin.SkinStore.DEFAULT_ID) "" else id; skinRefresh() }.start() }
    fun deleteSkin(id: String) { Thread { skinStore.delete(id); skinRefresh() }.start() }
    fun setSkinLowPower(v: Boolean) { skinStore.lowPower = v; _state.value = _state.value.copy(skinLowPower = v) }
    /** 分享皮肤原包（文件名 .mkxs，MIME application/zip） */
    fun shareSkin(id: String) {
        Thread {
            runCatching {
                val f = skinStore.shareFile(id) ?: return@Thread
                val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
                val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = com.taocrypt.micmask.skin.SkinStore.SHARE_MIME
                    putExtra(android.content.Intent.EXTRA_STREAM, uri); putExtra(android.content.Intent.EXTRA_TITLE, f.name)
                    addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { L.e("分享皮肤失败", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
        }.start()
    }

    /** 声卡 JamesDSP 设置（保存并即时下发） */
    fun setJdsp(c: com.taocrypt.micmask.inject.JdspCfg) {
        _state.value = _state.value.copy(jdsp = c); prefs.edit().putString("jdsp_card", c.toJson()).apply()
        pushIfActive(2)
    }
    /** 声卡模块卡总开关：关 = 这些参数回中性（先记下当前值）；开 = 恢复上次记下的值，没有就用默认值 */
    fun setFxModule(idxs: IntArray, on: Boolean, defaults: Map<Int, Float>) {
        val n = FxChain.neutral(); val l = _state.value.fxCard.toMutableList(); val key = "fxmod_" + idxs.first()
        if (!on) {
            prefs.edit().putString(key, idxs.joinToString(",") { l[it].toString() }).apply()
            idxs.forEach { l[it] = n[it] }
        } else {
            val bak = prefs.getString(key, null)?.split(',')?.mapNotNull { it.toFloatOrNull() }
            if (bak != null && bak.size == idxs.size && idxs.indices.any { kotlin.math.abs(bak[it] - n[idxs[it]]) > 1e-3f }) idxs.forEachIndexed { k, i -> l[i] = bak[k] }
            else defaults.forEach { (i, v) -> l[i] = v }
        }
        _state.value = _state.value.copy(fxCard = l, fxCardPreset = "自定义"); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "自定义").apply()
        pushIfActive(2)
    }
    /** 导入 RootlessJamesDSP 预设 tar：映射到声卡参数与 JamesDSP 引擎，结果清单显示在声卡页 */
    fun importJdspPreset(u: android.net.Uri) {
        Thread {
            val r = runCatching {
                val bytes = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }
                require(bytes.size < 32 shl 20) { "too large" }
                JdspPresetImport.parse(bytes, _state.value.fxCard.toFloatArray(), _state.value.jdsp)
            }
            r.onSuccess { res ->
                val l = res.fx.toList()
                _state.value = _state.value.copy(fxCard = l, fxCardPreset = "自定义", jdsp = res.jdsp, jdspImport = res.items)
                prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "自定义").putString("jdsp_card", res.jdsp.toJson()).apply()
                L.i("UI 导入 JamesDSP 预设：" + res.items.joinToString("；") { "${it.label}=${it.status}" })
                runCatching { pushIfActive(2) }
            }.onFailure { e ->
                L.e("导入 JamesDSP 预设失败", e)
                importFailed(tr("导入预设失败"), tr("不是可识别的 JamesDSP 预设（需要 RootlessJamesDSP 导出的 .tar）"))
            }
        }.start()
    }
    fun clearJdspImport() { _state.value = _state.value.copy(jdspImport = null) }
    /** 载入 liveprog（EEL2）脚本文本 */
    fun loadLiveprog(u: android.net.Uri) {
        Thread {
            runCatching {
                val txt = ctx.contentResolver.openInputStream(u)!!.use { it.readBytes() }.also { require(it.size < 1 shl 20) }.toString(Charsets.UTF_8)
                val name = u.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
                setJdsp(_state.value.jdsp.copy(on = true, liveOn = true, live = txt, liveName = name))
            }.onFailure { importFailed(tr("导入脚本失败"), tr("读取脚本失败")) }
        }.start()
    }
    /** after-211：AI 后期效果。src 见 AiPostFx；变声中即时生效（只 setFx，不重载模型） */
    fun setAiPostFx(src: Int) {
        val v = AiPostFx.sanitize(src)
        val st0 = _state.value
        val last = AiPostFx.nextLast(v, st0.aiPostFxLast)
        if (v == st0.aiPostFx && last == st0.aiPostFxLast) return
        _state.value = st0.copy(aiPostFx = v, aiPostFxLast = last)
        prefs.edit().putInt(AiPostFx.KEY, v).putInt(AiPostFx.KEY_LAST, last).apply()
        L.i("UI AI 后期效果 → ${aiPostFxDesc()}")
        val st = _state.value
        if (st.liveOn && st.liveMode == 0) Thread { runCatching { sendFx(st) } }.start()
    }
    /** 悬浮窗「后期」按钮：后期（无）→ 普通 → 声卡 → 后期 循环 */
    fun toggleAiPostFx() { setAiPostFx(AiPostFx.cycle(_state.value.aiPostFx)) }
    /** 日志用：后期=… 预设=… 噪声门=… */
    fun aiPostFxDesc(st: UiState = _state.value): String {
        val src = st.aiPostFx
        if (src == AiPostFx.NONE) return "无"
        val preset = if (src == AiPostFx.CARD) st.fxCardPreset else st.fxPreset
        val g = AiPostFx.gateDb(src, st.fx.toFloatArray(), st.fxCard.toFloatArray())
        return "${AiPostFx.logLabel(src)} 预设=$preset 噪声门=${if (g == null) "关" else "${g}dB"}"
    }
    /** mode 0=AI 1=普通；dB */
    fun setGain(mode: Int, db: Float) {
        val v = db.coerceIn(GAIN_MIN, GAIN_MAX)
        _state.value = if (mode == 0) _state.value.copy(aiGain = v) else _state.value.copy(pitchGain = v)
        prefs.edit().putFloat(if (mode == 0) "ai_gain" else "pitch_gain", v).apply()
        if (mode == 0) vcfgTouch()
        pushIfActive(mode)
    }
    private fun pushIfActive(mode: Int) {
        val st = _state.value
        // after-211：AI 变声的后期指向这一页（普通音色 / 声卡）时，改这一页的参数也即时套到 AI 输出上（只 setFx，不重载模型）
        if (st.liveOn && (st.liveMode == mode || AiPostFx.follows(st.liveOn, st.liveMode, st.aiPostFx, mode))) sendFx(st)
    }
    /** mode: 1=音调 2=声卡 */
    fun setFx(mode: Int, i: Int, v: Float) {
        if (mode == 2) { val l = _state.value.fxCard.toMutableList(); l[i] = v
            _state.value = _state.value.copy(fxCard = l, fxCardPreset = "自定义"); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", "自定义").apply()
        } else { val l = _state.value.fx.toMutableList(); l[i] = v
            _state.value = _state.value.copy(fx = l, fxPreset = "自定义"); prefs.edit().putString("fx", l.joinToString(",")).putString("fx_preset", "自定义").apply() }
        pushIfActive(mode)
    }
    fun applyFxPreset(mode: Int, name: String, values: FloatArray) {
        val l = values.toList()
        if (mode == 2) { _state.value = _state.value.copy(fxCard = l, fxCardPreset = name); prefs.edit().putString("fx_card", l.joinToString(",")).putString("fx_card_preset", name).apply() }
        else { _state.value = _state.value.copy(fx = l, fxPreset = name); prefs.edit().putString("fx", l.joinToString(",")).putString("fx_preset", name).apply() }
        L.i("UI 效果预设[$mode] → $name"); pushIfActive(mode)
        BeaconHub.event("preset_apply", mapOf("mode" to mode, "user" to (_state.value.userPresets[mode].orEmpty().any { it.name == name })))
    }
    fun setPitchSemis(v: Float) {
        _state.value = _state.value.copy(pitchSemis = v); prefs.edit().putFloat("pitch_semis", v).apply()
        if (_state.value.liveOn && _state.value.liveMode == 1) setLiveSemis(v)
    }
    fun initFx() {
        current = this
        vcfgEnsure()
        migrateRenamedPresets()
        _state.value = _state.value.copy(voiceTab = prefs.getInt("voice_tab", 0), sounds = SoundBoard.list(ctx), sfxTab = prefs.getInt("sfx_tab", 0), gridLayout = prefs.getBoolean("grid_layout", true),
            sfxGain = prefs.getFloat("sfx_gain", 0.8f), sfxLoop = prefs.getBoolean("sfx_loop", false),
            sfxMonFx = sfxMonInit(), sfxMonLocal = sfxMonInit(), fx = loadFx("fx"), fxPreset = prefs.getString("fx_preset", "原声") ?: "原声",
            fxCard = loadFx("fx_card"), fxCardPreset = prefs.getString("fx_card_preset", "原声") ?: "原声",
            jdsp = com.taocrypt.micmask.inject.JdspCfg.fromJson(prefs.getString("jdsp_card", null)),
            aiPostFx = AiPostFx.sanitize(prefs.getInt(AiPostFx.KEY, AiPostFx.NONE)), aiPostFxLast = AiPostFx.sanitizeLast(prefs.getInt(AiPostFx.KEY_LAST, AiPostFx.NORMAL)),
            userPresets = mapOf(1 to loadUserPresets(1), 2 to loadUserPresets(2)),
            pitchSemis = prefs.getFloat("pitch_semis", 0f), aiSemis = prefs.getFloat("ai_semis", 0f),
            aiGain = prefs.getFloat("ai_gain", 0f), pitchGain = prefs.getFloat("pitch_gain", 0f), liveMonitor = prefs.getBoolean("monitor", false), liveMode = prefs.getInt("live_mode", 0),
            aiTier = prefs.getInt("ai_tier", 0), aiGate = migrateGate(),
            aiFeatTh = prefs.getInt("ai_feat_th", 3), aiSynTh = prefs.getInt("ai_syn_th", 4), showLatNum = prefs.getBoolean(KEY_SHOW_LAT_NUM, true))
        initKx()
        initMix()
        initSkins()
        syncTune()
        com.taocrypt.micmask.inject.MicInjector.monVol = monVolume()
    }
    /** alpha.6：默认门限 -50 → -60，上限 -40。旧默认 -50 跟着改；高于 -40 的压到 -40（只迁移一次） */
    private fun migrateGate(): Float {
        var g = prefs.getFloat("ai_gate", LiveRvc.GATE_DB)
        if (!prefs.getBoolean("ai_gate_v2", false)) {
            val old = g
            if (g == -50f) g = LiveRvc.GATE_DB
            g = g.coerceIn(-80f, LiveRvc.GATE_MAX)
            prefs.edit().putFloat("ai_gate", g).putBoolean("ai_gate_v2", true).apply()
            if (old != g) L.i("静音门限迁移：${old}dB → ${g}dB")
        }
        return g.coerceIn(-80f, LiveRvc.GATE_MAX)
    }
    private fun syncTune() {
        val st = _state.value; val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneTier = st.aiTier; inj.tuneGate = st.aiGate; inj.tuneFeat = st.aiFeatTh; inj.tuneSyn = st.aiSynTh
        inj.tunePin = prefs.getBoolean("ai_pin", true)
        inj.tuneIdx = aiIndex()
        inj.tuneProtect = aiProtect()
        inj.tuneAdpf = aiAdpfTight()
        inj.tuneSched = com.taocrypt.micmask.RvcSched.pack(aiSchedMode(), aiBacklog(), aiNpuGrey())
        inj.tuneVoc = aiTuneVoc()
        inj.tuneRms = aiRms(); inj.tuneFormant = aiFormant(); inj.tuneFormantAlgo = aiFormantAlgo(); inj.tunePl = aiPhaseLock(); inj.tuneDnIn = aiDnIn(); inj.tuneDnAlgo = aiDnAlgo(); inj.tuneDnDry = aiDnDry(); inj.tuneDnOut = aiDnOut()
        inj.tuneMic = aiMic()
        inj.tuneBtLazy = btLazy()
        inj.tuneFirstSpeechGuard = aiFirstSpeechGuard()
        inj.tuneBwe = BweSr.liveMode(ctx)
        inj.tuneAec = aecMode()
        inj.tuneCallRecycle = callRecycle()
        syncVp()
    }
    // ---- 声纹门限（设置页「声纹门限」卡片）：可选，默认关；叠加在静音门限之后，只放行像本人的声音
    /** 录入/下载进度文字（null = 空闲），界面显示在卡片里 */
    val vpProgress = MutableStateFlow<String?>(null)
    @Volatile private var vpJob: kotlinx.coroutines.Job? = null
    @Volatile private var vpCancel = false
    /** 声纹模式 0=关 1=声纹门限（CAM++）2=声纹聚焦（Alkove）；默认关。旧版只有 vp_on 开关：开 → 门限 */
    fun vpMode(): Int = if (prefs.contains("vp_mode")) prefs.getInt("vp_mode", 0).coerceIn(0, 2) else if (prefs.getBoolean("vp_on", false)) 1 else 0
    private fun saveVpMode(m: Int) { prefs.edit().putInt("vp_mode", m).putBoolean("vp_on", m == 1).apply() }
    fun vpOn(): Boolean = vpMode() == 1
    fun vpThr(): Float = prefs.getFloat("vp_thr", SpeakerGate.DEFAULT_THR)
    fun vpData(): Voiceprint.Data? = Voiceprint.load(ctx)
    fun vpModelReady(): Boolean = Voiceprint.modelReady(ctx)
    fun vpBusy(): Boolean = vpJob?.isActive == true
    /** 开关、阈值、声纹嵌入同步给注入进程的 tune 参数（模型或声纹缺失时传「关」） */
    private fun syncVp() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val d = if (vpOn()) Voiceprint.load(ctx) else null
        inj.tuneVpOn = vpOn() && d != null && Voiceprint.modelReady(ctx)
        inj.tuneVpThr = vpThr()
        // 声纹聚焦模式下也带上已录的声纹门限声纹（开关仍为关）：外放且聚焦算力不足时 shell 可临时改用声纹门限
        inj.tuneVpEmb = (d ?: if (vpMode() == 2 && Voiceprint.modelReady(ctx)) Voiceprint.load(ctx) else null)?.emb
        // 声纹聚焦：与门限互斥（模式只能选一个）；声纹 JSON 不管模式都带上，shell 据此持久化
        inj.tuneFocus = if (vpMode() == 2 && AlkoveStore.modelsReady(ctx)) 1 else 0
        inj.tuneFocusPrint = AlkoveStore.loadPrint(ctx)
    }
    /** 没下载模型就先下载（前台服务保活 + 进度）；返回是否可用 */
    private suspend fun vpEnsureModel(): Boolean {
        if (Voiceprint.modelReady(ctx)) return true
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("声纹模型"))
        return try {
            vpProgress.value = tr("下载声纹模型…")
            Voiceprint.download(ctx) { p ->
                vpProgress.value = tr("下载声纹模型 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, SpeakerEmbedder.MODEL)
            }
            L.i("声纹模型已下载")
            true
        } catch (t: Throwable) {
            L.e("声纹模型下载失败", t)
            withContext(Dispatchers.Main) { toast(tr("声纹模型下载失败，声纹门限不可用：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t)) }
            false
        } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx); vpProgress.value = null }
    }
    /** 声纹聚焦模型（三个 .alk，约 4.5 MB）没下载就先下载（前台服务保活 + 进度）；返回是否可用 */
    private suspend fun focusEnsureModels(): Boolean {
        if (AlkoveStore.modelsReady(ctx)) return true
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("声纹聚焦模型"))
        return try {
            vpProgress.value = tr("下载声纹聚焦模型…")
            AlkoveStore.download(ctx) { p ->
                vpProgress.value = tr("下载声纹聚焦模型 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, "alkove")
            }
            L.i("声纹聚焦模型已下载")
            true
        } catch (t: Throwable) {
            L.e("声纹聚焦模型下载失败", t)
            withContext(Dispatchers.Main) { toast(tr("声纹聚焦模型下载失败：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t)) }
            false
        } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx); vpProgress.value = null }
    }
    /**
     * 切换声纹模式（设置页下拉）：0 关 / 1 声纹门限 / 2 声纹聚焦，二者互斥。选门限缺模型先下载，选聚焦缺模型先下载；
     * 门限没录入声纹时照样选上，但录入前不生效（提示先录入）；聚焦没注册声纹时按就近人声运行。[done] 回调最终模式
     */
    fun setVpMode(m: Int, done: (Int) -> Unit) {
        val want = m.coerceIn(0, 2)
        if (want == 0) {
            saveVpMode(0); syncVp(); commitAiTune()
            L.i("UI 声纹模式 → 关"); done(0); return
        }
        if (vpBusy()) { done(vpMode()); return }
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val had = if (want == 1) Voiceprint.modelReady(ctx) else AlkoveStore.modelsReady(ctx)
            val ok = if (want == 1) vpEnsureModel() else focusEnsureModels()
            if (ok) {
                saveVpMode(want); syncVp(); commitAiTune()
                L.i("UI 声纹模式 → " + if (want == 1) "声纹门限 阈值=${vpThr()} 已录入=${Voiceprint.load(ctx) != null}" else "声纹聚焦（Alkove）已注册=${AlkoveStore.printTime(ctx) != null}")
            }
            withContext(Dispatchers.Main) {
                if (ok && want == 1 && Voiceprint.load(ctx) == null) toast(tr("请先录入声纹，录入后声纹门限才生效"))
                else if (ok && !had && _state.value.liveOn) toast(tr("模型已下载，下次开始变声时生效"))
                done(if (ok) want else vpMode())
            }
        }
    }
    /** 放行阈值（拦截阈值 = 放行 - 0.07，shell 侧换算）：拖动时只记下，松手 commitAiTune 推给运行中的引擎 */
    fun setVpThr(v: Float) {
        prefs.edit().putFloat("vp_thr", v.coerceIn(0.1f, 0.7f)).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVpThr = vpThr()
    }
    /**
     * 录入声纹：录 [Voiceprint.ENROLL_S] 秒本人说话 → 算嵌入均值存私有目录。
     * 2.1.1-alpha.6：变声中走实时链路录入（[vpEnrollLive]，与打分同一录音源/设备/系统处理，推荐）；未变声时仍用 App 内机身麦录入
     */
    fun vpEnroll(done: (Boolean) -> Unit) {
        if (vpBusy()) return
        if (_state.value.liveOn) { vpEnrollLive(done); return }
        if (!hasMicPermission()) { toast(tr("需要麦克风权限才能录音")); done(false); return }
        vpCancel = false
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                if (!vpEnsureModel()) throw IllegalStateException(tr("声纹模型还没下载"))
                vpProgress.value = tr("准备录音…")
                val x = Voiceprint.record({ vpCancel }) { sec, db ->
                    vpProgress.value = tr("录音中 {0}/{1} 秒 · 电平 {2} dB：请用平常的音量连续说话", sec, Voiceprint.ENROLL_S, db.toInt())
                }
                vpProgress.value = tr("计算声纹…")
                Voiceprint.enroll(ctx, x)
            }
            vpProgress.value = null
            r.onSuccess { d -> syncVp(); commitAiTune(); L.i("UI 声纹已录入 有效窗=${d.windows} 自洽度=${"%.2f".format(d.consistency)}") }
                .onFailure { L.w("UI 声纹录入失败：${it.message}") }
            withContext(Dispatchers.Main) {
                r.onSuccess { d -> toast(if (d.consistency < 0.6f) tr("声纹已录入，但录音里杂音或别人的声音偏多，建议安静环境重录") else tr("声纹已录入")) }
                    .onFailure { toast(tr("录入失败：{0}", it.message ?: it.javaClass.simpleName)) }
                done(r.isSuccess)
            }
        }
    }
    fun vpCancelEnroll() { vpCancel = true }

    /** 变声中录入：让 shell 从实时链路取声音、在 shell 里算嵌入，取回后保存（旧版注入服务不支持时提示重新开始变声） */
    private fun vpEnrollLive(done: (Boolean) -> Unit) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        vpCancel = false
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                if (!vpEnsureModel()) throw IllegalStateException(tr("声纹模型还没下载"))
                var st = inj.vpEnroll(1, Voiceprint.ENROLL_S) ?: throw IllegalStateException(tr("注入服务版本较旧，不支持变声中录入：请停止变声后重新开始再试"))
                if (st.state == 4 && st.err == 2) throw IllegalStateException(tr("声纹模型还没送到变声进程：请停止变声后重新开始再试"))
                L.i("UI 声纹录入（变声中）开始")
                while (true) {
                    if (vpCancel) { inj.vpEnroll(0); throw IllegalStateException(tr("已取消")) }
                    when (st.state) {
                        1 -> vpProgress.value = tr("录音中 {0}/{1} 秒 · 电平 {2} dB：请用平常的音量连续说话（变声中，走实时链路）", st.sec, Voiceprint.ENROLL_S, st.levelDb.toInt())
                        2 -> vpProgress.value = tr("计算声纹…")
                        3 -> break
                        4 -> throw IllegalStateException(when (st.err) {
                            1 -> tr("变声已停止，录入中断")
                            2 -> tr("声纹模型还没送到变声进程：请停止变声后重新开始再试")
                            3 -> tr("有效语音太少：请离麦克风近一些，用平常的音量连续说话后重录")
                            5 -> tr("已取消")
                            else -> tr("录入失败：{0}", st.detail)
                        })
                        else -> throw IllegalStateException(tr("录入失败：{0}", "state=${st.state}"))
                    }
                    kotlinx.coroutines.delay(300)
                    st = inj.vpEnroll(2) ?: throw IllegalStateException(tr("变声已停止，录入中断"))
                }
                val e = st.emb ?: throw IllegalStateException(tr("声纹维度不对，请重新录入"))
                Voiceprint.saveComputed(ctx, e, st.consistency, st.windows)
            }
            vpProgress.value = null
            r.onSuccess { d -> syncVp(); commitAiTune(); L.i("UI 声纹已录入（变声中）有效窗=${d.windows} 自洽度=${"%.2f".format(d.consistency)}") }
                .onFailure { L.w("UI 声纹录入（变声中）失败：${it.message}") }
            withContext(Dispatchers.Main) {
                r.onSuccess { d -> toast(if (d.consistency < 0.6f) tr("声纹已录入，但录音里杂音或别人的声音偏多，建议安静环境重录") else tr("声纹已录入")) }
                    .onFailure { toast(tr("录入失败：{0}", it.message ?: it.javaClass.simpleName)) }
                done(r.isSuccess)
            }
        }
    }
    /**
     * after-211：声纹门限建议阈值。[refresh] = 变声中向 shell 取当前声纹录入后实测的相似度重新算（IO 线程调）；
     * 算出的建议按声纹录入时间存在 prefs，停止变声后仍显示；重新录入后作废。只建议，不改用户设的阈值
     */
    fun vpSuggestion(refresh: Boolean): VpSuggest.Result? {
        val d = Voiceprint.load(ctx) ?: return null
        if (refresh && _state.value.liveOn && vpOn()) {
            val sims = com.taocrypt.micmask.inject.MicInjector.vpScores()
            val r = sims?.let { VpSuggest.suggest(it) }
            if (r != null) {
                val old = prefs.getFloat("vp_sug_thr", -1f).takeIf { prefs.getLong("vp_sug_t", 0L) == d.time }
                val oldN = prefs.getInt("vp_sug_n", 0)
                // 已有同一声纹的建议时，只有样本更多才覆盖（换了引擎 / shell 重启后重新攒的少量分数不顶掉之前的）
                if (old == null || r.n >= oldN) {
                    prefs.edit().putLong("vp_sug_t", d.time).putFloat("vp_sug_thr", r.thr).putFloat("vp_sug_low", r.low)
                        .putFloat("vp_sug_med", r.median).putInt("vp_sug_n", r.n).putInt("vp_sug_clamp", r.clamp).apply()
                    if (old == null || old != r.thr) L.i("UI 声纹建议阈值 ${"%.2f".format(r.thr)}（实测 ${r.n} 次 P10=${"%.2f".format(r.low)} 中位=${"%.2f".format(r.median)}，当前 ${"%.2f".format(vpThr())}）")
                }
            }
        }
        if (prefs.getLong("vp_sug_t", 0L) != d.time) return null
        val thr = prefs.getFloat("vp_sug_thr", -1f).takeIf { it > 0f } ?: return null
        return VpSuggest.Result(thr, prefs.getFloat("vp_sug_low", 0f), prefs.getFloat("vp_sug_med", 0f), prefs.getInt("vp_sug_n", 0), prefs.getInt("vp_sug_clamp", 0))
    }
    /** 一键采用建议阈值（用户点了才改），推给运行中的引擎 */
    fun vpApplySuggestion(thr: Float) {
        val old = vpThr()
        setVpThr(thr); commitAiTune()
        L.i("UI 声纹 采用建议阈值 ${"%.2f".format(old)} → ${"%.2f".format(vpThr())}")
    }
    /** 删除录入的声纹（并关闭声纹门限） */
    fun vpDelete() {
        Voiceprint.delete(ctx)
        if (vpMode() == 1) saveVpMode(0)
        syncVp(); commitAiTune()
        L.i("UI 已删除声纹")
    }
    // ---- 声纹聚焦（Alkove）：Timbre 学习声纹（约 8 秒），JSON 存私有目录并经 tune 交给 shell
    fun focusModelsReady(): Boolean = AlkoveStore.modelsReady(ctx)
    fun focusPrintTime(): Long? = AlkoveStore.printTime(ctx)
    /** 注册聚焦声纹。变声中不能录（麦克风被注入链路占用） */
    fun focusEnroll(done: (Boolean) -> Unit) {
        if (vpBusy()) return
        if (_state.value.liveOn) { toast(tr("变声中不能录入，先关闭变声")); done(false); return }
        if (!hasMicPermission()) { toast(tr("需要麦克风权限才能录音")); done(false); return }
        vpCancel = false
        vpJob = viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                if (!focusEnsureModels()) throw IllegalStateException(tr("声纹聚焦模型还没下载"))
                vpProgress.value = tr("准备录音…")
                AlkoveStore.enroll(ctx, { vpCancel }) { sec, p, db ->
                    vpProgress.value = tr("录音中 {0} 秒 · 已学习 {1}% · 电平 {2} dB：请用平常的音量连续说话", sec, (p * 100).toInt(), db.toInt())
                }
            }
            vpProgress.value = null
            r.onSuccess { syncVp(); commitAiTune(); L.i("UI 聚焦声纹已注册 接受=${it.accepted} 拒绝=${it.rejected} 录音=${it.seconds}s") }
                .onFailure { L.w("UI 聚焦声纹注册失败：${it.message}") }
            withContext(Dispatchers.Main) {
                r.onSuccess { toast(if (it.rejected > it.accepted) tr("声纹已注册，但录音里杂音或别人的声音偏多，建议安静环境重录") else tr("声纹已注册")) }
                    .onFailure { toast(tr("注册失败：{0}", it.message ?: it.javaClass.simpleName)) }
                done(r.isSuccess)
            }
        }
    }
    /** 删除聚焦声纹（模式不变，之后按就近人声运行） */
    fun focusDelete() {
        AlkoveStore.deletePrint(ctx)
        syncVp(); commitAiTune()
        L.i("UI 已删除聚焦声纹（按就近人声运行）")
    }
    fun aiRms(): Float = prefs.getFloat("ai_rms", 0f)
    fun aiFormant(): Float = prefs.getFloat("ai_formant", 0f)
    /** 共振峰算法（pref ai_formant_algo）：0 = PSOLA（默认）1 = 包络（实验，LiveRvc.FORMANT_ENV） */
    fun aiFormantAlgo(): Int = prefs.getInt("ai_formant_algo", LiveRvc.FORMANT_PSOLA).coerceIn(0, 1)
    fun setAiFormantAlgo(v: Int) {
        val a = v.coerceIn(0, 1)
        prefs.edit().putInt("ai_formant_algo", a).apply(); vcfgTouch()
        com.taocrypt.micmask.inject.MicInjector.tuneFormantAlgo = a; clipEngine?.formantAlgo = a
        L.i("UI 共振峰算法 → ${LiveRvc.formantAlgoLabel(a)}")
        commitAiTune()
    }
    fun aiPhaseLock(): Boolean = prefs.getBoolean("ai_phase_lock", false)
    /**
     * 首句缓冲保护（PR #9，实验，pref ai_first_speech_guard，默认关）：静音期给输出缓冲留够「特征 + 合成」的余量，减少静音后开口第一句被吞；
     * 代价是静音→开口延迟略增（最多约一个块长）。只对骁龙生效（非骁龙界面不显示、shell 不启用）。全局项，不进音色独立配置
     */
    fun aiFirstSpeechGuard(): Boolean = prefs.getBoolean("ai_first_speech_guard", false)
    fun setAiFirstSpeechGuard(on: Boolean) {
        prefs.edit().putBoolean("ai_first_speech_guard", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneFirstSpeechGuard = on
        L.i("UI 首句缓冲保护（实验）→ ${if (on) "开" else "关"}")
        commitAiTune()
    }
    /** 输入/输出降噪（谱门限）：即时生效，不重载 */
    fun aiDnIn(): Boolean = prefs.getBoolean("ai_dn_in", false)
    fun aiDnOut(): Boolean = prefs.getBoolean("ai_dn_out", false)
    fun setAiDnIn(v: Boolean) { prefs.edit().putBoolean("ai_dn_in", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnIn = v; commitAiTune() }
    /** 输入降噪算法：0 = AI 降噪（GTCRN，默认）1 = 轻量（谱门限）；保留原声 %（GTCRN，默认 25）。即时生效 */
    fun aiDnAlgo(): Int = prefs.getInt("ai_dn_algo", 0).coerceIn(0, 1)
    fun aiDnDry(): Int = prefs.getInt("ai_dn_dry", 25).coerceIn(0, 100)
    fun setAiDnAlgo(v: Int) { prefs.edit().putInt("ai_dn_algo", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnAlgo = v; commitAiTune() }
    fun setAiDnDry(v: Int) { prefs.edit().putInt("ai_dn_dry", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnDry = v }
    fun setAiDnOut(v: Boolean) { prefs.edit().putBoolean("ai_dn_out", v).apply(); com.taocrypt.micmask.inject.MicInjector.tuneDnOut = v; commitAiTune() }
    /** 响度跟随 / 共振峰：不重载，松手后 commitAiTune 推给运行中的引擎；相位锁定会重载合成器 */
    fun setAiRms(v: Float) { prefs.edit().putFloat("ai_rms", v).apply(); vcfgTouch(); com.taocrypt.micmask.inject.MicInjector.tuneRms = v; clipEngine?.rmsFollow = v }
    fun setAiFormant(v: Float) { prefs.edit().putFloat("ai_formant", v).apply(); vcfgTouch(); com.taocrypt.micmask.inject.MicInjector.tuneFormant = v; clipEngine?.formant = v }
    fun setAiPhaseLock(v: Boolean) { prefs.edit().putBoolean("ai_phase_lock", v).apply(); vcfgTouch(); com.taocrypt.micmask.inject.MicInjector.tunePl = v; commitAiTune() }
    /** 声码器（pref ai_vocoder = auto / ort / neon16 / npu）→ 0 自动 1 ORT 整图 2 NEON fp16 3 骁龙 NPU */
    fun aiVocoder(): Int = when (prefs.getString("ai_vocoder", "auto")) { "ort" -> 1; "neon16" -> 2; "npu" -> 3; else -> 0 }
    /** HuBERT（内容特征）也交给骁龙 NPU；默认关 */
    fun aiHubNpu(): Boolean = prefs.getBoolean("ai_hubert_npu", false)
    fun setAiHubNpu(on: Boolean) {
        if (on == aiHubNpu()) return
        prefs.edit().putBoolean("ai_hubert_npu", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc()
        L.i("AI HuBERT NPU → $on")
    }
    /** 发给推理引擎的值：声码器 0..3，HuBERT 上 NPU 再加 4，音高用 FCPE（且模型已下载）再加 8（LiveRvc.FCPE_FLAG），
     *  NEON 合并计算（PR #3，实验，默认关）再加 16（LiveRvc.FUSED_NEON_FLAG；PR 原用 8，与 FCPE 冲突，合并时改为 16） */
    fun aiTuneVoc(): Int {
        val vocoder = aiVocoder()
        val fused = aiFusedNeon() && rvcCanUseNeon(vocoder)
        return vocoder or (if (aiHubNpu()) 4 else 0) or (if (aiF0Fcpe() && FcpeStore.ready(ctx)) LiveRvc.FCPE_FLAG else 0) or
            (if (fused) LiveRvc.FUSED_NEON_FLAG else 0)
    }
    fun aiFusedNeon() = prefs.getBoolean("ai_fused_neon", false)
    fun setAiFusedNeon(on: Boolean) {
        prefs.edit().putBoolean("ai_fused_neon", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc()
    }
    // ---- 音高算法（2.1.1-alpha.27）：pref ai_f0 = "rmvpe"（默认）/ "fcpe"
    fun aiF0Fcpe(): Boolean = prefs.getString("ai_f0", "rmvpe") == "fcpe"
    fun fcpeReady(): Boolean = FcpeStore.ready(ctx)
    // ---- MeanVC2 P2 提取声纹（feat/meanvc2）：变声页「更多 → 提取声纹」。全在 App 进程跑，不碰注入进程
    /** 提取得到、还没保存的声纹 */
    class Mv2Extracted(val emb: FloatArray, val voicedMs: Int, val usedMs: Int, val src: String)
    /** 进行中的步骤说明（录音中 / 解码中 / 下载中 / 提取中），null = 空闲 */
    val mvxStage = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** 录音中：已录毫秒数（-1 = 没在录）与电平 */
    val mvxRecMs = kotlinx.coroutines.flow.MutableStateFlow(-1)
    val mvxRecDb = kotlinx.coroutines.flow.MutableStateFlow(-120f)
    val mvxResult = kotlinx.coroutines.flow.MutableStateFlow<Mv2Extracted?>(null)
    /** 给用户看的提示（失败原因 / 太短请重录 / 已保存） */
    val mvxMsg = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    @Volatile private var mvxJob: kotlinx.coroutines.Job? = null
    @Volatile private var mvxStopRec = false
    @Volatile private var mvxCancel = false
    fun mvxBusy() = mvxJob?.isActive == true
    fun mvxEncoderReady() = MeanVc2Store.speakerReady(ctx)
    fun mvxEncoderMb() = MeanVc2Store.speakerSizeMb(ctx)
    /** 首次使用弹窗：用户已勾选「已取得声音本人同意」并确认过许可说明 */
    fun mvxConsented() = prefs.getBoolean("mv2_spk_consent", false)
    private fun mvxLive() = com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveOn
    private fun mvxRepos() = _state.value.repos.filter { it.on }.map { it.url }
    /** 首次使用弹窗显示的编码器实际大小（字节，取自仓库 meanvc2/hashes.json）；回调在主线程，取不到给错误说明 */
    fun mvxSpeakerBytes(done: (Long?, String?) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching { MeanVc2Store.speakerBytes(mvxRepos()) }
            r.exceptionOrNull()?.let { L.w("提取声纹：取编码器大小失败：${it.message}") }
            kotlinx.coroutines.withContext(Dispatchers.Main) { done(r.getOrNull(), r.exceptionOrNull()?.let { it.message ?: it.javaClass.simpleName }) }
        }
    }
    /** 首次使用弹窗确认：记下同意，从已启用仓库下载说话人编码器（已下好则直接可用） */
    fun mvxAcceptAndDownload() {
        prefs.edit().putBoolean("mv2_spk_consent", true).apply()
        L.i("提取声纹：用户已确认编码器许可（CC BY-SA 3.0）并勾选已取得声音本人同意")
        if (mvxEncoderReady() || mvxBusy()) return
        if (noRepoBlock("说话人编码器", com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2_SPEAKER) { mvxAcceptAndDownload() }) return
        mvxCancel = false; mvxMsg.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("说话人编码器"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_MV2)
            try {
                mvxStage.value = tr("准备下载…")
                MeanVc2Store.downloadSpeaker(ctx, mvxRepos()) { p, f ->
                    if (mvxCancel) throw java.util.concurrent.CancellationException(tr("已取消"))
                    mvxStage.value = tr("下载说话人编码器 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, f)
                }
                L.i("提取声纹：说话人编码器已就绪 ${MeanVc2Store.speakerSizeMb(ctx)}MB")
                mvxMsg.value = tr("说话人编码器已下载，可以录音或选择音频了")
            } catch (t: Throwable) {
                if (t is java.util.concurrent.CancellationException) { L.i("提取声纹：编码器下载已取消（已下好的分片保留，下次续传）"); mvxMsg.value = tr("已取消下载，下次会接着下") }
                else { L.e("提取声纹：编码器下载失败", t); mvxMsg.value = tr("失败：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t)
                    com.taocrypt.micmask.repo.DownloadNetHint.failedWithImport(com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2_SPEAKER) }
            } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx); mvxStage.value = null }
        }
    }
    fun mvxDeleteEncoder() {
        if (mvxBusy()) { toast(tr("正在提取音色，完成后再删")); return }
        val mb = MeanVc2Store.speakerSizeMb(ctx)
        MeanVc2Store.deleteSpeaker(ctx)
        L.i("提取声纹：已删除说话人编码器（${mb}MB）")
        toast(tr("已删除说话人编码器（{0} MB）", mb))
    }
    // ---- MeanVC2 实时套装（fbank/asr/gtm/dit/vocos）的下载与删除：原在「设置 → 实验：MeanVC2 测速」，测速删除后挪到「提取音色」页底部
    fun mv2ModelReady() = MeanVc2Store.ready(ctx)
    /** 实时套装里本机缺的文件（判定口径与 ModelStore.locate 一致：存在且 > 1 KB） */
    fun mv2MissingFiles(): List<String> = MeanVc2Stream.FILES.values.filter { f -> java.io.File(MeanVc2Store.dir(ctx), f).let { !(it.isFile && it.length() > 1024) } }
    /** 当前引擎要的基础模型齐不齐；不齐就弹对应弹窗（MeanVC2 套装 / RVC 基础模型）、写日志、liveOn 复位，返回 false */
    private fun engineModelsOk(mv2: Boolean, why: String, start: Boolean = true): Boolean {
        if (mv2) {
            val miss = mv2MissingFiles()
            if (miss.isEmpty()) return true
            L.w("$why：声纹音色，MeanVC2 实时套装缺 ${miss.joinToString()}")
            _state.value = if (start) _state.value.copy(liveOn = false, liveMsg = tr("缺 MeanVC2 实时套装：{0}", miss.joinToString("、")), mv2MissDialog = miss)
                else _state.value.copy(mv2MissDialog = miss)
        } else {
            if (!baseMissing()) return true
            L.w("$why：RVC 音色，缺基础模型 ${baseMissingFiles().joinToString()}")
            _state.value = if (start) _state.value.copy(liveOn = false, liveMsg = tr("缺基础模型：请先添加官方模型仓库并下载任意一个音色"), baseMissDialog = true)
                else _state.value.copy(baseMissDialog = true)
        }
        return false
    }
    fun dismissMv2Miss() { _state.value = _state.value.copy(mv2MissDialog = emptyList()) }
    fun mv2ModelBytes() = MeanVc2Store.sizeBytes(ctx)
    /** 从已启用仓库下载实时套装（已下好则不动）；进度显示在提取页的步骤行，可取消（已下好的分片保留，下次续传） */
    fun mv2ModelDownload() {
        if (MeanVc2Store.ready(ctx) || mvxBusy()) return
        if (noRepoBlock("MeanVC2 模型", com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2) { mv2ModelDownload() }) return
        mvxCancel = false; mvxMsg.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("MeanVC2 模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_MV2)
            try {
                mvxStage.value = tr("准备下载…")
                MeanVc2Store.download(ctx, mvxRepos()) { p, f ->
                    if (mvxCancel) throw java.util.concurrent.CancellationException(tr("已取消"))
                    mvxStage.value = tr("下载 MeanVC2 模型 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, f)
                }
                L.i("MeanVC2 模型：手动下载完成 ${MeanVc2Store.sizeMb(ctx)}MB")
                mvxMsg.value = tr("MeanVC2 模型已下载")
            } catch (t: Throwable) {
                if (t is java.util.concurrent.CancellationException) { L.i("MeanVC2 模型：下载已取消（已下好的分片保留，下次续传）"); mvxMsg.value = tr("已取消下载，下次会接着下") }
                else { L.e("MeanVC2 模型：下载失败", t); mvxMsg.value = tr("失败：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t)
                    com.taocrypt.micmask.repo.DownloadNetHint.failedWithImport(com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2) }
            } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx); mvxStage.value = null }
        }
    }
    /**
     * round5：没有启用的模型仓库就不下载（也不启动下载前台服务），弹「还没有启用模型仓库」提示（打开模型仓库设置 / 打开官网资源下载页（round8）；round9 起不再给「手动导入」按钮）。
     * round6：启用了仓库但里面没有官方仓库（判定与「添加仓库」时同一套 OfficialRepo.isOfficial，见 RepoGate.check）→ 仓库汇总里可能没有基础模型 /
     * MeanVC2 文件，先弹「没有启用官方模型仓库」提示；用户点「仍然下载」后本进程不再拦，并重新执行 [retry]。
     * [kind] = DownloadNetHint.IMPORT_*（0 = 不给手动导入）；[topic] = DownloadNetHint.TOPIC_*（提示里资源下载页的锚点，见 ResourcePage.anchors；kind 非 0 时为 meanvc2-base）。返回 true = 已拦下
     */
    // ---------------------------------------------------------------- 高频补全（变声页 AI「高级 → 实验功能」，只在 MeanVC2 音色时显示，默认关）
    /**
     * 开关 / 引擎改了：更新下发值，变声中立即经 TX_LIVE_TUNE 推给 shell（MeanVc2Live 下一块切换）。精度不推：shell 只有已拷贝的那份 LavaSR，下次开始变声生效
     */
    private fun bwePush() {
        val m = BweSr.liveMode(ctx)
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (m == inj.tuneBwe) return
        inj.tuneBwe = m
        if (_state.value.liveOn) { L.i("UI 高频补全：变声中下发 ${com.taocrypt.micmask.LiveRvc.bweModeLabel(m)}"); Thread { inj.pushTune() }.start() }
    }
    fun bweOn() = BweSr.on(ctx)
    fun bweEngine() = BweSr.engine(ctx).ordinal
    fun bwePrec() = BweSr.prec(ctx).ordinal
    /** 开关弹窗：[sets] 要下载的集合（空 = 模型已齐），[bytes] 实际大小（仓库清单）或估计值（[estimated]），[err] 取不到时的原因 */
    class BweAsk(val sets: List<String>, val bytes: Long?, val estimated: Boolean, val err: String?, val turnOn: Boolean)
    val bweAsk = MutableStateFlow<BweAsk?>(null)
    /** 下载进度说明（null = 没在下） */
    val bweStage = MutableStateFlow<String?>(null)
    val bweGen = androidx.compose.runtime.mutableIntStateOf(0)
    @Volatile private var bweCancel = false

    /** 准备弹窗：取仓库里这几个集合的实际大小，取不到用估计值 */
    private fun bwePrepareAsk(turnOn: Boolean) {
        val sets = BweSr.missingSets(ctx)
        if (sets.isEmpty()) { bweAsk.value = BweAsk(sets, 0L, false, null, turnOn); return }
        bweAsk.value = BweAsk(sets, null, false, null, turnOn)
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching { MeanVc2Store.setsBytes(mvxRepos(), sets) }
            r.exceptionOrNull()?.let { L.w("高频补全：取模型大小失败（${it.message}），弹窗写估计值") }
            val ask = r.getOrNull()?.let { BweAsk(sets, it, false, null, turnOn) }
                ?: BweAsk(sets, sets.sumOf { BweSr.EST_BYTES[it] ?: 0L }, true, r.exceptionOrNull()?.message, turnOn)
            if (bweAsk.value?.sets == sets) bweAsk.value = ask
        }
    }

    fun setBweOn(v: Boolean) {
        if (!v) { BweSr.setOn(ctx, false); bweGen.intValue++; bwePush(); return }
        // 12-20：弹窗只在首次下载模型时显示。所需集合都已下载且下载时校验通过（.ok_<集合>.json 记录的路径 / 大小对得上）就直接打开、不弹窗
        if (BweSr.missingSets(ctx).isEmpty()) { L.i("UI 高频补全：所需模型已下载，直接打开（不弹窗）"); BweSr.setOn(ctx, true); bweGen.intValue++; bwePush(); return }
        bwePrepareAsk(true)
    }
    fun setBweEngine(i: Int) {
        BweSr.setEngine(ctx, BweSr.Engine.entries[i.coerceIn(0, 2)]); bweGen.intValue++; bwePush()
        if (BweSr.on(ctx) && BweSr.missingSets(ctx).isNotEmpty()) bwePrepareAsk(false)
    }
    fun setBwePrec(i: Int) {
        BweSr.setPrec(ctx, BweSr.Prec.entries[i.coerceIn(0, 2)]); bweGen.intValue++
        if (_state.value.liveOn) L.i("UI 高频补全精度：变声中修改，下次开始变声生效（shell 里只有本次拷贝的那份 LavaSR）")
        if (BweSr.on(ctx) && BweSr.missingSets(ctx).isNotEmpty()) bwePrepareAsk(false)
    }
    fun bweAskDismiss() { bweAsk.value = null }
    /** 弹窗确认：模型已齐直接打开；否则下载（成功后打开） */
    fun bweAskConfirm() {
        val ask = bweAsk.value ?: return
        bweAsk.value = null
        if (ask.sets.isEmpty()) { BweSr.setOn(ctx, true); bweGen.intValue++; bwePush(); return }
        if (bweStage.value != null) return
        if (noRepoBlock("高频补全模型", com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2) { bwePrepareAsk(ask.turnOn) }) return
        bweCancel = false
        viewModelScope.launch(Dispatchers.IO) {
            com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("高频补全模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_MV2)
            try {
                bweStage.value = tr("准备下载…")
                MeanVc2Store.downloadSr(ctx, mvxRepos(), ask.sets) { p, f ->
                    if (bweCancel) throw java.util.concurrent.CancellationException(tr("已取消"))
                    bweStage.value = tr("下载高频补全模型 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, f)
                }
                L.i("高频补全：模型下载完成（${ask.sets.joinToString()}）")
                if (ask.turnOn) BweSr.setOn(ctx, true)
                bwePush()
                toast(tr("高频补全模型已下载"))
            } catch (t: Throwable) {
                L.e("高频补全：模型下载失败", t)
                toast(tr("高频补全模型下载失败：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t))
            } finally {
                com.taocrypt.micmask.repo.DownloadService.stop(ctx); bweStage.value = null
                withContext(Dispatchers.Main) { bweGen.intValue++ }
            }
        }
    }
    fun bweCancelDownload() { bweCancel = true }
    fun bweModelBytes() = MeanVc2Store.srBytes(ctx)
    fun bweDelete() { if (bweStage.value != null) return; MeanVc2Store.deleteSr(ctx); BweSr.setOn(ctx, false); bweGen.intValue++; bwePush() }

    private fun noRepoBlock(what: String, kind: Int = 0, topic: Int = com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_GENERIC, retry: () -> Unit = {}): Boolean {
        val st = com.taocrypt.micmask.repo.RepoGate.check(mvxRepos())
        if (!com.taocrypt.micmask.repo.RepoGate.blocks(st, noOfficialAck)) return false
        if (st == com.taocrypt.micmask.repo.RepoGate.State.NONE) {
            L.w("$what：没有启用的模型仓库，不下载，提示去模型仓库设置 / 官网资源下载页")
            com.taocrypt.micmask.repo.DownloadNetHint.noRepo(kind, topic)
        } else {
            L.w("$what：已启用 ${mvxRepos().size} 个仓库但都不是官方仓库（地址不含 Taocrypt/MicMask），可能缺基础模型 / MeanVC2 文件，先提示")
            com.taocrypt.micmask.repo.DownloadNetHint.noOfficial(kind, topic) {
                noOfficialAck = true
                L.i("$what：用户在「没有官方仓库」提示上选择仍然下载（本次运行不再提示）")
                retry()
            }
        }
        return true
    }
    /** round6：本次运行里用户已在「没有官方仓库」提示上点过「仍然下载」 */
    @Volatile private var noOfficialAck = false

    // ---- round5：MeanVC2 手动导入（实时套装 fbank/asr/dit/vocos/gtm、说话人编码器 speaker.int8.onnx；可放在一个 zip 里）
    /** 本次导入的累计：校验通过的文件名、出错说明、因未同意许可跳过的编码器 */
    private class Mv2Batch { val ok = LinkedHashSet<String>(); val errs = ArrayList<String>(); var spkNoConsent = false }

    /** 是 MeanVC2 文件就导入并返回 true（编码器需已同意许可，否则记下跳过）；不是返回 false */
    private fun mv2ImportEntry(name: String, input: java.io.InputStream, b: Mv2Batch, tick: (String, Long) -> Unit = { _, _ -> }): Boolean {
        val spec = Mv2Import.identify(name) ?: return false
        if (spec.name != name.substringAfterLast('/')) L.i("MeanVC2 手动导入：$name 按 ${spec.name} 识别")
        if (spec.speaker && !mvxConsented()) { b.spkNoConsent = true; L.w("MeanVC2 手动导入：还没同意说话人编码器许可，跳过 $name"); return true }
        val r = runCatching { MeanVc2Store.importOne(ctx, spec, input) { n -> tick(spec.name, n) } }
            .getOrElse { MeanVc2Store.Imported(spec, tr("{0} 导入失败：{1}", spec.name, it.message ?: it.javaClass.simpleName)) }
        if (r.err == null) b.ok += spec.name else b.errs += r.err
        return true
    }

    /** 高频补全模型导入的累计：校验通过的、出错说明 */
    private class SrBatch { val ok = LinkedHashSet<Mv2Import.Spec>(); val errs = ArrayList<String>() }

    /**
     * 是高频补全模型（lavasr_v2.fp16.onnx / lavasr_v2.int8.onnx / novasr.onnx）就导入并返回 true，不是返回 false。
     * 和 MeanVC2 文件一样经 MeanVc2Store.importOne 流式写 .part、算 sha256、按 Mv2Import.SR 校验，通过后写 .ok_<集合>.json（同下载完成）。
     */
    private fun srImportEntry(name: String, input: java.io.InputStream, b: SrBatch, tick: (String, Long) -> Unit = { _, _ -> }): Boolean {
        val spec = Mv2Import.identifySr(name) ?: return false
        if (spec.name != name.substringAfterLast('/')) L.i("高频补全手动导入：$name 按 ${spec.name} 识别")
        if (bweStage.value != null) { b.errs += tr("{0}：高频补全模型正在下载，下完或取消后再导入", spec.name); L.w("高频补全手动导入：正在下载，跳过 $name"); return true }
        val r = runCatching { MeanVc2Store.importOne(ctx, spec, input) { n -> tick(spec.name, n) } }
            .getOrElse { MeanVc2Store.Imported(spec, tr("{0} 导入失败：{1}", spec.name, it.message ?: it.javaClass.simpleName)) }
        if (r.err == null) b.ok += spec else b.errs += r.err
        return true
    }

    /** 高频补全导入结束的提示（没有高频补全文件返回 null）；当前不是声纹音色时说明去哪里打开 */
    private fun srBatchMsg(b: SrBatch): String? {
        if (b.ok.isEmpty() && b.errs.isEmpty()) return null
        val parts = ArrayList<String>()
        if (b.ok.isNotEmpty()) {
            val mv2 = runCatching { liveVoiceMv2() }.getOrDefault(false)
            parts += tr("已导入高频补全模型 {0}", b.ok.joinToString("、") { it.label }) +
                (if (mv2) "" else "；" + tr("在声纹音色（MeanVC2）的实验功能里打开高频补全"))
            bweGen.intValue++   // 实验功能里的高频补全条目（模型占用、删除按钮）重算
        }
        if (b.errs.isNotEmpty()) parts += tr("未导入：{0}", b.errs.joinToString("；"))
        L.i("高频补全手动导入：通过 ${b.ok.joinToString { it.name }.ifEmpty { "无" }}；失败 ${b.errs.size} 个")
        return parts.joinToString("；")
    }

    /** 导入结束的提示：通过几个、实时套装还缺哪些、哪个不对 */
    private fun mv2BatchMsg(b: Mv2Batch): String? {
        if (b.ok.isEmpty() && b.errs.isEmpty() && !b.spkNoConsent) return null
        val miss = runCatching { MeanVc2Store.finishImport(ctx, b.ok) }.getOrElse { L.e("MeanVC2 手动导入：整理失败", it); emptyList() }
        val parts = ArrayList<String>()
        val streamOk = b.ok.count { it != Mv2Import.SPEAKER.name }
        if (streamOk > 0) parts += if (miss.isEmpty()) tr("MeanVC2 模型已导入，可以用了") else tr("MeanVC2 模型已导入 {0} 个，还缺 {1}", streamOk, miss.joinToString("、"))
        if (Mv2Import.SPEAKER.name in b.ok) parts += tr("说话人编码器已导入，可以提取音色了")
        if (b.spkNoConsent) parts += tr("说话人编码器没有导入：请先在「提取音色」页同意许可说明后再导入")
        if (b.errs.isNotEmpty()) parts += tr("未导入：{0}", b.errs.joinToString("；"))
        L.i("MeanVC2 手动导入：通过 ${b.ok.joinToString().ifEmpty { "无" }}；失败 ${b.errs.size} 个；实时套装还缺 ${miss.joinToString().ifEmpty { "无" }}")
        return parts.joinToString("；")
    }

    /** 「提取音色」页 / 下载失败提示里的「手动导入」：选文件或 zip（可多选） */
    fun mv2ImportFiles(uris: List<Uri>) {
        if (uris.isEmpty()) return
        if (mvxLive()) { toast(tr("正在实时变声，请先停止变声再导入")); return }
        if (mvxBusy() || mvxPreview.value == 1) { toast(tr("正在处理，请稍候")); return }
        mvxMsg.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            val b = Mv2Batch(); val sb = SrBatch(); var other = 0
            try {
                for (u in uris) {
                    val disp = queryName(u) ?: u.lastPathSegment.orEmpty()
                    mvxStage.value = tr("正在导入 {0}…", disp)
                    val tick = { nm: String, n: Long -> mvxStage.value = tr("正在导入并校验 {0}（{1} MB）…", nm, n shr 20) }
                    if (disp.lowercase().endsWith(".zip")) {
                        ctx.contentResolver.openInputStream(u)!!.use { raw ->
                            java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                while (true) { val e = z.nextEntry ?: break; if (!e.isDirectory && !mv2ImportEntry(e.name, z, b, tick) && !srImportEntry(e.name, z, sb, tick)) other++ }
                            }
                        }
                    } else if (Mv2Import.identify(disp) != null) ctx.contentResolver.openInputStream(u)!!.use { mv2ImportEntry(disp, it, b, tick) }
                    else if (Mv2Import.identifySr(disp) != null) ctx.contentResolver.openInputStream(u)!!.use { srImportEntry(disp, it, sb, tick) }
                    else other++
                }
                val srMsg = withContext(Dispatchers.Main) { srBatchMsg(sb) }
                mvxMsg.value = listOfNotNull(mv2BatchMsg(b), srMsg).joinToString("；").ifEmpty { null } ?: tr("没找到 MeanVC2 模型文件（fbank.onnx、asr.int8.onnx、dit.int8.onnx、vocos.int8.onnx、gtm.onnx、speaker.int8.onnx，或装着它们的 zip）")
            } catch (t: Throwable) {
                L.e("MeanVC2 手动导入失败", t); mvxMsg.value = tr("导入失败：{0}", t.message ?: t.javaClass.simpleName)
            } finally { mvxStage.value = null }
        }
    }
    /** 记下用户同意编码器许可（手动导入前的同一个弹窗） */
    fun mvxConsent() {
        prefs.edit().putBoolean("mv2_spk_consent", true).apply()
        L.i("提取声纹：用户已确认编码器许可（CC BY-SA 3.0）并勾选已取得声音本人同意（手动导入）")
    }

    /** 删实时套装；实时变声中 / 提取或试听生成中不删（引擎正读着这些文件） */
    fun mv2ModelDelete() {
        if (mvxLive()) { toast(tr("正在实时变声，请先停止变声再删除")); return }
        if (mvxBusy() || mvxPreview.value == 1) { toast(tr("正在处理，请稍候")); return }
        val sz = SizeFmt.of(MeanVc2Store.sizeBytes(ctx))
        MeanVc2Store.delete(ctx)
        File(ctx.cacheDir, "meanvc2-bench.wav").delete()  // 已删除的「MeanVC2 测速」留下的转换结果一并清掉
        L.i("MeanVC2 模型：已删除实时套装（$sz）")
        toast(tr("已删除 MeanVC2 模型（{0}）", sz))
    }
    fun mvxCancelJob() { mvxCancel = true; mvxStopRec = true }
    /** 能不能开始提取；不能时返回原因（给用户看） */
    private fun mvxBlocked(): String? = when {
        mvxLive() -> tr("正在实时变声，请先停止变声再提取音色")
        mvxBusy() -> tr("正在处理，请稍候")
        !mvxEncoderReady() -> tr("还没下载说话人编码器")
        else -> null
    }
    /** 录 5–10 秒机身麦（App 进程 AudioRecord，不经注入）后提取 */
    fun mvxRecord() {
        mvxBlocked()?.let { mvxMsg.value = it; return }
        mvxStopRec = false; mvxCancel = false; mvxMsg.value = null; mvxResult.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                mvxStage.value = tr("录音中…"); mvxRecMs.value = 0
                L.i("提取声纹：开始录音（${MeanVc2Speaker.REC_MIN_S}–${MeanVc2Speaker.REC_MAX_S} 秒，16 kHz）")
                val x = MeanVc2Speaker.record({ mvxStopRec }) { ms, db -> mvxRecMs.value = ms; mvxRecDb.value = db }
                mvxRecMs.value = -1
                if (mvxCancel) throw java.util.concurrent.CancellationException()
                L.i("提取声纹：录音结束 ${x.size * 1000 / MeanVc2Speaker.SR}ms")
                mvxProcess(x, tr("录音"))
            } catch (t: Throwable) { mvxFail(t) } finally { mvxRecMs.value = -1; mvxStage.value = null }
        }
    }
    /** 用户最少录满 [MeanVc2Speaker.REC_MIN_S] 秒后可以停 */
    fun mvxStopRecord() { if (mvxRecMs.value >= MeanVc2Speaker.REC_MIN_S * 1000) mvxStopRec = true }
    /** 选音频文件（SAF）：wav 自己解，m4a / mp3 等走 MediaExtractor + MediaCodec，转 16 kHz 单声道后提取 */
    fun mvxPickFile(uri: Uri, srcName: String? = null) {
        mvxBlocked()?.let { mvxMsg.value = it; return }
        mvxStopRec = false; mvxCancel = false; mvxMsg.value = null; mvxResult.value = null
        mvxJob = viewModelScope.launch(Dispatchers.IO) {
            try {
                mvxStage.value = tr("正在读取并解码…")
                // 声纹最多用 20 s 有效语音，长音频只解前 60 s，避免整首歌解进内存
                val d = AudioIo.decodeTo16k(ctx, uri, maxSec = 60)
                L.i("提取声纹：解码 ${d.sourceName} 原采样率 ${d.originRate} → 16k ${d.samples.size * 1000L / MeanVc2Speaker.SR}ms")
                if (mvxCancel) throw java.util.concurrent.CancellationException()
                mvxProcess(d.samples, srcName ?: d.sourceName)
            } catch (t: Throwable) { mvxFail(t) } finally { mvxStage.value = null }
        }
    }
    private fun mvxFail(t: Throwable) {
        if (t is java.util.concurrent.CancellationException) { L.i("提取声纹：已取消"); mvxMsg.value = tr("已取消"); return }
        L.e("提取声纹失败", t)
        mvxMsg.value = tr("失败：{0}", t.message ?: t.javaClass.simpleName)
    }
    /** 16 kHz 单声道 → 裁首尾静音 → 有效语音够 3 s → 加载编码器跑一次 → 立即释放 */
    private fun mvxProcess(x16: FloatArray, src: String) {
        val tr0 = MeanVc2Speaker.trim(x16)
        L.i("提取声纹：裁静音 头 ${tr0.headMs}ms 尾 ${tr0.tailMs}ms，剩 ${tr0.wav.size * 1000L / MeanVc2Speaker.SR}ms，有效语音 ${tr0.voicedMs}ms")
        if (tr0.voicedMs < MeanVc2Speaker.MIN_VOICED_MS) {
            mvxMsg.value = tr("有效语音只有 {0} 秒，至少要 3 秒：请离麦克风近一些，用平常的音量连续说话后重录", "%.1f".format(tr0.voicedMs / 1000f))
            return
        }
        val wav = if (tr0.wav.size > MeanVc2Speaker.SR * MeanVc2Speaker.MAX_INPUT_S) tr0.wav.copyOf(MeanVc2Speaker.SR * MeanVc2Speaker.MAX_INPUT_S) else tr0.wav
        if (mvxLive()) throw IllegalStateException(tr("正在实时变声，请先停止变声再提取音色"))
        val f = MeanVc2Store.speakerFile(ctx) ?: throw IllegalStateException(tr("还没下载说话人编码器"))
        mvxStage.value = tr("加载说话人编码器…")
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        val emb = MeanVc2Speaker.load(f, threads).use { enc ->
            L.i("提取声纹：编码器已加载 ${enc.loadMs}ms（线程 $threads）")
            if (mvxCancel) throw java.util.concurrent.CancellationException()
            mvxStage.value = tr("正在提取音色…")
            val t0 = System.nanoTime()
            enc.embed(wav).also { L.i("提取声纹：编码 ${wav.size * 1000L / MeanVc2Speaker.SR}ms 音频用时 ${(System.nanoTime() - t0) / 1_000_000}ms，模长 ${"%.3f".format(kotlin.math.sqrt(it.sumOf { v -> v.toDouble() * v }))}") }
        }
        L.i("提取声纹：编码器已释放")
        mvxResult.value = Mv2Extracted(emb, tr0.voicedMs, wav.size * 1000 / MeanVc2Speaker.SR, src)
    }
    /** 快捷录音（悬浮窗）交回：提取音色 / 音效包添加到「快捷录音」分组 / 导入本地音频 / 文件变声的待转换文件（round5） */
    private fun onQuickRec(r: QuickRec.Result) {
        val u = Uri.fromFile(r.file)
        L.i("快捷录音：处理 ${r.target} ${r.file.name} ${r.ms}ms 来源 ${if (r.src == 1) "其他 App 的声音" else "麦克风"}")
        when (r.target) {
            QuickRec.TARGET_MV2 -> mvxPickFile(u, tr("悬浮窗录音"))
            QuickRec.TARGET_SFX -> importToGroup(listOf(u), tr("快捷录音"))
            QuickRec.TARGET_LOCAL -> importSounds(listOf(u), fx = false)
            QuickRec.TARGET_FILE -> {
                if (_state.value.busy || _state.value.recording) { _state.value = _state.value.copy(toast = tr("正在处理其他任务，悬浮窗录音没有载入，稍后再试")); return }
                pickAudio(u)
            }
            else -> L.w("快捷录音：未知调用方 ${r.target}")
        }
    }
    fun mvxDiscard() { mvxPreviewStop(); mvxResult.value = null; mvxMsg.value = null; mvxPrevHasBwe.value = false }
    // ---- P3 试听：内置男声前约 6 s + 0.5 s 静音，用刚提取的声纹在 App 进程非实时转换一遍再播放
    /** 试听状态：0 空闲，1 生成中（含下载 MeanVC2 模型），2 播放中 */
    val mvxPreview = kotlinx.coroutines.flow.MutableStateFlow(0)
    @Volatile private var mvxPrevFor: Mv2Extracted? = null
    private fun mvxPrevFile() = File(ctx.cacheDir, "meanvc2-preview.wav")
    /** 高频补全版试听（48 kHz）；高频补全关或没模型时不生成 */
    private fun mvxPrevBweFile() = File(ctx.cacheDir, "meanvc2-preview-bwe48.wav")
    /** 试听对听：true = 播高频补全版，false = 播原版（16 kHz）；只在高频补全版存在时有意义 */
    val mvxPrevBwe = kotlinx.coroutines.flow.MutableStateFlow(true)
    /** 当前试听有高频补全版（可对听） */
    val mvxPrevHasBwe = kotlinx.coroutines.flow.MutableStateFlow(false)
    /** 对听开关：播放中切换就从头播另一版 */
    fun mvxPreviewAb(bweOn: Boolean) {
        if (mvxPrevBwe.value == bweOn) return
        mvxPrevBwe.value = bweOn
        L.i("提取声纹：试听对听 → ${if (bweOn) "高频补全版" else "原版"}")
        if (mvxPreview.value == 2) { VoicePreviewPlayer.stop(); mvxPreview.value = 0; mvxPreviewToggle() }
    }
    fun mvxPreviewStop() {
        VoicePreviewPlayer.stop()
        if (mvxPreview.value == 2) mvxPreview.value = 0
    }
    fun mvxPreviewToggle() {
        when (mvxPreview.value) {
            1 -> return
            2 -> { mvxPreviewStop(); return }
        }
        val r = mvxResult.value ?: return
        if (mvxLive()) { mvxMsg.value = tr("正在实时变声，试听会抢 CPU，请先停止变声"); return }
        if (!MeanVc2Store.ready(ctx) && noRepoBlock("试听（MeanVC2 模型）", com.taocrypt.micmask.repo.DownloadNetHint.IMPORT_MV2) { mvxPreviewToggle() }) return
        if (mvxBusy()) { mvxMsg.value = tr("正在处理，请稍候"); return }
        mvxPreview.value = 1; mvxMsg.value = null
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val f = mvxPrevFile()
                val fb = mvxPrevBweFile()
                val bweFiles = BweSr.offlineFiles(ctx)
                if (mvxPrevFor !== r || !f.isFile || (bweFiles != null) != fb.isFile) {
                    if (!MeanVc2Store.ready(ctx)) {
                        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("MeanVC2 模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_MV2)
                        try {
                            mvxStage.value = tr("准备下载…")
                            MeanVc2Store.download(ctx, mvxRepos()) { p, fl ->
                                mvxStage.value = tr("下载 MeanVC2 模型 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, fl)
                            }
                        } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx); mvxStage.value = null }
                    }
                    mvxStage.value = tr("正在生成试听…")
                    val sr = MeanVc2Stream.SR
                    val src0 = MeanVc2Clip.source(ctx)
                    val src = src0.copyOf(minOf(src0.size, sr * 6)) + FloatArray(sr / 2)
                    val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
                    val t0 = System.nanoTime()
                    val out = java.io.ByteArrayOutputStream(src.size * 2)
                    val y16 = ArrayList<FloatArray>()
                    MeanVc2Stream.load(MeanVc2Store.dir(ctx), threads).use { s ->
                        s.setTarget(r.emb)
                        var i = 0
                        while (i < src.size) {
                            if (mvxLive()) throw IllegalStateException(tr("正在实时变声，试听会抢 CPU，请先停止变声"))
                            val n = minOf(MeanVc2Stream.CHUNK, src.size - i)
                            val y = s.process(src.copyOfRange(i, i + n)); y16 += y
                            for (v in y) { val x = (v.coerceIn(-1f, 1f) * 32767).toInt(); out.write(x and 0xff); out.write((x shr 8) and 0xff) }
                            i += n
                        }
                    }
                    MeanVc2Clip.writeWav(f, out.toByteArray())
                    L.i("提取声纹：试听已生成 ${out.size() / 2 * 1000L / sr}ms，用时 ${(System.nanoTime() - t0) / 1_000_000}ms（$threads 线程）")
                    // 高频补全开：同一段再整段补到 48 kHz，另存一份供对听
                    fb.delete()
                    if (bweFiles != null) {
                        mvxStage.value = tr("正在生成高频补全版…")
                        val t1 = System.nanoTime()
                        val all = FloatArray(y16.sumOf { it.size }).also { a -> var w = 0; for (c in y16) { System.arraycopy(c, 0, a, w, c.size); w += c.size } }
                        val y48 = BweSr.open(bweFiles.lava, bweFiles.nova).use { m -> BweSr.process(all, m) }
                        val b = java.io.ByteArrayOutputStream(y48.size * 2)
                        for (v in y48) { val x = (v.coerceIn(-1f, 1f) * 32767).toInt(); b.write(x and 0xff); b.write((x shr 8) and 0xff) }
                        MeanVc2Clip.writeWav(fb, b.toByteArray(), 48000)
                        L.i("提取声纹：高频补全版试听已生成（$bweFiles）48 kHz ${y48.size * 1000L / 48000}ms，用时 ${(System.nanoTime() - t1) / 1_000_000}ms")
                    }
                    mvxPrevFor = r
                }
                mvxPrevHasBwe.value = fb.isFile
                val play = if (fb.isFile && mvxPrevBwe.value) fb else f
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    if (mvxResult.value !== r) { mvxPreview.value = 0; return@withContext }
                    VoicePreviewPlayer.play(play, onEnd = { mvxPreview.value = 0 }, onError = { e -> mvxPreview.value = 0; mvxMsg.value = tr("试听播放失败：{0}", e) })
                    mvxPreview.value = 2
                }
            } catch (t: Throwable) {
                L.e("提取声纹：试听失败", t)
                mvxPreview.value = 0; mvxMsg.value = tr("试听失败：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t)
            } finally { mvxStage.value = null; if (mvxPreview.value == 1) mvxPreview.value = 0 }
        }
    }
    /** 存成声纹音色 <音色>_mv2.emb（与测试声纹同格式），显示名 = [name]；返回是否成功 */
    fun mvxSave(name: String): Boolean {
        val r = mvxResult.value ?: return false
        val nm = name.trim().take(40)
        if (nm.isEmpty()) { mvxMsg.value = tr("请输入名称"); return false }
        val d = ModelStore.internalDir(ctx).apply { mkdirs() }
        val stamp = java.text.SimpleDateFormat("yyyyMMddHHmmss", java.util.Locale.ROOT).format(java.util.Date())
        var v = "vp$stamp"; var i = 2
        while (ModelStore.isMv2(ctx, v) || ModelStore.voices(ctx).contains(v)) v = "vp${stamp}_${i++}"
        val ok = runCatching {
            writeAtomic(File(d, ModelStore.mv2Emb(v))) { tmp -> tmp.writeText(MeanVc2Speaker.embText(r.emb)) }
            MeanVc2Live.readEmb(File(d, ModelStore.mv2Emb(v)))
        }.onFailure { L.e("提取声纹：保存失败", it); mvxMsg.value = tr("保存失败：{0}", it.message) }.isSuccess
        if (!ok) return false
        ModelStore.setVoiceAlias(ctx, v, nm)
        L.i("提取声纹：已保存声纹音色 $v（显示名「$nm」，有效语音 ${r.voicedMs}ms，来源 ${r.src}）")
        refreshVoices()
        mvxPreviewStop(); mvxResult.value = null
        mvxMsg.value = tr("已保存为音色「{0}」，在变声页的音色列表里选它即可用 MeanVC2 实时变声", nm)
        return true
    }
    val fcpeProgress = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    /** 仓库里拿不到 FCPE 时弹提示：true = 没添加/没启用模型仓库，false = 仓库里没有 FCPE；null = 不弹 */
    val fcpeMiss = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)
    fun dismissFcpeMiss() { fcpeMiss.value = null }
    /** 有没有启用的模型仓库（选 FCPE 时先判断，没有就直接提示去添加，不弹下载框） */
    fun hasRepo(): Boolean = _state.value.repos.any { it.on }
    @Volatile private var fcpeJob: kotlinx.coroutines.Job? = null
    /** 切换音高算法：变声中只换音高会话（不停流）；刚下载的模型先补交给注入进程 */
    fun setAiF0(fcpe: Boolean) {
        val k = if (fcpe) "fcpe" else "rmvpe"
        if (k == prefs.getString("ai_f0", "rmvpe")) return
        prefs.edit().putString("ai_f0", k).apply(); vcfgTouch()
        val v = aiTuneVoc()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = v
        clipEngine?.setVocoder(v)
        L.i("AI 音高算法 → $k${if (fcpe && !FcpeStore.ready(ctx)) "（模型未下载，仍用 RMVPE）" else ""}")
        if (_state.value.liveOn && _state.value.liveMode == 0) Thread {
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (fcpe) inj.sendLiveModels(ctx, ModelStore.liveNames(ctx))?.let { L.w("FCPE 模型交给注入进程失败：$it") }
            inj.pushTune()
        }.start()
    }
    /**
     * 从已添加的模型仓库下载 FCPE 模型（约 15 MB，前台服务保活）；[onDone] 在主线程回调是否成功。
     * 用已获取的仓库清单，里面没有 FCPE 就重新拉一次（清单可能是仓库更新前拿的）；仓库里没有则弹「还缺 FCPE 模型」提示，仍用 RMVPE。
     */
    fun fcpeDownload(onDone: (Boolean) -> Unit) {
        if (fcpeJob?.isActive == true) return
        if (noRepoBlock("FCPE 音高模型", topic = com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_FCPE) { fcpeDownload(onDone) }) { onDone(false); return }
        fcpeJob = viewModelScope.launch(Dispatchers.IO) {
            com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("FCPE 音高模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_FCPE)
            val ok = try {
                fcpeProgress.value = tr("准备下载…")
                val urls = _state.value.repos.filter { it.on }.map { it.url }
                val man = when {
                    urls.isEmpty() -> null
                    repoManifest?.pitch?.any { it.name == FcpeStore.FILE } == true -> repoManifest
                    else -> com.taocrypt.micmask.repo.ModelRepo.fetchAll(urls).also { m ->
                        if (m.errors.isEmpty()) repoManifest = m
                        if (m.pitch.none { it.name == FcpeStore.FILE } && m.errors.isNotEmpty())
                            throw java.io.IOException(tr("部分仓库获取失败：") + m.errors.joinToString("；"))
                    }
                }
                FcpeStore.download(ctx, man) { p ->
                    fcpeProgress.value = tr("下载中 {0}%", (p * 100).toInt()); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, FcpeStore.FILE)
                }
                L.i("FCPE 音高模型已下载"); fcpeProgress.value = null; true
            } catch (t: FcpeStore.Missing) {
                L.w("FCPE 音高模型：${t.message}，仍用 RMVPE")
                fcpeProgress.value = null; fcpeMiss.value = t.noRepo; false
            } catch (t: Throwable) {
                L.e("FCPE 音高模型下载失败", t)
                fcpeProgress.value = tr("下载失败：{0}", t.message ?: t.javaClass.simpleName) + dlNetNote(t); false
            } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            withContext(Dispatchers.Main) { onDone(ok) }
        }
    }
    fun fcpeDelete() {
        if (aiF0Fcpe()) setAiF0(false)
        FcpeStore.delete(ctx); fcpeProgress.value = null
        L.i("FCPE 音高模型已删除")
    }
    // ---- 无声段保护（实时，2.1.1-alpha.27）：pref ai_protect，0..0.5，0.5 = 关；与文件变声的 protect 分开存
    fun aiProtect(): Float = prefs.getFloat("ai_protect", 0.33f).coerceIn(0f, 0.5f)
    /** 不重载模型：拖动时更新字段，松手后 commitAiTune 推给运行中的引擎 */
    fun setAiProtect(v: Float) {
        val n = v.coerceIn(0f, 0.5f)
        prefs.edit().putFloat("ai_protect", n).apply(); vcfgTouch()
        com.taocrypt.micmask.inject.MicInjector.tuneProtect = n
        clipEngine?.protect = n
    }
    /** 改声码器：运行中推给注入进程（会重新加载合成器，停顿 1~3 秒；首次用 NEON 还要拆分模型） */
    fun setAiVocoder(v: Int) {
        val k = when (v) { 1 -> "ort"; 2 -> "neon16"; 3 -> "npu"; else -> "auto" }
        if (k == prefs.getString("ai_vocoder", "auto")) return
        prefs.edit().putString("ai_vocoder", k).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneVoc = aiTuneVoc()
        L.i("AI 声码器 → $k")
    }
    // ---- 骁龙 NPU 组件（QNN，按需从官方 Maven 仓库下载）
    /** null = 本机不是已知骁龙；否则 HTP 架构 */
    fun npuArch(): String? = QnnPack.deviceArch()
    /** 天玑 NPU 声码器（LiteRT，测试中）：不用下载组件，天玑 + Android 12 及以上就显示 */
    fun mtkNpu(): Boolean = runCatching { com.taocrypt.micmask.MtkVocoder.supported }.getOrDefault(false)
    /** 系统权限模式下注入服务就在 App 进程里，才认 App 内部备用目录（Shizuku / ROOT 的 shell 进程读不了） */
    private fun npuDirs(arch: String) = QnnPack.appDirs(ctx, arch, allowInternal = com.taocrypt.micmask.inject.MicInjector.privMode)
    /** 每次现查（外部 / 备用目录被清理软件删掉后界面回到「未下载」） */
    fun npuInstalled(): Boolean = npuArch()?.let { QnnPack.installedDir(npuDirs(it), it) != null } ?: false
    val npuProgress = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    @Volatile private var npuJob: kotlinx.coroutines.Job? = null
    fun npuDownload(onDone: (Boolean) -> Unit) {
        val arch = npuArch() ?: return onDone(false)
        if (npuJob?.isActive == true) return
        npuJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val primary = QnnPack.appDir(ctx, arch)
            val fallback = if (com.taocrypt.micmask.inject.MicInjector.privMode) QnnPack.fallbackDir(ctx.filesDir, arch) else null
            val ok = runCatching {
                val dir = QnnPack.download(primary, arch, fallback = fallback, recreate = { ctx.getExternalFilesDir(null) }, storageState = { android.os.Environment.getExternalStorageState() }) { p ->
                    npuProgress.value = tr("下载中 {0}%（{1} / {2} MB，{3}）", (p.done * 100 / maxOf(1, p.total)).toInt(), p.done shr 20, p.total shr 20, p.mirror)
                }
                // 下载结束后目录被外部删掉（清理软件等）：不算成功
                if (!QnnPack.installed(dir, arch)) throw QnnPack.DirUnavailable(dir, gone = true)
            }.onFailure {
                L.e("NPU 组件下载失败", it)
                npuProgress.value = if (it is QnnPack.DirUnavailable) npuDirMsg(it) else tr("下载失败：{0}", it.message ?: it.javaClass.simpleName) + dlNetNote(it)
            }.isSuccess
            if (ok) { npuProgress.value = null; L.i("NPU 组件已下载（$arch）") }
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) { onDone(ok) }
        }
    }
    private fun npuDirMsg(e: QnnPack.DirUnavailable) =
        if (e.gone) tr("NPU 组件目录在下载过程中被删除：{0}（可能被清理软件删除，请重新下载）", e.dir.path)
        else tr("无法创建 NPU 组件目录：{0}（可能被清理软件删除或无权限，请重启 App 再试）", e.dir.path) +
            (e.why?.let { "\n" + tr("系统原因：{0}", it) } ?: "") +
            (if (!com.taocrypt.micmask.inject.MicInjector.privMode) "\n" + tr("注入进程只能读外部目录 Android/data，不能改存到 App 内部；请重启手机后再下载") else "")
    fun npuCancel() { QnnPack.cancel = true }
    fun npuBusy(): Boolean = npuJob?.isActive == true
    /** 删除 NPU 组件：下载还在跑时先取消并等它结束再删（否则下载线程会往刚删掉的目录里写，报 ENOENT） */
    fun npuDelete() {
        val arch = npuArch() ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val j = npuJob
            if (j?.isActive == true) {
                L.i("NPU 组件：删除前先取消正在进行的下载")
                QnnPack.cancel = true
                j.join()
            }
            val dirs = QnnPack.appDirs(ctx, arch, allowInternal = true)   // 两处都删（备用目录可能是以前系统权限模式下装的）
            val ok = QnnPack.deleteAll(dirs)
            L.i("NPU 组件：已删除 ${dirs.joinToString { it.path }}（成功=$ok）")
            npuProgress.value = null
        }
    }

    /** 本机 CPU 是否支持 NEON fp16 声码器（ARMv8.2 asimdhp） */
    fun neonVocoderSupported(): Boolean = NeonVocoder.fp16Supported()
    fun aiIndex(): Float = prefs.getFloat("ai_index", 0.3f)
    /** 检索比例：不重载模型，松手后推给运行中的引擎 */
    fun setAiIndex(v: Float) {
        prefs.edit().putFloat("ai_index", v).apply(); vcfgTouch()
        com.taocrypt.micmask.inject.MicInjector.tuneIdx = v
        clipEngine?.indexRate = v
    }
    /** 导入 .index 时保留的检索条数上限：1 万（默认）/ 3 万 / 全部（Int.MAX_VALUE，按内存自动限制）；只影响之后的导入 */
    fun indexCap(): Int = IndexConvert.cap(ctx)
    fun setIndexCap(v: Int) {
        val n = if (v in IndexConvert.CAPS) v else IndexConvert.CAP_DEFAULT
        prefs.edit().putInt(IndexConvert.CAP_KEY, n).apply()
        L.i("检索条数上限 → ${if (n == Int.MAX_VALUE) "全部（本机最多约 ${IndexConvert.maxKeepV2()} 条 v2）" else "$n"}，重新导入 .index 后生效")
    }
    fun indexCapMaxV2(): Int = IndexConvert.maxKeepV2()
    /** 当前音色是 MeanVC2 声纹音色（P3：界面据此隐藏只对 RVC 有效的项） */
    fun liveVoiceMv2(): Boolean = ModelStore.currentVoice(ctx)?.let { ModelStore.isMv2(ctx, it) } == true
    /** 当前选的是 RVC 音色（有当前音色且不是 MeanVC2 声纹音色）；「延迟太高？」的「试试 MeanVC2」用 */
    fun liveVoiceIsRvc(): Boolean = ModelStore.currentVoice(ctx)?.let { !ModelStore.isMv2(ctx, it) } == true
    fun voiceHasIndex(): Boolean = ModelStore.currentVoice(ctx)?.let { ModelStore.hasIndex(ctx, it) } == true
    /** AI 实时高级参数；运行中会推给注入进程（档位/线程变了会重载模型，约停顿 1~3 秒） */
    fun setAiTune(tier: Int = _state.value.aiTier, gate: Float = _state.value.aiGate, feat: Int = _state.value.aiFeatTh, syn: Int = _state.value.aiSynTh) {
        val st = _state.value
        if (tier == st.aiTier && gate == st.aiGate && feat == st.aiFeatTh && syn == st.aiSynTh) return
        _state.value = st.copy(aiTier = tier, aiGate = gate, aiFeatTh = feat, aiSynTh = syn)
        prefs.edit().putInt("ai_tier", tier).putFloat("ai_gate", gate).putInt("ai_feat_th", feat).putInt("ai_syn_th", syn).apply()
        syncTune()
        L.i("AI 高级参数：档位=$tier 门限=${gate}dB 线程=$feat/$syn")
    }
    /** 滑杆松手 / 选项点下后推给运行中的引擎 */
    /** round7 R1：800 ms 防抖。连点档位 / 连拖线程滑杆只推最后一次，避免注入进程 1–2 s 内连续重载模型 */
    @Volatile private var tuneJob: kotlinx.coroutines.Job? = null
    fun commitAiTune() {
        if (!(_state.value.liveOn && _state.value.liveMode == 0)) return
        tuneJob?.cancel()
        tuneJob = viewModelScope.launch {
            kotlinx.coroutines.delay(800)
            if (_state.value.liveOn && _state.value.liveMode == 0) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        }
    }
    /** 软件回声消除（WebRTC AEC3）0=关 1=开；默认关。变声中改了即推给 shell（AI / 普通变声都生效） */
    /** 通话时自动重新接管（默认开）：进入通话后迟迟看不到目标应用录音时，撤掉注入让它先开麦再接管 */
    fun callRecycle(): Boolean = prefs.getBoolean("call_recycle", true)
    fun setCallRecycle(on: Boolean) {
        prefs.edit().putBoolean("call_recycle", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneCallRecycle = on
        L.i("UI 通话接管 → ${if (on) "开" else "关"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    fun aecMode(): Int = prefs.getInt("aec_mode", 0)
    fun setAecMode(v: Int) {
        val n = v.coerceIn(0, 1)
        prefs.edit().putInt("aec_mode", n).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneAec = n
        L.i("UI 软件回声消除 → ${if (n != 0) "开" else "关"}")
        if (_state.value.liveOn && _state.value.liveMode == 0) commitAiTune()
        else if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
    }
    /** 输入麦克风 0=自动 1=机身麦 2=耳机麦 3=蓝牙耳机（phone15）；变声中改了即推给 shell（每 1 s 重选时生效） */
    fun aiMic(): Int = prefs.getInt("ai_mic", 0).coerceIn(0, 3)
    fun setAiMic(v: Int) {
        val n = v.coerceIn(0, 3)
        prefs.edit().putInt("ai_mic", n).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneMic = n
        L.i("输入麦克风 → ${listOf("自动", "机身麦", "耳机麦", "蓝牙耳机")[n]}" + if (n == 3) "（已连接的蓝牙耳机麦：${btInputNames().ifEmpty { "无" }}）" else "")
        // round7 N9：注入进程只为传音（接收注入 / 发送取点）在跑时也下发；App 自己录音的传音发送下次开麦生效
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        else Thread { com.taocrypt.micmask.inject.MicInjector.pushTuneIfAlive() }.start()
    }
    /**
     * 2.1.4-alpha.2：按需占用（只在目标应用录音时打开蓝牙通话链路，停录 3 s 后释放，开麦时先用机身麦顶上）。默认关：
     * 按住说话每次都要重新建链，开头 0.5–1.5 s 是机身麦的声音，部分耳机切换时会有提示音 / 媒体声断一下
     */
    fun btLazy(): Boolean = prefs.getBoolean("bt_lazy", false)
    fun setBtLazy(v: Boolean) {
        prefs.edit().putBoolean("bt_lazy", v).apply()
        com.taocrypt.micmask.inject.MicInjector.tuneBtLazy = v
        L.i("按需占用 → ${if (v) "开" else "关"}")
        if (_state.value.liveOn) Thread { com.taocrypt.micmask.inject.MicInjector.pushTune() }.start()
        else Thread { com.taocrypt.micmask.inject.MicInjector.pushTuneIfAlive() }.start()
    }
    /** 2.1.4-alpha.2 B1：选「蓝牙耳机」时的一次性说明（通话模式 → 视频 / 音乐变单声道）是否已看过 */
    fun btMicHintSeen(): Boolean = prefs.getBoolean("bt_mic_hint_seen", false)
    fun setBtMicHintSeen() { prefs.edit().putBoolean("bt_mic_hint_seen", true).apply() }
    /** 当前能看到的蓝牙耳机输入（SCO / LE Audio），给设置页提示用 */
    fun btInputNames(): String = runCatching {
        val am = ctx.getSystemService(android.media.AudioManager::class.java)
        am.getDevices(android.media.AudioManager.GET_DEVICES_INPUTS).filter { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == 26 }
            .joinToString("、") { it.productName.toString().ifBlank { if (it.type == 26) "LE Audio" else "SCO" } }
    }.getOrDefault("")
    fun btConnectGranted(): Boolean = android.os.Build.VERSION.SDK_INT < 31 ||
        ctx.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) == android.content.pm.PackageManager.PERMISSION_GRANTED
    fun aiPin(): Boolean = prefs.getBoolean("ai_pin", true)
    // ---- alpha.31 调度诊断（AI → 高级 → 实验功能）：默认值跟着「实际生效的调度方式」走（自动 = 天玑 PR #3、其余 27 版） ----
    /** 调度方式 0 自动 / 1 27 版调度 / 2 PR #3 调度（[com.taocrypt.micmask.RvcSched]） */
    fun aiSchedMode(): Int = prefs.getInt("ai_sched", com.taocrypt.micmask.RvcSched.AUTO).coerceIn(0, 2)
    /** 实际生效：true = PR #3 调度 */
    fun aiSchedPr3(): Boolean = com.taocrypt.micmask.RvcSched.usePr3(aiSchedMode(), CpuPin.mediaTek)
    /** 把调度诊断几项写进注入参数（调度方式变了，跟着它走默认的 ADPF 也要重算） */
    private fun syncSched() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneSched = com.taocrypt.micmask.RvcSched.pack(aiSchedMode(), aiBacklog(), aiNpuGrey())
        inj.tuneAdpf = aiAdpfTight()
    }
    fun setAiSchedMode(m: Int) {
        if (m == aiSchedMode()) return
        prefs.edit().apply { if (m == com.taocrypt.micmask.RvcSched.AUTO) remove("ai_sched") else putInt("ai_sched", m) }.apply()
        syncSched(); L.i("调度方式 → ${com.taocrypt.micmask.RvcSched.label(m)}（实际 ${com.taocrypt.micmask.RvcSched.pathLabel(aiSchedPr3())}）")
        commitAiTune()
    }
    /** 输入积压处理 0 关 / 1 1.5 块 / 2 3 块（静音优先）；没设过按调度路径默认（PR #3 → 3 块，27 版 → 关） */
    fun aiBacklog(): Int = prefs.getInt("ai_backlog", -1).takeIf { com.taocrypt.micmask.RvcBacklog.valid(it) }
        ?: com.taocrypt.micmask.RvcSched.defaultBacklog(aiSchedPr3())
    fun setAiBacklog(m: Int) {
        if (m == aiBacklog() && prefs.contains("ai_backlog")) return
        prefs.edit().apply { if (m == com.taocrypt.micmask.RvcSched.defaultBacklog(aiSchedPr3())) remove("ai_backlog") else putInt("ai_backlog", m) }.apply()
        syncSched(); L.i("输入积压处理 → ${com.taocrypt.micmask.RvcBacklog.label(m)}")
        commitAiTune()
    }
    /** NPU 过载退 NEON（rt-overload 灰区）：没设过按调度路径默认（PR #3 开，27 版关） */
    fun aiNpuGrey(): Boolean = if (prefs.contains("ai_npu_grey_neon")) prefs.getBoolean("ai_npu_grey_neon", true)
        else com.taocrypt.micmask.RvcSched.defaultNpuGrey(aiSchedPr3())
    fun setAiNpuGrey(on: Boolean) {
        prefs.edit().apply { if (on == com.taocrypt.micmask.RvcSched.defaultNpuGrey(aiSchedPr3())) remove("ai_npu_grey_neon") else putBoolean("ai_npu_grey_neon", on) }.apply()
        syncSched(); L.i("NPU 过载退 NEON → $on")
        commitAiTune()
    }
    /** 实验功能里调度这几项有没有偏离默认（「已自定义」标记用）：调度方式非自动、或积压 / ADPF / NPU 退回存了与默认不同的值、或关了绑大核 */
    fun aiSchedCustom(): Boolean = aiSchedMode() != com.taocrypt.micmask.RvcSched.AUTO ||
        (prefs.contains("ai_backlog") && aiBacklog() != com.taocrypt.micmask.RvcSched.defaultBacklog(aiSchedPr3())) ||
        (prefs.contains("ai_adpf_tight") && aiAdpfTight() != com.taocrypt.micmask.RvcSched.defaultAdpfTight(aiSchedPr3())) ||
        (prefs.contains("ai_npu_grey_neon") && aiNpuGrey() != com.taocrypt.micmask.RvcSched.defaultNpuGrey(aiSchedPr3())) ||
        !aiPin()
    /** ADPF 目标收紧（rt-overload）：开 = 块长 × 60%，关 = 整块（alpha.27 行为）；没设过按调度路径默认（alpha.31：PR #3 开、27 版关）。即时生效，不影响测速配置 */
    fun aiAdpfTight(): Boolean = if (prefs.contains("ai_adpf_tight")) prefs.getBoolean("ai_adpf_tight", true)
        else com.taocrypt.micmask.RvcSched.defaultAdpfTight(aiSchedPr3())
    fun setAiAdpfTight(on: Boolean) {
        if (on == aiAdpfTight() && prefs.contains("ai_adpf_tight")) return
        prefs.edit().apply { if (on == com.taocrypt.micmask.RvcSched.defaultAdpfTight(aiSchedPr3())) remove("ai_adpf_tight") else putBoolean("ai_adpf_tight", on) }.apply()
        com.taocrypt.micmask.inject.MicInjector.tuneAdpf = on
        L.i("ADPF 目标收紧 → $on")
        commitAiTune()
    }
    fun setAiPin(on: Boolean) {
        if (on == aiPin()) return
        prefs.edit().putBoolean("ai_pin", on).apply()
        com.taocrypt.micmask.inject.MicInjector.tunePin = on
        L.i("允许测速比较核心分配 → $on")
        commitAiTune()
    }
    /** 高级页「恢复默认」后自增，界面据此刷新本地开关状态 */
    val aiResetGen = androidx.compose.runtime.mutableIntStateOf(0)
    /**
     * 高级页「恢复默认」（确认框里确认后调用）。全局项照旧恢复；当前音色的音色参数（共振峰+算法、检索、保护、响度、相位锁定、音高算法）
     * 回出厂值并存回当前音色，其他音色的单独配置不动；音高 ai_semis 与增益 ai_gain 不动。
     * [clearAllVoices] = 同时清除所有音色的单独配置；当前音色随即以恢复默认后的值重新建立配置（「已配置」只留当前音色），其他音色下次切换时再按「沿用」重新建立
     */
    fun resetAiTune(clearAllVoices: Boolean = false) {
        // 全局项
        setAiTune(0, LiveRvc.GATE_DB, 3, 4); setAiVocoder(0); setAiHubNpu(false); setAiFusedNeon(false)
        // alpha.31：调度诊断几项回到「自动 + 按平台默认」（清掉键，默认跟着调度路径走）
        prefs.edit().remove("ai_sched").remove("ai_backlog").remove("ai_adpf_tight").remove("ai_npu_grey_neon").apply()
        syncSched()
        // 首句缓冲保护（PR #9，实验）：清掉键 = 关
        prefs.edit().remove("ai_first_speech_guard").apply(); com.taocrypt.micmask.inject.MicInjector.tuneFirstSpeechGuard = false
        setAiPin(true); setAiMic(0); setIndexCap(IndexConvert.CAP_DEFAULT)
        prefs.edit().putBoolean("ai_dn_in", false).putBoolean("ai_dn_out", false).remove("ai_dn_algo").remove("ai_dn_dry").apply()
        com.taocrypt.micmask.inject.MicInjector.tuneDnIn = false; com.taocrypt.micmask.inject.MicInjector.tuneDnOut = false
        com.taocrypt.micmask.inject.MicInjector.tuneDnAlgo = 0; com.taocrypt.micmask.inject.MicInjector.tuneDnDry = 25
        // 高频补全（实验功能里，MeanVC2）：关、引擎与精度回到「自动」；已下载的模型保留。开关 / 引擎经 bwePush 即时下发，精度下次开始变声生效
        BweSr.setOn(ctx, false); BweSr.setEngine(ctx, BweSr.Engine.AUTO); BweSr.setPrec(ctx, BweSr.Prec.AUTO); bweGen.intValue++; bwePush()
        // 当前音色的音色参数（纯逻辑见 VoiceCfg.resetStore）
        val voice = ModelStore.currentVoice(ctx)
        // 总开关关着：只恢复全局这一套音色参数，每音色配置不读不写（不清除、不存回）
        val on = vcfgEnabled()
        val (store, t) = VoiceCfg.resetIf(on, if (on) vcfgAll() else emptyMap(), voice, vcfgCurrent(), clearAllVoices && on)
        if (on) vcfgSaveAll(store)
        vcfgApply(t)
        L.i(if (on) "UI 恢复默认：全局高级参数 + 当前音色「${voice ?: "无"}」音色参数（${t.logLine()}）${if (clearAllVoices) "；已清除所有音色的单独配置，当前音色以默认值重新建立" else "；其他音色不动"}"
            else "UI 恢复默认：全局高级参数 + 音色参数（${t.logLine()}）；音色独立配置关，所有音色共用，已存的每音色配置不动")
        commitAiTune(); aiResetGen.intValue++
    }

    // ---------------------------------------------------------------- 音色独立配置（VoiceCfg）
    /** 全局 ai_* 当前值（属于 vcfg_active 那个音色） */
    fun vcfgCurrent(): VoiceTune = VoiceTune(
        semis = prefs.getFloat("ai_semis", 0f), formant = aiFormant(), formantAlgo = aiFormantAlgo(), index = aiIndex(), protect = aiProtect(),
        rms = aiRms(), gain = prefs.getFloat("ai_gain", 0f), f0 = if (aiF0Fcpe()) "fcpe" else "rmvpe", phaseLock = aiPhaseLock()).sane()
    fun vcfgGet(v: String): VoiceTune? = VoiceCfg.decode(prefs.getString(VoiceCfg.key(v), null))
    fun vcfgHas(v: String): Boolean = prefs.contains(VoiceCfg.key(v))
    /** 音色独立配置总开关（默认关，升级用户也关） */
    fun vcfgEnabled(): Boolean = prefs.getBoolean(VoiceCfg.KEY_ENABLED, VoiceCfg.ENABLED_DEFAULT)
    /**
     * 切换总开关，即时生效。开：当前音色有配置就加载（推给运行中的引擎），没有就以当前全局值为准并存为它的配置；
     * 关：全局保持此刻这套值（即关之前当前音色的设置），之后所有音色共用；已存的每音色配置保留
     */
    fun setVoiceCfgEnabled(on: Boolean) {
        if (on == vcfgEnabled()) return
        if (voiceSwitching) { toast(tr("正在切换音色，稍后再试")); return }
        if (on) {
            val voice = ModelStore.currentVoice(ctx)
            val e = VoiceCfg.enable(vcfgAll(), voice, vcfgCurrent())
            val ed = prefs.edit().putBoolean(VoiceCfg.KEY_ENABLED, true)
            if (e.active != null) ed.putString(VoiceCfg.KEY_ACTIVE, e.active) else ed.remove(VoiceCfg.KEY_ACTIVE)
            if (voice != null && !e.loaded) ed.putString(VoiceCfg.key(voice), VoiceCfg.encode(vcfgCurrent()))
            ed.apply()
            e.apply?.let { vcfgApply(it); vcfgPushLive(); commitAiTune() }
            L.i("音色配置：总开关 → 开，当前音色 ${voice ?: "无"}${if (e.loaded) " 加载该音色已存的配置" else " 暂无配置，以当前设置为准并存为它的配置"}：${vcfgCurrent().logLine()}")
            _state.value = _state.value.copy(voiceCfgOn = true,
                toast = if (e.loaded) tr("已开启音色独立配置，已加载当前音色的配置") else tr("已开启音色独立配置，当前音色以现在的设置建立配置"))
        } else {
            prefs.edit().putBoolean(VoiceCfg.KEY_ENABLED, false).apply()
            L.i("音色配置：总开关 → 关，所有音色共用此刻这套设置（关之前当前音色 ${prefs.getString(VoiceCfg.KEY_ACTIVE, null) ?: "无"} 的值）：${vcfgCurrent().logLine()}；已存的每音色配置保留")
            _state.value = _state.value.copy(voiceCfgOn = false, toast = tr("已关闭音色独立配置，所有音色共用当前这套设置"))
        }
        vcfgRefreshTags()
    }
    private fun vcfgAll(): Map<String, VoiceTune> = prefs.all.keys.mapNotNull { k -> VoiceCfg.voiceOfKey(k)?.let { v -> vcfgGet(v)?.let { v to it } } }.toMap()
    /** 用 [store] 整体替换所有音色配置（多的删、少的补），并刷新「已配置」标签 */
    private fun vcfgSaveAll(store: Map<String, VoiceTune>) {
        val e = prefs.edit()
        prefs.all.keys.filter { k -> VoiceCfg.voiceOfKey(k)?.let { it !in store } == true }.forEach { e.remove(it) }
        for ((v, t) in store) e.putString(VoiceCfg.key(v), VoiceCfg.encode(t))
        e.apply()
        vcfgRefreshTags(store.keys)
    }
    private fun vcfgRefreshTags(keys: Set<String>? = null) {
        val k: Set<String> = if (!vcfgEnabled()) emptySet<String>() else keys ?: prefs.all.keys.mapNotNull { VoiceCfg.voiceOfKey(it) }.toSet()
        if (k != _state.value.voiceCfgs) _state.value = _state.value.copy(voiceCfgs = k)
    }
    /** 改了某项音色参数：当前音色已有单独配置时同步更新它（「清除所有音色的单独配置」后当前音色已立即重建，照常写入） */
    private fun vcfgTouch() {
        // 总开关关着：不写每音色配置（VoiceCfg.touchTarget）
        val v = VoiceCfg.touchTarget(vcfgEnabled(), prefs.getString(VoiceCfg.KEY_ACTIVE, null)) { vcfgHas(it) } ?: return
        prefs.edit().putString(VoiceCfg.key(v), VoiceCfg.encode(vcfgCurrent())).apply()
    }
    /** 把 [t] 写回全局 ai_* 并套到 App 内引擎与注入进程的待发参数（不负责推给运行中的 shell，见调用方） */
    private fun vcfgApply(t: VoiceTune) {
        val x = t.sane()
        prefs.edit().putFloat("ai_semis", x.semis).putFloat("ai_formant", x.formant).putInt("ai_formant_algo", x.formantAlgo)
            .putFloat("ai_index", x.index).putFloat("ai_protect", x.protect).putFloat("ai_rms", x.rms).putFloat("ai_gain", x.gain)
            .putString("ai_f0", x.f0).putBoolean("ai_phase_lock", x.phaseLock).apply()
        val inj = com.taocrypt.micmask.inject.MicInjector
        inj.tuneFormant = x.formant; inj.tuneFormantAlgo = x.formantAlgo; inj.tuneIdx = x.index; inj.tuneProtect = x.protect
        inj.tuneRms = x.rms; inj.tunePl = x.phaseLock; inj.tuneVoc = aiTuneVoc()
        clipEngine?.let { it.formant = x.formant; it.formantAlgo = x.formantAlgo; it.indexRate = x.index; it.protect = x.protect; it.rmsFollow = x.rms; it.setVocoder(aiTuneVoc()) }   // 相位锁定由录播取引擎时比对并重建
        val st = _state.value
        _state.value = st.copy(aiSemis = x.semis, aiGain = x.gain, liveSemis = if (st.liveMode == 0) x.semis else st.liveSemis)
        aiResetGen.intValue++
    }
    /** 运行中（AI 变声）把刚写回的音色参数推给 shell：音高、增益即时；其余经 TX_LIVE_TUNE（相位锁定变了会重载合成器） */
    private fun vcfgPushLive() {
        val st = _state.value
        if (!(st.liveOn && st.liveMode == 0)) return
        val inj = com.taocrypt.micmask.inject.MicInjector
        Thread {
            runCatching {
                inj.setLiveSemis(st.aiSemis); sendFx(st)
                if (aiF0Fcpe() && FcpeStore.ready(ctx)) inj.sendLiveModels(ctx, ModelStore.liveNames(ctx))?.let { L.w("音色配置：FCPE 模型交给注入进程失败：$it") }
                inj.pushTune()
            }.onFailure { L.w("音色配置：推给注入进程失败 ${it.message}") }
        }.start()
    }
    /**
     * 启动 / 音色列表变化时核对：全局值属于哪个音色（vcfg_active）。
     * 升级后首次启动（没有 vcfg_active）：当前音色以当前全局值建立配置，其他音色不预建。
     * 当前音色变了但不是经 setLiveVoice（如当前音色被删、退回到另一个音色）：按切换规则静默处理（不弹提示，只记日志）。
     */
    private fun vcfgEnsure() {
        if (!vcfgEnabled()) { vcfgRefreshTags(); return }   // 总开关关：不读写每音色配置
        val cur = ModelStore.currentVoice(ctx) ?: return
        val active = prefs.getString(VoiceCfg.KEY_ACTIVE, null)
        if (active == null) {
            if (!vcfgHas(cur)) prefs.edit().putString(VoiceCfg.key(cur), VoiceCfg.encode(vcfgCurrent())).apply()
            prefs.edit().putString(VoiceCfg.KEY_ACTIVE, cur).apply()
            L.i("音色配置：首次启用，当前音色 $cur 以当前设置建立单独配置（${vcfgCurrent().logLine()}）")
            vcfgRefreshTags(); return
        }
        if (active == cur) { vcfgRefreshTags(); return }
        val from = active.takeIf { it in ModelStore.voices(ctx) }
        val r = VoiceCfg.switch(vcfgAll(), from, vcfgCurrent(), cur)
        vcfgSaveAll(r.store); vcfgApply(r.apply)
        prefs.edit().putString(VoiceCfg.KEY_ACTIVE, cur).apply()
        L.i("音色配置：当前音色 ${active} → $cur（${if (from == null) "原音色已不在" else "非切换途径"}）${if (r.loaded) "加载该音色配置" else "无单独配置，沿用上一个音色"}：${r.apply.logLine()}")
        vcfgPushLive(); commitAiTune()
    }
    /**
     * 切换音色时：存回旧音色、加载 / 沿用新音色；返回是否加载了新音色自己的配置。调用方负责推给运行中的引擎与 toast。
     * 总开关关着返回 null：全局值不动、每音色配置不读不写（不提示）
     */
    private fun vcfgSwitch(from: String, to: String, hot: Boolean): Boolean? {
        if (!vcfgEnabled()) return null
        val active = prefs.getString(VoiceCfg.KEY_ACTIVE, null) ?: from.takeIf { it.isNotBlank() }
        val r = VoiceCfg.switch(vcfgAll(), active?.takeIf { it in ModelStore.voices(ctx) }, vcfgCurrent(), to)
        vcfgSaveAll(r.store); vcfgApply(r.apply)
        prefs.edit().putString(VoiceCfg.KEY_ACTIVE, to).apply()
        L.i("音色配置：$active → $to ${if (r.loaded) "加载该音色配置" else "无单独配置，沿用上一个音色"}${if (hot) "（变声中，新合成器就绪后推给引擎）" else ""}：${r.apply.logLine()}")
        return r.loaded
    }
    private fun vcfgToast(loaded: Boolean) = if (loaded) tr("已自动加载该音色的配置") else tr("该音色暂无单独配置，已沿用上一个音色的设置")
    /** 导出：当前音色先把全局值存回去再取 */
    private fun vcfgForExport(v: String): VoiceTune? {
        if (!vcfgEnabled()) return null   // 总开关关：不附带（同 VoiceCfg.exportCfg）
        if (!vcfgHas(v)) return null
        return if (v == prefs.getString(VoiceCfg.KEY_ACTIVE, null)) vcfgCurrent() else vcfgGet(v)
    }
    /** 导入完成：导出包带的配置 → 本机没有就存下；本机已有且不同 → 弹框问「覆盖 / 保留本机」 */
    private fun vcfgImportDone() {
        val have = ModelStore.voices(ctx).toSet()
        val ask = ArrayList<String>()
        val on = vcfgEnabled()
        for ((vid, t) in importCfgs) {
            if (vid !in have) continue
            // 总开关关着时全局值不属于任何音色，本机配置只看已存的
            val local = if (on && vid == prefs.getString(VoiceCfg.KEY_ACTIVE, null) && vcfgHas(vid)) vcfgCurrent() else vcfgGet(vid)
            when (VoiceCfg.importAction(local, t, on)) {
                VoiceCfg.Import.SAVE -> { vcfgImportSet(vid, t); L.i("导入：音色 $vid 带单独配置，已存下${if (on) "" else "（音色独立配置关，未应用）"}（${t.logLine()}）") }
                VoiceCfg.Import.SAME -> L.i("导入：音色 $vid 带的配置与本机相同")
                VoiceCfg.Import.ASK -> { importCfgPending[vid] = t; ask += vid }
                VoiceCfg.Import.KEEP -> L.i("导入：音色 $vid 带的配置与本机已存的不同，音色独立配置关，保留本机（不应用）")
            }
        }
        importCfgs.clear()
        if (ask.isNotEmpty()) _state.value = _state.value.copy(vcfgImportAsk = (_state.value.vcfgImportAsk + ask).distinct())
        vcfgRefreshTags()
    }
    private fun vcfgImportSet(vid: String, t: VoiceTune) {
        prefs.edit().putString(VoiceCfg.key(vid), VoiceCfg.encode(t.sane())).apply()
        // 导入的是正在用的音色：全局值也换成导入的配置，并推给运行中的引擎
        // 总开关关着：只存不应用
        if (VoiceCfg.importApplies(vcfgEnabled(), vid, prefs.getString(VoiceCfg.KEY_ACTIVE, null))) { vcfgApply(t); vcfgPushLive(); commitAiTune() }
    }
    /** 导入配置冲突弹框：[overwrite] = 用导入包的配置覆盖本机 */
    fun vcfgImportAnswer(vid: String, overwrite: Boolean) {
        val t = importCfgPending.remove(vid)
        _state.value = _state.value.copy(vcfgImportAsk = _state.value.vcfgImportAsk - vid)
        if (t != null && overwrite) { vcfgImportSet(vid, t); toast(tr("已用导入的配置覆盖「{0}」", voiceLabel(vid))) }
        L.i("导入：音色 $vid 的配置 ${if (overwrite) "用导入包覆盖本机" else "保留本机"}")
        vcfgRefreshTags()
    }
    /** 按模式开始/停止；运行中切到别的模式会先停再按新模式重启 */
    fun startMode(mode: Int) {
        if (com.taocrypt.micmask.link.LinkHub.rxInjecting && !_state.value.liveOn) { _state.value = _state.value.copy(toast = tr("传音接收正在注入，请先在「传音」页关闭接收")); return }
        if (mode == 2 && !com.taocrypt.micmask.inject.MicInjector.liveOn && speakerMode()) { _state.value = _state.value.copy(toast = tr("外放模式下声卡不可用（需要 Shizuku）")); return }
        val st = _state.value
        if (st.liveOn) {
            if (st.liveMode == mode) { toggleLive(); return }
            val needRestart = (mode == 0) != (st.liveMode == 0)
            selectMode(mode)
            // after-211：以前固定等 900 ms 再 toggleLive，注入进程没停完时第二次 toggleLive 会再走「停止」分支 → 变声被关掉。改为等它真停（最多 3 s）
            if (needRestart) { toggleLive(); viewModelScope.launch {
                var w = 0
                while (com.taocrypt.micmask.inject.MicInjector.liveOn && w < 3000) { kotlinx.coroutines.delay(100); w += 100 }
                kotlinx.coroutines.delay(300)
                if (!_state.value.liveOn && !com.taocrypt.micmask.inject.MicInjector.liveOn) toggleLive()
                else L.w("UI 切换模式：注入进程 ${w} ms 内未停完，不再自动重启") } }
            else { com.taocrypt.micmask.inject.MicInjector.setLiveSemis(_state.value.liveSemis); sendFx()
                com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrNull(_state.value.liveMode); LiveService.refresh(ctx) }
            return
        }
        // alpha.32：已记住本机 shell 没有音频路由权限时，同一模式反复点开始不再记「UI 模式 →」，日志只留 toggleLive 的那一行
        if (st.liveMode == mode && (com.taocrypt.micmask.inject.MicInjector.shellRouteBlocked(ctx) || com.taocrypt.micmask.inject.MicInjector.shizukuCompatBlocked(ctx))) { toggleLive(); return }
        selectMode(mode); toggleLive()
    }
    /** 悬浮窗（普通模式）只切换录播用的模式，不启动 */
    fun pickMode(mode: Int) { if (!_state.value.liveOn) selectMode(mode.coerceIn(0, 1)) }
    private fun selectMode(mode: Int) {
        val semis = when (mode) { 0 -> prefs.getFloat("ai_semis", 0f); 1 -> _state.value.pitchSemis; else -> 0f }
        _state.value = _state.value.copy(liveMode = mode, liveAi = mode == 0, liveSemis = semis)
        prefs.edit().putInt("live_mode", mode).apply()
        com.taocrypt.micmask.inject.MicInjector.modeLabel = listOf(tr("AI 变声"), tr("普通变声"), tr("虚拟声卡")).getOrNull(mode)
        L.i("UI 模式 → ${listOf("AI", "普通", "声卡")[mode]} 半音=$semis")
    }

    fun setVoiceTab(t: Int) { _state.value = _state.value.copy(voiceTab = t); prefs.edit().putInt("voice_tab", t).apply() }

    // ------------------------------------------------ 语音包
    private var sfxJob: kotlinx.coroutines.Job? = null
    fun refreshSounds() {
        viewModelScope.launch {
            val l = kotlinx.coroutines.withContext(Dispatchers.IO) { SoundBoard.installBuiltins(ctx); SoundBoard.list(ctx) }
            _state.value = _state.value.copy(sounds = l)
        }
    }
    fun setSfxTab(t: Int) { _state.value = _state.value.copy(sfxTab = t, sfxSel = null); prefs.edit().putInt("sfx_tab", t).apply() }
    fun setGridLayout(v: Boolean) { _state.value = _state.value.copy(gridLayout = v); prefs.edit().putBoolean("grid_layout", v).apply() }
    /** fx=true 导入效果包（只认 .mim3）；false 导入本地音频 */
    fun importSounds(uris: List<Uri>, fx: Boolean = false) {
        if (uris.isEmpty() || _state.value.sfxBusy.isNotEmpty()) return
        val ok0 = if (fx) uris.filter { SoundBoard.isMim3(ctx, it) } else uris
        val skipped = uris.size - ok0.size
        if (ok0.isEmpty()) { importFailed(tr("导入音效包失败"), tr("音效包只支持 .mim3 文件")); return }
        viewModelScope.launch {
            var ok = 0; var fail = ""
            ok0.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在解码 {0}/{1}…", i + 1, ok0.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { if (fx) SoundBoard.importMim3Uri(ctx, u).size else { SoundBoard.importUri(ctx, u, SoundBoard.PACK_LOCAL); 1 } } }
                    .onSuccess { ok += it }.onFailure { L.e("素材导入失败", it); fail = it.message ?: tr("未知错误") }
            }
            if (ok == 0 && fail.isNotEmpty()) { _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx)); importFailed(if (fx) tr("导入音效包失败") else tr("导入本地音频失败"), tr("失败：{0}", fail)); return@launch }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = tr("已导入 {0} 个", ok) + (if (skipped > 0) tr("，跳过 {0} 个非 .mim3", skipped) else "") + if (fail.isNotEmpty()) tr("，失败：{0}", fail) else "")
        }
    }
    /** 页面内试听：走扬声器，不进麦克风；再点同一个停止 */
    fun previewSound(id: String) {
        if (_state.value.sfxPreview == id) { stopPreview(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: return
        stopVoicePreview()
        _state.value = _state.value.copy(sfxPreview = id)
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { SoundPreview.play(s.file, _state.value.sfxGain) { if (_state.value.sfxPreview == id) _state.value = _state.value.copy(sfxPreview = null) } }
                .onFailure { L.e("试听失败", it); _state.value = _state.value.copy(sfxPreview = null, toast = tr("试听失败")) }
        }
    }
    fun stopPreview() { SoundPreview.stop(); if (_state.value.sfxPreview != null) _state.value = _state.value.copy(sfxPreview = null) }
    /**
     * 仓库素材下载。round6：进度（有大小时百分比，否则已下 MB）显示在素材行和「导入音效包」按钮上；走下载前台服务（DownloadService，
     * start / stop 经 FgStopGate 配对，立刻失败也不会在 startForeground 前 stopService）；慢速 / 网络失败弹「下载慢或中断？」音效包版。
     */
    fun downloadRepoSound(r: com.taocrypt.micmask.repo.ModelRepo.RSound) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        _state.value = _state.value.copy(sfxBusy = tr("正在下载 {0}…", r.name), sfxDlId = r.id, sfxDlPct = -1)
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("音效包素材"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_SFX)
        L.i("素材下载开始：${r.id}（${r.size} B）")
        viewModelScope.launch {
            val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                try {
                    runCatching { com.taocrypt.micmask.repo.ModelRepo.downloadSound(ctx, r) { n ->
                        val pct = if (r.size > 0) (n * 100 / r.size).toInt().coerceIn(0, 100) else -1
                        val busy = if (pct >= 0) tr("正在下载 {0} {1}%", r.name, pct) else tr("正在下载 {0}（{1} MB）", r.name, "%.1f".format(n / 1048576f))
                        _state.value = _state.value.copy(sfxBusy = busy, sfxDlPct = pct)
                        com.taocrypt.micmask.repo.DownloadService.progress(ctx, if (pct >= 0) pct / 100f else 0f, r.name)
                    } }
                } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            }
            _state.value = _state.value.copy(sfxBusy = "", sfxDlId = null, sfxDlPct = -1, sounds = SoundBoard.list(ctx),
                toast = res.fold({ L.i("素材下载完成：${r.id}"); tr("已加入音效包：{0}", r.name) },
                    { L.e("素材下载失败 ${r.id}", it); tr("下载失败：{0}", it.message ?: it.javaClass.simpleName) + dlNetNote(it) }))
        }
    }
    /** 自定义分组：多个音频打包成 .mim3（原样不转码），可选同时导入本机 */
    fun buildMim3(group: String, author: String, desc: String, items: List<SoundBoard.PackItem>, alsoImport: Boolean) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        if (group.isBlank()) { _state.value = _state.value.copy(toast = tr("先填分组名")); return }
        if (items.isEmpty()) { _state.value = _state.value.copy(toast = tr("先选音频")); return }
        _state.value = _state.value.copy(sfxBusy = tr("正在打包…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching {
                val path = SoundBoard.buildMim3(ctx, group, author, desc, items)
                var n = 0
                if (alsoImport && android.os.Build.VERSION.SDK_INT >= 29) {
                    val tmp = java.io.File(ctx.cacheDir, "self.mim3")
                    // 直接再读一遍生成的文件导入，保证和别人拿到的一致
                    val uri = ctx.contentResolver.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(android.provider.MediaStore.Downloads._ID),
                        android.provider.MediaStore.Downloads.DISPLAY_NAME + "=?", arrayOf(path.substringAfterLast('/')), android.provider.MediaStore.Downloads.DATE_ADDED + " DESC")
                        ?.use { c -> if (c.moveToFirst()) android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)) else null }
                    if (uri != null) { ctx.contentResolver.openInputStream(uri)!!.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        n = SoundBoard.importMim3(ctx, tmp, group).size; tmp.delete() }
                }
                path to n
            } }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx), toast = r.fold(
                { (p, n) -> tr("已打包到 {0}", p) + if (n > 0) tr("，并导入 {0} 个", n) else "" }, { L.e("mim3 打包失败", it); tr("打包失败：{0}", it.message) }))
        }
    }
    fun packInfo(group: String) = SoundBoard.packInfo(ctx, group)
    fun fxGroups() = SoundBoard.fxGroups(ctx)
    /** 文件变声结果加进音效包分组 */
    fun addFileToGroup(f: File, group: String, name: String) {
        val g = SoundBoard.safe(group.ifBlank { tr("我的音效") })
        if (g == SoundBoard.PACK_LOCAL) { _state.value = _state.value.copy(toast = tr("分组名不能叫「本地」")); return }
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importFile(ctx, f, g, SoundBoard.safe(name.ifBlank { f.nameWithoutExtension }.take(40))) } }
            _state.value = _state.value.copy(sounds = SoundBoard.list(ctx),
                toast = r.fold({ tr("已加入「{0}」", if (g == SoundBoard.PACK_FX) tr("预设音效") else g) }, { L.e("加入音效包失败", it); tr("加入失败：{0}", it.message) }))
        }
    }
    /** 文件变声结果：有 Shizuku 送麦，没有就设为待发送（交给变声页的悬浮球外放） */
    fun sendOrArm(f: File) {
        if (speakerMode()) { armQqPending(f); runCatching { playPendingNow() }; _state.value = _state.value.copy(toast = tr("正在外放")) }
        else sendFileToMic(f, f.nameWithoutExtension)
    }

    /** 把单独的 mp3 等音频直接加进音效包的某个分组（新分组会自动创建） */
    fun importToGroup(uris: List<Uri>, group: String) {
        val g = SoundBoard.safe(group.ifBlank { tr("我的音效") })
        if (uris.isEmpty() || _state.value.sfxBusy.isNotEmpty()) return
        if (g == SoundBoard.PACK_LOCAL) { _state.value = _state.value.copy(toast = tr("分组名不能叫「本地」")); return }
        viewModelScope.launch {
            var ok = 0; var fail = ""
            uris.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在添加 {0}/{1}…", i + 1, uris.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importUri(ctx, u, g) } }
                    .onSuccess { ok++ }.onFailure { fail = it.message ?: tr("解码失败"); L.e("添加音效失败", it) }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = tr("已添加 {0} 个到「{1}」", ok, if (g == SoundBoard.PACK_FX) tr("预设音效") else g) + if (fail.isNotEmpty()) tr("，{0} 个失败：{1}", uris.size - ok, fail) else "")
        }
    }
    /** 把音效包里一个分组导出成 .mim3 */
    fun exportGroup(group: String) {
        if (_state.value.sfxBusy.isNotEmpty()) return
        _state.value = _state.value.copy(sfxBusy = tr("正在导出…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.exportGroup(ctx, group) } }
            _state.value = _state.value.copy(sfxBusy = "", toast = r.fold({ tr("已导出到 {0}", it) }, { L.e("mim3 导出失败", it); tr("导出失败：{0}", it.message) }))
        }
    }
    /** round11 P1-c：清除换源记录（换源全部无效 / 源 7 会被抢占的学习记录） */
    fun clearSwitchRecords() {
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.clearSwitchRecords(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("清除换源记录失败", it); tr("操作失败：{0}", it.message) })
        }
    }
    /** 兜底：退出后仍在变声、停不下来时，结束所有注入进程（含卡死、孤儿的），真麦克风随之还原 */
    fun forceStopInjectors() {
        stopAll()
        _state.value = _state.value.copy(toast = tr("正在结束注入进程…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.forceKillAll(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("停止注入失败", it); tr("操作失败：{0}", it.message) })
        }
    }

    /** 一键还原：把被设成 ignore/deny 的 PLAY_AUDIO 改回 allow，并清掉残留注入进程 */
    fun repairAudio() {
        if (_state.value.sfxBusy.isNotEmpty()) return
        stopAll()
        _state.value = _state.value.copy(toast = tr("正在检查…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.inject.MicInjector.repairAudio(ctx) } }
            _state.value = _state.value.copy(toast = r.getOrElse { L.e("音频还原失败", it); tr("还原失败：{0}", it.message) })
        }
    }
    fun soundInstalled(r: com.taocrypt.micmask.repo.ModelRepo.RSound) = _state.value.sounds.any { it.id == r.id }
    private fun presetId(id: String) = _state.value.sounds.firstOrNull { it.id == id }?.let { SoundBoard.isPreset(it) } == true
    fun sfxSelStart(id: String) {
        if (presetId(id)) { _state.value = _state.value.copy(toast = tr("预设音效不能删除或改名")); return }
        _state.value = _state.value.copy(sfxSel = (_state.value.sfxSel ?: emptySet()) + id)
    }
    fun sfxSelToggle(id: String) {
        if (presetId(id)) { _state.value = _state.value.copy(toast = tr("预设音效不能删除或改名")); return }
        val c = _state.value.sfxSel ?: emptySet(); _state.value = _state.value.copy(sfxSel = if (id in c) c - id else c + id)
    }
    fun sfxSelSet(ids: Set<String>) { _state.value = _state.value.copy(sfxSel = ids.filterNot { presetId(it) }.toSet()) }
    fun sfxRename(id: String) { _state.value = _state.value.copy(sfxRename = id, sfxSel = null) }
    fun sfxRenameDone() { _state.value = _state.value.copy(sfxRename = null) }
    fun sfxSelEnd() { _state.value = _state.value.copy(sfxSel = null) }
    /** 删除多选的素材 */
    fun deleteSelectedSounds() {
        val ids = _state.value.sfxSel ?: return
        val del = _state.value.sounds.filter { it.id in ids && !SoundBoard.isPreset(it) }
        if (del.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (del.any { it.id == _state.value.sfxPreview }) stopPreview()
        del.forEach { SoundBoard.delete(it) }
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已删除 {0} 个", del.size))
        L.i("多选删除素材 ${del.size} 个")
        refreshSounds()
    }
    /** 整组删除 */
    fun deleteGroup(pack: String) {
        val del = _state.value.sounds.filter { it.pack == pack && !SoundBoard.isPreset(it) }
        if (del.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (del.any { it.id == _state.value.sfxPreview }) stopPreview()
        del.forEach { SoundBoard.delete(it) }
        if (pack != SoundBoard.PACK_FX) File(SoundBoard.dir(ctx), pack).takeIf { it.isDirectory }?.deleteRecursively()
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已删除分组（{0} 个）", del.size))
        L.i("删除分组 $pack ${del.size} 个")
        refreshSounds()
    }
    /** round5：音效分组改名（目录、.pack.json、「不在悬浮窗显示」开关一起迁移） */
    fun renameGroup(from: String, to: String): Boolean {
        val playing = _state.value.sfxPlaying; val prev = _state.value.sfxPreview
        if (playing?.startsWith("$from/") == true) stopSound()
        if (prev?.startsWith("$from/") == true) stopPreview()
        val (name, err) = SoundBoard.renameGroup(ctx, from, to)
        if (err != null || name == null) { _state.value = _state.value.copy(toast = err ?: tr("改名失败")); return false }
        if (name != from) {
            val off = SfxGroups.renameOff(_state.value.packsOff, from, name)
            prefs.edit().putString("packsOff", off.joinToString("\n")).apply()
            _state.value = _state.value.copy(packsOff = off, toast = tr("分组已改名为「{0}」", name))
        }
        refreshSounds()
        return true
    }
    /** round5：把多选的音效移到分组 [group]（已有分组或新名字）；预设音效不动，目标同名自动加序号 */
    fun moveSelectedTo(group: String) {
        val ids = _state.value.sfxSel ?: return
        val existing = SoundBoard.fxGroups(ctx)
        val g = if (SfxGroups.dirOf(group) in existing) SfxGroups.dirOf(group) else when (val c = SfxGroups.checkNew(group, existing)) {
            is SfxGroups.Check.Ok -> c.name
            is SfxGroups.Check.Exists -> c.name
            is SfxGroups.Check.Empty -> { _state.value = _state.value.copy(toast = tr("分组名不能为空")); return }
            else -> { _state.value = _state.value.copy(toast = tr("「{0}」是保留名，换一个", group.trim())); return }
        }
        val mv = _state.value.sounds.filter { it.id in ids && !SoundBoard.isPreset(it) && SoundBoard.isFx(it) && it.pack != g }
        if (mv.any { it.id == _state.value.sfxPlaying }) stopSound()
        if (mv.any { it.id == _state.value.sfxPreview }) stopPreview()
        var ok = 0
        mv.forEach { s -> runCatching { SoundBoard.moveTo(ctx, s, g) }.onSuccess { if (it != null) ok++ }.onFailure { L.e("移动音效失败 ${s.id}", it) } }
        L.i("多选移动音效 $ok/${mv.size} 个 → $g")
        _state.value = _state.value.copy(sfxSel = null, toast = tr("已移动 {0} 个到「{1}」", ok, if (g == SoundBoard.PACK_FX) tr("预设音效") else g))
        refreshSounds()
    }
    fun deleteSound(s: SoundBoard.Sound) { if (_state.value.sfxPlaying == s.id) stopSound(); SoundBoard.delete(s); refreshSounds() }
    fun renameSound(s: SoundBoard.Sound, n: String) { if (!SoundBoard.rename(s, n)) _state.value = _state.value.copy(toast = tr("重名或无法改名")); refreshSounds() }
    fun setSfxGain(v: Float) {
        _state.value = _state.value.copy(sfxGain = v); prefs.edit().putFloat("sfx_gain", v).apply()
        // 正在放的那一份即时改音量（以前要下次播放才生效，变声中拖音量没反应）：注入进程里送麦的一份 + 本机外放的一份
        if (_state.value.sfxPlaying != null) {
            // 变声中、耳返关时的「送麦时外放」那一份还要乘调音台音效耳返增益（feat/kx-rack test20），与 setMixAll 一致
            SpeakerSfx.setGain(if (sfxLocalMon) SfxMonitorRule.localGain(v, true, com.taocrypt.micmask.inject.ConsoleMix.SfxMon.gain(_state.value.mix.toFloatArray())) else v)
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (inj.liveOn && !_state.value.sfxViaSpeaker) viewModelScope.launch(Dispatchers.IO) { inj.sfxCtl(2, (v * 1000).toInt()) }
        }
    }
    fun setSfxLoop(v: Boolean) { _state.value = _state.value.copy(sfxLoop = v); prefs.edit().putBoolean("sfx_loop", v).apply() }
    /** 正在放的这一份的进度：[位置, 总长]（采样，16 kHz）；查不到返回 null */
    fun sfxProgress(): IntArray? {
        if (_state.value.sfxPlaying == null) return null
        val inj = com.taocrypt.micmask.inject.MicInjector
        val r = if (!_state.value.sfxViaSpeaker && inj.liveOn) inj.sfxCtl(0) else SpeakerSfx.state()
        return r?.takeIf { it[1] > 0 }
    }
    /** 拖动进度：跳到 [frac]（0..1）。送麦的那一份和「送音时同时外放」的那一份一起跳 */
    fun sfxSeekTo(frac: Float) {
        val id = _state.value.sfxPlaying ?: return
        val inj = com.taocrypt.micmask.inject.MicInjector
        val via = _state.value.sfxViaSpeaker
        viewModelScope.launch(Dispatchers.IO) {
            val loc = SpeakerSfx.state()
            val len = if (!via && inj.liveOn) inj.sfxCtl(0)?.get(1) ?: 0 else loc[1]
            if (len <= 0) return@launch
            val pos = (frac.coerceIn(0f, 1f) * (len - 1)).toInt()
            if (!via && inj.liveOn) inj.sfxCtl(1, pos)
            if (loc[1] > 0) SpeakerSfx.seek(pos)
            L.i("音效跳转：$id → ${pos * 1000L / SoundBoard.SR}ms / ${len * 1000L / SoundBoard.SR}ms（${if (via) "外放" else "送麦"}）")
        }
    }
    /**
     * 等这次播放放完再清掉「正在播放」：按实际播放位置查（拖动进度后也对得上）；
     * 注入服务太旧（不支持查询）时退回以前的按时长估算。
     */
    private suspend fun awaitSfxEnd(id: String, viaInj: Boolean, n: Int) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val q: suspend () -> IntArray? = { kotlinx.coroutines.withContext(Dispatchers.IO) { if (viaInj) inj.sfxCtl(0) else SpeakerSfx.state() } }
        if (viaInj && q() == null) {
            if (!_state.value.sfxLoop) { kotlinx.coroutines.delay(n * 1000L / SoundBoard.SR + 100); if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null) }
            return
        }
        if (_state.value.sfxLoop) return
        kotlinx.coroutines.delay(300)
        while (_state.value.sfxPlaying == id) {
            val r = q()
            if (r == null || r[1] <= 0) { if (_state.value.sfxPlaying == id) _state.value = _state.value.copy(sfxPlaying = null); return }
            kotlinx.coroutines.delay(250)
        }
    }
    /** 2.1.4-alpha.18：音效包、本地音频两页的「送麦时外放」改为同一个开关（以前各存各的）；旧设置任一页开着就算开 */
    private fun sfxMonInit() = prefs.getBoolean("sfx_mon_fx", false) || prefs.getBoolean("sfx_mon_local", false)
    fun setSfxMonitor(fx: Boolean, v: Boolean) {
        _state.value = _state.value.copy(sfxMonFx = v, sfxMonLocal = v)
        prefs.edit().putBoolean("sfx_mon_fx", v).putBoolean("sfx_mon_local", v).apply()
        if (!v && _state.value.sfxPlaying != null && com.taocrypt.micmask.inject.MicInjector.liveOn) SpeakerSfx.stopSfx()
        L.i("UI 送音时同时外放（${if (fx) "音效包" else "本地音频"}页，两页同步）→ $v")
    }
    private fun stopSoundLocal() { sfxJob?.cancel(); sfxJob = null; if (_state.value.sfxPlaying != null) _state.value = _state.value.copy(sfxPlaying = null) }
    fun stopSound() { stopSoundLocal(); com.taocrypt.micmask.inject.MicInjector.stopSfx(); SpeakerSfx.stopSfx() }
    /** 点一下播放（再点同一个停止）。没在变声时自动以声卡模式打开麦克风通道。 */
    /** 悬浮窗长按音效：只从扬声器外放（不进麦克风）；再长按同一个停止 */
    fun playSoundSpeaker(id: String) {
        if (_state.value.sfxPlaying == id) { stopSound(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: SoundBoard.find(ctx, id) ?: return
        sfxJob?.cancel()
        sfxLocalMon = false
        _state.value = _state.value.copy(sfxPlaying = id, sfxViaSpeaker = true, toast = tr("外放：{0}", s.name))
        sfxJob = viewModelScope.launch {
            val n = kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, _state.value.sfxGain, _state.value.sfxLoop) }
            if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
            awaitSfxEnd(id, false, n)
        }
    }

    fun playSound(id: String) {
        if (_state.value.sfxPlaying == id) { stopSound(); return }
        val s = _state.value.sounds.firstOrNull { it.id == id } ?: SoundBoard.find(ctx, id) ?: return
        sfxJob?.cancel()
        sfxLocalMon = false
        _state.value = _state.value.copy(sfxPlaying = id, sfxViaSpeaker = !com.taocrypt.micmask.inject.MicInjector.liveOn && speakerMode())
        sfxJob = viewModelScope.launch {
            val inj = com.taocrypt.micmask.inject.MicInjector
            if (!inj.liveOn && speakerMode()) {
                // 外放模式：直接从扬声器放
                val n = kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, _state.value.sfxGain, _state.value.sfxLoop) }
                if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
                awaitSfxEnd(id, false, n)
                return@launch
            }
            if (!inj.liveOn) {
                if (!_state.value.liveOn) { _state.value = _state.value.copy(toast = tr("未在变声，已自动用声卡模式打开麦克风通道")); selectMode(2); toggleLive() }
                var w = 0
                while (!inj.liveOn && w < 150) { kotlinx.coroutines.delay(100); w++ }
                if (!inj.liveOn) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("麦克风通道没打开，播放失败")); return@launch }
                kotlinx.coroutines.delay(300)
            }
            val n = kotlinx.coroutines.withContext(Dispatchers.IO) { inj.playSfx(s.file, _state.value.sfxGain, _state.value.sfxLoop) }
            if (n <= 0) { _state.value = _state.value.copy(sfxPlaying = null, toast = tr("播放失败")); return@launch }
            // 送音时同时外放：同一份素材在 App 里用媒体流（USAGE_MEDIA，音量跟随媒体音量、走当前输出）再放一份给自己听。
            // test20：变声中本机听音效统一走调音台：耳返开 = 注入进程调音台耳返总线（不再另外外放）；耳返关 + 送麦时外放 = 外放 × 调音台音效耳返增益
            val mon = if (SoundBoard.isFx(s)) _state.value.sfxMonFx else _state.value.sfxMonLocal
            val earMon = _state.value.liveMonitor; val injLive = inj.liveOn
            val mixMon = com.taocrypt.micmask.inject.ConsoleMix.SfxMon.gain(_state.value.mix.toFloatArray())
            sfxLocalMon = SfxMonitorRule.playLocal(mon, earMon, injLive) && injLive
            if (SfxMonitorRule.playLocal(mon, earMon, injLive))
                kotlinx.coroutines.withContext(Dispatchers.IO) { SpeakerSfx.playSfx(s.file, SfxMonitorRule.localGain(_state.value.sfxGain, injLive, mixMon), _state.value.sfxLoop) }
            L.i("送麦 ${s.name}：送麦时外放=${if (mon) "开" else "关"} 耳返=${if (earMon) "开" else "关"} 调音台音效耳返增益=${"%.2f".format(mixMon)} → 本机听音效：${SfxMonitorRule.localPath(mon, earMon, injLive)}")
            awaitSfxEnd(id, true, n)
        }
    }

    fun setLiveFloat(on: Boolean) {
        if (on && !canFloat()) { _state.value = _state.value.copy(toast = tr("请先授予「显示在其他应用上层」权限")); requestFloatPermission(); return }
        prefs.edit().putBoolean("lf_on", on).apply()
        LiveFloatService.toggle(ctx, on)
        _state.value = _state.value.copy(liveFloat = on)
    }
    /** 启动时恢复上次的悬浮窗开关 */
    private fun restoreLiveFloat() {
        if (CrashGuard.safeMode) return   // 安全模式不恢复悬浮窗
        if (prefs.getBoolean("lf_on", false) && !LiveFloatService.running && canFloat()) {
            LiveFloatService.toggle(ctx, true); _state.value = _state.value.copy(liveFloat = true)
            L.i("UI 恢复悬浮窗")
        }
    }
    fun refreshLiveFloat() {
        // test12：kX 总开关打开时缺悬浮窗权限 → 从授权页回来就自动打开悬浮调音台
        if (kmWaitPerm && kxStore.on && canFloat()) kxMixerFollow(true, ask = false)
        else runCatching { ensureKxMixer("回到前台") }
        if (cmWaitPerm && canFloat()) setConsoleFloat(true)
        _state.value = _state.value.copy(liveFloat = LiveFloatService.running, kxMixer = KxMixerService.running)
    }

    fun setLiveMonitor(on: Boolean) {
        _state.value = _state.value.copy(liveMonitor = on)
        prefs.edit().putBoolean("monitor", on).apply()
        com.taocrypt.micmask.inject.MicInjector.monVol = monVolume()
        com.taocrypt.micmask.inject.MicInjector.setMonitor(on)
        L.i("UI 耳返 → $on" + if (on) " 耳返音量=${Math.round(monVolume() * 100)}%" else "")
    }

    /** 耳返音量 0..1（默认 1 = 100%）：持久化在 monitor_vol；不属于任何「恢复默认」 */
    fun monVolume(): Float = prefs.getFloat("monitor_vol", 1f).coerceIn(0f, 1f)
    /** 拖动下发节流（约 100 ms 一次，a16fix 改用 [LatestThrottle]）；松手 [commitMonVolume] 无条件补发最终值 */
    private val monVolSend = LatestThrottle<Float>(100L)
    /** 拖动中：保存并节流下发；松手由 [commitMonVolume] 补发最终值 */
    fun setMonVolume(v: Float) {
        val x = v.coerceIn(0f, 1f)
        prefs.edit().putFloat("monitor_vol", x).apply()
        com.taocrypt.micmask.inject.MicInjector.monVol = x
        monVolSend.offer(x, android.os.SystemClock.elapsedRealtime())?.let { com.taocrypt.micmask.inject.MicInjector.setMonitorVolume(it) }
    }
    /** 松手：最终值一定发出去（不受节流窗口影响），[v] 为 null 时取已保存的值 */
    fun commitMonVolume(v: Float? = null) {
        val x = (v ?: monVolume()).coerceIn(0f, 1f)
        if (v != null) { prefs.edit().putFloat("monitor_vol", x).apply(); com.taocrypt.micmask.inject.MicInjector.monVol = x }
        com.taocrypt.micmask.inject.MicInjector.setMonitorVolume(monVolSend.finish(x, android.os.SystemClock.elapsedRealtime()))
        L.i("UI 耳返音量=${Math.round(x * 100)}%")
    }

    /** 录制预览：录 [sec] 秒变声结果，录完自动在本机回放（需实时变声在运行） */
    private var recJob: kotlinx.coroutines.Job? = null
    /** 按住录制：down=true 开始；松手 down=false 回放；cancel=true 丢弃 */
    fun holdPreview(down: Boolean, cancel: Boolean = false) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (down) {
            if (!inj.liveOn) { _state.value = _state.value.copy(toast = tr("先开始变声，再按住录制预览")); return }
            recJob?.cancel()
            inj.capturePreview(30)
            recJob = viewModelScope.launch {
                var t = 0
                while (t < 30) { _state.value = _state.value.copy(previewPhase = 1, previewLeft = t.coerceAtLeast(1)); kotlinx.coroutines.delay(1000); t++ }
                finishPreview()   // 录满 30 秒自动结束
            }
        } else {
            if (_state.value.previewPhase != 1) return
            recJob?.cancel()
            if (cancel) {
                inj.capturePreview(-1); _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0)
                L.i("UI 预览 取消")
            } else recJob = viewModelScope.launch { finishPreview() }
        }
    }

    /** 松手：等变声尾巴（转换中）→ 回放（播放中，倒计时）→ 空闲 */
    private suspend fun finishPreview() {
        _state.value = _state.value.copy(previewPhase = 2, previewLeft = 0)
        val r = withContext(Dispatchers.IO) { com.taocrypt.micmask.inject.MicInjector.capturePreview(0) }
        val tail = r[0]; val dur = r[1]
        L.i("UI 预览 松手回放 尾巴=${tail}ms 时长=${dur}ms")
        if (dur <= 0) { _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0, toast = tr("太短了，按住多说一会儿")); return }
        if (r.getOrNull(2) == -1) _state.value = _state.value.copy(toast = tr("试听只回放了已收到的部分，可能缺几个字，可以再录一次试试"))
        if (tail > 0) kotlinx.coroutines.delay(tail.toLong() + 150)
        var left = dur
        while (left > 0) {
            _state.value = _state.value.copy(previewPhase = 3, previewLeft = (left + 999) / 1000)
            val step = minOf(left, 1000); kotlinx.coroutines.delay(step.toLong()); left -= step
        }
        _state.value = _state.value.copy(previewPhase = 0, previewLeft = 0)
    }

    fun exportLogs() {
        _state.value = _state.value.copy(logMsg = tr("正在导出…"))
        Thread {
            val m = runCatching { tr("已导出到 ") + L.exportToDownloads(ctx) }.getOrElse { tr("导出失败：{0}", it.message) }
            _state.value = _state.value.copy(logMsg = m)
        }.start()
    }

    /** 性能测试：在本机实测各档合成器，选能稳定跑的最低延迟档，结果记住 */
    fun dismissBenchDialog() { _state.value = _state.value.copy(benchDialog = null) }
    fun baseMissing(): Boolean = ModelStore.locate(ctx, ModelStore.HUBERT) == null || ModelStore.locate(ctx, ModelStore.RMVPE) == null
    /** 用户 12-16 23:59：「还缺基础模型」弹窗写明具体缺哪个——返回缺的文件，如「HuBERT（hubert_dyn8.onnx）」 */
    fun baseMissingFiles(): List<String> = buildList {
        if (ModelStore.locate(ctx, ModelStore.HUBERT) == null) add("HuBERT（${ModelStore.HUBERT}）")
        if (ModelStore.locate(ctx, ModelStore.RMVPE) == null) add("RMVPE（${ModelStore.RMVPE}）")
    }
    fun dismissBaseDialog() { _state.value = _state.value.copy(baseMissDialog = false) }
    /** alpha.10：安卓 13 以下 + Magisk Alpha（刷模块卡开机高发），下载模块提示里加醒目警告 */
    val magiskAlphaRisk = androidx.compose.runtime.mutableStateOf(false)
    fun refreshMagiskAlphaRisk() { Thread { val r = runCatching { com.taocrypt.micmask.inject.MicInjector.magiskAlphaRisk(ctx) }.getOrDefault(false); android.os.Handler(android.os.Looper.getMainLooper()).post { magiskAlphaRisk.value = r } }.start() }
    fun dismissShellNoRoute() { _state.value = _state.value.copy(shellNoRouteAsk = false) }
    /** 2.1.4：模块自救对话框——设置里手动打开（没有自救记录时按当前状态显示） */
    fun showModuleRescue() {
        val r = com.taocrypt.micmask.inject.ModuleRescue.rescue(ctx)
            ?: com.taocrypt.micmask.inject.ModuleRescueInfo.Rescue("", 0L, if (_state.value.moduleMode == "hard") "hard" else "soft", "unknown", "", "")
        _state.value = _state.value.copy(moduleRescue = r)
    }
    /** 关闭自救对话框（「保持关闭」/ 返回）：记为已读，下次启动不再弹这一次 */
    fun dismissModuleRescue() {
        com.taocrypt.micmask.inject.ModuleRescue.markSeen(ctx, _state.value.moduleRescue)
        _state.value = _state.value.copy(moduleRescue = null)
    }
    /** 分项恢复（经 su）：只恢复系统权限 / 只恢复进程内供音 / 全部；重启手机后生效 */
    fun restoreModule(kind: com.taocrypt.micmask.inject.ModuleRescueInfo.Kind) {
        com.taocrypt.micmask.inject.ModuleRescue.markSeen(ctx, _state.value.moduleRescue)
        _state.value = _state.value.copy(moduleRescue = null)
        L.i("UI 模块自救 → 恢复 $kind")
        Thread {
            val (m, out) = com.taocrypt.micmask.inject.ModuleRescue.restore(kind)
            when {
                m != null -> toast(tr("已恢复，重启手机后生效"))
                out.contains("MM_NOMOD") -> toast(tr("没有找到 MicMask 模块目录（可能已被移除）"))
                else -> toast(tr("恢复失败：需要 ROOT 授权。也可以在 Magisk / KernelSU / APatch 里重新启用或重刷模块"))
            }
        }.start()
    }
    fun dismissShizukuCompat() { _state.value = _state.value.copy(shizukuCompatAsk = false) }
    /** 外放回音提示：关闭；[never] = 不再提示 */
    fun echoHintDone(never: Boolean) {
        if (never) { prefs.edit().putBoolean("echo_hint_off", true).apply(); L.i("UI 外放回音提示 → 不再提示") }
        _state.value = _state.value.copy(echoAsk = false)
    }
    /** 现在是不是外放（没接有线 / USB / 蓝牙等耳机类输出） */
    fun speakerOut(): Boolean = runCatching {
        val am = ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager
        com.taocrypt.micmask.inject.EchoPolicy.guessFromConnected(am.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS).map { it.type }) ==
            com.taocrypt.micmask.inject.EchoPolicy.Out.SPEAKER
    }.getOrDefault(false)
    private var monConfirmMs = 0L
    /**
     * 用户点耳返开关：外放时打开先确认（耳返从扬声器放出来会啸叫 / 回音）。App 内弹确认框；
     * 悬浮窗（[fromFloat]）弹 Toast，4 秒内再点一次才打开。关耳返、戴着耳机时直接生效
     */
    fun requestLiveMonitor(on: Boolean, fromFloat: Boolean = false) {
        if (!on || !speakerOut()) { setLiveMonitor(on); return }
        if (!fromFloat) { _state.value = _state.value.copy(monSpeakerAsk = true); return }
        val now = System.currentTimeMillis()
        if (now - monConfirmMs <= 4000L) { monConfirmMs = 0L; L.i("UI 耳返：外放，悬浮窗二次确认打开"); setLiveMonitor(true) }
        else { monConfirmMs = now; toast(tr("外放时开耳返会啸叫、产生回音，建议先戴耳机；4 秒内再点一次确认打开")) }
    }
    fun monSpeakerDone(open: Boolean) {
        _state.value = _state.value.copy(monSpeakerAsk = false)
        L.i("UI 耳返：外放确认 → ${if (open) "仍然打开" else "取消"}")
        if (open) setLiveMonitor(true)
    }
    /**
     * 测速配置口径更新（2026-12：配置身份去掉 App 安装时间、平时绑大核的机型新增「默认绑大核」基线并换口径）后，
     * 注入进程里的旧测速配置都对不上新键、不再使用；音色列表里留着的旧「本音色测速结果」摘要会误导，启动时清掉一次并提示。
     * 旧性能测试（非天玑）的摘要不受影响（它不存测速配置）。
     */
    private fun calEpochCleanup() = runCatching {
        if (prefs.getString("cal_epoch", "") == CAL_EPOCH) return@runCatching
        val lp = ctx.getSharedPreferences("live", 0)
        val stale = lp.all.filter { (k, v) -> k.startsWith("bench_") && (v as? String)?.startsWith("本音色测速结果") == true }.keys
        if (stale.isNotEmpty()) lp.edit().apply { stale.forEach { remove(it) } }.apply()
        prefs.edit().putString("cal_epoch", CAL_EPOCH).apply()
        if (stale.isNotEmpty()) {
            L.i("测速口径更新（$CAL_EPOCH）：旧测速配置不再使用，清除 ${stale.size} 个音色的测速摘要")
            _state.value = _state.value.copy(toast = tr("测速规则已更新，之前的测速配置已失效（现在会和「默认绑大核」一起比较），需要时请重新测速"))
        }
    }.onFailure { L.w("测速口径更新清理失败：${it.message}") }

    fun calibrateVoice(clear: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val st = _state.value
        if (inj.liveOn || st.liveOn || st.liveBenching || threadTune.isActive) return
        if (!LiveRvc.modelPresent(ctx) || baseMissing()) {
            _state.value = st.copy(benchDialog = tr("缺实时变声模型，先在模型页导入"))
            return
        }
        _state.value = st.copy(liveBenching = true, liveMsg = if (clear) tr("正在清除测速配置…") else if (CpuPin.mediaTek && aiSchedPr3()) tr("正在用内置人声测速，中断后 30 分钟内再点「性能测试」可接着测")
            else tr("正在用内置人声测速，中断后 30 分钟内再点「CPU／NEON 实验测速」可接着测"))
        syncTune()
        val ticket = bench.begin()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val names = ModelStore.liveNames(ctx)
                    if (clear) inj.clearCalibration(ctx, names, st.liveSemis) else inj.calibrate(ctx, names, st.liveSemis)
                }.getOrElse { tr("失败：{0}", it.message) }
            }
            L.i("RVC-CAL UI voice=${st.liveVoice} clear=$clear $result")
            val summary = result.lineSequence().take(2).joinToString(" ")
            val fresh = bench.publish(ticket) {
                val current = _state.value
                if (current.liveVoice == st.liveVoice && !result.startsWith("失败")) {
                    val editor = ctx.getSharedPreferences("live", 0).edit()
                    if (clear) editor.remove("bench_${st.liveVoice}") else editor.putString("bench_${st.liveVoice}", summary)
                    editor.apply()
                }
                _state.value = current.copy(liveBenching = false, liveMsg = summary, benchDialog = result,
                    liveBench = if (current.liveVoice == st.liveVoice) summary else current.liveBench)
            }
            if (!fresh) L.i("RVC-CAL UI 结果已过期（期间换了音色或开 / 停了变声），不写入")
            if (bench.finish(ticket) && !fresh) _state.value = _state.value.copy(liveBenching = false)
        }
    }

    /** 2.1.1：性能测试的线程寻优在后台跑（主测速一完成就弹结果），寻优中点开始变声 = 停掉寻优、测完手上这组后自动开始 */
    private val threadTune = BenchThreadTune()

    fun runLiveBench() {
        // 天玑走 PR #3 调度时「性能测试」= 联合测速；改成 27 版调度后回到 alpha.27 的测速
        if (CpuPin.mediaTek && aiSchedPr3()) { calibrateVoice(false); return }
        if (com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveBenching || threadTune.isActive) return
        if (!LiveRvc.modelPresent(ctx)) { _state.value = _state.value.copy(liveBench = tr("缺实时变声模型，先在模型页导入")); return }
        _state.value = _state.value.copy(liveBenching = true, liveMsg = tr("性能测试中，约 1–2 分钟…"))
        val ticket = bench.begin()
        Thread {
            // 用「全自动」测：档位自动、声码器各方式都测，装了 NPU 组件就连 HuBERT 也试 NPU；测完把最快的配置存下来
            // 档位 / 声码器只对这次测速临时指定（liveBench 参数），不改全局 tune 参数
            val inj = com.taocrypt.micmask.inject.MicInjector
            val raw = runCatching { inj.liveBench(ctx, ModelStore.liveNames(ctx), tier = 0, voc = if (npuInstalled()) 4 else 0) }.getOrElse { "失败：${it.message}" }
            val r = raw.substringBefore('§')
            L.i("UI 性能测试结果：$raw")
            val voice = _state.value.liveVoice
            val parts = raw.substringAfter('§', "").split(';').takeIf { it.size >= 2 && !r.startsWith("失败") }
            val kind = parts?.get(0) ?: ""; val hub = parts?.get(1) ?: ""
            // phone15：NPU/NEON 是「试跑出错」才落到 ORT 时，不把 ORT 钉成设置，留「自动」（每次开变声重新测速选最快，出错的那次不影响下次）
            val trialFailed = parts?.getOrNull(2) == "fail" && kind == "ORT"
            // #29：检查归属和写入在同一把锁里；期间换了音色 / 开停了变声就整份丢弃，不改新音色的设置
            val fresh = bench.publish(ticket) {
                if (!r.startsWith("失败")) ctx.getSharedPreferences("live", 0).edit().putString("bench_$voice", r).apply()
                if (parts == null) {
                    _state.value = _state.value.copy(liveBenching = false, liveBench = r, liveMsg = if (r.startsWith("失败")) r else tr("性能测试完成"),
                        benchDialog = if (r.startsWith("失败")) r else listOf(tr("性能测试完成"), r).joinToString("\n\n"))
                } else {
                    val v = when (kind) { "NEON" -> 2; "NPU" -> 3; else -> if (trialFailed) 0 else 1 }
                    if (trialFailed) L.w("UI 性能测试：拆分声码器试跑出错，声码器保持「自动」而不是钉成 ORT 整图")
                    prefs.edit().putString("ai_vocoder", when (v) { 2 -> "neon16"; 3 -> "npu"; 0 -> "auto"; else -> "ort" }).putBoolean("ai_hubert_npu", hub == "1").apply()
                    setAiTune(tier = 0)
                    inj.tuneVoc = aiTuneVoc(); commitAiTune()
                }
            }
            if (!fresh) { benchStale(ticket, "主测速"); return@Thread }
            if (parts == null) { bench.finish(ticket); return@Thread }
            val vocLabel = if (trialFailed) tr("自动（NPU 试跑出错，未固定为 ORT）") else kind
            val hubLabel = if (hub == "1") "NPU" else "CPU"
            // 线程寻优：在已选声码器下试几组「特征/合成」线程，取两段较慢者最小、其次总和最小的一组
            val cores = Runtime.getRuntime().availableProcessors()
            fun ms(x: String, k: String) = Regex("$k (\\d+)ms").find(x)?.groupValues?.get(1)?.toIntOrNull()
            // round10 P1（7 Gen 3）：特征 / 合成是分开单测的，实际两段并行跑。绑大核时两段合计线程不超过大核数（4 大核上 4/4 = 8 线程互相抢核，实测慢 1.7–2 倍）；
            // 不绑或大核不可区分时以核心数为上限。当前设置本身超限（旧版测出的手动 4/4）时不作为候选
            // 大核数与平时「默认绑大核」用的是同一套判定（RvcDefaultPin.legacyBig），避免测出的线程按另一套核心数取上限
            val nBig = if (aiPin()) CpuPin.legacyBigCores(CpuPin.topology()).size else 0
            val thLim = if (nBig >= 2) nBig else cores
            val curF = _state.value.aiFeatTh; val curS = _state.value.aiSynTh
            val curDefault = curF == LiveRvc.FEAT_THREADS && curS == LiveRvc.SYN_THREADS   // 默认 3/4 由 LiveRvc.effThreads 自动串行 / 自适应，不算超限
            val curOk = curDefault || curF + curS <= thLim
            L.i("UI 性能测试：线程候选上限 两段合计 ≤ $thLim（${if (nBig >= 2) "绑大核，大核 $nBig 个" else "核心 $cores"}）；当前 $curF/$curS${if (curOk) "" else " 超限，不保留"}")
            val cands = BenchThreadTune.candidates(thLim, curF, curS)
            if (cands.isEmpty() || !threadTune.begin()) {
                // 没有可试的线程组：直接出结果（与以前一样）
                val applied = tr("已自动采用：档位自动 · 声码器 {0} · HuBERT {1} · 线程 {2}/{3}", vocLabel, hubLabel, curF, curS)
                L.i("UI 性能测试：$applied（无线程候选）")
                _state.value = _state.value.copy(liveBenching = false, liveBench = r, liveMsg = applied, benchDialog = listOf(applied, r).joinToString("\n\n"))
                bench.finish(ticket)
                return@Thread
            }
            // 主测速完成：立刻弹结果，线程寻优在后台继续（以前要等最多 9 组线程都测完才弹，用户反馈「测完半天才弹」）
            val head = tr("已自动采用：档位自动 · 声码器 {0} · HuBERT {1}", vocLabel, hubLabel)
            val tuningNote = tr("正在后台试 {0} 组线程，完成后自动采用最快的一组并提示；可以先关掉这个窗口。期间点「开始」会先结束寻优再开始变声", cands.size)
            val shown = listOf(head, tuningNote, r).joinToString("\n\n")
            _state.value = _state.value.copy(liveBenching = false, benchTuning = true, liveBench = r, liveMsg = tr("性能测试：试线程…"), benchDialog = shown)
            L.i("UI 性能测试：$head；后台线程寻优 ${cands.size} 组")
            var best = Triple(curF, curS, 0 to 0)
            var applied = ""
            var pending = false
            try {
                // 基线 = 当前设置在平时的跑法（ai_pin 开时绑大核；默认 3/4 在大核少时按 alpha.27 规则串行，摘要里带「· 串行」）。
                // 每块耗时：并行取两段较慢者，串行取两段之和（RvcDefaultPin.benchCost），以前一律按并行算会把串行基线算得过快
                val curSerial = r.contains("· 串行")
                best = Triple(curF, curS, if (curOk) (ms(r, "特征") ?: 9999) to (ms(r, "合成") ?: 9999) else 99999 to 99999)
                var bestCost = if (curOk) RvcDefaultPin.benchCost(best.third.first, best.third.second, curSerial) else 99999
                L.i("UI 性能测试：基线 $curF/$curS${if (curSerial) " 串行" else " 并行"}${if (nBig >= 2) " 绑大核" else ""} 每块 ${bestCost}ms")
                val tier = _state.value.aiTier; val voc = inj.tuneVoc
                var stopped = false
                for ((f, s) in cands) {
                    if (threadTune.shouldStop()) { stopped = true; break }
                    _state.value = _state.value.copy(liveMsg = tr("性能测试：试线程 {0}/{1}…", f, s))
                    // 线程只对这次测速生效：寻优中途开始变声 / 改设置都不会带着试验线程跑
                    val x = runCatching { inj.liveBench(ctx, ModelStore.liveNames(ctx), tier = tier, voc = voc, feat = f, syn = s) }.getOrDefault("失败").substringBefore('§')
                    val a = ms(x, "特征") ?: continue; val b = ms(x, "合成") ?: continue
                    val cost = RvcDefaultPin.benchCost(a, b, x.contains("· 串行"))
                    L.i("UI 线程 $f/$s：特征 ${a}ms 合成 ${b}ms 每块 ${cost}ms${if (x.contains("· 串行")) "（串行）" else ""}")
                    val (pa, pb) = best.third
                    if (RvcDefaultPin.benchBetter(cost, a + b, bestCost, pa + pb)) { best = Triple(f, s, a to b); bestCost = cost }
                }
                if (stopped || threadTune.shouldStop()) L.i("UI 性能测试：线程寻优被中断（开始变声或界面关闭），按已测的最快一组采用")
                val fresh2 = bench.publish(ticket) {
                    val nowF = _state.value.aiFeatTh; val nowS = _state.value.aiSynTh
                    if (BenchThreadTune.userChanged(curF, curS, nowF, nowS)) {
                        // 寻优期间用户手动改了线程：尊重用户，不覆盖
                        applied = tr("线程寻优期间你手动改了线程，保留你的设置 {0}/{1}", nowF, nowS)
                    } else {
                        setAiTune(feat = best.first, syn = best.second)
                        prefs.edit().putInt("ai_feat_th", best.first).putInt("ai_syn_th", best.second).apply()
                        syncTune(); commitAiTune()
                        applied = tr("已自动采用：档位自动 · 声码器 {0} · HuBERT {1} · 线程 {2}/{3}", vocLabel, hubLabel, best.first, best.second)
                    }
                }
                if (!fresh2) applied = tr("线程寻优期间换了音色或开 / 停了变声，结果没有采用")
                L.i("UI 性能测试：$applied")
            } catch (t: Throwable) {
                L.w("UI 性能测试：线程寻优出错：${t.message}")
                syncTune()
                applied = tr("线程寻优出错，线程保持 {0}/{1}", _state.value.aiFeatTh, _state.value.aiSynTh)
            } finally {
                pending = threadTune.finish()
            }
            val done = tr("线程寻优完成：{0}", applied)
            val cur = _state.value
            // 结果窗口还开着就原地更新，关掉了就用提示条告诉用户；不再二次弹窗
            val dialogOpen = cur.benchDialog == shown
            _state.value = cur.copy(benchTuning = false, liveMsg = if (pending) cur.liveMsg else applied,
                benchDialog = if (dialogOpen) listOf(applied, r).joinToString("\n\n") else cur.benchDialog,
                toast = if (dialogOpen) cur.toast else done)
            bench.finish(ticket)
            if (pending) viewModelScope.launch(Dispatchers.Main) {
                // 寻优中点过「开始」：现在补上（期间已经由别的入口开始了就不再切换，免得变成「停止」）
                if (!_state.value.liveOn && !com.taocrypt.micmask.inject.MicInjector.liveOn) { L.i("UI 线程寻优已结束，补上刚才的「开始变声」"); toggleLive() }
            }
        }.start()
    }

    /** 测速结果过期（期间换了音色或开 / 停了变声）：丢弃，只清自己的忙态 */
    private fun benchStale(ticket: BenchOwnership.Ticket, stage: String) {
        L.i("UI 性能测试：$stage 结果已过期（期间换了音色或开 / 停了变声），丢弃")
        if (bench.finish(ticket)) _state.value = _state.value.copy(liveBenching = false, benchTuning = false)
    }

    // ---------------------------------------------------------------- v2 模型仓库 / 音色管理
    private var repoManifest: com.taocrypt.micmask.repo.ModelRepo.Manifest? = null

    // ---- 本地音色排序：置顶的在前（按置顶先后），其余按拖动后的顺序，新下载的排最后 ----
    private fun packsOff(): Set<String> = prefs.getString("packsOff", "")!!.split('\n').filter { it.isNotEmpty() }.toSet()
    fun togglePack(pack: String, on: Boolean) {
        val s = _state.value.packsOff.toMutableSet(); if (on) s.remove(pack) else s.add(pack)
        prefs.edit().putString("packsOff", s.joinToString("\n")).apply()
        _state.value = _state.value.copy(packsOff = s)
        L.i("UI 音效包 $pack ${if (on) "开启" else "关闭"}")
    }
    private fun voicePins(): Set<String> = prefs.getString("voicePins", "")!!.split('\n').filter { it.isNotEmpty() }.toCollection(LinkedHashSet())
    private fun orderVoices(all: List<String>): List<String> {
        val ord = prefs.getString("voiceOrder", "")!!.split('\n').filter { it.isNotEmpty() }
        val pins = voicePins()
        val idx = { v: String -> ord.indexOf(v).let { if (it < 0) Int.MAX_VALUE else it } }
        return all.sortedWith(compareBy<String>({ if (it in pins) 0 else 1 }, { if (it in pins) pins.indexOf(it) else idx(it) }))
    }
    private fun saveVoiceOrder(l: List<String>, pins: Set<String>) {
        prefs.edit().putString("voiceOrder", l.joinToString("\n")).putString("voicePins", pins.joinToString("\n")).apply()
        _state.value = _state.value.copy(liveVoices = orderVoices(l), voicePins = pins)
    }
    fun togglePinVoice(v: String) {
        val p = LinkedHashSet(_state.value.voicePins); if (!p.remove(v)) p.add(v)
        saveVoiceOrder(_state.value.liveVoices, p)
    }
    /** 拖动排序：只在同一组内移动（置顶组 / 普通组），跨组以置顶状态为准 */
    fun moveVoice(from: Int, to: Int) {
        val l = _state.value.liveVoices.toMutableList()
        if (from !in l.indices || to !in l.indices || from == to) return
        val v = l.removeAt(from); l.add(to, v)
        val pins = _state.value.voicePins
        // 置顶组的顺序 = 拖完后它们在列表里的顺序
        saveVoiceOrder(l, l.filter { it in pins }.toCollection(LinkedHashSet()))
    }

    fun setRepoTab(t: String) { _state.value = _state.value.copy(repoTab = t) }
    fun setRepoQuery(q: String) { _state.value = _state.value.copy(repoQuery = q) }
    fun setRepoFilter(u: String) { _state.value = _state.value.copy(repoFilter = u) }
    fun setRepoUrl(v: String) = setRepos(listOf(RepoEntry(v.trim())))
    /** 保存仓库列表（去空、按地址去重）；旧键 repoUrl 同步为第一个启用的，降级到旧版本也能用 */
    fun setRepos(list: List<RepoEntry>, refresh: Boolean = false) {
        val l = list.map { it.copy(url = it.url.trim(), name = it.name.trim()) }.filter { it.url.isNotEmpty() }.distinctBy { it.url }
        val arr = org.json.JSONArray(); l.forEach { arr.put(org.json.JSONObject().put("url", it.url).put("name", it.name).put("on", it.on)) }
        val first = l.firstOrNull { it.on }?.url.orEmpty()
        prefs.edit().putString("repos", arr.toString()).putString("repoUrl", first).apply()
        _state.value = _state.value.copy(repos = l, repoUrl = first)
        if (refresh) refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.FORCE)
    }
    /** 新增或修改（old 为原地址，null 表示新增） */
    fun saveRepo(old: String?, url: String, name: String) {
        val e = RepoEntry(url.trim(), name.trim(), true); val l = _state.value.repos
        setRepos(if (old == null) l + e else l.map { if (it.url == old) e.copy(on = it.on) else it }, refresh = true)
    }
    /** after-211：添加 / 修改仓库前检查清单；同一清单已在列表里也算错误 */
    suspend fun checkRepo(old: String?, url: String): com.taocrypt.micmask.repo.ModelRepo.Check {
        val R = com.taocrypt.micmask.repo.ModelRepo
        val mu = R.manifestUrl(url)
        _state.value.repos.firstOrNull { it.url != old && R.manifestUrl(it.url) == mu && mu.isNotEmpty() }?.let {
            return com.taocrypt.micmask.repo.ModelRepo.Check(mu, tr("这个仓库已经添加过了（{0}）", it.label)) }
        val c = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { R.check(url) }.getOrElse { com.taocrypt.micmask.repo.ModelRepo.Check(mu, it.message ?: "?") } }
        L.i("仓库检查 $mu：" + (c.error.ifEmpty { c.summary }) + if (c.warnings.isNotEmpty()) " · 提示 ${c.warnings.size} 条" else "")
        return c
    }
    fun removeRepo(url: String) = setRepos(_state.value.repos.filter { it.url != url }, refresh = true)
    fun toggleRepo(url: String, on: Boolean) = setRepos(_state.value.repos.map { if (it.url == url) it.copy(on = on) else it }, refresh = true)
    /** 拖动排序结束时调用 */
    fun moveRepo(from: Int, to: Int) {
        val l = _state.value.repos.toMutableList()
        if (from !in l.indices || to !in l.indices || from == to) return
        l.add(to, l.removeAt(from)); setRepos(l, refresh = true)
    }

    private val repoGate = com.taocrypt.micmask.repo.RepoRefreshGate()

    /**
     * 获取模型列表。[kind]：MANUAL = 用户点刷新（冷却内只提示）；AUTO = 页面自动补拉（只防并发）；
     * FORCE = 添加 / 编辑 / 开关 / 排序仓库后（进行中则结束后再刷一次）。规则见 RepoRefreshGate
     */
    fun refreshRepo(kind: com.taocrypt.micmask.repo.RepoRefreshGate.Kind = com.taocrypt.micmask.repo.RepoRefreshGate.Kind.AUTO) {
        if (_state.value.repos.none { it.on } && !repoGate.running) { refreshRepoNow(); return }
        when (val d = repoGate.request(android.os.SystemClock.elapsedRealtime(), kind)) {
            is com.taocrypt.micmask.repo.RepoRefreshGate.Decision.Cooldown -> _state.value = _state.value.copy(toast = tr("刚刚已刷新，请 {0} 秒后再试", d.secondsLeft))
            com.taocrypt.micmask.repo.RepoRefreshGate.Decision.Start -> refreshRepoNow()
            else -> {}  // 进行中：不重复发起（FORCE 已排队，结束后再刷）
        }
    }

    private fun refreshRepoDone() {
        if (repoGate.finish(android.os.SystemClock.elapsedRealtime())) refreshRepo(com.taocrypt.micmask.repo.RepoRefreshGate.Kind.FORCE)
    }

    private fun refreshRepoNow() {
        val urls = _state.value.repos.filter { it.on }.map { it.url }
        if (urls.isEmpty()) {
            repoManifest = null
            stopVoicePreview()
            _state.value = _state.value.copy(repoModels = emptyList(), repoPreviewSource = null, repoSounds = emptyList(), repoTtsSize = 0L, repoOk = false, repoDoneCount = 0, repoMsg = if (_state.value.repos.isEmpty()) tr("还没填模型仓库地址（设置页）") else tr("模型仓库都已关闭（设置页）"))
            if (repoGate.running) refreshRepoDone()
            return
        }
        _state.value = _state.value.copy(repoLoading = true, repoOk = false, repoDoneCount = 0, repoMsg = tr("正在获取模型列表…"))
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { com.taocrypt.micmask.repo.ModelRepo.fetchAll(urls) } }
            r.onSuccess { repoManifest = it; _state.value = _state.value.copy(repoSounds = it.sounds, repoTtsSize = it.ttsSize, repoPreviewSource = it.previewSource) }
            _state.value = _state.value.copy(repoLoading = false,
                repoOk = r.getOrNull()?.let { m -> !(m.errors.isNotEmpty() && m.models.isEmpty()) } ?: false,
                repoModels = r.getOrNull()?.models ?: _state.value.repoModels,
                // 多仓库时部分失败也照常显示能拿到的
                repoMsg = r.fold({ m -> when { m.errors.isNotEmpty() && m.models.isEmpty() -> tr("获取失败：") + m.errors.joinToString("；")
                    m.errors.isNotEmpty() -> tr("部分仓库获取失败：") + m.errors.joinToString("；"); m.models.isEmpty() -> tr("仓库里还没有模型"); else -> "" } },
                    { L.e("模型仓库获取失败", it); tr("获取失败：{0}", it.message) }),
                repoDoneCount = r.getOrNull()?.models?.size ?: 0)
            refreshRepoDone()
        }
    }

    // ---- 模型仓库音色试听（VoicePreview / VoicePreviewPlayer）：按需下载到 cacheDir/previews，校验后用媒体音量外放，不进变声链路 ----
    /** 正在播的试听（VoicePreview.token：「音色id/male」，原声「.source/male」） */
    val prevPlaying = androidx.compose.runtime.mutableStateOf<String?>(null)
    /** 正在下载 / 准备的试听 */
    val prevLoading = androidx.compose.runtime.mutableStateOf<String?>(null)
    /** 播放进度 0..1（单独的 Compose 状态，不刷整个 UiState） */
    val prevProgress = androidx.compose.runtime.mutableFloatStateOf(0f)
    /** 试听素材：male = 男声原素材，female = 女声原素材；记住上次选择 */
    val prevSrc = androidx.compose.runtime.mutableStateOf(prefs.getString("repoPreviewSrc", null)?.takeIf { it in com.taocrypt.micmask.repo.VoicePreview.KEYS } ?: com.taocrypt.micmask.repo.VoicePreview.MALE)
    private var prevJob: kotlinx.coroutines.Job? = null

    fun setVpSrc(k: String) {
        if (k !in com.taocrypt.micmask.repo.VoicePreview.KEYS || prevSrc.value == k) return
        prevSrc.value = k; prefs.edit().putString("repoPreviewSrc", k).apply()
        stopVoicePreview()
    }

    fun stopVoicePreview() {
        prevJob?.cancel(); prevJob = null
        VoicePreviewPlayer.stop()
        if (prevPlaying.value != null) prevPlaying.value = null
        if (prevLoading.value != null) prevLoading.value = null
        prevProgress.floatValue = 0f
    }

    /** 试听 / 停止：[m] 为 null 播原声（previewSource）。再点同一个 = 停止；点别的先停当前的（同一时间只播一个） */
    fun toggleVoicePreview(m: com.taocrypt.micmask.repo.ModelRepo.RModel?, key: String) {
        val VP = com.taocrypt.micmask.repo.VoicePreview
        val token = VP.token(m?.id, key)
        val same = prevPlaying.value == token || prevLoading.value == token
        stopVoicePreview()
        if (same) return
        val clip = (if (m == null) _state.value.repoPreviewSource?.clips?.get(key) else m.preview[key]) ?: return
        stopPreview()   // 音效包的页面试听也停掉，免得两条一起响
        val dst = VP.cacheFile(java.io.File(ctx.cacheDir, "previews"), m?.id, key)
        prevLoading.value = token
        val what = m?.name?.ifBlank { m.id } ?: tr("原声")
        prevJob = viewModelScope.launch {
            val r = withContext(Dispatchers.IO) {
                runCatching { VP.ensure(dst, clip) { _, f -> com.taocrypt.micmask.repo.ModelRepo.downloadPreview(clip, f) } }
            }
            if (prevLoading.value != token) return@launch
            prevLoading.value = null
            r.onFailure {
                if (it is kotlinx.coroutines.CancellationException) return@launch
                L.w("试听下载失败 $token：${it.message}")
                _state.value = _state.value.copy(toast = tr("试听下载失败：{0}", it.message ?: it.javaClass.simpleName)); return@launch
            }
            L.i("试听 $token（${if (r.getOrNull() == true) "缓存" else "已下载"}）${clip.size}B")
            val ok = runCatching {
                VoicePreviewPlayer.play(dst, onEnd = { if (prevPlaying.value == token) { prevPlaying.value = null; prevProgress.floatValue = 0f } },
                    onError = { e -> L.w("试听播放出错 $token：$e"); if (prevPlaying.value == token) { prevPlaying.value = null; prevProgress.floatValue = 0f }
                        _state.value = _state.value.copy(toast = tr("试听播放失败：{0}", what)) })
            }.onFailure { L.w("试听播放失败 $token：${it.message}"); dst.delete(); _state.value = _state.value.copy(toast = tr("试听播放失败：{0}", what)) }.isSuccess
            if (!ok) return@launch
            prevPlaying.value = token; prevProgress.floatValue = 0f
            while (prevPlaying.value == token) {
                VoicePreviewPlayer.position()?.let { (p, d) -> prevProgress.floatValue = VP.progress(p, d) }
                kotlinx.coroutines.delay(200)
            }
        }
    }

    fun downloadRepoModel(m: com.taocrypt.micmask.repo.ModelRepo.RModel, onlyMissing: Boolean = false) {
        if (noRepoBlock("模型 ${m.id}", topic = com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_MODEL) { downloadRepoModel(m, onlyMissing) }) return
        val man = repoManifest ?: return
        if (_state.value.dlId != null || com.taocrypt.micmask.inject.MicInjector.liveOn) return
        _state.value = _state.value.copy(dlId = m.id, dlProgress = 0f, dlName = "")
        com.taocrypt.micmask.repo.DownloadService.start(ctx, m.name.ifBlank { m.id }, com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_MODEL)
        viewModelScope.launch {
            val r = try { kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { com.taocrypt.micmask.repo.ModelRepo.download(ctx, man, m, onlyMissing) { p, n -> _state.value = _state.value.copy(dlProgress = p, dlName = n); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, n) } }
            } } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            _state.value = _state.value.copy(dlId = null, dlName = "",
                toast = r.fold({ if (onlyMissing) tr("已补全：{0}", m.name) else tr("已下载：{0}", m.name) }, { L.e("模型下载失败", it); tr("下载失败：{0}", it.message) + dlNetNote(it) }))
            if (r.isSuccess && m.name.isNotBlank()) ModelStore.voices(ctx).firstOrNull { it == m.id }?.let { ModelStore.setVoiceAlias(ctx, it, m.name) }
            refreshModels()
        }
    }

    /** 从模型仓库下载文件变声（句级）模型，只下缺的 */
    fun downloadFileModel() {
        if (_state.value.dlId != null) return
        if (noRepoBlock("句级模型", topic = com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_FILE) { downloadFileModel() }) return
        val man = repoManifest
        if (man == null) { refreshRepo(); _state.value = _state.value.copy(toast = tr("正在获取仓库清单，稍后再点一次")); return }
        _state.value = _state.value.copy(dlId = "file", dlProgress = 0f, dlName = "")
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("句级模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_FILE)
        viewModelScope.launch {
            val r = try { kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { com.taocrypt.micmask.repo.ModelRepo.downloadFileModel(ctx, man) { p, n -> _state.value = _state.value.copy(dlProgress = p, dlName = n); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, n) } }
            } } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            _state.value = _state.value.copy(dlId = null, dlName = "",
                toast = r.fold({ tr("句级模型已就绪") }, { L.e("句级模型下载失败", it); tr("下载失败：{0}", it.message) + dlFailNote(it, com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_FILE) }))
            refreshModels()
        }
    }

    /** 从模型仓库下载 TTS 全套（模型 + 参考特征），只下缺的 */
    fun downloadTts() {
        if (_state.value.dlId != null) return
        if (noRepoBlock("TTS 模型", topic = com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_TTS) { downloadTts() }) return
        val man = repoManifest
        if (man == null) { refreshRepo(); _state.value = _state.value.copy(toast = tr("正在获取仓库清单，稍后再点一次")); return }
        _state.value = _state.value.copy(dlId = "tts", dlProgress = 0f, dlName = "")
        com.taocrypt.micmask.repo.DownloadService.start(ctx, tr("TTS 模型"), com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_TTS)
        viewModelScope.launch {
            val r = try { kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching { com.taocrypt.micmask.repo.ModelRepo.downloadTts(man, TtsAssetStore.dir(ctx)) { p, n -> _state.value = _state.value.copy(dlProgress = p, dlName = n); com.taocrypt.micmask.repo.DownloadService.progress(ctx, p, n) } }
            } } finally { com.taocrypt.micmask.repo.DownloadService.stop(ctx) }
            _state.value = _state.value.copy(dlId = null, dlName = "",
                toast = r.fold({ tr("TTS 模型已就绪") }, { L.e("TTS 下载失败", it); tr("TTS 下载失败：{0}", it.message) + dlFailNote(it, com.taocrypt.micmask.repo.DownloadNetHint.TOPIC_TTS) }))
            refreshTtsModels()
        }
    }

    /** 从手机导入 TTS 文件：zip（内含 tts/ 或平铺）或直接多选文件；refbin 放进 ref/ */
    fun importTtsFiles(uris: List<Uri>) {
        if (uris.isEmpty() || _state.value.importing) return
        val names = (TtsAssetStore.MODELS.keys + TtsAssetStore.SHARED_DATA + TtsAssetStore.ASSETS).toSet()
        fun target(n: String): String? = when {
            n in names -> n
            Regex("^ref_[\\w]+\\.(refbin|txt)$").matches(n) -> "ref/$n"
            else -> null
        }
        viewModelScope.launch {
            _state.value = _state.value.copy(importing = true, importDone = 0, importTotal = names.size + 5, importName = tr("正在读取…"))
            val res = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val dir = TtsAssetStore.dir(ctx)
                    var n = 0
                    fun save(rel: String, input: java.io.InputStream) {
                        _state.value = _state.value.copy(importName = rel)
                        val dst = File(dir, rel).also { it.parentFile?.mkdirs() }
                        val tmp = File(dst.path + ".part")
                        tmp.outputStream().use { input.copyTo(it, 1 shl 20) }
                        dst.delete(); if (!tmp.renameTo(dst)) throw java.io.IOException(tr("改名失败：{0}", rel))
                        n++; _state.value = _state.value.copy(importDone = n)
                    }
                    for (u in uris) {
                        val base = (queryName(u) ?: u.lastPathSegment.orEmpty()).substringAfterLast('/')
                        if (base.lowercase().endsWith(".zip")) {
                            ctx.contentResolver.openInputStream(u)!!.use { raw ->
                                java.util.zip.ZipInputStream(raw.buffered(1 shl 20)).use { z ->
                                    while (true) { val e = z.nextEntry ?: break
                                        if (!e.isDirectory) target(e.name.substringAfterLast('/'))?.let { save(it, z) } }
                                }
                            }
                        } else target(base)?.let { rel -> ctx.contentResolver.openInputStream(u)!!.use { save(rel, it) } }
                            ?: L.w("TTS 导入跳过：$base")
                    }
                    n
                }
            }
            _state.value = _state.value.copy(importing = false, importName = "",
                toast = res.fold({ if (it > 0) tr("已导入 {0} 个 TTS 文件", it) else tr("没找到 TTS 文件") }, { L.e("TTS 导入失败", it); tr("TTS 导入失败：{0}", it.message) }))
            refreshTtsModels()
        }
    }

    fun setTtsAdvanced(v: Boolean) { _state.value = _state.value.copy(ttsAdvanced = v) }

    /** TTS 结果直接送麦：解码进本地语音包「合成」分组再播放（走实时通道） */
    fun sendFileToMic(f: File, name: String) {
        viewModelScope.launch {
            val r = kotlinx.coroutines.withContext(Dispatchers.IO) {
                runCatching {
                    val n = SoundBoard.safe("合成·" + name.take(16))
                    SoundBoard.find(ctx, SoundBoard.PACK_LOCAL + "/" + n)?.takeIf { it.file.lastModified() >= f.lastModified() }
                        ?: SoundBoard.find(ctx, SoundBoard.PACK_LOCAL + "/" + n)?.also { SoundBoard.delete(it) }.let { SoundBoard.importFile(ctx, f, SoundBoard.PACK_LOCAL, n) }
                }
            }
            r.onSuccess { s -> _state.value = _state.value.copy(sounds = SoundBoard.list(ctx)); playSound(s.id) }
                .onFailure { L.e("送麦失败", it); _state.value = _state.value.copy(toast = tr("送麦失败：{0}", it.message)) }
        }
    }

    fun repoInstalled(m: com.taocrypt.micmask.repo.ModelRepo.RModel): Boolean = com.taocrypt.micmask.repo.ModelRepo.installed(ctx, m)
    fun repoMissing(m: com.taocrypt.micmask.repo.ModelRepo.RModel): Int = com.taocrypt.micmask.repo.ModelRepo.missing(ctx, m).size

    fun voiceLabel(v: String): String = ModelStore.voiceLabel(ctx, v)
    /** 只有兼容模式模型（w-okada 原版 ONNX，整段推理、比流式版慢很多） */
    fun isCompatVoice(v: String): Boolean = ModelStore.isCompatOnly(ctx, v)
    fun voiceSizeMb(v: String): Float = ModelStore.voiceSize(ctx, v) / 1048576f
    fun voiceSizeBytes(v: String): Long = ModelStore.voiceSize(ctx, v)
    fun voiceIsMv2(v: String): Boolean = ModelStore.isMv2(ctx, v)

    fun renameVoice(v: String, alias: String) {
        ModelStore.setVoiceAlias(ctx, v, alias)
        refreshVoices()
    }

    // ---------------------------------------------------------------- 音色导出（phone15）
    /**
     * 导出包 = 「导入模型」能直接吃的 zip：音色的流式合成器（<音色>_stream[_b50]_<qdq|fp32|d8|compat>.onnx）、
     * 检索索引（<音色>_stream_index.bin）、说明文件 micmask-voice.json（显示名、文件清单、导出版本）。
     * 可选带上基础模型（HuBERT / RMVPE；该音色的音高算法是 FCPE 时另含 FCPE，见 [VoiceExportBase]；导入方没有时才需要）。
     * 本机生成的缓存（QNN 上下文 *.ctx.onnx、NEON 拆分前半图 *.pre.onnx、ORT 优化缓存 *.ort、测速结果）和 QNN 运行库一律不打包：
     * 文件名只按 VOICE_RE / INDEX_RE 精确匹配，另外再按关键字兜底排除。
     */
    fun voiceExportFiles(v: String, withBase: Boolean): List<File> {
        val bad = Regex("(?i)(qnn|htp|\\.ctx\\.|\\.pre\\.onnx$|\\.ort$|\\.so$|\\.part$|libQnn|cdsp)")
        val fs = ModelStore.voiceFiles(ctx, v).filter { it.length() > 1024 && !bad.containsMatchIn(it.name) }
            .distinctBy { it.name }.sortedBy { it.name }
        val base = if (withBase) voiceExportBase(v).names.mapNotNull { ModelStore.locate(ctx, it) } else emptyList()
        return fs + base
    }
    /**
     * round7：该音色导出时用的音高算法——总开关开、该音色有单独配置且不是当前生效的音色时取它自己的配置，否则取全局（当前音色的配置就是全局值；
     * 没有单独配置的音色切过去时沿用全局）
     */
    fun voiceF0Fcpe(v: String): Boolean {
        val own = if (vcfgEnabled() && vcfgHas(v) && v != prefs.getString(VoiceCfg.KEY_ACTIVE, null)) vcfgGet(v) else null
        return own?.let { it.f0 == "fcpe" } ?: aiF0Fcpe()
    }
    /** round7：导出音色要打包的基础模型文件名（本机有的）；选 FCPE 时 HuBERT + FCPE + RMVPE */
    fun voiceExportBase(v: String): VoiceExportBase.Pick =
        VoiceExportBase.pick(voiceF0Fcpe(v), { ModelStore.locate(ctx, it) != null }, ModelStore.HUBERT, ModelStore.RMVPE, ModelStore.FCPE)
    /** 导出日志：打包了哪些基础模型 */
    private fun voiceExportBaseLog(v: String, withBase: Boolean): String {
        if (!withBase) return "基础模型=否"
        val p = voiceExportBase(v)
        return "基础模型=[${p.names.joinToString()}]（音高算法 ${if (voiceF0Fcpe(v)) "FCPE" else "RMVPE"}" +
            (if (p.fcpeMissing) "，本机没有 ${ModelStore.FCPE}，只打包 HuBERT / RMVPE" else "") + "）"
    }
    fun voiceExportBytes(v: String, withBase: Boolean): Long = voiceExportFiles(v, withBase).sumOf { it.length() }
    fun voiceExportName(v: String): String {
        val n = voiceLabel(v).replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").trim().take(40).ifEmpty { v }
        return "MicMask-voice-$n.zip"
    }
    private fun writeVoiceZip(os: java.io.OutputStream, v: String, withBase: Boolean, withCfg: Boolean): Int {
        val files = voiceExportFiles(v, withBase)
        // MeanVC2 声纹音色只有 <音色>_mv2.emb（256 个数），也可导出；导入方按文件名识别为声纹音色，无需下载编码器
        if (files.none { ModelStore.VOICE_RE.matches(it.name) || ModelStore.MV2_RE.matches(it.name) }) throw IllegalStateException(tr("这个音色没有可导出的模型文件"))
        val mv2 = files.any { ModelStore.MV2_RE.matches(it.name) }
        java.util.zip.ZipOutputStream(os.buffered(1 shl 20)).use { z ->
            z.setLevel(java.util.zip.Deflater.BEST_SPEED)
            val man = org.json.JSONObject()
                .put("format", 1).put("voice", v).put("name", voiceLabel(v))
                .apply { if (mv2) put("engine", "meanvc2") }
                .put("app", BuildConfig.VERSION_NAME).put("exportedAt", System.currentTimeMillis())
                .put("files", org.json.JSONArray(files.map { org.json.JSONObject().put("name", it.name).put("size", it.length()) }))
                .put("note", "MicMask 音色导出包：在 MicMask「AI 变声 › 导入模型」选择本 zip 即可导入。请勿传播未经授权的角色/真人音色。")
            // 音色独立配置：config 字段（format 不变，旧版导入时忽略）
            val cfg = if (withCfg) vcfgForExport(v) else null
            if (cfg != null) man.put("config", org.json.JSONObject(VoiceCfg.encode(cfg)))
            z.putNextEntry(java.util.zip.ZipEntry(VOICE_MANIFEST)); z.write(man.toString(2).toByteArray(Charsets.UTF_8)); z.closeEntry()
            for (f in files) {
                z.putNextEntry(java.util.zip.ZipEntry(f.name).apply { time = f.lastModified() })
                f.inputStream().use { it.copyTo(z, 1 shl 20) }
                z.closeEntry()
            }
        }
        return files.size
    }
    /** 导出到用户用系统文件选择器（SAF）选的位置 */
    fun exportVoiceTo(v: String, uri: Uri, withBase: Boolean, withCfg: Boolean = false) {
        _state.value = _state.value.copy(toast = tr("正在导出 {0}…", voiceLabel(v)))
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching { ctx.contentResolver.openOutputStream(uri, "w")!!.use { writeVoiceZip(it, v, withBase, withCfg) } }
            r.onSuccess { L.i("UI 导出音色 $v → $uri（$it 个文件，${voiceExportBaseLog(v, withBase)} 音色配置=${withCfg && vcfgHas(v)}）") }.onFailure { L.e("导出音色 $v 失败", it) }
            _state.value = _state.value.copy(toast = r.fold({ tr("已导出 {0}（{1} 个文件）", voiceLabel(v), it) }, { tr("导出失败：{0}", it.message) }))
        }
    }
    /** 导出到 cache/voiceshare/ 后交给系统分享（FileProvider）；回调在主线程，失败为 null */
    fun exportVoiceForShare(v: String, withBase: Boolean, withCfg: Boolean = false, done: (File?) -> Unit) {
        _state.value = _state.value.copy(toast = tr("正在打包 {0}…", voiceLabel(v)))
        viewModelScope.launch(Dispatchers.IO) {
            val r = runCatching {
                val dir = File(ctx.cacheDir, "voiceshare").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
                val f = File(dir, voiceExportName(v))
                f.outputStream().use { writeVoiceZip(it, v, withBase, withCfg) }
                L.i("UI 导出音色 $v 用于分享：${f.name} ${f.length() shr 20}MB（${voiceExportBaseLog(v, withBase)} 音色配置=${withCfg && vcfgHas(v)}）")
                f
            }.onFailure { L.e("导出音色 $v 失败", it) }
            r.exceptionOrNull()?.let { e -> _state.value = _state.value.copy(toast = tr("导出失败：{0}", e.message)) }
            kotlinx.coroutines.withContext(Dispatchers.Main) { done(r.getOrNull()) }
        }
    }

    /** 删除文件变声模型（合成器 + 检索索引）；先释放内存里的引擎 */
    fun deleteFileModels() {
        val s = _state.value
        if (s.busy || s.loadingEngine || s.dlId == "file") { _state.value = s.copy(toast = tr("正在转换或下载，完成后再删")); return }
        val e = engine; engine = null
        _state.value = s.copy(engineLoaded = false, engineLog = "")
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { e?.close() }
            val b = ModelStore.deleteFileModels(ctx)
            L.i("UI 删除句级模型 ${b / 1048576}MB")
            withContext(Dispatchers.Main) {
                refreshModels()
                _state.value = _state.value.copy(toast = tr("已删除句级模型，释放 {0} MB", "%.0f".format(b / 1048576.0)))
            }
        }
    }

    /** 删除文字转语音模型；先释放引擎 */
    fun deleteTtsModels() {
        val s = _state.value
        if (s.ttsBusy || s.dlId == "tts" || s.importing) { _state.value = s.copy(toast = tr("正在合成或下载，完成后再删")); return }
        val e = ttsEngine; ttsEngine = null
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { e?.close() }
            val b = TtsAssetStore.deleteModels(ctx)
            L.i("UI 删除 TTS 模型 ${b / 1048576}MB")
            withContext(Dispatchers.Main) {
                refreshTtsModels()
                _state.value = _state.value.copy(toast = tr("已删除合成模型，释放 {0} MB", "%.0f".format(b / 1048576.0)))
            }
        }
    }

    fun fileModelBytes() = ModelStore.fileOnlyBytes(ctx)
    fun ttsModelBytes() = TtsAssetStore.modelBytes(ctx)

    fun deleteVoice(v: String) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) { _state.value = _state.value.copy(toast = tr("先停止实时变声再删除")); return }
        val label = ModelStore.voiceLabel(ctx, v)  // 删除会清掉别名，先取显示名
        val n = ModelStore.deleteVoice(ctx, v)
        if (vcfgHas(v)) prefs.edit().remove(VoiceCfg.key(v)).apply()
        L.i("UI 删除音色 $v（$n 个文件，单独配置已清除）")
        refreshModels()
        vcfgEnsure()
        _state.value = _state.value.copy(toast = tr("已删除 {0}", label))
    }

    /** 白名单：已选条目集合（存成逗号分隔，沿用注入目标字段）；round5 起条目是「包名@userId」，旧配置的纯包名 = 主空间 + 所有分身（见 TargetSpec） */
    fun whitelist(): Set<String> = com.taocrypt.micmask.inject.TargetSpec.tokens(_state.value.qqInjectTarget).toCollection(LinkedHashSet())
    fun setWhitelist(pkgs: Set<String>) = setQqInjectTarget(com.taocrypt.micmask.inject.TargetSpec.format(pkgs))
    /** round5：「指定 App」列分身用：各用户（主空间以外）已装应用（阻塞，后台线程调） */
    fun userApps(): List<com.taocrypt.micmask.inject.MicInjector.UserApps> = com.taocrypt.micmask.inject.MicInjector.userApps(ctx)

    /** 进程内供音开关（设置「运行模式」）；变声中不能改 */
    fun setZygMode(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on && !inj.zygAvailable()) { toast(inj.zygUnavailableWhy()); return }
        inj.zygMode = on
        prefs.edit().putBoolean("zyg_mode", on).apply()
        _state.value = _state.value.copy(zygMode = on, zygRestart = if (on) _state.value.zygRestart else emptyList())
        L.i("UI 进程内供音 → ${if (on) "开" else "关"}（目标 ${inj.zygTargets.size} 个）")
        if (on) checkZygRestart()
    }

    fun zygTargets(): Set<String> = com.taocrypt.micmask.inject.MicInjector.zygTargets

    /** 进程内供音的目标应用（白名单）：存 prefs 并立刻写到 /dev/micmask/targets.txt（已在运行的目标应用要重启才加载） */
    fun setZygTargets(pkgs: Set<String>) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        // round10：记下每个应用加入白名单的时刻，用来判断「正在运行的主进程是不是加入之前启动的」（Zygisk 只在 fork 时读白名单）
        val m = zygAddedAt(); val now = System.currentTimeMillis()
        (pkgs - m.keys).forEach { m[it] = now }; m.keys.retainAll(pkgs); saveZygAddedAt(m)
        inj.zygTargets = pkgs.toSet()
        prefs.edit().putStringSet("zyg_targets", pkgs.toSet()).apply()
        _state.value = _state.value.copy(zygTargets = pkgs.toSet(), zygRestart = _state.value.zygRestart.filter { it in com.taocrypt.micmask.inject.TargetSpec.pkgs(pkgs) })
        Thread {
            val err = inj.pushZygTargets()
            if (err != null) L.w("进程内供音：写白名单失败：$err") else L.i("进程内供音白名单：${pkgs.sorted().joinToString().ifEmpty { "（空）" }}")
            checkZygRestart0()
        }.start()
    }

    private fun zygAddedAt(): MutableMap<String, Long> = (prefs.getString("zyg_added", "") ?: "").split('\n').mapNotNull { l ->
        val i = l.lastIndexOf('='); if (i <= 0) null else l.substring(0, i) to (l.substring(i + 1).toLongOrNull() ?: return@mapNotNull null)
    }.toMap(LinkedHashMap())
    private fun saveZygAddedAt(m: Map<String, Long>) { prefs.edit().putString("zyg_added", m.entries.joinToString("\n") { "${it.key}=${it.value}" }).apply() }

    /** round10：检查白名单里哪些目标正在运行且需重启（后台线程） */
    fun checkZygRestart() { if (_state.value.zygMode && _state.value.zygAvail) Thread { checkZygRestart0() }.start() }
    private fun checkZygRestart0() {
        val inj = com.taocrypt.micmask.inject.MicInjector
        val m = zygAddedAt(); m.keys.retainAll(inj.zygTargets)
        // round5：条目可带用户（包名@userId）；进程按包名查，同一包取最晚加入的时刻
        val byPkg = LinkedHashMap<String, Long>()
        m.forEach { (k, v) -> val p = com.taocrypt.micmask.inject.TargetSpec.pkgOf(k); byPkg[p] = maxOf(byPkg[p] ?: Long.MIN_VALUE, v) }
        val list = runCatching { inj.zygStaleRunning(byPkg) }.getOrDefault(emptyList())
        _state.value = _state.value.copy(zygRestart = list)
    }

    /** round10：一键重启需要重启的目标应用（root 执行 am force-stop，用户重新打开后由 Zygisk 加载） */
    fun restartZygTargets() {
        val pkgs = _state.value.zygRestart
        if (pkgs.isEmpty()) return
        if (_state.value.liveOn) { toast(tr("请先关闭变声，再重启目标应用")); return }
        Thread {
            val err = com.taocrypt.micmask.inject.MicInjector.forceStopPkgs(pkgs)
            if (err != null) { L.w("进程内供音：一键重启失败：$err"); toast(tr("重启失败：{0}", err)) }
            else toast(tr("已结束 {0} 个应用，重新打开它们后进程内供音即生效", pkgs.size))
            Thread.sleep(800); checkZygRestart0()
        }.start()
    }

    fun refreshVoices() {
        if (!voiceSwitching) vcfgEnsure()
        val v = ModelStore.currentVoice(ctx) ?: ""
        val cfgs = if (vcfgEnabled()) prefs.all.keys.mapNotNull { VoiceCfg.voiceOfKey(it) }.toSet() else emptySet()
        bench.locked {
            // 音色在别处被换掉（传音远程切换等）：和界面状态一起换代，迟到的测速结果不会记到新音色上
            if (v != _state.value.liveVoice) bench.selectionChanged()
            _state.value = _state.value.copy(liveVoices = orderVoices(ModelStore.voices(ctx)), voicePins = voicePins(), packsOff = packsOff(), liveVoice = v,
                voiceCfgs = cfgs, voiceCfgOn = vcfgEnabled(),
                liveBench = ctx.getSharedPreferences("live", 0).getString("bench_$v", "") ?: "")
        }
        // 协议修订 2（E8）：音色变了推给允许远程切换的已连接设备（当前音色没变不重复推）
        com.taocrypt.micmask.link.LinkHub.onLocalVoiceChanged()
    }

    @Volatile private var voiceSwitching = false
    fun setLiveVoice(v: String) {
        if (_state.value.liveBenching || voiceSwitching) return
        if (v == _state.value.liveVoice) return
        if (threadTune.isActive) { _state.value = _state.value.copy(toast = tr("正在后台试线程（性能测试），完成后再换音色")); return }
        bench.selectionChanged()   // 换音色：还没回来的测速 / 校准结果作废
        val inj = com.taocrypt.micmask.inject.MicInjector
        val hot = inj.liveOn && _state.value.liveAi
        val old = _state.value.liveVoice
        val lp = ctx.getSharedPreferences("live", 0)
        lp.edit().putString("voice", v).apply()
        L.i("UI 切换音色 → $v${if (hot) "（变声中热切换）" else ""}")
        // alpha.11：选音色时就按它的引擎查基础模型（RVC 查 HuBERT/RMVPE，声纹查 MeanVC2 实时套装），缺了先弹窗；不阻止切换，开始变声时还会再拦
        engineModelsOk(ModelStore.isMv2(ctx, v), "切换音色 → $v", start = false)
        BeaconHub.event("voice_switch", mapOf("hot" to hot, "builtin" to (v == ModelStore.DEFAULT_VOICE)))
        // 音色独立配置：旧音色的当前值存回旧音色；新音色有配置就加载，没有就沿用（热切换时等新合成器就绪再推给引擎）
        val oldCfg = vcfgCurrent()
        val oldActive = prefs.getString(VoiceCfg.KEY_ACTIVE, null)
        val cfgLoaded = vcfgSwitch(old, v, hot)
        // P3 变调按引擎分开：RVC ↔ 声纹 切换且目标音色没有独立配置时，存当前值、恢复目标引擎上次的值（声纹默认 0）
        VoiceCfg.semisSwitch(ModelStore.isMv2(ctx, old), ModelStore.isMv2(ctx, v), cfgLoaded == true, prefs.getFloat("ai_semis", 0f)) { k ->
            if (prefs.contains(k)) prefs.getFloat(k, 0f) else null
        }?.let { sw ->
            prefs.edit().putFloat(sw.saveKey, sw.save).apply()
            L.i("音高偏移按引擎分开：${sw.saveKey} 存 ${sw.save}，切到 ${if (ModelStore.isMv2(ctx, v)) "声纹" else "RVC"} 音色恢复 ${sw.restore}")
            setAiSemis(sw.restore)
        }
        if (!hot) {
            refreshVoices()
            if (cfgLoaded != null) { vcfgPushLive(); commitAiTune(); _state.value = _state.value.copy(toast = vcfgToast(cfgLoaded)) }
            return
        }
        // 变声中：把新音色的合成器送给 shell，只重载合成器（HuBERT/RMVPE 不动），麦克风通道不断。
        // 2.1.1-alpha.10 起 shell 热切换：旧音色一直出声到新合成器就绪，交叉淡化换上（不断流）；NPU/NEON 声码器之后在后台换上。
        // 状态行等引擎真正用新音色跑起来（引擎代数 gen 增加）后才换成新音色和它的测速
        voiceSwitching = true
        val label = ModelStore.voiceLabel(ctx, v)
        _state.value = _state.value.copy(voicePending = v, toast = tr("切换到 {0}…", label))
        viewModelScope.launch(Dispatchers.IO) {
            var msg: String? = null
            var loadStarted = false
            try {
                val gen0 = inj.engGenNow()
                val err = inj.sendLiveModels(ctx, ModelStore.liveNames(ctx))
                msg = when {
                    err != null -> tr("切换音色失败：{0}", err)
                    gen0 < 0 || !inj.reloadLive() -> tr("切换音色失败：注入服务没在 AI 变声，重开一次变声试试")
                    else -> null
                }
                if (msg == null) {
                    loadStarted = true
                    val t0 = System.currentTimeMillis()
                    _state.value = _state.value.copy(voiceStage = tr("准备中…"))
                    while (true) {
                        kotlinx.coroutines.delay(200)
                        if (inj.engGenNow() > gen0) break
                        val es = inj.engState
                        val stage = when {
                            es.contains("NPU 特征") -> tr("准备 NPU 特征模型（首次约 10–40 秒）…")
                            es.contains("测速") -> tr("首次使用，测速中…")
                            es.contains("声码器") -> tr("准备声码器…")
                            es.contains("合成器") -> tr("加载合成器…")
                            es.contains("HuBERT") || es.contains("RMVPE") -> tr("加载特征模型…")
                            es.contains("加载模型") -> tr("加载模型…")
                            es.contains("就绪") -> tr("启动中…")
                            else -> null
                        }
                        if (stage != null && stage != _state.value.voiceStage) _state.value = _state.value.copy(voiceStage = stage)
                        msg = when {
                            es.startsWith("失败") -> tr("切换音色失败：{0}", es.removePrefix("失败：").removePrefix("失败"))
                            !inj.liveOn -> tr("切换音色失败：变声已停止")
                            System.currentTimeMillis() - t0 > 60_000 -> tr("切换音色超时，重开一次变声试试")
                            else -> null
                        }
                        if (msg != null) break
                    }
                }
                L.i("UI 热切换音色 $v 结果=${msg ?: "成功"}")
                if (msg == null) {
                    val b = inj.benchNow
                    if (b.isNotEmpty() && !b.contains("自动") && !b.contains("准备中")) lp.edit().putString("bench_$v", b).apply()
                    _state.value = _state.value.copy(voicePending = "", voiceStage = "")
                    refreshVoices()
                    if (b.isNotEmpty()) _state.value = _state.value.copy(liveBench = b)
                    if (cfgLoaded != null) vcfgPushLive()
                    _state.value = _state.value.copy(toast = tr("已切换到 {0}", label) + (if (cfgLoaded != null) "；" + vcfgToast(cfgLoaded) else ""))
                } else {
                    // 没切成：音色设置退回旧的；还没开始重载时把旧模型送回去，保持 shell 与界面一致
                    lp.edit().putString("voice", old).apply(); if (cfgLoaded != null) vcfgRevert(old, oldActive, oldCfg)
                    if (!loadStarted) runCatching { inj.sendLiveModels(ctx, ModelStore.liveNames(ctx)) }
                    _state.value = _state.value.copy(voicePending = "", voiceStage = "")
                    refreshVoices()
                    _state.value = _state.value.copy(toast = msg)
                }
            } catch (t: Throwable) {
                L.e("UI 热切换音色异常", t)
                lp.edit().putString("voice", old).apply(); if (cfgLoaded != null) vcfgRevert(old, oldActive, oldCfg)
                _state.value = _state.value.copy(voicePending = "", voiceStage = "")
                refreshVoices()
                _state.value = _state.value.copy(toast = tr("切换音色失败：{0}", t.message ?: t.javaClass.simpleName))
            } finally { voiceSwitching = false }
        }
    }

    /** 热切换没成功：全局值退回旧音色的（shell 还没收到新值，不用推）；新音色因「沿用」新建的配置保留（与旧音色相同） */
    private fun vcfgRevert(old: String, oldActive: String?, oldCfg: VoiceTune) {
        vcfgApply(oldCfg)
        prefs.edit().putString(VoiceCfg.KEY_ACTIVE, oldActive ?: old).apply()
        L.i("音色配置：热切换失败，退回 $old 的配置")
    }

    fun setLiveAec(on: Boolean) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) return
        ctx.getSharedPreferences("live", 0).edit().putBoolean("aec", on).apply()
        _state.value = _state.value.copy(liveAec = on)
    }

    /** 悬浮窗「降噪」：未变声直接切；变声中切换录音源后重启一次（录音源只能在启动时设定） */
    fun toggleLiveAecAnywhere() {
        val on = !_state.value.liveAec
        ctx.getSharedPreferences("live", 0).edit().putBoolean("aec", on).apply()
        _state.value = _state.value.copy(liveAec = on)
        L.i("UI 降噪 → $on")
        if (com.taocrypt.micmask.inject.MicInjector.liveOn || _state.value.liveOn) {
            toggleLive()
            viewModelScope.launch { kotlinx.coroutines.delay(900); if (!_state.value.liveOn) toggleLive() }
        }
    }

    fun setLiveAi(on: Boolean) {
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) return
        selectMode(if (on) 0 else 1)
    }

    /** AI 模式的音高偏移（男声转女声音色一般 +10~+12） */
    fun setAiSemis(v: Float) {
        val mv2 = ModelStore.currentVoice(ctx)?.let { ModelStore.isMv2(ctx, it) } == true
        prefs.edit().putFloat("ai_semis", v).putFloat(VoiceCfg.semisKey(mv2), v).apply(); vcfgTouch()
        if (_state.value.liveMode == 0) setLiveSemis(v) else _state.value = _state.value.copy()
        _state.value = _state.value.copy(aiSemis = v)
    }

    fun setLiveSemis(v: Float) {
        _state.value = _state.value.copy(liveSemis = v)
        // semis 经 TX_LIVE_SET 同步到 shell 引擎
        com.taocrypt.micmask.inject.MicInjector.setLiveSemis(v)
    }

    fun injectSelfTest() {
        if (_state.value.qqSelfTesting) return
        _state.value = _state.value.copy(qqSelfTesting = true, qqSelfTest = tr("自检中，约 10 秒，别动手机…"))
        com.taocrypt.micmask.inject.MicInjector.selfTest(ctx) { r ->
            _state.value = _state.value.copy(qqSelfTesting = false, qqSelfTest = r)
            refreshInjectState()
        }
    }

    /** latency-help：状态行是否显示延迟数字（关 = 显示「流畅 / 偏慢」，长按临时显示数字；日志照常记数字） */
    fun setShowLatNum(on: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_LAT_NUM, on).apply()
        _state.value = _state.value.copy(showLatNum = on)
        L.i("UI 显示延迟数值 → $on")
    }

    /** latency-help：「延迟太高？」自检（阻塞约 0.6 s，在 IO 线程调） */
    fun latencyCheck(): Pair<LatencySnapshot, LatencyReport> {
        val bench = _state.value.liveBench
        val backend = Regex("NPU|NEON|ORT|兼容模式").findAll(bench).map { it.value }.distinct().joinToString("+")
        // 延迟高反馈 12-21：声码器设为 NPU 却退到了 NEON / ORT（档位说明带标记）→ 自检第一条建议改声码器设置，不劝换手机
        val npuVocFailed = LatencyAdvisor.npuVocMissing(aiVocoder(), com.taocrypt.micmask.inject.MicInjector.liveOn, bench)
        return LatencyProbe.run(ctx, _state.value.aiTier, backend, npuVocFailed)
    }

    /** dl-net-hint：下载失败像网络问题时，在错误文案后加一句（并弹一次网络说明，同一次下载只弹一次） */
    private fun dlNetNote(t: Throwable?): String =
        if (com.taocrypt.micmask.repo.DownloadNetHint.failed(t)) tr("（通常是网络问题，与 App 无关）") else ""

    /** round6（第 9 项）：文件变声 / TTS 模型下载失败：网络问题弹「下载慢或中断？」，其它原因（仓库里没有、校验失败…）弹「模型下载失败」+ 腾讯频道说明（round7：按正在下的文件分基础 / 音色 tag，见 DownloadNetHint.refine） */
    private fun dlFailNote(t: Throwable?, topic: Int): String {
        val n = dlNetNote(t)
        if (n.isEmpty() && t !is java.util.concurrent.CancellationException)
            com.taocrypt.micmask.repo.DownloadNetHint.modelFail(t?.message ?: t?.javaClass?.simpleName ?: tr("未知错误"), topic)
        return n
    }

    /** 是否已在系统电池优化白名单 */
    fun batteryWhitelisted(): Boolean = runCatching {
        (ctx.getSystemService(Context.POWER_SERVICE) as android.os.PowerManager).isIgnoringBatteryOptimizations(ctx.packageName)
    }.getOrDefault(false)

    /** 设置页「电池白名单」：先用 Shizuku/root 以 shell 身份加入；失败则打开系统授权弹窗 */
    fun addBatteryWhitelist(done: (Boolean) -> Unit) {
        val pkg = ctx.packageName
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val out = runCatching {
                com.taocrypt.micmask.inject.MicInjector.shellCmd("dumpsys deviceidle whitelist +$pkg; cmd appops set $pkg RUN_ANY_IN_BACKGROUND allow")
            }.getOrElse { "ERR ${it.message}" }
            val ok = batteryWhitelisted()
            L.i("UI 电池白名单：${if (ok) "已加入" else "未加入"} 输出=${out.replace('\n', ';').take(200)}")
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                if (!ok) runCatching {
                    ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        android.net.Uri.parse("package:$pkg")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onFailure { L.w("UI 电池白名单 系统弹窗打开失败：${it.message}") }
                val vivo = android.os.Build.MANUFACTURER.equals("vivo", true) || android.os.Build.MANUFACTURER.equals("iqoo", true)
                toast(if (ok && vivo) tr("已加入电池白名单。vivo 还需在 设置 → 电池 → 后台耗电管理 里允许 MicMask 后台高耗电")
                      else if (ok) tr("已加入电池白名单") else tr("请在系统弹窗中允许忽略电池优化"))
                done(ok)
            }
        }
    }

    /** 设置页「兼容录音」：下次开始变声时生效 */
    fun setRecCompat(on: Boolean) {
        prefs.edit().putBoolean("rec_compat", on).apply()
        com.taocrypt.micmask.inject.MicInjector.recCompat = on
        L.i("UI 兼容录音 → $on")
        if (com.taocrypt.micmask.inject.MicInjector.liveOn) toast(tr("重新开始变声后生效"))
    }

    fun recCompat(): Boolean = com.taocrypt.micmask.inject.MicInjector.recCompat

    /** 生效范围：自动识别 / 手动选择目标应用 */
    fun scopeAuto(): Boolean = com.taocrypt.micmask.inject.MicInjector.scopeAuto
    fun setScopeAuto(on: Boolean) {
        prefs.edit().putBoolean("scope_auto", on).apply()
        com.taocrypt.micmask.inject.MicInjector.scopeAuto = on
        L.i("UI 生效范围 → ${if (on) "自动识别" else "手动"}")
    }

    /** 设置页权限模式：true=普通模式（扬声器外放/录播），false=Shizuku 实时注入 */
    fun setNormalMode(normal: Boolean) = setPermMode(if (normal) 2 else 0)

    /** 运行模式：0=Shizuku，1=ROOT，2=普通。切换后丢掉已连的注入服务，下次开始按新模式拉起 */
    fun setPermMode(mode: Int) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        // 从系统权限模式切回 Shizuku/ROOT/普通：先注销本进程里的注入服务（不在系统权限模式时不进这里）
        if (inj.privMode) {
            inj.resetBackend()
            inj.privMode = false
            prefs.edit().putBoolean("priv_mode", false).apply()
            _state.value = _state.value.copy(privMode = false)
            L.i("UI 关闭系统权限模式")
        }
        val normal = mode == 2; val root = mode == 1
        if (!normal && root != inj.rootMode) inj.resetBackend()
        prefs.edit().putBoolean("force_normal", normal).apply { if (!normal) putBoolean("root_mode", root) }.apply()
        inj.forceNormal = normal
        if (!normal) inj.rootMode = root
        _state.value = _state.value.copy(forceNormal = normal, rootMode = inj.rootMode)
        L.i("UI 权限模式 → ${listOf("Shizuku", "ROOT", "普通")[mode]}")
        if (!normal && !inj.shizukuPermitted()) requestShizuku() else refreshInjectState()
    }

    /** 系统权限模式开关（只有 App 被授予 MODIFY_AUDIO_ROUTING 时界面才显示）；关掉后回到之前的 Shizuku/ROOT 选择 */
    fun setPrivMode(on: Boolean) {
        val inj = com.taocrypt.micmask.inject.MicInjector
        if (inj.liveOn || _state.value.liveOn) { toast(tr("请先关闭变声，再切换模式")); return }
        if (on == inj.privMode) return
        if (on && !inj.privGranted(ctx)) { toast(tr("系统权限不可用：请确认已刷入 MicMask 系统权限模块并重启手机")); return }
        inj.resetBackend()
        inj.privMode = on
        if (on) inj.forceNormal = false
        prefs.edit().putBoolean("priv_mode", on).apply { if (on) putBoolean("force_normal", false) }.apply()
        _state.value = _state.value.copy(privMode = on, forceNormal = inj.forceNormal)
        L.i("UI 系统权限模式 → ${if (on) "开" else "关"}")
        if (!on && !inj.forceNormal && !inj.shizukuPermitted()) requestShizuku() else refreshInjectState()
    }

    /** alpha.10：「未安装 Shizuku」弹窗 */
    val shizukuMissing = androidx.compose.runtime.mutableStateOf(false)
    /** 官方 Shizuku 包是否已安装（manifest <queries> 已声明）；没运行时才用来区分「没装」和「没启动」，第三方版 / Sui 运行着就不会走到这里 */
    private fun shizukuInstalled(): Boolean = runCatching {
        ctx.packageManager.getPackageInfo(com.taocrypt.micmask.inject.ShizukuCompatGate.OFFICIAL_PKG, 0); true
    }.getOrDefault(false)

    fun requestShizuku() {
        if (com.taocrypt.micmask.inject.MicInjector.rootMode) {
            com.taocrypt.micmask.inject.MicInjector.requestShizuku { ok ->
                if (!ok) toast(tr("没有获取到 Root 权限，请在 Magisk / KernelSU / APatch 里允许 MicMask"))
                android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() }
            }
            return
        }
        if (!com.taocrypt.micmask.inject.MicInjector.shizukuRunning()) {
            // alpha.10（用户 12-15 16:57）：没装 Shizuku 时弹窗并给资源页按钮；装了没启动照旧提示启动服务
            if (!shizukuInstalled()) { L.i("Shizuku 授权：未检测到已安装的 Shizuku，弹窗引导去资源页"); shizukuMissing.value = true }
            else toast(tr("Shizuku 没有运行，请先打开 Shizuku 并启动服务"))
            refreshInjectState(); return
        }
        com.taocrypt.micmask.inject.MicInjector.requestShizuku(ctx) { ok ->
            L.i("Shizuku 授权结果：$ok")
            if (!ok) toast(tr("Shizuku 授权被拒绝"))
            android.os.Handler(android.os.Looper.getMainLooper()).post { refreshInjectState() }
        }
        refreshInjectState()
    }

    fun setQqInjectMode(v: Boolean) {
        prefs.edit().putBoolean("qqInjectMode", v).apply()
        VoiceSender.applyRoute(
            if (v) VoiceSender.Route.INJECT
            else if (_state.value.qqHeadsetMode) VoiceSender.Route.HEADSET
            else VoiceSender.Route.SPEAKER
        )
        _state.value = _state.value.copy(qqInjectMode = v)
        if (v && !com.taocrypt.micmask.inject.MicInjector.shizukuGranted()) requestShizuku()
        refreshInjectState()
    }

    fun setQqInjectTarget(pkg: String) {
        val p = pkg.trim()
        prefs.edit().putString("qqInjectTarget", p).apply()
        VoiceSender.injectTarget = p
        _state.value = _state.value.copy(qqInjectTarget = p)
        refreshInjectState()
    }

    /** 切换「耳机当虚拟麦」/「手机外放」 */
    fun setQqHeadsetMode(v: Boolean) {
        if (!_state.value.qqInjectMode)
            VoiceSender.applyRoute(if (v) VoiceSender.Route.HEADSET else VoiceSender.Route.SPEAKER)
        prefs.edit().putBoolean("qqHeadsetMode", v).apply()
        _state.value = _state.value.copy(qqHeadsetMode = v)
        refreshHeadsetState()
        L.i("QQ 代发路由 = ${if (v) "耳机" else "外放"}，耳机=${VoiceSender.hasHeadset(ctx)}")
    }

    /**
     * **点一次播一次**（主入口，也是悬浮球的行为）。
     *
     * 不依赖无障碍服务。用户在 QQ 前台按住说话前点一下即可。
     */
    fun playPendingNow() {
        VoiceSender.playNow(ctx)
        _state.value = _state.value.copy(
            qqPlaying = VoiceSender.isPlaying,
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqBlockedByHeadset = VoiceSender.lastBlockedByHeadset,
        )
        // 输出设备名由 VoiceSender 异步解析，800ms 后（通常已解析完）再同步一次
        getApplication<Application>().let { app ->
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
                _state.value = _state.value.copy(qqLastOutput = VoiceSender.lastOutputName)
            }, 800)
        }
    }

    /**
     * 无障碍**自动**触发时用的循环外放（`QQ_LOOP_SEC` 秒后自动停）。
     *
     * ⚠️ 手动操作不要走这里，用 [playPendingNow]（点一次播一次）。
     * 保留它是因为自动触发时用户还没切到 QQ，需要多响一会儿。
     */
    fun startQqLoop() {
        VoiceSender.playLoop(ctx, QQ_LOOP_SEC)
        _state.value = _state.value.copy(
            qqPlaying = VoiceSender.isPlaying,
            qqLastOutput = VoiceSender.lastOutputName,
            qqHeadsetOn = VoiceSender.hasHeadset(ctx),
            qqHeadsetName = VoiceSender.headsetName(ctx),
        )
    }

    fun stopQqLoop() {
        VoiceSender.stop()
        _state.value = _state.value.copy(qqPlaying = false)
    }

    /** 悬浮窗权限是否已授予 */
    fun canFloat(): Boolean = FloatingPlayService.canDraw(ctx)

    /** 打开系统「显示在其他应用上层」授权页 */
    fun requestFloatPermission() {
        runCatching {
            ctx.startActivity(
                android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + ctx.packageName),
                ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }.onFailure { L.w("打开悬浮窗授权页失败：${it.message}") }
    }

    /**
     * 开关悬浮小窗。
     *
     * 没权限时不硬启动（系统会静默拒绝，用户看不到任何反馈），
     * 而是直接把授权页推出来。
     */
    fun setFloating(on: Boolean) {
        if (on && !canFloat()) {
            _state.value = _state.value.copy(toast = tr("请先授予「显示在其他应用上层」权限"))
            requestFloatPermission()
            return
        }
        FloatingPlayService.toggle(ctx, on)
        _state.value = _state.value.copy(qqFloating = on)
        L.i("悬浮小窗 = $on")
    }

    /** 从授权页返回时刷新（onResume 调用） */
    fun refreshFloatingState() {
        _state.value = _state.value.copy(
            qqFloating = FloatingPlayService.running,
            qqPendingName = VoiceSender.pendingFile?.name,
        )
    }
    // ------------------------------------------------ 常用语音（LFU 收藏）

    /** 重新读一次收藏列表（最多 10 条，按用得多的排前面） */
    fun refreshLibrary() {
        _state.value = _state.value.copy(library = TtsLibrary.list(ctx))
    }

    /**
     * 标记「用过一次」——试听、设为待发送时调用。
     *
     * 这是 LFU 的计数来源：淘汰时计数最小的先走，所以常用的不会被清掉。
     */
    fun touchLibrary(e: TtsLibrary.Entry) {
        TtsLibrary.touch(ctx, e)
        refreshLibrary()
    }

    /** 把收藏里的一条设为「待发送」，悬浮球/设置页播的就是它 */
    fun useLibraryAsPending(e: TtsLibrary.Entry) {
        touchLibrary(e)
        armQqPending(e.file)
        _state.value = _state.value.copy(toast = tr("已设为待发送：{0}", e.preview))
    }

    fun deleteLibrary(e: TtsLibrary.Entry) {
        TtsLibrary.remove(ctx, e)
        // 删掉的正好是待发送那条时，一起解绑，免得播一个已经不存在的文件
        if (VoiceSender.pendingFile?.absolutePath == e.file.absolutePath) {
            VoiceSender.clear()
            _state.value = _state.value.copy(qqPendingName = null)
        }
        refreshLibrary()
    }

    fun clearToast() { _state.value = _state.value.copy(toast = null) }
    fun clearError() { _state.value = _state.value.copy(error = null) }

    // ---------------------------------------------------------------- 录音

    /** RECORD_AUDIO 是否已授权（UI 层据此决定是先要权限还是直接开录） */
    fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED

    fun startRecording() {
        val s = _state.value
        if (s.recording) return
        if (!hasMicPermission()) {
            _state.value = s.copy(error = tr("需要麦克风权限才能录音"))
            return
        }
        val err = recorder.start()
        if (err != null) _state.value = _state.value.copy(error = err)
    }

    /**
     * 停止录音。录到的内容会**同时**成为变声输入和合成参考音频的默认值 ——
     * 用户录一遍自己的声音，两个页都能直接用上。
     */
    fun stopRecording() {
        val s = _state.value
        if (!s.recording) return
        val r = recorder.stop()
        if (r == null) {
            _state.value = s.copy(toast = tr("录音太短（不足 0.3 秒），已丢弃"))
            return
        }
        pending16k = r.samples16k
        pendingSrc = null
        val desc = buildString {
            append(tr("录音 %.1f 秒 · %d Hz · 已重采样到 16 kHz").format(r.seconds, r.originRate))
            if (r.clipped) append(tr(" · 峰值偏大，可能削波"))
            if (r.tooQuiet) append(tr(" · 几乎没有声音"))
        }
        L.i("录音 → 变声输入：${r.file.absolutePath}")
        _state.value = s.copy(
            recording = false,
            recFile = r.file,
            recSeconds = r.seconds,
            recCount = s.recCount + 1,
            srcName = r.file.name,
            srcInfo = desc,
            resultFile = null, fileVcStarted = false,
            error = null,
            toast = when {
                r.tooQuiet -> tr("录到的几乎都是底噪，请检查麦克风后重录")
                r.clipped -> tr("录音完成，但音量偏大，建议离麦克风远一点")
                else -> tr("录音完成，已作为变声输入")
            },
            ttsRefFile = s.ttsRefFile ?: r.file,
            ttsRefName = s.ttsRefName ?: r.file.name,
        )
    }

    fun cancelRecording() {
        recorder.cancel()
        _state.value = _state.value.copy(recording = false, recElapsedMs = 0L, recLevel = 0f)
    }

    /** 把之前录的某一条回放素材设为变声输入（不进录音器，直接读 wav） */
    fun useRecordingAsInput(f: File) {
        _state.value = _state.value.copy(busy = true, stage = tr("读取录音"), progress = 0.05f, error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val raw = Wav.read(f)
                val mono16k = if (raw.sampleRate == AudioIo.TARGET_SR) raw.samples
                else micmask.core.Resampler.convert(raw.samples, raw.sampleRate, AudioIo.TARGET_SR)
                AudioIo.preprocess16k(mono16k)
                pending16k = mono16k
                pendingSrc = null
                _state.value = _state.value.copy(
                    busy = false,
                    srcName = f.name,
                    srcInfo = tr("录音文件 · %.1f 秒 · %d Hz").format(
                        raw.samples.size.toFloat() / raw.sampleRate, raw.sampleRate
                    ),
                    resultFile = null, fileVcStarted = false,
                )
            } catch (t: Throwable) {
                L.e("读取录音失败", t)
                _state.value = _state.value.copy(busy = false, error = tr("读取录音失败：{0}", t.message))
            }
        }
    }

    fun listRecordings(): List<File> = AudioIo.listWavs(ctx, "recordings")

    /** 通过文件选择器把音频导入历史录音（解码成 16k wav 存到 recordings/） */
    fun importRecordings(uris: List<Uri>) {
        if (uris.isEmpty()) return
        _state.value = _state.value.copy(busy = true, stage = tr("导入音频"), progress = 0.02f, error = null)
        viewModelScope.launch(Dispatchers.Default) {
            var ok = 0; val fail = mutableListOf<String>()
            uris.forEachIndexed { i, u ->
                val nm = runCatching { AudioIo.displayName(ctx, u) }.getOrDefault("")
                _state.value = _state.value.copy(srcLoading = tr("导入 {0}/{1} · {2}", i + 1, uris.size, nm), progress = i.toFloat() / uris.size)
                runCatching {
                    val d = AudioIo.decodeTo16k(ctx, u)
                    val base = d.sourceName.substringBeforeLast('.').replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_").take(40).ifBlank { "audio" }
                    var name = "imp_$base"; var k = 1
                    while (File(AudioIo.recordingsDir(ctx), "$name.wav").exists()) name = "imp_${base}_${++k}"
                    AudioIo.saveLocalWav(ctx, d.samples, 16000, "recordings", name, normalize = false)
                    ok++
                }.onFailure { L.e("导入录音失败 $u", it); fail += AudioIo.displayName(ctx, u) }
                _state.value = _state.value.copy(progress = (i + 1f) / uris.size)
            }
            L.i("导入历史录音 $ok/${uris.size}")
            _state.value = _state.value.copy(busy = false, srcLoading = null, recCount = listRecordings().size,
                toast = tr("已导入 {0} 条到历史录音", ok) + if (fail.isNotEmpty()) tr("，{0} 条失败：{1}", fail.size, fail.joinToString("、")) else "")
        }
    }

    /** 删除历史录音（多选）；删到当前录音时回落到最新一条 */
    fun deleteRecordings(files: Collection<File>): Int {
        val n = files.count { it.delete() }
        val all = AudioIo.listWavs(ctx, "recordings")
        val s = _state.value
        _state.value = s.copy(recCount = all.size,
            recFile = s.recFile?.takeIf { it.exists() },
            ttsRefFile = s.ttsRefFile?.takeIf { it.exists() },
            ttsRefName = if (s.ttsRefFile?.exists() == false) null else s.ttsRefName,
            toast = tr("已删除 {0} 条录音", n))
        if (_state.value.recFile == null) restoreLastRecording()
        L.i("删除录音 $n 条，剩 ${all.size}")
        return n
    }

    private fun restoreLastRecording() {
        val all = AudioIo.listWavs(ctx, "recordings")
        val latest = all.firstOrNull() ?: return
        _state.value = _state.value.copy(
            recFile = latest,
            recCount = all.size,
            recSeconds = try {
                val d = Wav.read(latest)
                d.samples.size.toFloat() / d.sampleRate
            } catch (_: Throwable) {
                0f
            },
            ttsRefFile = _state.value.ttsRefFile ?: latest,
            ttsRefName = _state.value.ttsRefName ?: latest.name,
        )
    }

    // ---------------------------------------------------------------- 合成（GPT-SoVITS）

    fun refreshTtsModels() {
        // 首次调用时把打包进 APK 的文本前端（symbols/syl/charmap/poly/phrases/p2s/
        // bert_vocab）与 4 个参考特征 .refbin 解包到工作目录。缺表 → G2P 全 UNK；
        // 缺 refbin → 情绪列表为空、合成不可用。
        val unpacked = TtsAssetStore.unpackTextAssets(ctx)
        if (unpacked > 0) L.i("首次解包 TTS 文本资源 $unpacked 个文件")

        val st = TtsAssetStore.status(ctx)
        val refs = TtsAssetStore.refsReady(ctx)
        _state.value = _state.value.copy(
            ttsDir = TtsAssetStore.dir(ctx).absolutePath,
            ttsModelItems = st.items,
            ttsReady = st.ready && refs.isNotEmpty(),
            ttsMissing = st.missing,
            ttsRefsReady = refs,
            ttsEmotion = _state.value.ttsEmotion.let { e ->
                if (e in refs) e else (refs.firstOrNull() ?: "calm")
            },
        )
        val assetsOk = TtsAssetStore.assetsReady(ctx)
        L.i("refreshTtsModels ready=${st.ready} assets=$assetsOk refs=$refs " +
            "missing=${st.missing} 总模型 ${"%.1f".format(st.totalMb)} MB")
    }

    fun setTtsEmotion(emo: String) {
        if (emo !in RefFeatureStore.EMOTIONS) return
        L.i("TTS 情绪切换 -> $emo (${RefFeatureStore.LABELS[emo]})")
        _state.value = _state.value.copy(ttsEmotion = emo)
    }

    fun setTtsText(v: String) { _state.value = _state.value.copy(ttsText = v) }
    fun setTtsRefText(v: String) { _state.value = _state.value.copy(ttsRefText = v) }

    fun setTtsLang(v: String) {
        prefs.edit().putString("ttsLang", v).apply()
        _state.value = _state.value.copy(ttsLang = v)
    }

    fun setTtsSpeed(v: Float) {
        prefs.edit().putFloat("ttsSpeed", v).apply()
        _state.value = _state.value.copy(ttsSpeed = v)
    }

    fun setTtsTemperature(v: Float) {
        prefs.edit().putFloat("ttsTemperature", v).apply()
        _state.value = _state.value.copy(ttsTemperature = v)
    }

    fun setTtsTopK(v: Int) {
        prefs.edit().putInt("ttsTopK", v).apply()
        _state.value = _state.value.copy(ttsTopK = v)
    }

    fun setTtsTopP(v: Float) {
        prefs.edit().putFloat("ttsTopP", v).apply()
        _state.value = _state.value.copy(ttsTopP = v)
    }

    fun setTtsRepetition(v: Float) {
        prefs.edit().putFloat("ttsRepetition", v).apply()
        _state.value = _state.value.copy(ttsRepetition = v)
    }

    /** 文字转语音：语速和高级采样参数恢复默认（语气不动） */
    fun resetTtsParams() {
        prefs.edit().remove("ttsSpeed").remove("ttsTemperature").remove("ttsTopK").remove("ttsTopP").remove("ttsRepetition").apply()
        _state.value = _state.value.copy(ttsSpeed = 1.0f, ttsTemperature = 1.0f, ttsTopK = 15, ttsTopP = 1.0f, ttsRepetition = 1.35f)
    }

    /** 用录音目录里最新的一条当参考音频 */
    fun useLatestRecordingAsRef() {
        val f = listRecordings().firstOrNull()
        if (f == null) {
            _state.value = _state.value.copy(error = tr("还没有录过音，先去变声页录一段"))
            return
        }
        _state.value = _state.value.copy(ttsRefFile = f, ttsRefName = f.name, toast = tr("参考音频已设为 {0}", f.name))
    }

    /** 选一个文件当参考音频（拷进 tts_ref 目录，采样率统一到 16k） */
    fun importTtsRef(uri: Uri) {
        _state.value = _state.value.copy(ttsBusy = true, ttsStage = tr("准备参考音频"), ttsProgress = 0.1f, error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val d = AudioIo.decodeTo16k(ctx, uri)
                val name = "ref_" + SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
                val f = AudioIo.saveLocalWav(ctx, d.samples, AudioIo.TARGET_SR, "tts_ref", name, normalize = false)
                _state.value = _state.value.copy(
                    ttsBusy = false, ttsStage = "", ttsProgress = 0f,
                    ttsRefFile = f, ttsRefName = f.name,
                    toast = tr("参考音频已导入（%.1f 秒）").format(d.samples.size / 16000f),
                )
            } catch (t: Throwable) {
                L.e("导入参考音频失败", t)
                _state.value = _state.value.copy(ttsBusy = false, ttsStage = "", error = tr("导入参考音频失败：{0}", t.message))
            }
        }
    }

    /**
     * 合成语音：前置校验 → 后台跑 TtsEngine → 结果落盘 → 装载为「待发送」。
     *
     * 校验顺序刻意排在起协程之前，因为这三类是用户最容易撞上的：
     * ① 没输文本 ② 模型没就位 ③ 参考特征没放。
     * 直接弹提示比起协程后再抛异常好排查得多。
     *
     * ⚠️ AR 循环在真机上要跑几十秒到两分钟，**必须有进度回调**（见 runSynthesis 的
     * onStep）。早期版本没有回调，进度条一直卡在 30%，用户报的就是「卡死/闪退」。
     */
    fun synthesizeTts() {
        val s = _state.value
        if (s.ttsBusy) return

        if (s.ttsText.isBlank()) {
            _state.value = s.copy(error = tr("请先输入要合成的文本"))
            return
        }
        if (s.ttsMissing.isNotEmpty()) {
            _state.value = s.copy(
                error = tr("合成模型未就位，缺少：") + s.ttsMissing.joinToString("、") +
                    tr("\n放到 {0}", s.ttsDir)
            )
            return
        }
        if (s.ttsRefsReady.isEmpty()) {
            _state.value = s.copy(
                error = tr("还没有参考特征。把 ref_*.refbin 放到 {0}/ref/ 后重试", s.ttsDir)
            )
            return
        }

        val emo = s.ttsEmotion
        val text = s.ttsText.trim()
        _state.value = s.copy(
            ttsBusy = true, ttsLog = "", error = null, ttsResultFile = null,
            ttsStage = tr("加载引擎…"), ttsProgress = 0f,
            ttsArSteps = 0, ttsMsPerStep = 0.0, ttsRms = 0f,
        )

        viewModelScope.launch {
            try {
                val out = withContext(Dispatchers.Default) { runSynthesis(text, emo) }
                val (file, info) = out
                // 合成成功即装载为「待发送」，QQ 录音时会自动外放它
                armQqPending(file)
                // 同时收进「常用语音」收藏：合成一次要几十秒，不留下就得重跑
                TtsLibrary.add(ctx, file, text, emo)
                refreshLibrary()
                BeaconHub.event("tts", mapOf("sec" to info.seconds.toInt(), "chars" to text.length))
                _state.value = _state.value.copy(
                    ttsBusy = false, ttsResultFile = file, ttsResultSeconds = info.seconds,
                    ttsElapsedMs = info.totalMs, ttsStage = tr("完成"),
                    ttsProgress = 1f, ttsLog = info.log,
                    ttsArSteps = info.steps, ttsMsPerStep = info.msPerStep,
                    ttsRms = info.rms, toast = tr("合成完成（%s）").format(
                        RefFeatureStore.LABELS[emo]?.let { tr(it) } ?: emo),
                )
            } catch (t: Throwable) {
                L.e("合成失败", t)
                // 带上异常类名：G2P 空、ONNX 形状不匹配、OOM 从 message 上很难区分
                val kind = t.javaClass.simpleName
                _state.value = _state.value.copy(
                    ttsBusy = false, ttsStage = tr("失败"),
                    error = tr("合成失败（{0}）：{1}", kind, t.message ?: tr("无详细信息")),
                )
            }
        }
    }

    private class SynthInfo(
        val seconds: Float, val totalMs: Long, val steps: Int,
        val msPerStep: Double, val rms: Float, val log: String,
    )

    /** 真正的合成流程（后台线程）：G2P -> BERT -> encoder -> AR -> vits */
    private fun runSynthesis(text: String, emo: String): Pair<File, SynthInfo> {
        val t0 = System.currentTimeMillis()
        val sb = StringBuilder()

        // 引擎按需加载（615 MB 模型，不想拖慢启动）
        var e = ttsEngine
        if (e == null || !e.loaded) {
            runCatching { e?.close() }
            val ne = TtsEngine(TtsAssetStore.dir(ctx), TtsAssetStore.dir(ctx))
            val info = ne.load(threads = 4)
            sb.append(tr("引擎加载：")).append(info).append('\n')
            L.i("TtsEngine $info")
            if (!ne.loaded) {
                ne.close()
                error(tr("TTS 引擎加载失败：{0}", info))
            }
            ttsEngine = ne
            e = ne
        }
        _state.value = _state.value.copy(ttsStage = tr("读取参考特征…"), ttsProgress = 0.1f)

        val ref = RefFeatureStore.load(ctx, emo)
            ?: error(tr("读取参考特征失败：ref_{0}.refbin", emo))
        val refText = RefFeatureStore.REF_TEXTS[emo] ?: ""

        _state.value = _state.value.copy(
            ttsStage = tr("推理中（AR 循环）…"), ttsProgress = 0.3f)

        // ⚠️ onStep 必须传：AR 循环在真机上要跑几十秒到两分钟，
        // 不回调的话进度条会一直停在一个值上，用户看到的就是「点下去没反应」，
        // 很容易被当成「卡死 / 合成失败 / 闪退」。
        val tAr = System.currentTimeMillis()
        val (audio, tm) = e!!.synthesize(
            text = text,
            refText = refText,
            ref = ref.feat,
            temperature = _state.value.ttsTemperature,
            topK = _state.value.ttsTopK,
            topP = _state.value.ttsTopP,
            repetition = _state.value.ttsRepetition,
            minSteps = 45,
            onStep = { step ->
                // AR 长度未知，用「已跑步数」做渐进式进度（每步最多推进到 90%）
                val p = (0.3f + 0.6f * (1f - kotlin.math.exp(-step / 60f))).coerceAtMost(0.9f)
                // 每 10 步打一条日志：UI 看不到进度条时，靠 logcat 也能确认「活着在跑」
                if (step % 10 == 0) {
                    L.i("tts> AR 第 %d 步，已用 %.1f 秒".format(step, (System.currentTimeMillis() - tAr) / 1000f))
                }
                _state.value = _state.value.copy(
                    ttsStage = tr("推理中（AR 第 %d 步，%.0f 秒）…").format(
                        step, (System.currentTimeMillis() - tAr) / 1000f),
                    ttsProgress = p,
                    ttsArSteps = step,
                )
            },
        )

        sb.append("G2P %d ms\n".format(tm.g2pMs))
        sb.append("BERT %d ms\n".format(tm.bertMs))
        sb.append("encoder %d ms\n".format(tm.encoderMs))
        sb.append("prefill %d ms\n".format(tm.prefillMs))
        sb.append(tr("AR %d 步 %.1f ms/帧 共 %d ms\n").format(
            tm.arSteps, tm.msPerStep(), tm.arMs))
        sb.append("vits %d ms\n".format(tm.vitsMs))
        sb.append(tr("合计 %d ms\n").format(tm.totalMs))

        // 归一化防削波，再落盘
        var peak = 0f
        for (v in audio) if (abs(v) > peak) peak = abs(v)
        val gain = if (peak > 0.999f) 0.999f / peak else 1f
        var sq = 0.0
        for (i in audio.indices) {
            audio[i] *= gain
            sq += audio[i].toDouble() * audio[i]
        }
        val rms = Math.sqrt(sq / audio.size).toFloat()
        sb.append(tr("峰值 %.4f 增益 %.3f rms %.5f\n").format(peak, gain, rms))

        if (peak > 0.999f) {
            L.w("合成削波（峰值 %.4f），已按 %.3f 归一化".format(peak, gain))
        }

        val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
        // saveLocalWav 内部还会再做一次归一化（preprocess16k），
        // 这里传 normalize=false 自己控制增益，否则二次缩放会掩盖真实 rms。
        val f = AudioIo.saveLocalWav(
            ctx, audio, TtsEngine.SAMPLE_RATE, "tts", "tts_${emo}_$stamp",
            normalize = false,
        )
        sb.append(tr("输出 ")).append(f.absolutePath).append('\n')

        val totalMs = System.currentTimeMillis() - t0
        sb.append(tr("墙钟 %d ms").format(totalMs))

        return f to SynthInfo(
            seconds = audio.size.toFloat() / TtsEngine.SAMPLE_RATE,
            totalMs = totalMs, steps = tm.arSteps, msPerStep = tm.msPerStep(),
            rms = rms, log = sb.toString(),
        )
    }

    /** 取消加载：关闭文件变声引擎释放内存（转换中不允许） */
    fun unloadEngine() {
        if (_state.value.busy || _state.value.loadingEngine) { _state.value = _state.value.copy(toast = tr("正在转换，完成后再释放")); return }
        val e = engine ?: run { _state.value = _state.value.copy(engineLoaded = false); return }
        engine = null
        _state.value = _state.value.copy(engineLoaded = false, engineLog = "", toast = tr("已释放模型内存"))
        viewModelScope.launch(Dispatchers.Default) { runCatching { e.close() }.onFailure { L.e("释放模型失败", it) }; System.gc() }
        L.i("文件变声模型已卸载")
    }

    fun loadEngine() {
        if (_state.value.loadingEngine) return
        _state.value = _state.value.copy(loadingEngine = true, engineLog = "", error = null)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                ModelStore.ensureExtractedFromAssets(ctx)
                val e = engine ?: VcEngine(ModelStore.candidateDirs(ctx)).also { engine = it }
                e.load(
                    withIndex = _state.value.useIndex,
                    threads = _state.value.threads,
                    onLog = { line ->
                        _state.value = _state.value.copy(engineLog = _state.value.engineLog + line + "\n")
                    },
                )
                _state.value = _state.value.copy(
                    loadingEngine = false, engineLoaded = true,
                    engineLog = _state.value.engineLog + tr("模型加载完成\n"),
                )
            } catch (t: Throwable) {
                L.e("loadEngine 失败", t)
                _state.value = _state.value.copy(
                    loadingEngine = false,
                    error = tr("模型加载失败：{0}", t.message),
                )
            }
        }
    }

    // ---------------------------------------------------------------- 输入通路

    private val audioExts = setOf("wav", "mp3", "m4a", "aac", "flac", "ogg")

    /** 扫描 App 私有目录（外部优先）里的音频文件，按名字排序 */
    fun scanImportableAudio(): List<File> {
        val roots = listOfNotNull(ctx.getExternalFilesDir(null), ctx.filesDir)
        return roots.asSequence()
            .flatMap { d -> d.listFiles()?.asSequence() ?: emptySequence() }
            .filter { it.isFile && it.extension.lowercase() in audioExts }
            .sortedBy { it.name }
            .toList()
    }

    /**
     * 免文件选择器的导入：把 wav/mp3 丢进 App 私有目录，点一下就能载入。
     * 模拟器 / 真机自动化都用这条路。
     */
    fun importFromDir() {
        val found = scanImportableAudio()
        L.i("importFromDir 候选 ${found.size} 个：" + found.joinToString(", ") { it.name })
        val f = found.firstOrNull()
        if (f == null) {
            val hint = ctx.getExternalFilesDir(null)?.absolutePath ?: ctx.filesDir.absolutePath
            _state.value = _state.value.copy(error = tr("App 目录里没找到音频；把 wav/mp3 放到 {0}", hint))
            return
        }
        pickAudio(Uri.fromFile(f))
    }

    /**
     * 分享 / 打开方式进来的文件（round10：分享菜单合并为一个「导入到 MicMask」，App 内按后缀分流）：
     *  .mim3 → 导入音效包；模型文件（zip / pth / onnx / index / bin）→ 模型导入；
     *  普通音频（mp3 / wav / m4a / ogg / flac 等，或 MIME 以 audio/ 开头）→ 弹窗选「文件变声 / 导入本地音频 / 加入音效包」；其余提示无法识别。
     * toSfx：旧版 .SfxImport 别名（已删除）的入口标记，保留兼容：为 true 时音频直接加入音效包不再询问。
     * 返回要打开的页面（"@sfx" = 音效页，"file" = 文件变声），null = 不跳转（含等待用户在弹窗里选择）
     */
    fun handleShared(uris: List<Uri>, toSfx: Boolean = false): String? {
        fun nameOf(u: Uri) = (runCatching { AudioIo.displayName(ctx, u) }.getOrNull() ?: u.lastPathSegment ?: "").lowercase()
        val names = uris.associateWith { nameOf(it) }
        fun ext(u: Uri) = names[u]!!.substringAfterLast('.', "").substringBefore('?')
        // test12：预设包 → 导入预设（test13 起 .mvscp，旧 .mkx 照认）；.mkxs → 皮肤；.kx / .kxrack → kX 机架
        val mkx = uris.filter { PresetMkx.isPackageExt(ext(it)) }
        val skins = uris.filter { ext(it) == "mkxs" }
        val racks = uris.filter { ext(it) == "kx" || ext(it) == "kxrack" }
        // test19：.mmcs = 调音台皮肤（.mkxs 仍是 kX 皮肤）
        val cskins = uris.filter { ext(it) == "mmcs" }
        val own = (mkx + skins + racks + cskins).toSet()
        mkx.forEach { importPresetFromUri(it) }; skins.forEach { importSkin(it) }; racks.forEach { importKx(it) }
        cskins.forEach { u -> ConsoleSkins.import(ctx, u, names[u]) { err -> _state.value = _state.value.copy(toast = if (err == null) tr("皮肤已导入并启用") else tr("导入皮肤失败：{0}", err)) } }
        if (own.size == uris.size) return null
        val mim3 = (uris - own).filter { ext(it) == "mim3" || SoundBoard.isMim3(ctx, it) }
        val models = (uris - own - mim3.toSet()).filter { ext(it) in SHARE_MODEL_EXT }
        val audio = (uris - own - mim3.toSet() - models.toSet()).filter { u ->
            ext(u) in SHARE_AUDIO_EXT || (ext(u) !in SHARE_KNOWN_OTHER && runCatching { ctx.contentResolver.getType(u) }.getOrNull()?.startsWith("audio/") == true)
        }
        val unknown = uris - own - mim3.toSet() - models.toSet() - audio.toSet()
        L.i("分享导入：音效包 ${mim3.size} 个，模型 ${models.size} 个，音频 ${audio.size} 个，无法识别 ${unknown.size} 个（${names.values.joinToString().take(200)}）")
        if (unknown.isNotEmpty()) toast(tr("无法识别：{0}。支持 .mim3 音效包、模型文件（zip / pth / onnx / index）和常见音频（mp3 / wav / m4a / ogg / flac 等）",
            unknown.joinToString("、") { names[it]!!.ifEmpty { it.lastPathSegment ?: "?" } }.take(120)))
        var route: String? = null
        if (mim3.isNotEmpty()) { setSfxTab(0); importSounds(mim3, fx = true); route = "@sfx" }
        if (models.isNotEmpty()) importModelFiles(models)
        if (audio.isNotEmpty()) {
            if (toSfx) { setSfxTab(0); importToGroup(audio, tr("我的音效")); return "@sfx" }
            _state.value = _state.value.copy(shareAudioAsk = audio)
            return null
        }
        return route
    }

    /** round10：分享进来的普通音频，用户在弹窗里选了去向。toFile=true → 文件变声（只取第一个），false → 加入音效包「我的音效」；返回要打开的页面 */
    fun shareAudioChoose(toFile: Boolean?): String? {
        val audio = _state.value.shareAudioAsk
        _state.value = _state.value.copy(shareAudioAsk = emptyList())
        if (audio.isEmpty() || toFile == null) { if (audio.isNotEmpty()) L.i("分享音频：用户取消"); return null }
        L.i("分享音频 ${audio.size} 个 → ${if (toFile) "文件变声" else "加入音效包"}")
        if (!toFile) { setSfxTab(0); importToGroup(audio, tr("我的音效")); return "@sfx" }
        if (_state.value.busy) { _state.value = _state.value.copy(toast = tr("正在转换，完成后再分享音频过来")); return null }
        pickAudio(audio.first())
        if (audio.size > 1) _state.value = _state.value.copy(toast = tr("一次只能变声一段，已打开第一个"))
        return "file"
    }

    /** 分享进来的普通音频 → 导入「本地音频」（2.1.1-alpha.27）：拷到私有目录再解码，名字取文件名；返回要打开的页面 */
    fun shareAudioToLocal(): String? {
        val audio = _state.value.shareAudioAsk
        _state.value = _state.value.copy(shareAudioAsk = emptyList())
        if (audio.isEmpty()) return null
        if (_state.value.sfxBusy.isNotEmpty()) { _state.value = _state.value.copy(toast = tr("正在导入，完成后再分享过来")); return null }
        L.i("分享音频 ${audio.size} 个 → 本地音频")
        setSfxTab(1)
        viewModelScope.launch {
            var ok = 0; val fails = ArrayList<String>()
            audio.forEachIndexed { i, u ->
                _state.value = _state.value.copy(sfxBusy = tr("正在导入 {0}/{1}…", i + 1, audio.size))
                kotlinx.coroutines.withContext(Dispatchers.IO) { runCatching { SoundBoard.importShared(ctx, u, SoundBoard.PACK_LOCAL) } }
                    .onSuccess { ok++ }.onFailure { L.e("分享音频导入本地音频失败", it); fails += it.message ?: it.javaClass.simpleName }
            }
            _state.value = _state.value.copy(sfxBusy = "", sounds = SoundBoard.list(ctx),
                toast = if (ok == 0) tr("导入失败：{0}", fails.firstOrNull() ?: tr("未知错误"))
                        else tr("已导入 {0} 个到本地音频", ok) + if (fails.isNotEmpty()) tr("，{0} 个失败：{1}", fails.size, fails.first()) else "")
        }
        return "@sfx"
    }

    /** QQ / 微信语音是 SILK 编码（文件头 #!SILK_V3，微信前面多一个 0x02），系统解码器不认 */
    private fun isSilk(uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { s ->
            val b = ByteArray(12); val n = s.read(b)
            n > 0 && String(b, 0, n, Charsets.ISO_8859_1).contains("#!SILK")
        } ?: false
    }.getOrDefault(false)

    fun pickAudio(uri: Uri) {
        val nm = runCatching { AudioIo.displayName(ctx, uri) }.getOrNull() ?: uri.lastPathSegment ?: ""
        if (isSilk(uri)) {
            L.w("选中的是 SILK 语音（QQ/微信），系统无法解码：$nm")
            _state.value = _state.value.copy(error = tr("这是 QQ/微信的 SILK 语音，手机系统解不开。请先用 SILK 转换工具转成 mp3/wav 再导入，或直接用录音/实时变声。"))
            return
        }
        _state.value = _state.value.copy(busy = true, stage = tr("解码音频"), progress = 0.02f, error = null, resultFile = null, fileVcStarted = false, srcLoading = nm)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                // 解码前先看时长：整段转换内存随时长线性涨，超长直接拦下，不白等解码
                AudioIo.probeDurationSec(ctx, uri)?.let { sec ->
                    if (sec > MAX_FILE_SEC) {
                        L.w("文件太长 %.0f 秒（上限 %d 秒），未解码".format(sec, MAX_FILE_SEC))
                        _state.value = _state.value.copy(busy = false, srcLoading = null, error = tr("音频太长（{0} 秒），文件变声最长 {1} 秒，先剪短再来", sec.toInt(), MAX_FILE_SEC))
                        return@launch
                    }
                }
                val d = AudioIo.decodeTo16k(ctx, uri)
                pendingSrc = uri
                pending16k = d.samples
                val sec = d.samples.size / 16000f
                L.i("解码完成 ${d.sourceName} 原始 ${d.originRate}Hz -> 16k ${d.samples.size} 点 (%.2f 秒)".format(sec))
                _state.value = _state.value.copy(
                    busy = false, srcLoading = null,
                    srcName = d.sourceName,
                    srcInfo = tr("原始 {0} Hz · %.1f 秒 · 已重采样到 16 kHz", d.originRate).format(sec),
                )
            } catch (t: Throwable) {
                L.e("音频解码失败", t)
                _state.value = _state.value.copy(busy = false, srcLoading = null, error = tr("音频解码失败：{0}", t.message))
            }
        }
    }

    /** 用一段已经解好的 16k 音频（模拟器/测试注入用） */
    fun setPreparedAudio(name: String, samples16k: FloatArray) {
        pending16k = samples16k
        _state.value = _state.value.copy(
            srcName = name,
            srcInfo = tr("已注入 16 kHz 音频 · %.1f 秒").format(samples16k.size / 16000f),
            resultFile = null, fileVcStarted = false, error = null,
        )
    }

    fun convert() {
        val audio = pending16k
        if (audio == null) {
            _state.value = _state.value.copy(error = tr("先选一段音频"))
            return
        }
        if (!_state.value.engineLoaded) {
            _state.value = _state.value.copy(error = tr("模型还没加载，先到「模型」页加载"))
            return
        }
        val s = _state.value
        if (s.busy) return
        _state.value = s.copy(busy = true, stage = tr("准备"), progress = 0f, error = null, resultFile = null, fileVcStarted = true)
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val cfg = RvcConfig(
                    outSampleRate = 40000,
                    pitchShift = s.pitchShift,
                    indexRate = if (s.useIndex) s.indexRate else 0f,
                    protect = s.protect,
                    sid = s.sid,
                    overlapFrames = s.overlap,
                    topK = 8,
                    seed = System.nanoTime(),
                )
                val t0 = System.currentTimeMillis()
                fileCancel = false
                FileVcService.start(ctx, s.srcName ?: "", { fileCancel = true; FileVcService.update(ctx, tr("正在取消…"), -1f) })
                val out = try { convertSegmented(audio, cfg) } finally { FileVcService.stop(ctx) }
                val ms = System.currentTimeMillis() - t0
                val stamp = SimpleDateFormat("MMdd_HHmmss", Locale.US).format(Date())
                val base = (s.srcName ?: "audio").substringBeforeLast('.') + "_micmask_$stamp"
                val saved = AudioIo.saveWav(ctx, out, 40000, base)
                AudioIo.pruneOutputs(ctx, MAX_RESULTS).let { if (it > 0) L.i("结果历史超过 $MAX_RESULTS 条，删掉最旧的 $it 条（App 内副本）") }
                val srcSec = audio.size / 16000f
                BeaconHub.event("file_vc", mapOf("sec" to srcSec.toInt(), "ms" to ms))
                L.i("完成：输出 ${out.size} 点 @40k，文件 ${saved.file.absolutePath}，耗时 ${ms}ms，RTF=${"%.3f".format(ms / 1000.0 / srcSec)}")
                _state.value = _state.value.copy(
                    busy = false, stage = "", progress = 1f,
                    resultFile = saved.file,
                    resultDisplay = saved.displayPath,
                    resultSeconds = out.size / 40000f,
                    elapsedMs = ms,
                    toast = tr("转换完成（%.2f 秒音频用了 %.1f 秒，RTF=%.2f）").format(
                        srcSec, ms / 1000.0, ms / 1000.0 / srcSec
                    ),
                )
            } catch (t: FileVcCancelled) {
                L.i("文件变声已取消")
                _state.value = _state.value.copy(busy = false, stage = "", fileVcStarted = false, toast = tr("已取消转换"))
            } catch (t: Throwable) {
                L.e("转换失败", t)
                _state.value = _state.value.copy(
                    busy = false, stage = "", fileVcStarted = false,
                    error = tr("转换失败：{0}", t.message),
                )
            }
        }
    }

    private class FileVcCancelled : RuntimeException("cancelled")
    @Volatile private var fileCancel = false
    fun cancelFileVc() { if (_state.value.busy && _state.value.fileVcStarted) { fileCancel = true; _state.value = _state.value.copy(stage = tr("正在取消…")) } }

    /**
     * 长音频分段（借鉴 RVC WebUI / mobile-rvc）：约每 30 s 在前后 5 s 内找最安静的 10 ms 处下刀，
     * 每段两边各带 0.5 s 上下文推理，输出再按比例裁掉上下文后拼接。内存只随单段增长，进度可分段显示、可中途取消。
     */
    private fun convertSegmented(audio: FloatArray, cfg: RvcConfig): FloatArray {
        val sr = 16000
        val cuts = quietCuts(audio, sr)
        val bounds = listOf(0) + cuts + listOf(audio.size)
        val n = bounds.size - 1
        if (n > 1) L.i("文件变声分 $n 段，切点(s)=${cuts.joinToString { "%.1f".format(it / sr.toFloat()) }}")
        val pad = sr / 2
        val parts = ArrayList<FloatArray>(n)
        for (k in 0 until n) {
            if (fileCancel) throw FileVcCancelled()
            val a = bounds[k]; val b = bounds[k + 1]
            val a0 = maxOf(0, a - pad); val b1 = minOf(audio.size, b + pad)
            val seg = audio.copyOfRange(a0, b1)
            val label = if (n > 1) tr("第 {0}/{1} 段", k + 1, n) + " · " else ""
            val out = engine!!.convert(seg, cfg) { stage, pct ->
                if (fileCancel) throw FileVcCancelled()
                val p = (k + pct) / n
                _state.value = _state.value.copy(stage = label + stage, progress = p)
                FileVcService.update(ctx, label + stage, p)
            }
            val ratio = out.size.toDouble() / seg.size
            val s0 = ((a - a0) * ratio).toInt().coerceIn(0, out.size)
            val e0 = (out.size - ((b1 - b) * ratio).toInt()).coerceIn(s0, out.size)
            parts += out.copyOfRange(s0, e0)
        }
        if (parts.size == 1) return parts[0]
        val total = FloatArray(parts.sumOf { it.size }); var o = 0
        for (pt in parts) { System.arraycopy(pt, 0, total, o, pt.size); o += pt.size }
        return total
    }

    /** 在每个约 30 s 处的 ±5 s 内找 20 ms 窗口绝对值和最小的位置（10 ms 步进） */
    private fun quietCuts(a: FloatArray, sr: Int, segSec: Int = 30, querySec: Int = 5): List<Int> {
        val seg = segSec * sr; val q = querySec * sr
        if (a.size <= seg + q) return emptyList()
        val pre = DoubleArray(a.size + 1); for (i in a.indices) pre[i + 1] = pre[i] + kotlin.math.abs(a[i])
        val half = sr / 100; val step = sr / 100
        val cuts = ArrayList<Int>(); var last = 0; var pos = seg
        while (pos < a.size - q) {
            val lo = maxOf(pos - q, last + 5 * sr, half); val hi = minOf(pos + q, a.size - sr, a.size - half)
            if (lo >= hi) break
            var best = lo; var bv = Double.MAX_VALUE; var i = lo
            while (i <= hi) { val v = pre[i + half] - pre[i - half]; if (v < bv) { bv = v; best = i }; i += step }
            cuts += best; last = best; pos = best + seg
        }
        return cuts
    }

    // ---------------------------------------------------------------- 结果历史 / 导出

    fun listResults(): List<File> = AudioIo.listOutputs(ctx)

    /** 从历史里挑一条作为当前结果（可试听、送麦、导出） */
    fun useResult(f: File) {
        val sec = runCatching { Wav.read(f).let { it.samples.size.toFloat() / it.sampleRate } }.getOrDefault(0f)
        _state.value = _state.value.copy(resultFile = f, resultDisplay = f.name, resultSeconds = sec, elapsedMs = 0L)
    }

    fun deleteResults(fs: Set<File>) {
        fs.forEach { it.delete() }
        if (_state.value.resultFile in fs) _state.value = _state.value.copy(resultFile = null)
        _state.value = _state.value.copy(toast = tr("已删除 {0} 条", fs.size))
    }

    /** 导出：wav 原样，m4a 用系统 AAC 编码；都存进「音乐/MicMask」 */
    fun exportResult(f: File, m4a: Boolean) {
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val src = if (m4a) File(AudioIo.outputDir(ctx), f.nameWithoutExtension + ".m4a").also { dst ->
                    if (!dst.exists()) { val t = System.currentTimeMillis(); AudioIo.encodeM4a(f, dst); L.i("导出 m4a ${dst.length() shr 10}KB 用时 ${System.currentTimeMillis() - t}ms") }
                } else f
                val where = AudioIo.copyToMusic(ctx, src, if (m4a) "audio/mp4" else "audio/wav") ?: src.absolutePath
                _state.value = _state.value.copy(toast = tr("已导出到 {0}", where))
            } catch (t: Throwable) {
                L.e("导出失败", t)
                _state.value = _state.value.copy(error = tr("导出失败：{0}", t.message))
            }
        }
    }

    /** 系统分享（发给 QQ / 微信等） */
    fun shareResult(f: File) {
        runCatching {
            val uri = androidx.core.content.FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", f)
            val i = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                type = if (f.extension == "m4a") "audio/mp4" else "audio/wav"
                putExtra(android.content.Intent.EXTRA_STREAM, uri)
                addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(android.content.Intent.createChooser(i, tr("分享")).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        }.onFailure { L.e("分享失败", it); _state.value = _state.value.copy(error = tr("分享失败：{0}", it.message)) }
    }

    // ---------------------------------------------------------------- 调试通路

    /**
     * DEBUG 专用：耳机回环自测。
     *
     * 外部私有目录放 `LOOPTEST` 文件即触发；待播放音频取 `qq_pending.txt` 第 2 行。
     * 结果写 `looptest_result.txt`（中文 log 在 PowerShell 里会乱码，所以落盘）。
     *
     * 目的：验证「耳机喇叭放的声音能不能被耳机麦收回去」——
     * 这是蓝牙耳机当虚拟麦克风方案的唯一成立条件。
     */
    private fun loopTestIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "LOOPTEST").exists()) return
        L.i("=== LOOPTEST 触发 ===")
        viewModelScope.launch(Dispatchers.Default) {
            val out = File(ext, "looptest_result.txt")
            try {
                // 找待播放音频：qq_pending.txt 第 2 行，或 output 目录里最新的 wav
                val wav = runCatching {
                    val pf = File(ext, "qq_pending.txt")
                    val lines = if (pf.exists()) pf.readText().split("\n") else emptyList()
                    val p = lines.getOrNull(1)?.trim().orEmpty()
                    if (p.isNotEmpty() && File(p).exists()) File(p) else null
                }.getOrNull() ?: File(ext, "output").listFiles()
                    ?.filter { it.extension == "wav" }
                    ?.maxByOrNull { it.lastModified() }

                if (wav == null) {
                    out.writeText("LOOPTEST 失败：找不到可播放的 wav（qq_pending.txt 第 2 行 / output 目录）")
                    L.w("=== LOOPTEST 无音频可播 ===")
                    return@launch
                }
                L.i("LOOPTEST 播放源 = ${wav.absolutePath}")

                val r = HeadsetLoopTest.run(ctx, wav)
                val txt = buildString {
                    appendLine("=== 耳机回环自测结果 ===")
                    appendLine("播放文件     : ${wav.name}")
                    appendLine()
                    appendLine("【第 1 组：A2DP 默认通路】")
                    appendLine("  静音基线   : ${"%.1f".format(r.silentDb)} dBFS")
                    appendLine("  回环时能量 : ${"%.1f".format(r.loopDb)} dBFS")
                    appendLine("  回环增益   : ${"%.1f".format(r.gainDb)} dB")
                    appendLine()
                    appendLine("【第 2 组：主动建立 SCO】")
                    appendLine("  startBluetoothSco 成功 : ${r.scoStarted}")
                    appendLine("  SCO 组增益             : ${r.scoGainDb?.let { "%.1f".format(it) } ?: "未测" } dB")
                    appendLine("  SCO 组输出设备         : ${r.scoOutputDevice.ifEmpty { "未测" }}")
                    appendLine()
                    appendLine("【第 3 组：外放 → 手机自带麦】（耳机路线证伪后的主力路线）")
                    appendLine("  静音基线   : ${"%.1f".format(r.speakerSilentDb)} dBFS")
                    appendLine("  播放时能量 : ${"%.1f".format(r.speakerLoopDb)} dBFS")
                    appendLine("  外放增益   : ${"%.1f".format(r.speakerGainDb)} dB")
                    appendLine("  外放输出设备: ${r.speakerOutputDevice.ifEmpty { "未测" }}")
                    appendLine("  外放结论   : ${r.speakerVerdict}")
                    appendLine()
                    appendLine("实际输出设备 : ${r.outputDevice}")
                    appendLine("实际输入设备 : ${r.inputDevice}")
                    appendLine("录音source   : ${r.audioSource}（3=VOICE_COMMUNICATION）")
                    appendLine("录音采样率   : ${r.sampleRate}")
                    appendLine()
                    appendLine("结论         : ${r.verdict}")
                    appendLine("可用         : ${if (r.ok) "是" else "否"}")
                    appendLine("（第 1/2 组是「蓝牙耳机回环」，已证伪，保留作对照）")
                }
                out.writeText(txt)
                L.i("=== LOOPTEST DONE ===")
                L.i("LOOPTEST 结论：${r.verdict}")
                L.i("LOOPTEST 输出=${r.outputDevice} 输入=${r.inputDevice} gain=${"%.1f".format(r.gainDb)}dB")
            } catch (t: Throwable) {
                out.writeText("LOOPTEST 异常：${t.message}\n${t.stackTraceToString()}")
                L.e("=== LOOPTEST FAILED ===", t)
            }
        }
    }

    /**
     * DEBUG 专用：App 外部私有目录里若存在 `AUTORUN` 文件，则跳过所有 UI 交互，
     * 直接「加载模型 → 导入第一段音频 → 转换 → 存盘」。
     *
     * 模拟器/真机无人值守验证用；release 包里这个文件不存在，自然不触发。
     */
    private fun autoRunIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "AUTORUN").exists()) return
        L.i("=== AUTORUN 触发 ===")
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val e = engine ?: VcEngine(ModelStore.candidateDirs(ctx)).also { engine = it }
                // 线程数可被 <外部目录>/threads.txt 覆盖（调试用）。
                // 背景：ORT 的 INT8 量化 MatMul 结果随 intra_op 线程数【分档变化】
                //   （实测桌面：4/8 -> 一档，12 -> 又一档，>=16 与默认 -> 与基准逐位相同）。
                // PC 基准是 32 线程跑出来的，所以只有 >=16 线程才能逐位复现；
                // 默认 threads=0 表示跟随 ORT 默认（手机上即核心数），数值上等价于「本机档位」。
                val thrFile = File(ext, "threads.txt")
                val threads = if (thrFile.exists()) {
                    thrFile.readText().trim().toIntOrNull()?.also { L.i("autorun> 线程数被 threads.txt 覆盖为 $it") } ?: 0
                } else 0
                // 执行提供器：<外部目录>/ep.txt 写 cpu | xnnpack | nnapi（默认 cpu）
                val epFile = File(ext, "ep.txt")
                val ep = if (epFile.exists()) epFile.readText().trim().lowercase() else "cpu"
                // 算子级 profiling：<外部目录>/profile.txt 存在即开启，结果写入 ort_profile/
                val profDir = if (File(ext, "profile.txt").exists()) File(ext, "ort_profile") else null
                e.load(
                    withIndex = _state.value.useIndex,
                    threads = threads,
                    ep = ep,
                    profileDir = profDir,
                ) { L.i("autorun> $it") }
                // net_g 分块并行度：<外部目录>/parallel.txt 写 1..8（默认 4）
                val parFile = File(ext, "parallel.txt")
                if (parFile.exists()) {
                    val n = parFile.readText().trim().toIntOrNull() ?: 4
                    e.setBlockParallelism(n)
                    L.i("autorun> net_g 块并行度被 parallel.txt 覆盖为 $n")
                }
                _state.value = _state.value.copy(engineLoaded = true, engineLog = "模型加载完成（autorun）\n")

                // 输入二选一：
                //  A) input16k.f32 存在 → 直接用（裸 f32 @16k），用于隔离「前端重采样」这一段，
                //     与 PC 基准 audio16k.f32 完全同源；
                //  B) 否则走正常前端：读 44.1k wav → 重采样 16k → 去直流 → 峰值归一化。
                val inF32 = File(ext, "input16k.f32")
                val samples: FloatArray
                val srcLabel: String
                if (inF32.exists() && inF32.length() > 4096) {
                    val n = (inF32.length() / 4).toInt()
                    samples = Wav.readF32(inF32, n)
                    srcLabel = "input16k.f32(裸,${n}点)"
                    L.i("autorun> 使用裸 16k 输入 ${n} 点")
                } else {
                    val f = scanImportableAudio().firstOrNull()
                        ?: throw IllegalStateException("App 目录里没有音频文件")
                    val d = AudioIo.decodeTo16k(ctx, Uri.fromFile(f))
                    samples = d.samples
                    srcLabel = "${f.name}(原始${d.originRate}Hz)"
                    L.i("autorun> 音频 ${f.name} 原始 ${d.originRate}Hz -> ${d.samples.size} 点")
                }

                // 把真正喂进管线的 16k 波形落盘，便于 PC 侧用同一输入复算（隔离前端差异）
                Wav.writeF32(File(ext, "audio16k_dump.f32"), samples)
                var pk = 1e-9f
                var msum = 0.0
                for (v in samples) { if (abs(v) > pk) pk = abs(v); msum += v }
                L.i("autorun> 管线输入 %d 点 peak=%.5f mean=%.6f".format(samples.size, pk, msum / samples.size))

                // 若提供了基准噪声块，则复用（用于「同输入+同噪声」的严格比对）
                val rndRef = File(ext, "blocks_rnd.f32")
                if (rndRef.exists() && rndRef.length() > 4096) {
                    try {
                        e.installRndFromReference(rndRef)
                    } catch (t: Throwable) {
                        L.e("装载基准噪声失败，改用自生成噪声", t)
                    }
                }

                val cfg = RvcConfig(
                    outSampleRate = 40000,
                    pitchShift = _state.value.pitchShift,
                    indexRate = if (_state.value.useIndex) _state.value.indexRate else 0f,
                    protect = _state.value.protect,
                    sid = _state.value.sid,
                    overlapFrames = _state.value.overlap,
                    topK = 8,
                    seed = 12345L,
                )
                val t0 = System.currentTimeMillis()
                val out = e.convertWithDebugDump(samples, cfg, File(ext, "dbg"))
                val ms = System.currentTimeMillis() - t0
                L.i("分阶段耗时(ms): " + e.timings().entries.joinToString(", ") { "${it.key}=${it.value}" })
                // 原始 f32 输出（未经 16bit 量化），与 out_40000.f32 直接比对
                Wav.writeF32(File(ext, "out_40000_dump.f32"), out)
                val saved = AudioIo.saveWav(ctx, out, 40000, "autorun_40000")
                val srcSec = samples.size / 16000f
                L.i("=== AUTORUN DONE === [$srcLabel] 输出 ${out.size} 点 @40k -> ${saved.file.absolutePath} 用时 ${ms}ms RTF=${"%.3f".format(ms / 1000.0 / srcSec)}")
                _state.value = _state.value.copy(
                    engineLoaded = true, busy = false,
                    srcName = srcLabel,
                    resultFile = saved.file,
                    resultDisplay = saved.displayPath,
                    resultSeconds = out.size / 40000f,
                    elapsedMs = ms,
                )
                if (profDir != null) {
                    // 释放 net_g 会话，强制 ONNX Runtime 把算子级 profile 落盘
                    e.flushProfileAndUnload()
                    L.i("profile flushed -> ${profDir.absolutePath}")
                }
            } catch (t: Throwable) {
                L.e("=== AUTORUN FAILED ===", t)
                _state.value = _state.value.copy(error = "autorun 失败：${t.message}")
            }
        }
    }

    /**
     * TTS 无人值守通路（调试用）。
     *
     * 真机上 `adb shell input text` 无法输入中文，所以合成验证走文件驱动：
     * ```
     * <外部目录>/TTSAUTORUN      存在即触发（内容忽略）
     * <外部目录>/tts_text.txt    要合成的文本（UTF-8）
     * <外部目录>/tts_emo.txt     可选，joy|sad|angry|calm
     * <外部目录>/tts_seed.txt    可选，采样种子（默认 11）
     * ```
     * 结果 wav 落在 `<外部目录>/output/`。
     */
    /**
     * TTS 无人值守通路（仅 debug 包）。
     *
     * 真机上 `adb shell input text` 无法输入中文，所以合成验证走文件驱动：
     * ```
     * <外部目录>/TTSAUTORUN      存在即触发（内容忽略）
     * <外部目录>/tts_text.txt    要合成的文本（UTF-8）
     * <外部目录>/tts_emo.txt     可选，joy|sad|angry|calm（默认 calm）
     * <外部目录>/tts_seed.txt    可选，采样种子（默认 11）
     * <外部目录>/tts_threads.txt 可选，ORT 线程数（默认 4）
     * ```
     * 结果 wav 落在 `<外部目录>/output/tts/`。
     */
    private fun ttsAutoRunIfRequested() {
        if (!BuildConfig.DEBUG) return
        val ext = ctx.getExternalFilesDir(null) ?: return
        if (!File(ext, "TTSAUTORUN").exists()) return
        val textFile = File(ext, "tts_text.txt")
        if (!textFile.exists()) { L.w("TTSAUTORUN 存在但缺 tts_text.txt"); return }
        L.i("=== TTSAUTORUN 触发 ===")
        viewModelScope.launch(Dispatchers.Default) {
            try {
                val text = textFile.readText(Charsets.UTF_8).trim()
                val emo = File(ext, "tts_emo.txt").let {
                    if (it.exists()) it.readText().trim().lowercase() else "calm"
                }
                val seed = File(ext, "tts_seed.txt").let {
                    if (it.exists()) it.readText().trim().toLongOrNull() ?: 11L else 11L
                }
                val thr = File(ext, "tts_threads.txt").let {
                    if (it.exists()) it.readText().trim().toIntOrNull() ?: 4 else 4
                }
                L.i("tts-autorun> text=\"$text\" emo=$emo seed=$seed threads=$thr")

                // 诊断开关：写 tts_uipath.txt=1 就走**完整 UI 路径**（synthesizeTts），
                // 用来区分「引擎本身的问题」和「UI 编排层的问题」。
                // 用户报「合成失败/闪退」但 AUTORUN 直接调引擎是好的 —— 差异必在编排层。
                if (File(ext, "tts_uipath.txt").let { it.exists() && it.readText().trim() == "1" }) {
                    L.i("tts-autorun> 走 UI 路径（synthesizeTts）")
                    _state.value = _state.value.copy(
                        ttsText = text,
                        ttsEmotion = if (emo in RefFeatureStore.EMOTIONS) emo else "calm",
                    )
                    withContext(Dispatchers.Main) { synthesizeTts() }
                    return@launch
                }

                // 1) 加载引擎（assetsDir == modelDir：文本表与模型同目录）
                val dir = TtsAssetStore.dir(ctx)
                val e = TtsEngine(dir, dir)
                L.i("tts-autorun> " + e.load(thr))

                // 2) 参考特征
                val loaded = RefFeatureStore.load(ctx, emo)
                    ?: throw IllegalStateException("缺少 ref_$emo.refbin")
                val ref = loaded.feat
                L.i("tts-autorun> ref $emo sslLen=${ref.sslLen} prompt=${ref.prompt.size} refer=${ref.refer.size}")

                // 3) 合成
                val refText = RefFeatureStore.REF_TEXTS[emo] ?: ""
                val t0 = System.currentTimeMillis()
                val (audio, tm) = e.synthesize(
                    text = text,
                    refText = refText,
                    ref = ref,
                    temperature = _state.value.ttsTemperature,
                    topK = _state.value.ttsTopK,
                    topP = _state.value.ttsTopP,
                    repetition = _state.value.ttsRepetition,
                    minSteps = 45,
                    seed = seed,
                    noiseSeed = seed,
                )
                val ms = System.currentTimeMillis() - t0

                var peak = 0f
                var sum = 0.0
                for (v in audio) {
                    val a = kotlin.math.abs(v)
                    if (a > peak) peak = a
                    sum += v.toDouble() * v
                }
                val rms = kotlin.math.sqrt(sum / audio.size.coerceAtLeast(1)).toFloat()

                val savedFile = AudioIo.saveLocalWav(
                    ctx, audio, TtsEngine.SAMPLE_RATE, "tts", "tts_${emo}_aut$seed", normalize = false
                )
                L.i("tts-autorun> 耗时 g2p=${tm.g2pMs} bert=${tm.bertMs} encoder=${tm.encoderMs} " +
                    "prefill=${tm.prefillMs} ar=${tm.arMs}(${tm.arSteps} 步, ${"%.2f".format(tm.msPerStep())}ms/步) " +
                    "vits=${tm.vitsMs} 合计=${ms}ms")
                L.i("tts-autorun> 音频 ${audio.size} 点 @32k = ${"%.2f".format(audio.size / 32000f)}s " +
                    "peak=${"%.4f".format(peak)} rms=${"%.5f".format(rms)}")
                L.i("=== TTSAUTORUN DONE === ${savedFile.absolutePath}")

                // ttsEmotion 必须同步，否则结果卡会显示上一次（或默认）的情绪名，
                // 出现「文件是 sad 却显示平淡」这种对不上的情况。
                _state.value = _state.value.copy(
                    ttsBusy = false,
                    ttsEmotion = if (emo in RefFeatureStore.EMOTIONS) emo else "calm",
                    ttsArSteps = tm.arSteps,
                    ttsMsPerStep = tm.msPerStep(),
                    ttsRms = rms,
                    ttsResultFile = savedFile,
                    ttsResultSeconds = audio.size / 32000f,
                    ttsElapsedMs = ms,
                )
            } catch (t: Throwable) {
                L.e("=== TTSAUTORUN FAILED ===", t)
                _state.value = _state.value.copy(error = "tts autorun 失败：${t.message}")
            }
        }
    }

    override fun onCleared() {
        if (current === this) current = null
        stopVoicePreview()
        AccPreview.unload()
        bench.sessionChanged()
        threadTune.cancel()
        super.onCleared()
        recorder.release()
        engine?.close()
        engine = null
    }

    @Suppress("unused")
    private suspend fun unusedWithContext() = withContext(Dispatchers.Default) { Unit }
}

/** 模型仓库：地址、备注名（空则显示地址）、是否启用 */
data class RepoEntry(val url: String, val name: String = "", val on: Boolean = true) {
    val label: String get() = name.ifBlank { url.substringAfter("://").removeSuffix("/") }
}
