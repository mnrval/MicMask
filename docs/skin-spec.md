# MicMask 皮肤包规范 `.mkxs`（v1）/ MicMask skin package spec `.mkxs` (v1)

> 状态：**v1 定稿，已实现**（2.1.4-alpha.15 起，feat/kx-rack）。用于「kX 机架」悬浮调音台的紧凑态与展开机架页。
> Status: **v1 final, implemented** (since 2.1.4-alpha.15, feat/kx-rack). Skins style the kX rack floating mixer (compact view and expanded rack page).
>
> 实现位置 / Implementation：校验与模型 `app/src/main/kotlin/com/taocrypt/micmask/skin/SkinPackage.kt`、`SkinMedia.kt`、`SkinModel.kt`、`SkinJson.kt`（纯 Kotlin，单测 `SkinPackageTest`）；
> 渲染 `SkinView.kt`、`SkinAnim.kt`、`SkinVideo.kt`；存储 `SkinStore.kt`；悬浮窗 `KxMixerService.kt`。内置默认皮肤由 `tools/skin/make_default_skin.py` 生成。

扩展名一律为 `.mkxs`（MicMask kX Skin）。
导入筛选 MIME：`application/zip`、`application/x-zip-compressed`、`application/octet-stream`、`*/*`（系统多半不认识 `.mkxs`）；
分享 / 导出：MIME `application/zip`，文件名保持 `.mkxs`。
The extension is always `.mkxs`. Import pickers accept `application/zip`, `application/x-zip-compressed`, `application/octet-stream` and `*/*`;
sharing uses MIME `application/zip` while keeping the `.mkxs` file name.

## 1. 包结构 / Package layout

`.mkxs` 是普通 zip（只支持 Stored / Deflate；不支持加密、分卷、ZIP64）。根目录只允许：
A `.mkxs` is a plain zip (Stored / Deflate only; no encryption, split archives or ZIP64). Only these are allowed:

```
manifest.json        必需 / required
layout/*.json        布局与样式（compact.json 必需；rack.json、styles.json 可选）/ layouts and styles
img/*                PNG / APNG（.png .apng）、JPEG（.jpg .jpeg）、WebP（含动态）、GIF
font/*               TTF / OTF（单字体；不收 .ttc / WOFF）
video/*              MP4（只取视频轨）
```

目录条目会被忽略；其他任何文件都会让整包被拒收。Directory entries are ignored; any other file rejects the whole package.

**禁止脚本 / No scripts**：`.js .mjs .html .htm .xhtml .svg .dex .so .jar .apk .class .kt .kts .lua .py .sh .bat .cmd .exe .dll .wasm .php .jsp`
等可执行或可带脚本的内容一律拒收（另有上面的白名单兜底）。JSON 里没有任何表达式求值；文字按纯文本显示，不解析 HTML / Markdown。
Executable or script-capable content is rejected (on top of the whitelist above). JSON is never evaluated; text is drawn as plain text.

## 2. 导入校验 / Import validation

先读 zip 中央目录，按声明值在解压前拒收；解压时再按声明大小封顶并核对 CRC。任何一项不过就**整包拒收**并给出原因，不部分导入。
The central directory is checked before anything is inflated; inflation is capped at the declared size and CRC-checked. Any failure rejects the **whole** package with a reason.

| 项 / Check | 上限 / Limit |
|---|---|
| 包大小 / package size | 32 MiB |
| 条目数 / entries | 512 |
| 单文件解压后 / per file (uncompressed) | 16 MiB；JSON 512 KiB；字体 4 MiB |
| 解压总大小 / total uncompressed | 64 MiB |
| 压缩比 / compression ratio | 解压后 > 64 KiB 的条目，压缩比 > 100 拒收（防 zip 炸弹）/ entries > 64 KiB with ratio > 100 are rejected |
| 路径 / paths | 相对路径，字符只能是 `[A-Za-z0-9._/-]`，≤ 160 字符、≤ 4 段；拒绝 `..`、`.`、空段、`/` 开头、反斜杠、符号链接、重复名（不区分大小写）、本地头与目录不一致 |
| 图片 / images | 文件头须与扩展名一致；宽高 ≤ 2048 × 2048；动图（GIF / 动态 WebP / APNG）≤ 300 帧 |
| 视频 / video | MP4，须有视频轨；分辨率 ≤ 1080p（长边 ≤ 1920、短边 ≤ 1080，横竖屏均可）；时长 ≤ 30 s；音轨忽略 |
| 字体 / fonts | 每个 ≤ 4 MiB，最多 4 个；须为 TrueType / OpenType 文件头 |
| JSON | UTF-8；≤ 512 KiB / 个；嵌套 ≤ 32 层 |

