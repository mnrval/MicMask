# NOTICE

MicMask 以 GNU General Public License v3.0 发布（见 LICENSE）。

## 上游项目

MicMask 由 atri-vc 改造而来，保留其版权与许可声明：

> atri-vc — https://github.com/spider996/atri-vc
> MIT License, Copyright (c) 2026 不太高性能萝卜籽
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

## 第三方组件

Apache-2.0 全文见 notices/Apache-2.0.txt。ui2/glass 下的组件经 Miuzarte/ScrcpyForAndroid（Apache-2.0）移植而来，源文件头部保留了出处。

## 第三方组件 · RVC 实时变声

### mobile-rvc（MIT）

原生 NEON fp16 声码器（`app/src/main/cpp/vocoder/`：conv_f16/conv_f32 卷积内核、线程池、NSF-HiFiGAN 解码器）移植自
[nasuiyile/mobile-rvc](https://github.com/nasuiyile/mobile-rvc)，源文件头部注明了出处与改动。全文见 `notices/mobile-rvc-MIT.txt`：

> mobile-rvc — https://github.com/nasuiyile/mobile-rvc
> MIT License, Copyright (c) 2026 nasuiyile
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

mobile-rvc 的解码器结构又移植自 RVC（mobile-rvc 的 THIRD_PARTY_NOTICES.md 中列出），一并保留其声明，全文见 `notices/RVC-MIT.txt`：

> RVC-Project/Retrieval-based-Voice-Conversion-WebUI — https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI
> MIT License, Copyright (c) 2023 liujing04, Copyright (c) 2023 源文雨, Copyright (c) 2023 Ftps
>
> （许可条款与上文 MIT 相同）

## 第三方组件 · 虚拟声卡

### libjamesdsp（GPL-2.0，按「任一版本」以 GPL-3.0 随附）与 RootlessJamesDSP（GPL-3.0）

声卡「高级」卡的 JamesDSP 引擎（`app/src/main/cpp/jamesdsp/`，编译为单独的 `libmicmask_jdsp.so`，只在启用该卡时加载）随附
libjamesdsp 源码副本，上游作者 James Fung（[james34602/JamesDSPManager](https://github.com/james34602/JamesDSPManager)），
取自 [Audio4Linux/JDSP4Linux](https://github.com/Audio4Linux/JDSP4Linux)（含 ThePBone/JamesDSPManager extensions 分支 subtree 与
EELStdOutExtension，Tim Schneeberger）。上游文件未修改，版权头原样保留；GPL-2.0 原文见 `app/src/main/cpp/jamesdsp/LICENSE`，
来源与逐文件许可见 `app/src/main/cpp/jamesdsp/README.micmask`。上游文件头未限定版本，按 GPL-2.0 第 9 节，MicMask 以 GPL-3.0 发布整个程序。
JNI 封装（`jni_jamesdsp.c`）与 JamesDSP 预设导入（`JdspPresetImport.kt`）的接口思路参考
[ThePBone/RootlessJamesDSP](https://github.com/ThePBone/RootlessJamesDSP)（GPL-3.0，Tim Schneeberger），代码自写、未复制。
声卡效果链里电子管、动态低音、限幅阈值 / 释放的思路同样参考 JamesDSP，代码自写。

### RNNoise（BSD-3-Clause）

声卡「清理」卡的降噪与噪声门 / AGC 的语音判定（`app/src/main/cpp/rnnoise/`，RNNoise v0.1.1，[xiph/rnnoise](https://github.com/xiph/rnnoise)）
随 APK 附带，源码未改动。全文见 `notices/RNNoise-BSD-3.txt`（与 `app/src/main/cpp/rnnoise/COPYING` 相同）：

> rnnoise — https://github.com/xiph/rnnoise
> BSD-3-Clause, Copyright (c) 2017, Mozilla; Copyright (c) 2007-2017, Jean-Marc Valin; Copyright (c) 2005-2017, Xiph.Org Foundation; Copyright (c) 2003-2004, Mark Borgerding

### kX Project（GPL-2.0 或更高，以 GPL-3.0 随附）

声卡「kX 机架」（`app/src/main/cpp/kx/`、`app/src/main/kotlin/com/taocrypt/micmask/kx/`）：FX8010 指令语义、LOG/EXP 算法与 SKIP/CCR 用法
依据 [kxproject/kx-audio-driver](https://github.com/kxproject/kx-audio-driver) 的 `h/interface/dsp.h`、`dspnames.h`、`plgmath.h` 与 `www/help/dane.htm`，
解释器为自写代码。插件微码表 `app/src/main/assets/kxfx/microcode.txt` 由 `tools/kx/gen_microcode.py` 从 kX 插件源码（`da_*.cpp`）抽取，
每个插件的原版权行（含部分 APS 插件的 “E-mu Systems/Creative Technology, Ltd.” 行）原样保留在该文件的 `P` 行；
`kx/KxPlugins.kt` 的参数换算按 kX 插件 C++ 源码逻辑移植。kX 许可证全文见 `notices/kX-Project-GPL-2.txt`：

> kX Project Audio Driver, DSP Effects and utilities, kX SDK
> Copyright (c) 2001-2014 Eugene Gavrilov and others. GNU GPL v2 or (at your option) any later version.

### MicUp（MIT）

声卡重模块（RNNoise、15 段 EQ、JamesDSP）与 AI 输入降噪 GTCRN 的「预热后连续超预算自动旁路、用户重新打开时清零恢复」
（`app/src/main/kotlin/com/taocrypt/micmask/inject/OverrunGuard.kt`）思路参考 [papergray/MicUp](https://github.com/papergray/MicUp)
的插件看门狗，代码为 Kotlin 自写、未复制。全文见 `notices/MicUp-MIT.txt`：

> MicUp — https://github.com/papergray/MicUp
> MIT License, Copyright (c) 2026 Gray
>
> （许可条款与上文 MIT 相同）

### Quve（GPL-3.0）与 ViPER4Shizuku（GPL-3.0）· 伴奏抓取

声卡调音台「伴奏 → 抓取播放」的「Quve 方式」（`app/src/main/kotlin/com/taocrypt/micmask/inject/AccCaptureQuve.kt`）与混音规则规划
（`inject/AccCapPlan.kt` 的 `planMixRules`、`CAPTURED_USAGES`、`NON_CAPTURED_USAGES`、`MAX_CRITERIA_PER_MIX`）改编自
[nanbeimerco/Quve](https://github.com/nanbeimerco/Quve)（GPL-3.0，v1.11.2 / 提交 54d4720，`AudioLoopbackUserService.kt`）：
uid 2000 进程内只带 `ROUTE_FLAG_LOOP_BACK` 的播放器回环 AudioPolicy、「排除其余用途」写法（保留拔耳机暂停）与超过 20 条时的退路、
`excludeMixRule` 排除 uid、`registerAudioPolicyStatic` 注册、`createAudioRecordSink` 拿不到时按 `REMOTE_SUBMIX` + `addr=` + `SUBMIX_FIXED_VOLUME` 自建 sink、
本进程低延迟 AudioTrack 回放原声。自建 sink 归属 shell 包的做法参考
[Jirayu-ninl/ViPER4Shizuku](https://github.com/Jirayu-ninl/ViPER4Shizuku) 的 `capture-shizuku`（GPL-3.0，Copyright (C) 2026 TheIceJi）。
两者与 MicMask 同为 GPL-3.0，借用代码的文件头保留来源与许可说明，许可全文即本仓库 `LICENSE`。
「scrcpy 方式」（`inject/AccCapture.kt`）思路参考 [Genymobile/scrcpy](https://github.com/Genymobile/scrcpy)（Apache-2.0）的 playback 音频源，代码自写、未复制。
感谢 Quve、ViPER4Shizuku 与 scrcpy 的作者。

## 第三方组件 · 声纹变声（MeanVC2）

### MeanVC2 声纹变声（实验，feat/meanvc2；模型按需下载，不随 APK 分发）

实验性的「声纹音色」实时变声与「提取声纹」使用 MeanVC2 的 ONNX 导出。模型文件放在官方模型仓库（CNB `taocrypt/MicMask` 与魔搭镜像）`meanvc2/` 目录，
附上游的 NOTICE 与许可全文，清单为 `meanvc2/hashes.json`；只在用户使用时从用户添加的模型仓库下载并校验 sha256，不包含在本仓库与 APK 中。
上游：Hugging Face `kiarina/MeanVC2-ONNX`（revision `2db97430c6e315a819daa30e255e14615205a3d1`）。

- **MeanVC2**（转换图 fbank / asr / gtm / dit / vocos）：MeanVC2: Robust Low-Latency Streaming Zero-Shot Voice Conversion，
  Guobin Ma, Yuxuan Xia, Yuepeng Jiang, Dake Guo, Hanke Xie, Jingbin Hu, Yanbo Wang, Lei Xie, Pengcheng Zhu（ASLP@NPU 等）。
  代码 https://github.com/ASLP-lab/MeanVC2 （commit 13acf84c1bf135ea5edad9c245b345289b06b33e，README 声明 Apache-2.0），
  权重 https://huggingface.co/ASLP-lab/MeanVC2 （revision 39cdd19522fe896c227da691314d9a0e3b995486，Apache-2.0）。Apache-2.0 全文见 notices/Apache-2.0.txt。
- **MeanVC2-ONNX / meanvc2_onnx**（kiarina，Apache-2.0）：ONNX 导出与 int8 量化；MicMask 的 `MeanVc2Stream.kt`（流式推理）与 `MeanVc2Speaker.kt`（声纹提取）
  逐行移植自 https://github.com/kiarina/meanvc2_onnx 的 lib/src/stream.dart、lib/src/speaker.dart 与 tool/onnx_stream.py。
- **Vocos** 声码器架构：Copyright (c) 2023 Charactr Inc.，MIT License，https://github.com/gemelo-ai/vocos ，全文见 notices/MIT-Vocos.txt。
- WeNet（Fast-U2++ 流式 ASR 编码器架构，Apache-2.0，https://github.com/wenet-e2e/wenet ）；F5-TTS（MeanVC2 所基于的 DiT 主干，https://github.com/SWivid/F5-TTS ）；
  fbank 的梅尔滤波器取值来自 torchaudio（BSD-2-Clause，https://github.com/pytorch/audio ）。
- **说话人编码器**（`meanvc2/speaker/speaker.int8.onnx`，只在「提取声纹」时下载）：**Creative Commons Attribution-ShareAlike 3.0 Unported（CC BY-SA 3.0），不是 Apache-2.0。**
  Microsoft 在 microsoft/UniSpeech 发布的 WavLM-Large + ECAPA-TDNN 说话人验证模型（wavlm_large_finetune.pth，
  https://github.com/microsoft/UniSpeech/tree/main/downstreams/speaker_verification ，仓库许可 CC BY-SA 3.0），即 MeanVC2 代码用于参考音色的检查点。
  - **WavLM-Large**：Copyright (c) Microsoft Corporation，MIT License（notices/MIT-WavLM.txt），https://github.com/microsoft/unilm/tree/master/wavlm
    （权重来自 https://huggingface.co/s3prl/converted_ckpts ，revision 8cad0b370e7e35f8d56951d95d2be036ea85510c）
  - WavLM 模型代码来自 s3prl（Apache-2.0，https://github.com/s3prl/s3prl ，commit ec8064b5889f81ca460fbe2c094ce576a6f120b7）
  - ECAPA-TDNN 模型代码来自 MeanVC2 仓库（preprocess/models/ecapa_tdnn.py）
  - 改动（由 kiarina 完成）：导出为单条波形输入的 ONNX（隐藏层与层加权与上游相同），speaker.int8.onnx 对 MatMul/Gemm 权重做 int8 量化。修改后的文件以 CC BY-SA 3.0 发布。
  - 许可全文见 notices/CC-BY-SA-3.0-UniSpeech.txt（https://creativecommons.org/licenses/by-sa/3.0/ ）。App 内首次提取声纹时弹窗显示该署名与许可，用户须勾选「已取得声音本人同意」后才可下载使用。
  - 提取出的声纹（256 个数）保存在本机，可随音色导出包分享；导入方无需下载编码器。

原作者不为本应用背书。只可提取本人或已取得声音本人同意的声音。

### LavaSR / NovaSR 高频补全（Apache-2.0，按需下载，不随 APK 分发）

AI 变声页「高级 → 实验功能 → 高频补全」（选中声纹音色时显示，默认关）把 MeanVC2 的 16 kHz 输出补到 48 kHz 全频带，使用下面两个模型。模型文件放在官方模型仓库 `meanvc2/sr/` 目录
（`lavasr_v2.fp16.onnx`、`lavasr_v2.int8.onnx`、`novasr.onnx`，清单 `meanvc2/hashes.json` 的 `sr_lavasr_fp16` / `sr_lavasr_int8` / `sr_novasr`），
只在用户打开开关并确认后从用户添加的模型仓库下载，不包含在本仓库与 APK 中。Apache-2.0 全文见 notices/Apache-2.0.txt。

- **LavaSR**（enhancer_v2）— Copyright Yatharth Sharma，Apache License 2.0。代码 https://github.com/ysharma3501/LavaSR ，权重 https://huggingface.co/YatharthS/LavaSR 。
  网络结构基于 Vocos（MIT，见上文与 notices/MIT-Vocos.txt）。
- **NovaSR** — Copyright 2026 Yatharth Sharma，Apache License 2.0。代码 https://github.com/ysharma3501/NovaSR ，权重 https://huggingface.co/YatharthS/NovaSR （pytorch_model_v1.bin）。
  上游 NOTICE：This product includes software developed by Yatharth Sharma https://github.com/ysharma3501
- 修改说明（Apache-2.0 第 4(b) 条）：由 MicMask 从 PyTorch 权重转换为 ONNX（opset 17）；LavaSR 只导出主干与频谱头（梅尔、ISTFT、8 kHz 分频合并在 App 内用 Kotlin 实现，
  `BweDsp.kt`），fp16 与 int8（MatMul / Gemm 动态量化）为派生版本；NovaSR 把插值调用改写为按比例插值以支持可变长度，数值不变。

原作者不为本应用背书。

## 第三方组件 · 音高提取与人声处理

### FCPE 音高模型（MIT，按需下载，不随 APK 分发）

实时变声的可选「音高算法 → FCPE」使用 torchfcpe 0.0.4 自带的 FCPE 模型 `fcpe_c_v001`。ONNX 导出与 INT8（静态 QDQ）量化由 MicMask 完成，
得到 `fcpe_q8.onnx`（14,787,314 字节，sha256 `46c0e81a0d115e068f49df8d957fb29cc19d7e101b23013ce933e190de84f7e6`），
托管在官方模型仓库（CNB `taocrypt/MicMask` 与魔搭镜像，`base/` 目录，附 `LICENSE-FCPE.txt`，清单 `pitch` 段），只在用户选择 FCPE 时从用户添加的模型仓库下载，不包含在本仓库与 APK 中。
mel 前端与 local_argmax 解码（`core/Fcpe.kt`）按 torchfcpe 源码用 Kotlin 重写。MIT 全文见 notices/FCPE-MIT.txt。

> FCPE — https://github.com/CNChTu/FCPE （PyPI: torchfcpe）
> MIT License
> Copyright (c) 2023 CN_ChiTu

### Alkove（声纹聚焦，Apache-2.0：代码与模型权重）

可选功能「声纹聚焦（Alkove）」（`AlkoveFocus.kt` / `AlkoveStore.kt`，默认关闭）通过 Maven 依赖 `ai.alkove:alkove:0.5.0`
（仓库 https://maven.alkove.ai ）调用 Alkove 的端侧声纹聚焦，APK 中包含其原生库 `libalkove.so`（仅 arm64-v8a）。
模型 `alkove-focus-1.alk`、`alkove-cue-1-preview.alk`、`alkove-timbre-1.alk` 不包含在本仓库与 APK 中，
只在用户选择该功能或注册声纹时，按 SDK 0.5.0 钉定的 revision 从 Hugging Face（或其镜像 hf-mirror.com）下载并校验 sha256。
Alkove 的代码与模型权重均以 Apache License 2.0 发布（全文见 `notices/Apache-2.0.txt`），其 NOTICE 原文收录于 `notices/alkove-NOTICE.txt`。

> Alkove — https://github.com/alkove-ai/alkove · https://alkove.ai
> Copyright 2026 Eddy Bordi. Licensed under the Apache License, Version 2.0
>
> 模型：https://huggingface.co/alkove-ai/alkove-focus-1 （revision 69075e5）、
> https://huggingface.co/alkove-ai/alkove-cue-1-preview （revision 0e1f303）、
> https://huggingface.co/alkove-ai/alkove-timbre-1 （revision cb87ad7），均为 Apache License 2.0
>
> alkove-focus-1 由 GTCRN 检查点（https://github.com/Xiaobin-Rong/gtcrn ，在 DNS3 上训练）继续训练而来：
> MIT License, Copyright (c) 2024 Rong Xiaobin（全文见 `notices/alkove-NOTICE.txt`）
>
> libalkove.so 中 alkove-core 的文本表（crates/core/src/text/tables.rs）派生自 Unicode Character Database 16.0：
> Unicode License v3, Copyright © 1991-2024 Unicode, Inc.（全文见 `notices/alkove-NOTICE.txt`）

本功能的接入思路参考了一位用户转来的 Alkove 接入提案（alkove-micmask.patch 及其说明）：在实时变声链路里、RVC 之前插入 Alkove Focus，
在 App 里用 Timbre 注册声纹后交给注入进程使用。本仓库按现有架构重新实现（模型改为运行时下载、与声纹门限并列为下拉选项、经 tune 参数传声纹）。
感谢 Eddy Bordi 与 Alkove 项目、Rong Xiaobin（GTCRN），以及提出该提案的用户。

### TorchGate / noisereduce（MIT）

输入/输出降噪（`app/src/main/kotlin/com/taocrypt/micmask/TorchGate.kt`，Kotlin 重写并改为噪声谱持续跟踪）参考了 RVC WebUI 中的
[TorchGate](https://github.com/RVC-Project/Retrieval-based-Voice-Conversion-WebUI/tree/main/tools/torchgate)（作者 Asaf Zorea，随 RVC 以 MIT 许可发布，声明见上文 `notices/RVC-MIT.txt`），其谱门限算法源自
[timsainb/noisereduce](https://github.com/timsainb/noisereduce)。全文见 `notices/noisereduce-MIT.txt`：

> noisereduce — https://github.com/timsainb/noisereduce
> MIT License, Copyright (c) 2019, Tim Sainburg
>
> （许可条款与上文 MIT 相同）

### GTCRN（MIT）与 android-realtime-voice-isolation（MIT）

AI 变声「输入降噪」的默认算法（`core/src/main/kotlin/micmask/core/GtcrnStream.kt`）使用 GTCRN 流式模型
`core/src/main/resources/micmask/gtcrn.onnx`（352 KB），取自 [Xiaobin-Rong/gtcrn](https://github.com/Xiaobin-Rong/gtcrn) 的
`stream/onnx_models/gtcrn.onnx`，sha256 `f648b02f2d7ff96ebcb0eec2219688a08ed12fe7e3d50f248605a90eba8cad17`，未改动；
权重的许可按该仓库整体的 MIT 许可理解。全文见 `notices/GTCRN-MIT.txt`：

> gtcrn — https://github.com/Xiaobin-Rong/gtcrn
> MIT License, Copyright (c) 2024 Rong Xiaobin
>
> （许可条款与上文 MIT 相同）

在 Android 上逐 hop 流式调用这个模型（512 点 sqrt-Hann STFT、hop 256、三个缓存张量跨帧传递、混回原声）的做法参考了
[sk2andy/android-realtime-voice-isolation](https://github.com/sk2andy/android-realtime-voice-isolation)（MIT），代码为 Kotlin 自写。全文见
`notices/android-realtime-voice-isolation-MIT.txt`：

> android-realtime-voice-isolation — https://github.com/sk2andy/android-realtime-voice-isolation
> MIT License, Copyright (c) 2026 André Naumann
>
> （许可条款与上文 MIT 相同）

### 3D-Speaker CAM++ 说话人嵌入模型（Apache-2.0，按需下载，不随 APK 分发）

可选功能「声纹门限」使用 3D-Speaker 的 CAM++ 中文通用说话人确认模型（`speech_campplus_sv_zh-cn_16k-common`，约 20 万说话人训练，输出 192 维嵌入），
ONNX 版本由 k2-fsa/sherpa-onnx 导出。模型文件 `3dspeaker_speech_campplus_sv_zh-cn_16k-common.onnx`（28,281,139 字节，
sha256 `e6af4d4c444f3dab01d991bb9b7d5af98eb979e329f6c8880a19d5553561ed25`）只在用户打开该功能或录入声纹时从原发布地址下载，
不包含在本仓库与 APK 中。fbank 前处理（`SpeakerFbank.kt`）按 3D-Speaker / torchaudio Kaldi fbank 的参数用 Kotlin 重写。
Apache-2.0 全文见 notices/Apache-2.0.txt。

> 3D-Speaker — https://github.com/modelscope/3D-Speaker
> Copyright 3D-Speaker (https://github.com/alibaba-damo-academy/3D-Speaker). All Rights Reserved.
> Licensed under the Apache License, Version 2.0
>
> 模型：ModelScope iic/speech_campplus_sv_zh-cn_16k-common — https://www.modelscope.cn/models/iic/speech_campplus_sv_zh-cn_16k-common （Apache License 2.0）
> 论文：Hui Wang, Siqi Zheng, Yafeng Chen, Luyao Cheng, Qian Chen. CAM++: A Fast and Efficient Network for Speaker Verification Using Context-Aware Masking. arXiv:2303.00332
>
> ONNX 导出：k2-fsa/sherpa-onnx — https://github.com/k2-fsa/sherpa-onnx （Apache-2.0），
> 发布页 https://github.com/k2-fsa/sherpa-onnx/releases/tag/speaker-recongition-models ，
> 镜像 https://huggingface.co/csukuangfj/speaker-embedding-models

### WebRTC AEC3 / webrtc-aec3-kmp（软件回声消除，MIT + BSD-3-Clause）

可选功能「软件回声消除（实验）」（`SoftAec.kt`，默认关闭）通过 Maven 依赖 `cn.enaium.webrtc.aec3:webrtc-aec3-kmp-android:1.0.3`
调用 WebRTC 的 AEC3 回声消除器，APK 中包含其原生库 `libwebrtc_aec3_jni.so`（仅 arm64-v8a）。

> webrtc-aec3-kmp（Kotlin 绑定与 JNI 层）— https://github.com/Enaium/webrtc-aec3-kmp
> 仓库 LICENSE 为 MIT License, Copyright (c) 2026 Enaium（全文见 `notices/webrtc-aec3-kmp-MIT.txt`）；
> 注意：该库发布到 Maven Central 的 POM 中声明的许可为 BSD-3-Clause，与仓库 LICENSE 不一致，此处两者一并保留。
>
> webrtc-aec3（从 WebRTC 抽出的 AEC3 源码，作为上述库的子模块编译进 .so）— https://github.com/Enaium/webrtc-aec3
> WebRTC — https://webrtc.googlesource.com/src
> BSD 3-Clause License, Copyright (c) 2011, The WebRTC project authors. All rights reserved.（全文见 `notices/WebRTC-BSD-3.txt`）
> WebRTC 另附「Additional IP Rights Grant (Patents)」专利授权声明：上游 webrtc-aec3 子模块未附带该文件，
> 本项目从 WebRTC 官方仓库取得原文收录于 `notices/WebRTC-PATENTS.txt`，适用于 Google 作为 WebRTC 代码包分发的部分。

该原生库中还静态包含以下第三方代码（随 WebRTC 源码一起编译）：

> Abseil C++（`absl/`）— https://github.com/abseil/abseil-cpp
> Apache License 2.0, Copyright The Abseil Authors（全文见 `notices/Apache-2.0.txt`）
>
> JsonCpp（`base/jsoncpp/`，AEC3 用于解析配置 JSON）— https://github.com/open-source-parsers/jsoncpp
> Copyright 2007-2011 Baptiste Lepilleur and The JsonCpp Authors；在承认公有领域的司法辖区为公有领域，其余辖区以 MIT License 发布（全文见 `notices/jsoncpp-LICENSE.txt`）
>
> Ooura FFT（`common_audio/third_party/ooura/fft_size_128/ooura_fft.cc`）— http://www.kurims.kyoto-u.ac.jp/~ooura/fft.html
> Copyright Takuya OOURA, 1996-2001.
> "You may use, copy, modify and distribute this code for any purpose (include commercial use) and without fee. Please refer to this package when you modify this code."
> WebRTC 作者的改动适用上文 WebRTC 许可与专利授权。

感谢 Enaium、WebRTC 项目作者、Abseil 作者、Baptiste Lepilleur 与 JsonCpp 作者、大浦拓哉（Takuya OOURA）。

## 第三方组件 · 系统权限与注入

### VirtuMic（系统权限模块，MIT）

`tools/magisk-module/` 的 Magisk 安装入口（`META-INF/com/google/android/update-binary`、`updater-script`，有改动）
以及「把 App 放进 `system/product/priv-app`、用 `system/product/etc/permissions/privapp-permissions-*.xml`
授予 `MODIFY_AUDIO_ROUTING` / `CAPTURE_AUDIO_OUTPUT`」的模块结构参照
[IndiTheo/VirtuMic](https://github.com/IndiTheo/VirtuMic) 的 `systemless-overlay-module`。
App 侧的「系统权限模式」为本仓库按现有注入服务重新实现，未复制 VirtuMic 的 Kotlin 代码。全文见 `notices/VirtuMic-MIT.txt`：

> MIT License, Copyright (c) 2026 IndiTheo and IndiDevs
>
> Permission is hereby granted, free of charge, to any person obtaining a copy of this software and associated documentation files (the "Software"), to deal in the Software without restriction, including without limitation the rights to use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the Software, and to permit persons to whom the Software is furnished to do so, subject to the following conditions:
>
> The above copyright notice and this permission notice shall be included in all copies or substantial portions of the Software.
>
> THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.

感谢 IndiTheo 与 IndiDevs。

### GlassMic（进程内供音，GPL-3.0）

模块的「进程内供音」（`tools/magisk-module/native/`）参照并改写自
[lm060719/glassmic-module](https://github.com/lm060719/glassmic-module)（GPL-3.0，提交 c33b2d2）：
Zygisk loader 结构（白名单在 `preAppSpecialize` 判定、不在名单立即卸载、按描述符加载后端）、
`AudioRecord::read` / AAudio / OpenSL ES 录音 hook 与格式元数据（JNI `native_start` / `native_release`）、
按流分配的读取器与下采样滤波、ShadowHook 辅助库按描述符加载的做法，以及固定 sha256 的依赖下载脚本。
MicMask 改为：共享通道放在 `/dev/micmask`（专用 SELinux 类型 `micmask_shm`），由 MicMask 的注入服务写入（48 kHz 单声道 s16），
没有 companion / 守护进程；读取端按心跳放行真麦、超出目标延迟前跳、欠载补舒适噪声。两者同为 GPL-3.0，
全文见 `tools/magisk-module/licenses/glassmic-GPL-3.0.txt`。感谢 GlassMic 作者。

模块同时使用 [ShadowHook](https://github.com/bytedance/android-inline-hook) v2.0.1（MIT，Copyright (c) 2021-2026 ByteDance Inc.）
与 [zygisk-module-sample](https://github.com/topjohnwu/zygisk-module-sample) 的 `zygisk.hpp`（ISC，Copyright 2022-2023 John "topjohnwu" Wu），
均在构建时按 `tools/magisk-module/native/deps.lock.json` 固定 sha256 下载，许可全文随模块分发（`licenses/`）。

## 第三方组件 · 界面组件

### Haze（Apache-2.0）

[chrisbanes/haze](https://github.com/chrisbanes/haze) `dev.chrisbanes.haze:haze:1.7.3`（Copyright 2024 Christopher Banes and the Haze project contributors）以 Maven 依赖引入，用于柔光玻璃底栏、宽屏侧栏、模糊顶栏和下拉面板的背景模糊（Android 12+ 为 RenderEffect 模糊，更低版本为半透明底色）。Apache-2.0 全文见 notices/Apache-2.0.txt。

### 界面外壳：模糊顶栏、柔光玻璃底栏、宽屏侧栏、玻璃下拉选择、按钮弹簧（Apache-2.0，部分改编）

`app/src/main/kotlin/com/taocrypt/micmask/ui2/chrome/` 下的文件为 MicMask 按以下项目的设计自行实现，其中少量参数与写法改编自 Apache-2.0 代码，各文件头部注明了出处：

- 设计参考 [katiusu/NetPilot](https://github.com/katiusu/NetPilot)（Apache-2.0，© 2026 远方缘分的天空）：子页顶栏的模糊与左上角圆形玻璃返回按钮、「底栏样式 → 柔光玻璃」、「侧栏样式 → 左侧面板」、设置页下拉选择；宽屏判定条件（`shouldShowSplitPane`）取自其 `ui/util/BlurUtils.kt`；「省电模式时关闭模糊」参考其 `core/PowerSaveWatcher.kt` 的做法（进程内只注册一次 `ACTION_POWER_SAVE_MODE_CHANGED`，`ChromePower.kt` 为 MicMask 自写）。
- NetPilot 的上述效果来自 [compose-miuix-ui/miuix](https://github.com/compose-miuix-ui/miuix) 0.9.5 的 miuix-glass / miuix-ui（Apache-2.0，Copyright 2026 compose-miuix-ui contributors）。MicMask 仍使用 miuix 0.9.4，没有引入 miuix-glass；以下内容改编自其源码：顶栏底带透明度曲线与遮罩色阶、底带外延 10dp 与「前景先测、底带按前景高度铺开」的布局（`GlassTopAppBar.kt`）；弹簧「阻尼 + 响应时间 → 刚度」换算（`MiuixEasing.kt`）及指示器 / 按压 / 下拉弹窗各弹簧取值（`GlassMotion.kt`）；按压缩放公式（`GlassPress.kt`）；指示器左右两边分用前沿 / 后沿弹簧（`GlassNavigationBar.kt`）；下拉面板起始比例、淡入淡出时长与收起模糊（`GlassDropdownPopup.kt` / `GlassMotion.kt`）。
- 连续曲率圆角（`ChromeShapes.kt`）用 miuix 0.9.4 自带依赖 miuix-squircle（Apache-2.0，Copyright 2026 compose-miuix-ui contributors）的 `Path.addSquircleRect`；Miuix 自身组件的超椭圆由其 `LocalSquircleEnabled` 统一开关。

### liquid-glass（MIT）

官网赞赏墙弹幕的液态玻璃折射（`site/vendor/liquid-glass.js`）原样收录自
[deepika-builds/liquid-glass](https://github.com/deepika-builds/liquid-glass)，文件头部注明了出处。全文见 `notices/liquid-glass-MIT.txt`：

> liquid-glass — https://github.com/deepika-builds/liquid-glass
> MIT License, Copyright (c) 2026 Deepika Rao

## 第三方组件 · 其他组件

### 传音二维码与电脑版组件（ZXing、JNA、QR Code generator）

- 手机「传音」扫码配对使用 [ZXing](https://github.com/zxing/zxing)（`com.google.zxing:core`，Copyright ZXing authors）与
  [zxing-android-embedded](https://github.com/journeyapps/zxing-android-embedded)（Copyright JourneyApps），均为 Apache License 2.0（全文见 `notices/Apache-2.0.txt`）。
- 电脑版通过 [JNA](https://github.com/java-native-access/jna) 调用 Windows 接口与原生音频库 `mmaudio.dll`；JNA 以 Apache-2.0 或 LGPL-2.1（及以后版本）双许可发布，MicMask 选用 Apache-2.0（全文见 `notices/Apache-2.0.txt`）。
- 电脑版「接收」二维码由 [Project Nayuki 的 QR Code generator](https://github.com/nayuki/QR-Code-generator) 生成，MIT License，全文见 `notices/qrcodegen-MIT.txt`：

> QR Code generator library — https://www.nayuki.io/page/qr-code-generator-library
> Copyright (c) Project Nayuki. (MIT License)

### Tailscale 远程组网插件（不随安装包分发）

`plugins/tailscale/` 是可选的远程组网插件（基于 [tailscale.com](https://github.com/tailscale/tailscale) 的 Go 库，BSD-3-Clause，Copyright (c) 2020 Tailscale Inc & contributors）。
插件**不包含在 APK 与电脑版安装包中**，作为独立文件单独发布；每个平台的插件自带完整第三方许可清单
`micmask-tailscale-<版本>-<平台>-licenses.txt`（由 CI 生成，随插件一起发布），详见插件目录的 `README.md`（含 tailscale.com 的 BSD-3-Clause 原文）。「Tailscale」是 Tailscale Inc. 的商标，MicMask 与其无关联。

### MicYou（GPL-3.0-or-later + MicYou Plugin Exception 1.0）

「传音」功能兼容 [MicYou](https://github.com/MicYou-Dev/MicYou) 的局域网协议（握手串、`MicY`/`MicU` 帧格式、Protobuf 消息与字段号、端口与 mDNS 服务类型、会话与心跳规则），
协议编解码与收发逻辑（`app/src/main/kotlin/com/taocrypt/micmask/link/`）参照 MicYou 公开源码重新实现；`tools/micyou_sim.py` 内嵌的 `.proto` 消息定义取自 MicYou 的
`tauri-app/crates/micyou-protocol/proto/network.proto`。感谢 MicYou 作者与贡献者。
同一目录下的 `MmLink*.kt`（MicMask Link 自有协议：SPAKE2 配对、AES-GCM、Opus/PCM，规范见 `docs/link-protocol.md`）为 MicMask 自行设计实现，不含 MicYou 代码。

> MicYou — Turns your Android device into a high-quality PC microphone.
> Copyright (C) 2026 LanRhyme <https://github.com/MicYou-Dev/MicYou>
>
> This program is free software: you can redistribute it and/or modify it under the terms of the GNU General Public License as published by
> the Free Software Foundation, either version 3 of the License, or (at your option) any later version, with the MicYou Plugin Exception.

MicMask 整体按 GPL-3.0 发布；依 GPLv3 第 7 条，MicMask 中参照 MicYou 的部分按普通 GPL-3.0 提供，不附带其插件例外。
「MicYou」是其作者的项目名称，MicMask 只在界面与文档中说明「兼容 MicYou 电脑端」，不用其名称和图标做宣传，也与其作者无关联。

### VB-CABLE（VB-Audio Software，捐赠软件，随电脑版安装包原样附带）

MicMask 电脑版（Windows）的安装包里**原样附带** VB-Audio Software 的官方驱动包 `VBCABLE_Driver_Pack46.zip`（构建时从
https://download.vb-audio.com/Download_CABLE/VBCABLE_Driver_Pack46.zip 下载并校验 sha256，未做任何修改），
用户首次运行未检测到 VB-CABLE 时，可在电脑版里一键以管理员身份安装。

> **VB-CABLE 由 VB-Audio Software（Vincent Burel）提供，是捐赠软件（donationware），欢迎到 [vb-cable.com](https://vb-cable.com) 支持作者。**
> Copyright V.Burel ©2010-2024. All rights reserved.

依据 VB-Audio 的分发条款（https://vb-audio.com/Services/licensing.htm 「VB-CABLE Distribution with another product」，2026-11-28 核对）：
允许把 VB-CABLE 包原样随软件分发，并可嵌入安装程序静默安装，条件是用户能清楚识别 VB-CABLE 是 VB-Audio 的应用、并有机会捐赠；
须写明 VB-CABLE 的来源 www.vb-cable.com 以及「VB-CABLE 是捐赠软件，欢迎参与」。若在企业、机构等专业环境分发，须按数量向 VB-Audio 购买授权。
VB-CABLE A+B、C+D 不可分发，MicMask 不附带。VB-CABLE 不是 GPL 软件，不受 MicMask 的 GPL-3.0 约束；MicMask 与 VB-Audio 无关联。

## 第三方组件许可一览

感谢以上作者。

| 组件 | 许可 |
|---|---|
| mobile-rvc：原生 NEON fp16 声码器内核（app/src/main/cpp/vocoder） | MIT（见上文） |
| mobile-rvc：AI 实时「响度跟随」「共振峰」「相位锁定」的思路与默认值（LiveRvc.kt、PhaseLock.kt，Kotlin 重写，共振峰改为 PSOLA） | MIT（见上文） |
| RVC WebUI：合成器 / 声码器结构（经 mobile-rvc） | MIT（见 notices/RVC-MIT.txt） |
| libjamesdsp（james34602/JamesDSPManager，经 JDSP4Linux）：声卡「高级」卡 JamesDSP 引擎（app/src/main/cpp/jamesdsp，libmicmask_jdsp.so） | GPL-2.0，按「任一版本」以 GPL-3.0 随附（个别文件 MIT / zlib 类等，见 README.micmask） |
| RootlessJamesDSP（ThePBone）：JNI 封装接口与预设导入格式思路（jni_jamesdsp.c、JdspPresetImport.kt，自写） | GPL-3.0（见上文） |
| RNNoise v0.1.1（xiph/rnnoise）：声卡降噪与语音判定（app/src/main/cpp/rnnoise） | BSD-3-Clause（见 notices/RNNoise-BSD-3.txt） |
| MicUp（papergray/MicUp）：重模块超时自动旁路的思路（OverrunGuard.kt，Kotlin 自写，未复制代码） | MIT（见 notices/MicUp-MIT.txt） |
| Quve（nanbeimerco/Quve）：伴奏抓取「Quve 方式」的回环策略、混音规则规划与 sink 回退（AccCaptureQuve.kt、AccCapPlan.kt，改编） | GPL-3.0（见上文） |
| ViPER4Shizuku（TheIceJi）：自建录音 sink 归属 shell 包的做法（AccCaptureQuve.kt，参考） | GPL-3.0（见上文） |
| scrcpy（Genymobile）：伴奏抓取「scrcpy 方式」的播放音频源思路（AccCapture.kt，自写） | Apache-2.0（见 notices/Apache-2.0.txt） |
| TorchGate（RVC WebUI，Asaf Zorea）/ noisereduce：输入/输出谱门限降噪思路（TorchGate.kt，Kotlin 重写） | MIT（见上文） |
| GTCRN 流式模型 gtcrn.onnx（Xiaobin-Rong/gtcrn，AI 输入降噪默认算法）/ android-realtime-voice-isolation：流式接法思路（GtcrnStream.kt，Kotlin 自写） | MIT（见上文） |
| 3D-Speaker CAM++ 说话人嵌入模型（sherpa-onnx 导出的 ONNX，声纹门限按需下载，不随 APK 分发） | Apache-2.0（见上文） |
| webrtc-aec3-kmp：软件回声消除的 Kotlin/JNI 绑定（Maven 依赖，含 libwebrtc_aec3_jni.so） | MIT（POM 写 BSD-3-Clause，见上文） |
| WebRTC AEC3（经 webrtc-aec3-kmp）及其包含的 Abseil / JsonCpp / Ooura FFT | BSD-3-Clause + 专利授权 / Apache-2.0 / MIT 或公有领域 / Ooura 许可（见上文） |
| Alkove SDK `ai.alkove:alkove`（含 libalkove.so）与 Focus / Cue / Timbre 模型权重（声纹聚焦按需下载，不随 APK 分发） | Apache-2.0（Focus 派生自 GTCRN，MIT；文本表 Unicode License v3；见上文） |
| TTS 前端数据表（GPT-SoVITS / pypinyin / g2pW / chinese-roberta 词表） | MIT / MIT / Apache-2.0 / Apache-2.0 |
| LiteRT `com.google.ai.edge.litert:litert:2.4.2` 与 `litert-npu-runtime-mediatek:2.4.2`：天玑 NPU 声码器（测试中）的推理运行时与联发科 NPU 调度库（NeuronAdapter 用手机系统自带的，不随包） | Apache-2.0 |
| ONNX Runtime | MIT |
| Shizuku API / Provider | Apache-2.0 |
| VirtuMic：Magisk 系统权限模块的安装入口与 priv-app / privapp-permissions 结构（tools/magisk-module） | MIT（见上文） |
| GlassMic：模块「进程内供音」的 Zygisk loader / 录音 hook / 读取器结构（tools/magisk-module/native，改写） | GPL-3.0（见上文） |
| ShadowHook v2.0.1：进程内供音的 inline hook（静态链进模块的 libmicmask_zyg.so，另带 libshadowhook_nothing.so） | MIT |
| zygisk-module-sample `zygisk.hpp`：Zygisk API 头文件 | ISC |
| AndroidX / Jetpack Compose | Apache-2.0 |
| Haze `dev.chrisbanes.haze:haze:1.7.3`：背景模糊 | Apache-2.0 |
| Miuix (compose-miuix-ui)：界面组件库；ui2/glass 液态玻璃组件基于其示例工程；miuix-squircle 连续曲率圆角 | Apache-2.0 |
| Miuix 0.9.5 miuix-glass / miuix-ui（compose-miuix-ui）：ui2/chrome 中改编的底带曲线、弹簧参数、按压缩放公式等（见上文） | Apache-2.0 |
| NetPilot（katiusu）：ui2/chrome 模糊顶栏、柔光玻璃底栏、宽屏侧栏、玻璃下拉选择、省电时关闭模糊的设计参考，宽屏判定条件 | Apache-2.0 |
| Kyant0/AndroidLiquidGlass（miuix 示例中液态玻璃效果的来源） | Apache-2.0 |
| Compose Multiplatform（JetBrains）：电脑版界面框架 | Apache-2.0 |
| 内置音效 app/src/main/assets/sfx | CC0 1.0 / 公有领域（见 sfx/LICENSES.md） |
| Concentus `io.github.jaredmdobson:concentus:1.0.2`：「传音」MicMask 自有协议的 Opus 编解码（手机与电脑版共用） | BSD-3-Clause（libopus：Xiph.Org、Skype、CSIRO、Microsoft 等；全文见 notices/concentus-BSD-3.txt） |
| JmDNS `org.jmdns:jmdns`：电脑版局域网发现（mDNS） | Apache-2.0 |
| JSON-java `org.json:json`：电脑版解析 GitHub Release / Beacon 数据 | Public Domain |
| ZXing core `com.google.zxing:core:3.5.3`：「传音」二维码生成与解码（手机） | Apache-2.0（Copyright ZXing authors） |
| zxing-android-embedded `com.journeyapps:zxing-android-embedded:4.3.0`：「传音」扫码界面（手机） | Apache-2.0（Copyright JourneyApps） |
| JNA `net.java.dev.jna:jna:5.15.0`（含 jnidispatch.dll）：电脑版调用 Windows 系统接口 / 原生音频库 | Apache-2.0 或 LGPL-2.1+ 双许可，MicMask 按 Apache-2.0 使用 |
| QR Code generator（Project Nayuki）`io.nayuki:qrcodegen:1.8.0`：电脑版「接收」二维码生成 | MIT（全文见 notices/qrcodegen-MIT.txt） |
| Tailscale 远程组网插件（`plugins/tailscale`，基于 tailscale.com Go 库）：**不随 APK / 电脑版安装包分发**，单独发布 | 插件代码 GPL-3.0；Tailscale 为 BSD-3-Clause，其余依赖见随插件发布的 `micmask-tailscale-<版本>-<平台>-licenses.txt` |

## 模型与声音

本仓库与发行版 APK 不包含任何音色模型。用户自行导入或通过自填仓库下载的模型，其权利归各自权利人所有，使用者须确保拥有使用授权。

## 名称与图标

「MicMask」名称与图标仅用于标识本项目。基于本项目的修改版请使用不同的名称与图标，避免与官方版本混淆。

## RVC 性能测试人声

`core/src/main/resources/micmask/bench-speech.wav` 取自 John F. Kennedy 于 1961 年 1 月 20 日发表的就职演说录音，由 John F. Kennedy Presidential Library and Museum 收藏。音频来源页将录音标为美国联邦政府公共领域作品。节选原录音的 94.300 至 100.300 秒，重采样为 48 kHz 单声道 PCM16，首尾各淡化 5 ms 供循环回放。[录音来源与权利说明](https://commons.wikimedia.org/wiki/File:JFK_inaugural_address.ogg)
