# Piano Master

Android 钢琴学习应用，平板横屏优先，也能在手机上用。不申请联网权限，所有数据都在本机。

## 功能

- **曲谱导入**：MuseScore 1–4（mscz、mscx）、MusicXML（mxl、musicxml）、MIDI（mid），可一次选多个
- **曲谱导出**：存成标准的 mxl，MuseScore 可以直接打开，也是与桌面端互通的格式，见 [docs/score-format.md](docs/score-format.md)
- **USB MIDI**：插上电钢琴或 MIDI 键盘自动识别；伴奏可以送回电钢琴发声
- **三种练习方式**：试听；等待（弹对才往下走）；跟拍（按时机评分）
- **两种显示**：五线谱、下落音符，可以同时显示
- **针对性练习**：分手练、变速、选段循环、达标自动提速、按小节统计并一键重练薄弱处
- **推荐指法**：曲谱没标指法时自动推荐，可选只标关键处或全部
- **入门课程**：7 个单元 21 课；另有识谱练习、和弦识别、音阶和哈农

## 工程结构

| 位置 | 内容 |
|---|---|
| `score/` | 纯 Kotlin，不依赖 Android：曲谱解析、演奏时间轴、判定、指法、内置曲目和课程 |
| `app/` | 界面、MIDI、发声、存储 |
| `app/src/main/assets/engraver/` | 曲谱显示网页，排版引擎为 Verovio |
| `docs/score-format.md` | 与桌面端互通的曲谱格式 |
| `tools/omr/` | 拍照识谱的试验脚本和结论，供桌面端参考 |
| `app/src/debug/` | 仅调试版：虚拟 MIDI 键盘，用于没有真实键盘时测试 |

所有格式先读成同一个 `Score`，再由 `Timeline` 展开反复、合并延音线、换算成毫秒；`PracticeSession` 只做判定，
不涉及线程、声音和界面，可以直接写单元测试。新增导入方式（如拍照识别）只要能产出 `Score` 或 MusicXML 即可接入。

## 构建与测试

需要 JDK 21（Android Studio 自带）、Android SDK 36。

```bash
./gradlew :app:assembleDebug          # 调试版
./gradlew :app:assembleRelease        # 正式版
./gradlew :score:test                 # 单元测试，几秒完成

# 用自己的曲谱检查导入（只读）
./gradlew :score:test -PscoreDir="<曲谱目录>"
```

正式签名：在工程根目录新建 `keystore.properties`，写入 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。
没有该文件时用调试签名，只适合自己安装。

没有 MIDI 键盘时，调试版可以用虚拟键盘：

```bash
adb shell am broadcast -n app.pianomaster/.debug.VirtualKeyboardControl --es do enable
adb shell am broadcast -n app.pianomaster/.debug.VirtualKeyboardControl --es play "0:60+48,600:62"
```

## 第三方内容

见 `app/src/main/assets/licenses/NOTICE.txt`：Verovio（LGPL-3.0）、Salamander Grand Piano（CC-BY 3.0）、Bravura（OFL 1.1）。