同一 `id` 的皮肤再次导入会替换旧的；不能使用内置默认皮肤的 id `micmask.default`。
Re-importing a skin with the same `id` replaces it; the built-in id `micmask.default` is reserved.

## 3. manifest.json

```json
{
  "format": 1,
  "id": "com.example.darkwood",
  "name": "Darkwood",
  "version": "1.0.0",
  "author": "someone",
  "layouts": { "compact": "layout/compact.json", "rack": "layout/rack.json" },
  "styles": "layout/styles.json",
  "fonts": { "title": "font/Title.otf" },
  "maxFps": 30
}
```

| 键 / Key | 说明 / Meaning |
|---|---|
| `format` | 必须为 `1` / must be `1` |
| `id` | `[A-Za-z0-9._-]{1,64}` |
| `name` | 1–64 字符 / chars |
| `layouts` | `compact` 必需，`rack` 可选（缺省用内置默认皮肤的机架页）；路径须在 `layout/` 下 / `compact` required, `rack` optional (falls back to the built-in rack page) |
| `styles` | 可选，样式文件（`layout/` 下）/ optional style file under `layout/` |
| `fonts` | 字体名 → `font/` 下的文件；样式里用字体名引用 / font name → file under `font/` |
| `maxFps` | 动图 / 视频的帧率上限，1–60，默认 30 / frame-rate cap for animations and video, 1–60, default 30 |

## 4. 布局 / Layout

```json
{
  "size": [300, 168],
  "background": { "image": "img/bg.webp", "fit": "cover", "class": "panel", "style": { "radius": 14 } },
  "controls": [
    { "id": "master", "type": "toggle", "rect": [12, 12, 44, 26], "bind": { "action": "kx.on" } },
    { "id": "k0", "type": "knob", "rect": [12, 48, 56, 56], "bind": { "param": "kx:main=0" }, "class": "knobBig" },
    { "id": "n0", "type": "label", "rect": [6, 106, 68, 16], "bind": { "param": "kx:main=0", "value": "param.name" } },
    { "id": "vu", "type": "meter", "rect": [282, 48, 8, 72], "bind": { "meter": "out" } }
  ],
  "list": { "rect": [8, 44, 304, 388], "rowHeight": 40, "title": "rowTitle", "slider": "rowSlider", "toggle": "rowToggle", "label": "rowLabel" }
}
```

- 坐标单位 dp，原点左上；`size` 每边 48–2048；按容器宽度等比缩放。Units are dp from the top-left; `size` is 48–2048 per side; scaled to the container width.
- `rect` = `[x, y, 宽 w, 高 h]`。最多 256 个控件；`id` 为 `[A-Za-z0-9_-]{1,40}`，同一布局内不重复。Up to 256 controls; ids are unique.
- `background`：`image`（图片，可九宫格）或 `video`（`video/` 下的 MP4）；`fit` = `cover` | `contain` | `stretch`；颜色 / 渐变 / 圆角 / 描边写在 `style` / `class`。
- `list`（只在 `rack` 布局里有意义）：逐插件参数列表的区域与行高（24–200），四种行各用一个样式类：插件标题行（带运行 / 旁路开关）、参数滑块、开关、参数名。列表竖向滑动滚动、横向拖动调参数。
  `list` (rack layout only) is the per-plugin parameter list: title rows (with run/bypass switch), slider rows, switch rows and labels each take a style class. Vertical drag scrolls, horizontal drag adjusts.

