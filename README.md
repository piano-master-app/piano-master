# Piano Master

**简体中文** · [English](README.en.md) · [网站](https://piano-master-app.github.io/piano-master/)

安卓钢琴学习应用，平板横屏优先，也能在手机上用。免费、开源，不连接任何服务器，没有账号，没有广告；联网权限只用来在局域网里和已配对的 Mac 同步。

![每日计划](docs/images/home.png)
![练习：五线谱和下落音符](docs/images/practice.png)

**下载**：[最新安装包](https://github.com/piano-master-app/piano-master/releases/latest)（Android 10 或更新版本）· [课包](https://github.com/piano-master-app/piano-master-courses)

目前是早期版本：功能基本齐了，但还没有请钢琴老师审过课程讲解和手势，真实 USB 电钢琴也测得不多。

## 功能

### 给初学者的流程

1. **首次打开**：问基础、问用什么琴、连琴并当场弹一个键确认、定每天练多久，然后直接进第一课；每步都能跳过
2. **第一课**：先随便弹响，再学坐姿、手型、手指编号，最后用三个黑键弹出一段旋律
3. **每天打开**：首页给出当天计划（热身、到期复习、新课、正在学的曲子、识谱），按设定的时长取舍，练完一项打一个勾
4. **学一首曲子**：自动分段，每段按"听、右手、左手、双手慢合、跟拍 60%"逐步过关，再连成整首并提速；重复的段落不用再学
5. **没弹好时**：给出一条具体建议和对应按钮，如放慢、回到不计时间、只练错得多的小节、检查琴有没有连上
6. **坚持**：练习记录、连续天数、每日提醒（当天练够就不提醒）

已有基础的人可以选更靠后的起点，课程能标为已会，曲目可以跳过分段直接自由练习。

### 全部功能

- **入门课程**：8 个单元 23 课，学会后按 1、3、7、16、35 天的间隔安排复习
- **课包**：把若干课（讲解 + 曲谱）装进一个 `.pmcourse` 文件，可以导入、导出、分享，也能从曲库挑曲子自己做；和已配对的 Mac 自动同步，正在学的课包会排进每日计划。[现成的课包](https://github.com/piano-master-app/piano-master-courses)（如车尔尼 599）下载后导入就能学；格式见 [docs/course-format.md](docs/course-format.md)
- **曲谱导入**：MuseScore 1–4（mscz、mscx）、MusicXML（mxl、musicxml）、MIDI（mid），可一次选多个
- **曲谱导出**：存成标准的 mxl，MuseScore 可以直接打开，也是与桌面端互通的格式，见 [docs/score-format.md](docs/score-format.md)
- **拍照识谱**：拍下或选择曲谱照片，框好范围，交给已配对的 Mac 识别，结果自动回到曲库；Mac 不在线时先保存，上线后自动开始
- **与 Mac 同步**：在局域网里自动发现，两边核对 6 位数字后配对，之后加密传输；曲谱、练习时长、曲目和课程进度、今天的计划、学习设置自动合并，见 [docs/sync-protocol.md](docs/sync-protocol.md)
- **USB MIDI**：插上电钢琴或 MIDI 键盘自动识别；可校准延迟；伴奏可以送回电钢琴发声
- **三种练习方式**：试听；等待（弹对才往下走）；跟拍（按时机评分）
- **两种显示**：五线谱、下落音符，可以同时显示；音符旁可标音名，字母或唱名可选
- **针对性练习**：分手练、变速、选段循环、达标自动提速、按小节统计并一键重练薄弱处
- **琴键提示**：一直亮、卡住时才亮、关闭
- **手势演示**：3D 双手示范怎么弹，三个角度，试听和慢练时默认显示，见 [docs/hand-motion.md](docs/hand-motion.md)
- **推荐指法**：曲谱没标指法时自动推荐，可选只标关键处或全部
- **深浅色**：跟随系统，也可以在设置里固定；曲谱一起变
- **中文和英文**：跟随系统，也可以在设置里选；课程讲解和内置曲名也有英文
- **其他**：识谱练习、和弦识别、音阶和哈农

## 工程结构

| 位置 | 内容 |
|---|---|
| `score/` | 纯 Kotlin，不依赖 Android：曲谱解析、演奏时间轴、判定、指法、分段学习、每日计划、内置曲目和课程 |
| `sync/` | 纯 Kotlin：与 Mac 的配对、加密传输、数据合并。Mac 端有一份 Swift 实现，两边用 `docs/sync-vectors` 的数据互相核对 |
| `app/` | 界面、MIDI、发声、存储、每日提醒，与 Mac 的连接（`data/MacLink.kt`） |
| `app/src/main/assets/engraver/` | 曲谱显示网页，排版引擎为 Verovio |
| `docs/score-format.md`、`docs/course-format.md`、`docs/sync-protocol.md` | 与桌面端互通的曲谱格式、课包格式、同步协议。改动时两个仓库要一起改 |
| `tools/omr/` | 拍照识谱的试验脚本和结论，供桌面端参考 |
| `site/` | 介绍网站，中文和英文各一页。推送到 main 后由 GitHub Actions 发布 |
| `app/src/debug/` | 仅调试版：虚拟 MIDI 键盘；直接指定 Mac 地址（模拟器收不到局域网广播） |

所有格式先读成同一个 `Score`，再由 `Timeline` 展开反复、合并延音线、换算成毫秒；`PracticeSession` 只做判定，
不涉及线程、声音和界面，可以直接写单元测试。新增导入方式（如拍照识别）只要能产出 `Score` 或 MusicXML 即可接入。

### 文字和语言

代码里直接写中文，用 `t("…")` 包起来，显示时查表换成别的语言。译文有两份：`score/src/main/resources/lang/content.en.json`（课程、曲目和练习逻辑，与桌面端共用）和 `app/src/main/resources/lang/app.en.json`（界面）。
`LangTest` 会检查有没有漏翻。存盘和同步的数据只存中文原文，不存译文。怎么改译文、加语言见 [CONTRIBUTING.md](CONTRIBUTING.md)。

### 界面颜色

颜色都在 `ui/Theme.kt`，页面里不要写死颜色：`Palette` 随深浅色变化，`Fixed` 不变，只用于琴键、下落音符和插图。
蓝是右手、橙是左手、绿是对、红是错，全应用一致，所以不跟随壁纸取色。可点的东西至少 48 dp。
`engraver.css` 与桌面端的 `practice.css` 完全相同，改动时一起改。

## 构建与测试

需要 JDK 21（Android Studio 自带）、Android SDK 36。

```bash
./gradlew :app:assembleDebug          # 调试版，应用编号带 .debug，可与正式版并存
./gradlew :app:assembleRelease        # 正式版
./gradlew :score:test :sync:test :app:testDebugUnitTest    # 单元测试

# 用自己的曲谱检查导入（只读）
./gradlew :score:test -PscoreDir="<曲谱目录>"
```

与 Mac 端真正对接的测试由[桌面端仓库](https://github.com/piano-master-app/piano-master-mac)的 `scripts/synctest.sh` 启动。

正式签名：在工程根目录新建 `keystore.properties`，写入 `storeFile`、`storePassword`、`keyAlias`、`keyPassword`。
调试版和正式版都用它；没有该文件时两者都用调试签名，只适合自己安装。

没有 MIDI 键盘时，调试版可以用虚拟键盘：

```bash
adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.VirtualKeyboardControl --es do enable
adb shell am broadcast -n app.pianomaster.debug/app.pianomaster.debug.VirtualKeyboardControl --es play "0:60+48,600:62"
```

## 参与

见 [CONTRIBUTING.md](CONTRIBUTING.md)。最需要的是：钢琴老师对讲解和手势的意见，以及在各种电钢琴、平板上的试用结果。

## 许可

Copyright (C) 2026 xVanTuring。以 [GPL-3.0](LICENSE) 或更新版本发布，不提供任何担保。

用到的第三方作品和它们的许可证见 [NOTICE.txt](app/src/main/assets/licenses/NOTICE.txt)，应用里在“设置 → 开源许可”也能看到：
Verovio（LGPL-3.0）、Salamander Grand Piano（CC BY 3.0）、Bravura（OFL 1.1）、OpenPiano（MIT）、手模型（CC0）、AndroidX 和 Kotlin（Apache-2.0）。

你用本应用制作或导出的曲谱、课包归你自己，不受本许可证约束。
