# 参与 Piano Master

欢迎报告问题、提建议、改代码、写课程。文档用中文，界面有中文和英文，也可以用英文提问题。

## 最需要的帮助

- **钢琴老师**：课程讲解、推荐指法、手势演示的手型对不对
- **试用**：哪台琴、哪台平板、连接方式、有没有延迟或漏音
- **课包**：改进讲解，或把有明确授权的教材做成课包，见 [piano-master-courses](https://github.com/piano-master-app/piano-master-courses)

## 报告问题

写清楚做了什么、看到什么、本来应该怎样，以及设备和系统版本。曲谱导入有问题时附上文件最有用，但请先确认你可以公开它。

## 改代码

构建和测试的命令见 [README.md](README.md#构建与测试)。提交前跑一遍单元测试。

- 练习逻辑（`score/`）和同步（`sync/`）在 [Mac 仓库](https://github.com/piano-master-app/piano-master-mac)里各有一份 Swift 实现，两边必须算出一样的结果。改了这里，
  要么两边一起改，要么在说明里写清楚还差哪边。核对办法见 Mac 仓库的 `docs/practice-content.md`。
- 三份格式文档（曲谱、课包、同步协议）两个仓库各有一份，要一起改。
- 界面颜色都从 `ui/Theme.kt` 取，可点的东西至少 48 dp。

## 翻译

- **改译文**：直接改 `score/src/main/resources/lang/content.en.json` 或 `app/src/main/resources/lang/app.en.json`，左边是中文原文（不要动），右边是译文。`{0}` 是会变的部分；`{0|bar|bars}` 按数字是不是 1 选一个。
  前一个文件和 [Mac 仓库](https://github.com/piano-master-app/piano-master-mac)的 `Resources/lang/content.en.json` 是同一份，要一起改。
- **加一种语言**：照着 `en` 的两个文件各做一份（如 `content.fr.json`、`app.fr.json`），在 `score/…/Lang.kt` 的 `all` 里加一行。
- 不要逐句直译，按那种语言的习惯写。改完跑 `./gradlew :score:test`，它会列出缺的、多的和占位对不上的。
- 加了新的界面文字，也要补上译文，否则测试不通过。

## 许可

提交的代码和文字按 GPL-3.0 或更新版本发布，版权仍归你。请确认内容是你自己写的，或来源的许可证允许这样用。

## 加进来的材料

程序是 GPL，所以音色、字体、模型、图片、曲谱只能用这些许可的：公有领域或 CC0、CC BY、MIT、BSD、Apache-2.0、LGPL、OFL、GPL-3.0、AGPL-3.0。
**写着“禁止商用”“禁止改编”“仅供研究”的不行**，网上随手找到、没写许可证的也不行。

曲谱要特别小心：曲子过了保护期，不等于那份排版和指法也过了。请写清楚来源。

加了新材料，要同时写进 `NOTICE.txt`：名称、作者、来源、许可证、改过什么。