### 控件类型 / Control types

| 类型 / Type | 绑定要求 / Binding | 说明 / Notes |
|---|---|---|
| `knob` | `param` | 上下拖动调值（左右微调）；起止角 `knobAngle` / drag vertically |
| `slider` | `param` | 宽 ≥ 高为横向，否则竖向；点按 / 拖动到位置 / horizontal if w ≥ h |
| `button` | `action` | 按下态 `states.pressed` / pressed state |
| `toggle` | `action` 或 `param` | `states.on` / `states.off`，或轨道 + 滑块 / on/off images or track + thumb |
| `meter` | `meter` | 高 ≥ 宽为竖向 / vertical if h ≥ w |
| `xy` | `x` 与 `y`（或 `param` + `y`） | 二维拖动，同时改两个参数 / two parameters at once |
| `label` | 可选 `value` / `text` | 固定文字或显示绑定内容 / fixed text or a bound value |
| `image` | — | 只显示图片（`style.image` 或 `states.normal`）/ image only |

### 绑定 / Bindings（`bind`）

- `param` / `x` / `y`：`kx:slot=<插件 id>:p=<参数下标>`（某套机架里固定的插件，id 即 .kx 里的 `pgm_N`），
  或 `kx:main=<n>`（第 n 个「主参数」：App 从当前机架里按名字优先级挑出的输出 / 增益 / 湿声 / 混响电平 / 电平 / 音高 / 阈值等，适合不针对某套机架的通用皮肤）。
  `kx:slot=<pgm>:p=<index>` targets a fixed plugin of a rack; `kx:main=<n>` is the n-th "main parameter" picked by the app (output / gain / wet / level …), for rack-agnostic skins.
- `action`：`kx.on`（总开关）、`kx.prev` / `kx.next`（上 / 下一套机架）、`mixer.collapse`（收成小球）、`mixer.expand`（紧凑态）、`mixer.rack`（紧凑态 ↔ 机架页）、`mixer.lock`（锁定 / 解锁位置）、`mixer.app`（打开 App）。
- `meter`：`in` / `out`（kX 级输入 / 输出峰值，-60…0 dBFS）、`kx.load`（kX 级负载：约 1 s 窗口内 块耗时 / 块时长 的平均）、`kx.gain`（机架总增益估计，-24…+24 dB）。
- `value`（label）：`rack.name`、`param.name`、`param.value`（配合 `param`）、`kx.gain`、`kx.state`（运行状态 / 增益过高 / 超时自动旁路提示；运行中带负载与延迟）、
  `kx.load`（「负载 18%（峰 31%）」：约 1 s 窗口平均与峰值，约每秒刷新）、`kx.latency`（「延迟 约 42 ms」：端到端处理延迟，约每秒刷新，见下）。
  `kx.load` shows the ~1 s window average and peak; `kx.latency` the end-to-end processing latency, both refreshed about once a second.

`kx.latency` 的组成 / composition：采集块（10 ms，配置值）+ 麦克风积压（实测）+ AI 块（AI 变声时：块长 + 交叉淡化，估算）+ kX 级（逐样本处理，0 ms）+ 输出缓冲（实测，注入环形缓冲当前深度）+ 采集硬件（估算约 10 ms）。
含估算项时显示「约」。capture block (10 ms) + mic backlog (measured) + AI block (estimated, AI mode only) + kX stage (0 ms) + output buffer (measured) + capture hardware (~10 ms, estimated); prefixed "~" when any part is estimated.

皮肤只能使用上面这些绑定，不能发起网络请求、读写其他文件或申请权限。Skins can use only these bindings — no network, no file access, no permissions.

### 内置矢量图标与文字 / Built-in vector icons and text

`button` / `toggle` 的 `text` 写下列图标名时，画 App 自绘的矢量图标（Canvas / Path，不用系统图标或字符）；样式里给了 `image` / `states` 换图时不画图标（换图覆盖）。
颜色取 `iconColor`，未指定时 button 用 `textColor`、toggle 用 `thumbColor`。
When a `button` / `toggle` `text` is one of these names, the app draws its own vector icon (no system icons or glyphs); `image` / `states` override it. Color: `iconColor`, else `textColor` (button) / `thumbColor` (toggle).

