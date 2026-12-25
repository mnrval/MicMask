# MicMask 预设格式（v2）与 .mvscp 预设包 / Preset format (v2) and `.mvscp` packages

> 中文在前，English below.

## 中文

### 1. 预设 JSON（UserPreset）

| 键 | 类型 | 说明 |
|---|---|---|
| `v` | 数字 | 版本。test11 及以前为 `1`，test12 起写 `2`。 |
| `name` | 字符串 | 预设名（≤ 24 字）。 |
| `mode` | 数字 | `1` = 普通变声，`2` = 虚拟声卡。 |
| `semis` | 数字 | 音调（半音，−24…24，只对普通变声有意义）。 |
| `fx` | 数组 | 效果链参数（FxChain，当前 48 个）。缺的补中性值，多的丢弃。 |
| `card` | 对象 | **v2 新增，只用于声卡预设**，见下表。 |

`card`：

| 键 | 说明 |
|---|---|
| `modBak` | 模块卡关闭时记下的参数（`fxmod_<首参数下标>` → 逗号分隔数值）。模块卡开 / 关本身由 `fx` 决定（关 = 该模块参数为中性值），套用后再打开模块能回到这里的值。 |
| `jdsp` | JamesDSP 整份设置（与 App 内 `jdsp_card` 相同：`on` 总开关、`rv`/`rp` 混响、`bo`/`bg` 动态低音、`to`/`td` 电子管、`lt`/`lr` 限幅、`pg` 输出增益、`lo` Liveprog 开关、`ln` 脚本名、`lp` 脚本正文）。 |
| `kxOn` | kX 总开关（悬浮调音台跟随它）。 |
| `kx` | 当前机架引用：`name` 名字、`sig` 结构签名、`file` 对应外部文件路径、`state` 每个插件 `{id, p: 参数数组, m: 0 运行 / 1 旁路 / 2 静音}`、`pins` 固定到首页（`pgm:参数下标` 用 `|` 分隔，空位留空）。 |
| `files` | 引用的外部文件：`{kind: "kx" | "liveprog", path, name, sha256, size}`。 |

**结构签名 `sig`**：保存的机架 JSON 中每个插件的 `id`、`g`（GUID）、`n`（实例名）、`c`（连线）拼接后 SHA-256 的前 32 位十六进制。参数与旁路不参与，所以同一份 .kx 导入后改过参数仍视为同一套机架。

**向下兼容**：读 v1 时没有 `card`；套用 v1 声卡预设时 JamesDSP 关闭（其余 JamesDSP 参数不动）、kX 关闭，模块备份清空。v1 文本码照常可导入。

### 2. 文本分享码

`MICMASK-PRESET:` + Base64URL（UTF-8 JSON）。可带填充 `=` 也可不带。文本码**不带外部文件内容**：`jdsp.lp`（Liveprog 正文）置空，kX 只留 `sig` 与 `state`。

导入文本码时：
- kX：本机有同 `sig` 的机架就选它并写回参数 / 旁路 / 固定；否则提示「缺少外部文件 xxx，已关闭该模块」并关闭 kX。
- Liveprog：本机当前脚本或私有目录 `jdsp/liveprog/` 里有同 `sha256` 的文件就绑上；否则同样提示并关闭 Liveprog（JamesDSP 其他部分照常）。

### 3. .mvscp 预设包

zip 文件，扩展名 `.mvscp`，分享 MIME `application/octet-stream`（文件名保持 `.mvscp`）。test12 导出的旧后缀 `.mkx` 是同一 zip 结构，导入照认（从文件导入按内容识别，外部打开 / 分享按 `.mvscp` 或 `.mkx` 后缀分流）。

```
preset.json        {"mkx": 1, "app": "MicMask", "preset": <预设 JSON v2>}
files/kx/<名字>.kxrack      kX 机架（App 保存的机架 JSON，含导入副本 p0）
files/liveprog/<脚本名>     Liveprog（EEL2）脚本
```

- `preset.card.files[*].path` 是 `files/` 下的相对路径，`sha256` / `size` 按打包时的实际内容写入。
- 打包时 `jdsp.lp` 置空，正文放在 `files/liveprog/`。
- 只有引用了外部文件的预设，分享对话框才显示「打包外部文件」开关；关 = 文本码，开 = .mvscp（经 FileProvider 系统分享）。

