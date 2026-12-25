# MicMask

**安卓端真正的原生实时 AI 变声软件**

中文 | [English](README.en.md)

![MicMask](docs/screenshots/banner.png)

[![Release](https://img.shields.io/github/v/release/Taocrypt/MicMask?label=release)](https://github.com/Taocrypt/MicMask/releases/latest)
[![License](https://img.shields.io/github/license/Taocrypt/MicMask)](LICENSE)
[![Stars](https://img.shields.io/github/stars/Taocrypt/MicMask?style=flat)](https://github.com/Taocrypt/MicMask/stargazers)

MicMask 在手机本地把你的声音实时转换成另一个音色，并直接送进 QQ、微信、游戏等应用的麦克风。对方听到的，就是变声后的声音。

## 为什么选 MicMask

- **无需 Root**：借助 [Shizuku](https://shizuku.rikka.app/) 以 shell 身份注入麦克风，普通手机即可使用。
- **不用虚拟机、不用双开容器**：目标应用正常安装、正常打开，不需要把软件装进虚拟机或分身容器里。
- **真·本地 AI 实时推理**：基于 RVC 音色转换，ONNX Runtime 在手机 CPU 上运行，录音全程不上传。
- **低延迟**：端到端约 300 ms（骁龙 8 Gen 3 标准档实测）。
- **开源免费**：GPL-3.0 协议，无订阅、无内购。

## 功能

- **AI 实时变声**：标准 0.3 秒 / 省电 0.5 秒两档，自动测速选档、跟不上时自动降档；半音偏移、检索比例（index）、静音门限、线程数、推理绑大核等可调；变声中可直接切换音色
- **推理加速（2.1 测试版起）**：声码器可选 ORT / NEON fp16 / 骁龙 NPU，HuBERT 可选上 NPU；NPU 运行库首次使用时经你同意后从官方 Maven 源下载，不随安装包分发
- **一键性能测试**：实测本机后自动采用最快的声码器、HuBERT 后端和特征 / 合成线程数
- **音色微调（实验）**：响度跟随（音量起伏跟原声走）、共振峰偏移（音高不变改厚薄）、相位锁定（减轻块边界的轻微嗒嗒声）
- **导入音色**：社区模型仓库一键下载；手机直接导入 RVC `.pth` + `.index`（本机转换与量化）；兼容 w-okada 导出的 ONNX
- **生效范围**：自动识别任何正在录音的应用，或手动指定目标应用
- **普通变声**：低延迟升降调 + 音色效果，内置男变女、萝莉、御姐、大叔、机器人等预设，自定义预设可用分享码分享
- **虚拟声卡**：场景预设、空间、动态、均衡等效果
- **音效包送麦**：内置 CC0 音效，支持 `.mim3` 音效包的制作、导入与分享
- **文件变声**：整段音频高质量转换，长音频自动分段，可导出或直接送麦
- **文字转语音**：基于 GPT-SoVITS 的本地中文语音合成
- **悬浮窗**：在游戏或聊天界面里切换模式、预设，查看性能
- **普通模式**：没有 Shizuku 时回退为扬声器外放的录播变声
- **应用内更新**：从 GitHub Releases 更新，国内可自动选择下载镜像
- **使用教程**：App 内「设置 → 其他 → 使用教程」，联网自动获取最新版

## 截图

<p align="center">
<img src="docs/screenshots/store/01.png" width="30%"> <img src="docs/screenshots/store/02.png" width="30%"> <img src="docs/screenshots/store/03.png" width="30%">
<img src="docs/screenshots/store/04.png" width="30%"> <img src="docs/screenshots/store/05.png" width="30%"> <img src="docs/screenshots/store/06.png" width="30%">
</p>

宣传图由 [NimoteShot](https://github.com/mobiledevloperlab/nimoteshot) 基于实机截图（`docs/screenshots/01–06.png`）生成。

## 下载

前往 [GitHub Releases](https://github.com/Taocrypt/MicMask/releases/latest) 下载 `MicMask-<版本>-android-arm64-v8a.apk`。已安装的用户可以在 App 内「设置 → 其他 → 关于 MicMask → 检查更新」直接升级。

## 快速开始

1. **安装 MicMask**，首次打开阅读并同意使用说明，允许麦克风权限。
2. **安装并启动 Shizuku**（Android 11+ 可用无线调试启动，无需电脑和 Root），在 MicMask「设置 → 运行模式」选择「Shizuku 模式」并授权。
3. **获取音色**：在「设置 → 模型仓库」添加你信任的仓库后下载音色，或在「变声 → AI 变声」点「导入模型」导入 `.pth` + `.index`。
4. **开始变声**：选中音色，调整音高偏移（男声→女声 +12），点「开始」。
5. **打开 QQ / 微信 / 游戏** 正常语音即可。戴耳机并打开「实时耳返」可以听到自己的变声效果。

详细步骤、参数说明和排错见 **[使用手册](docs/manual.md)**。

## 系统要求

| 项目 | 要求 |
| --- | --- |
| Android | 8.0 及以上；Shizuku 注入模式需要 Android 10 及以上 |
| 架构 | 仅 arm64-v8a |
| 处理器 | 实测设备为骁龙 8 Gen 3、天玑 9400 / 9500；中端芯片建议使用省电 0.5 秒档；骁龙与天玑平台都可选 NPU 加速 |
| 其他 | 实时注入需要 Shizuku；建议佩戴耳机 |

## 已知限制

- 端到端约 300 ms 为骁龙 8 Gen 3 标准档实测；开启 NPU 后天玑 9400 / 9500 与骁龙 8 Gen 3 同档（App 状态行延迟实测约 610–690 ms，见下文 NPU 一节）。其他机型延迟可能更高；性能不足时会自动降到省电档。
- 量化模型相对电脑端有一定音质损失。
- 外放场景可能啸叫，请戴耳机。
- 部分机型的系统音频策略不支持注入，实时变声不可用（可用普通模式录播）。
- 普通模式为扬声器外放，对方可能同时听到原声。
- 无线调试启动的 Shizuku 在手机重启后需要重新启动。

更多问题见手册的 [常见问题与排查](docs/manual.md#常见问题与排查)。

## 模型说明

MicMask **不附带任何音色模型**。在「设置 → 模型仓库」填写仓库地址（models.json 链接、GitHub 或 CNB 仓库），或在 AI 变声页导入本地模型。请只使用你本人的声音或已获得授权的模型。

## NPU 与推理加速

2.1 测试版起，AI 实时变声可以把部分推理交给骁龙 NPU（QNN HTP）；2.1.4-alpha.7 起天玑也可以用 NPU（见本节末）：

- **声码器**：自动 / ORT / NEON fp16 / NPU。自动会实测几种方式取最快；NEON fp16 需要 ARMv8.2 半精度指令。
- **HuBERT 用 NPU**：独立开关；首次使用会在本机改写并编译模型，不比 CPU 快或校验不通过就自动留在 CPU。
- **NPU 组件**：高通 QNN 运行库按高通自己的许可发布，不属于 MicMask 的开源部分，不随 APK 或仓库分发；首次开启时经你同意后，从 Maven Central 或其国内镜像下载官方包并逐个校验。
- 支持的骁龙平台按 SoC 自动匹配 HTP 版本（V68–V81）。
- 天玑（Android 12 及以上，测试中）：声码器、HuBERT 和音高（RMVPE）可以交给天玑 NPU（经 Google LiteRT 调用联发科 NPU）。全部开启后实测 App 状态行延迟：OnePlus（天玑 9400，MT6991）前台 688 ms / 后台 666 ms，Xiaomi（天玑 9500，MT6993）前台 682 ms / 后台 668 ms，与 vivo X100（骁龙 8 Gen 3）前台 610–646 ms / 后台 618–637 ms 相当；开 NPU 前这两台天玑前台为 827–986 ms 和 857 ms。天玑 9300 及更低型号未实测 NPU；NNAPI 和 WebGPU 在天玑 9300 系实测都比 CPU 慢，不接。其他芯片只用 CPU。
- 出错或校验不通过会自动退回 CPU 通路，不影响出声。

各机型实测数据、日志与转换脚本见 [testapps/perftest/results](testapps/perftest/results/README.md)。实测延迟口径：端到端「骁龙 8 Gen 3 标准档实测约 300 ms」；App 状态行延迟骁龙 8 Gen 3 与天玑 9400 / 9500（开 NPU）同为约 610–690 ms。其他机型以你自己的性能测试为准。

## 从源码构建

```sh
./gradlew :app:assembleDebug
```

需要 JDK 17、Android SDK（compileSdk 37）。发版签名通过 `-PsigningProps=signing.properties`（storeFile / storePassword / keyAlias / keyPassword）传入，签名文件不要放进仓库。

推送 `v<版本号>` 标签后，GitHub Actions 会自动构建并发布 Release，说明取自 [CHANGELOG.md](CHANGELOG.md)。App 内置的使用教程在构建时由 `docs/manual.md` 复制生成，只需维护这一份文件。

## 赞赏与交流

- **赞赏**：MicMask 完全免费、开源。喜欢的话可以在 [爱发电](https://afdian.com/a/taocrypt) 支持一下，赞助者会出现在 App 的赞赏墙上，赞助期内 App 不显示推广。
- **QQ 交流群**：780988679
- **问题反馈**：[GitHub Issues](https://github.com/Taocrypt/MicMask/issues)，或 App 内「关于 MicMask → 交流反馈 → 反馈问题」（可附带日志）

## 致谢

按功能分组（与 App「关于 → 参考项目」一致）。

**实时变声**
- [RVC WebUI](https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI)：Retrieval-based Voice Conversion 音色转换
- [atri-vc](https://github.com/spider996/atri-vc)：本项目的起点，实时 RVC 安卓实现
- [mobile-rvc](https://github.com/nasuiyile/mobile-rvc)：手机端实时变声参考；原生 NEON fp16 声码器内核移植自该项目，响度跟随、共振峰偏移、相位锁定三项参数也参考了它的实现（MIT，声明见 NOTICE.md）
- [RVC-Android](https://github.com/ouor/RVC-Android)：安卓端 RVC 推理方案参考

**虚拟声卡**
- [MicUp](https://github.com/papergray/MicUp)：重模块超时自动旁路等思路参考（papergray，MIT），代码自写
- [RNNoise](https://github.com/xiph/rnnoise)：声卡「清理」卡的降噪与语音判定（Xiph.Org，BSD-3-Clause），随 APK 附带
- [Quve](https://github.com/nanbeimerco/Quve)：声卡调音台「伴奏 → 抓取播放」的 Quve 方式：只回环的 AudioPolicy、排除用途写法的混音规则与 sink 回退改编自此项目（nanbeimerco，GPL-3.0），保留其版权声明
- [scrcpy](https://github.com/Genymobile/scrcpy)：伴奏抓取 scrcpy 方式：回环并外放的播放音频源思路参考（Genymobile，Apache-2.0），代码自写
- [ViPER4Shizuku](https://github.com/Jirayu-ninl/ViPER4Shizuku)：伴奏抓取自建录音 sink 时归属 shell 包的做法参考（TheIceJi，GPL-3.0）
- [kX Project](https://github.com/kxproject/kx-audio-driver)：声卡「kX 机架」：FX8010 指令语义与 LOG/EXP 算法依据其头文件与文档，插件微码表抽取自其插件源码并保留各插件版权行（Eugene Gavrilov 等，GPL-2.0 或更高，以 GPL-3.0 随附）；解释器代码自写
- [libjamesdsp](https://github.com/james34602/JamesDSPManager)：声卡「高级」卡的 JamesDSP 音效引擎（james34602，GPL-2.0，按「任一版本」以 GPL-3.0 随附），单独原生库，按需加载
- [RootlessJamesDSP](https://github.com/ThePBone/RootlessJamesDSP)：JamesDSP 原生封装接口与预设导入格式参考（ThePBone，GPL-3.0），代码自写

**声纹变声**
- [MeanVC2](https://github.com/ASLP-lab/MeanVC2)：实验性的声纹变声引擎，零样本流式音色转换（ASLP-lab，代码与权重 Apache-2.0），模型按需下载
- [MeanVC2-ONNX](https://github.com/kiarina/meanvc2_onnx)：MeanVC2 的 ONNX 导出（kiarina，Apache-2.0）；MicMask 的 MeanVC2 流式推理与声纹提取逐行移植自其 meanvc2_onnx
- [Vocos](https://github.com/gemelo-ai/vocos)：MeanVC2 使用的声码器（Copyright (c) 2023 Charactr Inc.，MIT）
- [WavLM](https://github.com/microsoft/unilm/tree/master/wavlm)：说话人编码器的语音表征模型 WavLM-Large（Copyright (c) Microsoft Corporation，MIT）
- [说话人编码器（UniSpeech）](https://github.com/microsoft/UniSpeech/tree/main/downstreams/speaker_verification)：提取音色用的 WavLM-Large + ECAPA-TDNN 说话人验证模型（Microsoft，CC BY-SA 3.0；kiarina 导出为 ONNX 并 int8 量化），按需下载，不随 APK 分发

**文字转语音**
- [GPT-SoVITS](https://github.com/RVC-Boss/GPT-SoVITS)：文本转语音

**音高提取与人声处理**
- [FCPE](https://github.com/CNChTu/FCPE)：可选的快速音高提取模型（MIT），由 MicMask 转成 ONNX 并量化，按需下载
- [Alkove](https://github.com/alkove-ai/alkove)：可选的声纹聚焦（端侧目标人声提取，Apache-2.0），原生库随 APK，模型按需下载
- [GTCRN](https://github.com/Xiaobin-Rong/gtcrn)：AI 变声「输入降噪」默认用的超轻量流式降噪模型（MIT），随 APK 附带
- [android-realtime-voice-isolation](https://github.com/sk2andy/android-realtime-voice-isolation)：GTCRN 在安卓上逐帧流式调用的做法参考（MIT），代码自写

**推理运行时**
- [LiteRT](https://github.com/google-ai-edge/LiteRT)：Google 端侧推理引擎（Apache-2.0），天玑 NPU 声码器（测试中）经它调用联发科 NPU
- [ONNX Runtime](https://github.com/microsoft/onnxruntime)：端侧推理引擎

**系统权限与注入**
- [Shizuku](https://github.com/RikkaApps/Shizuku)：免 Root 获取 shell 权限

**界面组件**
- [Haze](https://github.com/chrisbanes/haze)：柔光玻璃、模糊顶栏与下拉面板的背景模糊（Apache-2.0）
- [Miuix](https://github.com/compose-miuix-ui/miuix)：界面组件库；连续曲率圆角用其 miuix-squircle（Apache-2.0）
- [NetPilot](https://github.com/katiusu/NetPilot)：模糊顶栏、玻璃返回按钮、柔光玻璃底栏、宽屏侧栏、下拉弹窗、按钮弹簧动画与省电时关闭模糊的设计参考（Apache-2.0，部分参数改编，声明见 NOTICE.md）

上游与第三方声明见 [NOTICE.md](NOTICE.md)。

## 免责声明

- 本项目仅供学习与娱乐。禁止用于冒充他人、诈骗、骚扰或任何违法用途，使用者自行承担全部责任。
- 使用他人声音模型前须取得权利人授权；用真人或角色的声音可能涉及他人权益。依法需要标识的合成内容，请按要求标识。
- 伴奏抓取功能仅供在通话、直播、游戏语音中为自己的声音配乐等个人合法用途。禁止利用本功能录制、转存、传播其他 App 中受版权保护的音乐、视频或其他音源，或借此规避任何版权保护措施；由此产生的侵权及其他一切法律后果由使用者自行承担，与本软件及开发者无关。
- 以上为使用提醒，不构成法律意见。

## 许可证

[GPL-3.0](LICENSE)。上游与第三方声明见 [NOTICE.md](NOTICE.md)。

公告、推荐位、反馈与可选匿名统计使用 Beacon SDK（MIT，见 [beacon/LICENSE](beacon/LICENSE)）；源码或本地构建未注入后台地址时自动关闭。