| 图标 / Icon | 含义 / Meaning |
|---|---|
| `@lock` | 锁头，两态：已锁定（锁梁闭合）/ 未锁定（锁梁抬起），跟随 `mixer.lock` / padlock, locked / unlocked follows `mixer.lock` |
| `@menu`（= `@rack`） | 菜单（三横线）/ menu |
| `@collapse` | 最小化（收成小球）/ minimize to ball |
| `@power` | 电源；用在 toggle 上为圆形电源键（开 = `fillColor`、关 = `trackColor`）/ power; on a toggle it is a round power key |
| `@prev` `@next` | 上 / 下一个 / previous / next |
| `@back`（= `@compact`） | 返回 / back |
| `@restore` `@search` `@fold` `@unfold` | 恢复、搜索、全部折叠、全部展开 / restore, search, collapse all, expand all |

其余以 `@` 开头的内置文字 / other built-in text tokens：`@app`（打开 App / Open app）。其他文字原样显示（≤ 64 字符）。

内置默认皮肤（1.1.0 起）：左上角锁头、右上角菜单与最小化、右下角电源键（总开关）。The built-in default skin (1.1.0+) puts the lock at top-left, menu and minimize at top-right, and the power key at bottom-right.

### 展开机架页的列表 / Rack page list

- 顶部一行：全部折叠 / 全部展开 / 整套恢复导入值。Top row: collapse all / expand all / restore all imported values.
- 插件标题行：左侧折叠箭头，名字（放不下时跑马灯滚动），恢复图标（点开「恢复导入值 / 恢复插件默认值」一行），右侧运行 / 旁路开关。
  点开关区 = 运行 / 旁路；点恢复图标 = 恢复菜单；名字在滚动时点名字 = 暂停 / 继续滚动；点行的其他位置 = 折叠 / 展开。折叠状态按机架分别记住。
  Title rows: fold chevron, name (marquee when too long), restore icon, run/bypass switch. Tap the switch to run/bypass, the restore icon for the restore menu, a scrolling name to pause/resume it, anywhere else to fold/unfold; fold state is remembered per rack.
- 列表上方有搜索框（App 自带，不属于皮肤）：按插件类型名、实例名、中英类别名、拼音首字母即时过滤，搜索时匹配到的插件自动展开。
  A search box above the list (app-provided) filters by plugin type, instance name, Chinese / English category and pinyin initials; matches are expanded while searching.

## 5. 样式 / Styles

样式写在控件 / 背景的 `style` 里，或写成 `styles.json` 里可复用的样式类：

```json
{
  "types":   { "knob": { "fillColor": "#FF9F0A", "trackWidth": 5 } },
  "classes": { "knobBig": { "thumb": "img/cap.png", "track": "img/ring.png" }, "pill": { "radius": 13 } }
}
```

合并顺序（后者覆盖前者）/ Merge order (later wins)：
**内置默认皮肤的 `types[类型]` → 本皮肤的 `types[类型]` → `class`（空格分隔或数组，按顺序）→ 控件的 `style`**。未指定的属性回落内置默认皮肤，再回落 App 内置值。
**built-in default `types[type]` → this skin's `types[type]` → classes in order → inline `style`**. Unspecified properties fall back to the built-in default skin.
类名 `[A-Za-z0-9_-]{1,40}`，最多 256 个；`types` 的键是控件类型或 `background` / `list` / `ball` / `search`。
Keys of `types` are control types or `background` / `list` / `ball` / `search`:

| 键 / Key | 作用于 / Applies to | 常用属性 / Typical properties |
|---|---|---|
| `ball` | 悬浮调音台收起后贴屏幕左 / 右边的侧边方块（位置自动吸附，不在布局里）/ the edge tab shown when the mixer is collapsed (snaps to the left / right edge; not part of a layout) | `color` `gradient` `stroke` `shadow` `radius` `iconColor` `image` `states.normal` / `states.pressed` `size: [宽 16–64, 高 24–120] dp`（默认 `[26, 56]`）`opacity` |
| `search` | 展开机架页面板内的插件 / 参数搜索框（不透明底，支持输入法）/ the plugin / parameter search box inside the expanded rack panel (opaque, IME-friendly) | `color` `textColor` `fontSize` `radius` `stroke` `iconColor`；不支持换图 / no images |