**读包校验**（任何一条不过则整包拒收）：
- 整包 ≤ 8 MB；条目 ≤ 32；单个文件按实际解压字节 ≤ 4 MB。
- 条目名只能是 `preset.json` 或 `files/` 下的安全相对路径：不能以 `/` 开头，不含 `\`、`:`、控制字符，任何一段不能是空、`.`、`..`（防 zip slip）。
- `mkx` 版本键（沿用旧名，未改）高于本 App 支持的版本时拒收并提示升级。
- `files` 列出的每个文件若在包里，SHA-256 必须一致；没打进包的按「缺少外部文件」处理。

**导入后重新绑定**：
- kX：本机已有同 `sig` 的机架直接用；否则把包里的 `.kxrack` 导入为新的一套（同名追加 `(2)`、`(3)`…），并按 SHA-256 存一份到私有目录 `presets/ext/`，以后再套用这个预设也找得到。
- Liveprog：解到私有目录 `jdsp/liveprog/`（同名追加 `(2)`，内容相同不重复存），正文内联回 JamesDSP 设置。

### 4. 入口

- 预设栏「导入」→「从剪贴板导入」/「从文件导入（.mvscp）」（仍静默兼容旧 .mkx 与含分享码的 .txt）。
- 系统「打开方式 / 分享」到 MicMask：`.mvscp`（及旧 `.mkx`）→ 导入预设；`.mkxs` → 皮肤；`.kx` / `.kxrack` → kX 机架。
- kX 机架列表的多选「分享」导出 `.kxrack`，可在「导入机架」导回（文件选择器按 .kx / .kxrack 过滤）。

---

## English

### 1. Preset JSON (UserPreset)

| Key | Type | Meaning |
|---|---|---|
| `v` | number | Version: `1` up to test11, `2` since test12. |
| `name` | string | Preset name (≤ 24 chars). |
| `mode` | number | `1` = basic voice changer, `2` = virtual sound card. |
| `semis` | number | Pitch in semitones (−24…24, basic mode only). |
| `fx` | array | Effect-chain parameters (FxChain, currently 48). Missing values are filled with neutral defaults; extra values are dropped. |
| `card` | object | **New in v2, sound-card presets only** (see below). |

`card`:

| Key | Meaning |
|---|---|
| `modBak` | Values remembered when a module card was switched off (`fxmod_<first index>` → comma-separated numbers). Whether a module is on is decided by `fx` (off = neutral values); this lets the module come back to the preset's values when switched on again. |
| `jdsp` | Full JamesDSP settings (same as the in-app `jdsp_card`: `on`, `rv`/`rp` reverb, `bo`/`bg` bass, `to`/`td` tube, `lt`/`lr` limiter, `pg` post gain, `lo` Liveprog on, `ln` script name, `lp` script text). |
| `kxOn` | kX master switch (the floating mixer follows it). |
| `kx` | Current rack reference: `name`, `sig` structure signature, `file` external file path, `state` per plugin `{id, p: params, m: 0 run / 1 bypass / 2 mute}`, `pins` home-pinned params (`pgm:index` joined with `|`, empty slots left blank). |
| `files` | Referenced external files: `{kind: "kx" | "liveprog", path, name, sha256, size}`. |

**Structure signature `sig`**: the first 32 hex digits of SHA-256 over each plugin's `id`, `g` (GUID), `n` (instance name) and `c` (connections) in the saved rack JSON. Parameters and bypass are excluded, so a rack imported from the same `.kx` and then tweaked is still the same rack.

**Backward compatibility**: v1 has no `card`. Applying a v1 sound-card preset switches JamesDSP off (other JamesDSP values unchanged) and kX off, and clears module backups. v1 text codes still import.

### 2. Text share code

`MICMASK-PRESET:` + Base64URL of the UTF-8 JSON (with or without `=` padding). A text code **does not carry external file contents**: `jdsp.lp` is emptied and kX keeps only `sig` and `state`.

On import:
- kX: if a local rack has the same `sig`, it is selected and its params / bypass / pins are written back; otherwise the app shows "Missing external file xxx; that module was turned off" and kX is switched off.
- Liveprog: bound if the current script or a file in the private `jdsp/liveprog/` folder has the same `sha256`; otherwise the same notice is shown and Liveprog is turned off (the rest of JamesDSP still applies).

### 3. `.mvscp` package

A zip file with the `.mvscp` extension, shared as `application/octet-stream` (the file name keeps `.mvscp`). The older `.mkx` extension written by test12 has the same zip layout and is still imported ("From file" detects it by content; Open with / Share routes both `.mvscp` and `.mkx`).

```
preset.json                {"mkx": 1, "app": "MicMask", "preset": <preset JSON v2>}
files/kx/<name>.kxrack     kX rack (the app's saved rack JSON, including the imported copy p0)
files/liveprog/<script>    Liveprog (EEL2) script
```

- `preset.card.files[*].path` is relative to `files/`; `sha256` / `size` are computed from the packed content.
- When packing, `jdsp.lp` is emptied and the script text goes into `files/liveprog/`.
- The share dialog shows the "Bundle external files" switch only for presets that reference external files: off = text code, on = `.mvscp` shared through FileProvider.

**Validation on read** (the whole package is rejected if any check fails):
- Package ≤ 8 MB; ≤ 32 entries; each file ≤ 4 MB of actual decompressed bytes.
- Entry names must be `preset.json` or a safe relative path under `files/`: no leading `/`, no `\`, `:` or control characters, and no empty, `.` or `..` segment (zip-slip protection).
- A newer `mkx` version key (old name kept) than the app supports is rejected with an "update the app" notice.
- Every file listed in `files` that is present must match its SHA-256; files that are not packed are treated as missing.

**Re-binding after import**:
- kX: an existing local rack with the same `sig` is reused; otherwise the packed `.kxrack` is imported as a new rack (name suffixed `(2)`, `(3)`… on clashes) and a copy is kept by SHA-256 in the private `presets/ext/` folder so the preset can be applied again later.
- Liveprog: extracted to the private `jdsp/liveprog/` folder (`(2)` suffix on name clashes, identical content stored once) and inlined back into the JamesDSP settings.

### 4. Entry points

- Preset bar "Import" → "From clipboard" / "From file (.mvscp)" (still silently accepts legacy `.mkx` and `.txt` files containing a share code).
- System "Open with / Share" to MicMask: `.mvscp` (and legacy `.mkx`) → preset; `.mkxs` → skin; `.kx` / `.kxrack` → kX rack.
- Multi-select "Share" in the kX rack list exports `.kxrack` files, which "Import rack" reads back (the file picker still filters for .kx / .kxrack).
