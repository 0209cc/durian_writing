<div align="center">

<img src="android/app/src/main/res/drawable-nodpi/quill.png" width="136" alt="榴莲写作的墨羽与朱印" />

# 榴莲写作

**在 Android 手机上写长篇小说。书稿留在手机里，没网也能接着写。**

Android 8.0 及以上 · 不用注册 · 可选接入自己的模型

[使用手册](GUIDE.md)　·　[导入旧稿](GUIDE.md#导入导出与隐私)　·　[自己编译](#自己编译)

</div>

| 写正文 | 给角色起名 | 读拆书笔记 |
| :---: | :---: | :---: |
| <img src="docs/editor.png" width="235" alt="正文上方展开的章纲和便签"> | <img src="docs/workshop.png" width="235" alt="创意工坊里的姓名和人物小传"> | <img src="docs/study-cards.png" width="235" alt="拆书卡片里的能力限制与章节依据"> |

## 从第一章写起

在书架新建一本书，起个暂用名，点开第一章就能写。手里已有半本稿子，也可以导入 TXT、Markdown 或未加密的 EPUB，预览分章后接着写。

写到一半，突然想起渡口那封信还没交代去处？从正文上方拉下便签，记一笔，收起来继续写。点「灵感便签」可以全屏编辑，列出要补的情节，再用不同的字色区分便签。回到这章，刚才写的内容还在，交稿时也不会混进正文。

还没想好写在哪一章，就去「素材库 → 添加素材」建一张独立便签。人物照片、参考书和世界观设定也能放在这里。

- **想不起前面怎么写的？** 在时间线上找事件，点回原章。关系图谱能按章节查看，方便核对两个人当时究竟认不认识。
- **新角色还没名字？** 在「创意工坊 → 随机名字」选古风、现代或复姓，再点「自定义」设定姓氏、性别和字数。起名不用联网，挑中一个就能存成角色卡。还可以画一张地图，把渡口、驿道和山寺的位置定下来。
- **习惯用自己的字体？** 在「我的 → 设置 → 字体导入」选 TTF 或 OTF，书架、编辑器、对话和阅读页一起换。行距、缩进、纸张和光标下方的留白在「码字设置」里单独调。

## 想找人帮忙看稿时

在「我的 → 模型管理」添加兼容 OpenAI Chat Completions 的服务，填好模型名和自己的 API Key。点底栏中央的水墨圆印进入对话。应用内置 DeepSeek Harness（DSH）智能体，负责读稿、调用工具和整理回复，**安装包里不含离线大模型**。

| 想做的事 | 从哪里开始 |
| --- | --- |
| 看看这一章哪里说不通 | 在智能体里关联前几章，或点「＋ → 子代理审稿」，分别看人物动机和情节逻辑。审稿不改原文。 |
| 接着写一段 | 在对话里看单独排出的小说稿。点「追加正文」后先核对预览，说明文字不会一起写进章节。 |
| 理清一部长篇的前后关系 | 在「创意工坊 → 故事记忆」通读全书，按章核对人物、称谓、伏笔和时间线。 |
| 研究一本书的开篇 | 在「AI 拆书」选择有权使用的章节，按人物、钩子、世界观等栏目看笔记，再回原文对照。 |

使用模型时，相关书稿、设定和对话会发给你选的服务商。通读、拆书和自动提取记忆可能多次计费。只想自己写，跳过模型设置就行。

## 找书和阅读

从「创意工坊 → AI 拆书 → 在线找书」进入书源管理。可以扫码、填 HTTPS 地址、粘贴 JSON，或选择不超过 50 MB 的书源文件。应用只读取能识别的静态规则，不执行书源里的脚本。搜索词会发给已启用的站点，建议只打开需要的几个。

在线书架和自己的书稿分开放。加入书架后可以直接读，不必先下载整本。手指放在标题栏、正文或页脚都能翻页：向左滑看下一页，向右滑往回翻。轻点正文打开目录，点「继续阅读」回到原页。

如果章节打不开，点「换书源」查找同名、同作者的其他版本。原来的进度和离线章节会保留。

想离线看，可以按目录下载整书，中断后点「继续下载」补齐缺章。标有「仅搜索」的站点只提供搜索结果和链接，不支持直接阅读或下载。

> **换手机或卸载前，先导出完整作品 JSON。** TXT 适合交稿，恢复角色卡、批注和历史版本要用完整备份。备份是明文，请自己保管。在线书架和地图工程不在作品备份里。

## 自己编译

用 Android Studio 打开 [android](android)。准备 JDK 21、Android SDK Platform 37、Build Tools 36.0.0 和 Python 3.11 或更高版本。从 GitHub 克隆后，在仓库根目录运行：

```sh
cd android
python runtime/native.py --node-only
./gradlew :app:assembleDebug
```

Windows 下把 `./gradlew` 换成 `.\gradlew.bat`。调试安装包在 `android/app/build/outputs/apk/debug/app-debug.apk`。

两个架构的 Node 可执行文件超过 GitHub 单文件上限，脚本会从 Node.js 官网下载并校验它们。如果拿到的是已经带有这两个文件的完整源码包，可以跳过 Python 这一步。

<details>
<summary>参与开发：代码目录与测试</summary>

界面使用 Kotlin 和 Jetpack Compose。[应用源码](android/app/src/main/java/com/liulian/writing)按功能分目录，包名统一为 `com.liulian.writing`。

| 目录 | 内容 |
| --- | --- |
| `app`、`library` | 页面切换、书库、备份和导入导出 |
| `editor`、`story` | 编辑器、码字统计、人物、设定与故事记忆 |
| `agent` | 对话、模型请求和设备端引擎 |
| `workshop`、`publishing` | 起名、地图、封面和发布 |
| `study`、`reading` | 拆书、书源、榜单和阅读器 |
| `appearance`、`foundation` | 纸张、字体、通用组件和本机存储 |

在 `android` 下运行 `./gradlew :app:testDebugUnitTest :app:lintDebug`。运行包重建与轻量引擎测试见[构建与验证](GUIDE.md#构建与验证)。修改桥接脚本后，用 `python runtime/prepare.py` 同步应用资源。

</details>

## 致谢与授权

- 图标使用 [Lucide](android/app/src/main/assets/lucide-license.txt)，内置宋体见 [Noto Serif SC 授权](android/app/src/main/assets/NotoSerifSC-OFL-1.1.txt)。
- 精修功能的手机指引改编自 [novel-anti-ai-polish](https://github.com/mahaonanStart/novel-anti-ai-polish)，Copyright (c) 2026 [墨灵团队（InkSpire Team）](https://inkspires.cn)。该技能[仅限非商业使用](android/app/src/main/assets/inkspire-license.txt)，商业集成需另获书面许可。