| 属性 / Property | 值 / Value | 说明 / Meaning |
|---|---|---|
| `track` `thumb` `fill` `ticks` `image` | 图片路径或 `{ "image": "img/x.png", "slice": [l, t, r, b] }` | 轨道 / 滑块帽（旋钮帽，随值旋转）/ 填充（按值裁切）/ 刻度 / 图片；`slice` 为九宫格（像素）|
| `states` | `{ "normal", "pressed", "on", "off", "disabled": 图片 }` | 多状态图 / state images（`disabled` 为保留状态，当前不会出现 / reserved） |
| `color` `gradient` | `#RRGGBB` / `#RRGGBBAA`；`{ "type": "linear\|radial\|sweep", "colors": [2–8 个], "angle": 90 }` | 底色 / 渐变 |
| `trackColor` `fillColor` `thumbColor` `tickColor` `textColor` | 颜色 | 未换图时的各部分颜色 / part colors when no image |
| `trackWidth` `thumbSize` `tickCount` | dp / dp / 0–64 | 轨道粗细、滑块帽直径、刻度数 |
| `radius` `stroke` `shadow` | dp；`{ "width", "color" }`；`{ "dx", "dy", "blur", "color" }` | 圆角、描边、阴影 |
| `font` `fontSize` `fontWeight` `align` | manifest 字体名；4–96（与布局同比缩放 / scaled with the layout）；100–900 / `bold` / `normal`；`left` / `center` / `right` | 文字 |
| `size` `hitbox` | `[w, h]`（视觉尺寸，居中于 rect）；`[l, t, r, b]` 或一个数（热区向外扩展 dp，0–64）| 热区最终不小于 40 dp / hit area is never below 40 dp |
| `anim` | 0–1000 ms | 值变化 / 开关动画时长 / animation duration |
| `knobAngle` | `[起, 止]`，默认 `[-135, 135]` | 旋钮角度范围 |
| `opacity` | 0–1 | 整体不透明度 |
| `marquee` `marqueeSpeed` | `true` / `false`；5–200 dp/s（默认 30） | 文字放不下时跑马灯循环滚动（label、列表标题行）；点一下暂停 / 再点继续。未指定时：绑定 `rack.name` 的 label 与列表标题行默认开，其余关 / marquee for overflowing text; tap to pause/resume. Default on for `rack.name` labels and list title rows |
| `iconColor` | 颜色 | 内置矢量图标颜色 / built-in icon color |

颜色写成 `#RRGGBBAA` 时末两位是透明度。值超出范围、颜色格式不对、引用了包里不存在的图片 / 字体 / 样式类，都会整包拒收。
Out-of-range values, malformed colors or references to missing images / fonts / classes reject the package.

## 6. 动态内容与功耗 / Animation and power

- GIF、动态 WebP 用系统 `AnimatedImageDrawable`（Android 9+；更老系统只显示首帧），APNG 由 App 逐帧拼成 PNG 交给系统解码再按 dispose / blend 合成；MP4 用 `MediaExtractor` **只选视频轨**、`MediaCodec` 解到画面，无声循环。
- 所有动画、视频按 `maxFps` 限帧（多出的帧直接丢弃）。
- 设置「**低功耗：动态背景改静态首帧**」打开时，动图与视频只解、只画第一帧。
- 悬浮调音台收成小球、熄屏或关闭时暂停所有动画与视频解码，并停止电平轮询。
- GIF / animated WebP use the system decoder (Android 9+, first frame only below that); APNG frames are assembled by the app and decoded by the system; MP4 selects **only the video track** and loops silently.
  Everything is capped at `maxFps`. The "Low power: show first frame of animated backgrounds" setting decodes first frames only. Animations, video and meter polling pause while the mixer is collapsed, the screen is off, or it is closed.

## 7. 内置默认皮肤 / Built-in default skin

`app/src/main/assets/skins/default.mkxs`（id `micmask.default`，只含 JSON），由 `python3 tools/skin/make_default_skin.py` 生成（固定时间戳，结果可复现）。
它提供 `compact` / `rack` 两个布局和全部控件类型的 `types` 默认样式；所有导入皮肤未指定的样式都回落于它。它不能被覆盖或删除，也会走同一套导入校验（单测 `defaultSkinAssetIsValid`）。
Generated by the script above (reproducible). It provides both layouts and the per-type defaults every skin falls back to; it cannot be replaced or deleted and passes the same validation.

## 8. 安全 / Safety

- 渲染只用 App 自带 / 系统解码器（BitmapFactory、ImageDecoder、MediaCodec、Typeface），不加载、不执行包内任何代码。
- 图片 / 视频的尺寸、帧数、时长在交给系统解码器之前就从文件头读出并核对；播放视频前再按上限核对一次。
- 解出的文件只放在 App 私有目录 `files/skins/<id>/`；读文件时再核对规范化路径仍在该目录内。
- Rendering uses only system decoders; nothing in the package is loaded as code. Media dimensions, frame counts and duration are read from headers before any decoder sees the data.
  Files are extracted only into the app-private `files/skins/<id>/`, and every read re-checks that the canonical path stays inside it.

## 9. App 内制作 / In-app editor

声卡页 kX 卡「外观」页有「新建皮肤」「复制当前皮肤再改」「编辑当前皮肤」（内置默认皮肤只能复制）。编辑器（test10 起为**固定布局样式编辑器**）：
- 布局固定为内置默认调音台（紧凑态 300×168、机架页 320×440 dp），**不能增删、拖动、缩放控件，也不改绑定**；预览直接用悬浮调音台同一个渲染器画打好的包。
- 只改两类东西：**控件样式**——按类别写 `styles.types.<类别>`，类别共 10 类：`background`（背景）、`knob`、`slider`、`button`、`toggle`、`meter`、`label`、`ball`、`list`、`search`；可改颜色、渐变、圆角、描边、阴影、字体大小、对齐、跑马灯、图标颜色、换图（轨道 / 帽 / 填充 / 刻度 / 多状态图；`list` / `search` 不支持换图）；**背景**——颜色、渐变、透明度、圆角、图片 / GIF / 动态 WebP / APNG / MP4（从相册或文件选；超过 2048 边长的静态图自动缩小）。`ball` / `search` 在预览里不显示，保存后在悬浮窗里生效。
- 新建 = 复制内置默认皮肤再改样式。旧版自由布局皮肤仍可照常导入、显示；在编辑器里打开它只改样式类与背景，原布局与控件自己的 `style` 原样保留（控件自己的样式优先于 `types`）。
- 撤销 / 重做；保存时打成 .mkxs 并走与导入完全相同的整包校验，通过才保存并启用；可分享。没被引用的媒体不打进包。

The kX card's "Appearance" tab offers "New skin", "Copy current skin to edit" and "Edit current skin" (the built-in skin can only be copied). Since test10 the editor is a **fixed-layout style editor**:
- The layout is the built-in default mixer; controls cannot be added, removed, moved or resized, and bindings are not edited. The preview uses the same renderer as the floating mixer.
- It edits only **control styles** per category (`styles.types.<category>`, 10 categories: `background`, `knob`, `slider`, `button`, `toggle`, `meter`, `label`, `ball`, `list`, `search`) and the **background** (color, gradient, opacity, radius, image / GIF / animated WebP / APNG / MP4). `ball` and `search` are not drawn in the preview and take effect in the floating window after saving.
- "New" copies the built-in skin. Older free-layout skins still import and display as before; editing one only changes its style categories and background, keeping its layout and per-control `style` (which still wins over `types`).
- Undo / redo; saving packs a .mkxs and runs the very same validation as imports before enabling it; it can be shared. Unreferenced media is not packed.
