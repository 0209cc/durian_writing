# 榴莲写作

一款在 Android 手机上写长篇小说的应用。书稿存在本机，不用注册，也不用先配一个模型才能动笔。

写到一半，忽然想起前几章有个细节没交代，可以从正文上方拉下便签，记一句「渡口那封信，谁拆过？」。便签跟着这一章走，导出正文时不会夹进去。要是想把这件事留到后面揭晓，就在作品目录里记一条伏笔。

| 写正文 | 创意工坊 | 拆书笔记 |
| :---: | :---: | :---: |
| <img src="docs/editor.png" width="235" alt="编辑器里的章纲、便签和标点栏"> | <img src="docs/workshop.png" width="235" alt="随机姓名和角色小传"> | <img src="docs/study-cards.png" width="235" alt="按章节证据分析人物能力的代价"> |

## 从一本书开始

在书架新建作品，或者导入 TXT、Markdown、未加密的 EPUB。想直接写就打开第一章，大纲和人设以后再补也行。

- **起名。** 在「创意工坊 → 随机名字 → 自定义」填上「上官」，选女、四个字，就能得到六个候选。喜欢哪个就收进角色卡。角色名在正文里可以标颜色，也可以显示小头像。
- **改稿。** 在「智能体」关联前几章，问一句「主角这时应该知道信是谁写的吗？」。需要改正文时，可以逐段对照，保留原句或采纳修改。
- **拆书。** 选一章或一段目录，看看开篇把悬念留在了哪里、主角的优势有什么限制。分项卡片附上对应的目录序号和事件。把笔记加入书架，之后从「AI 拆书 → 我的书架」点「回看」，不用再跑一遍模型。

更多用法见[使用手册](GUIDE.md)，包括工作区配置、地图绘制、封面排版和备份恢复。

## 用 AI 之前

应用内置了 DeepSeek Harness（DSH）的智能体循环，**不包含离线大模型**。在「我的 → 模型管理」添加兼容 OpenAI Chat Completions 的服务，填自己的 API Key。设备无法启动 Node 时可以用轻量模式。

AI 请求会把相关书稿、设定和对话发给你选的服务商，长篇拆书可能发起多次请求。手写、整理角色卡、随机起名都不需要密钥。

**换手机或卸载前，请先导出完整作品 JSON。** TXT 适合交稿，但不能恢复人物资料、批注和历史版本。备份是明文，请妥善保存。

## 自己编译

项目用 Kotlin 和 Jetpack Compose，最低支持 Android 8.0。准备好 JDK 21、Android SDK Platform 37、Build Tools 36.0.0 和 Python 3.11+。用 Android Studio 打开 `android/`，或在仓库根目录运行：

```sh
cd android
python runtime/native.py --node-only
./gradlew :app:assembleDebug
```

Windows 下把 `./gradlew` 换成 `.\gradlew.bat`。安装包在 `android/app/build/outputs/apk/debug/app-debug.apk`。

两个架构的 Node 可执行文件都超过 GitHub 单文件限制。上面的 Python 脚本会从 Node.js 官网下载 24.22.3 的 arm64 和 x64 归档，校验 SHA-256 后还原这两个文件。完整源码压缩包已经包含它们，可以跳过这一步。

运行 `./gradlew :app:testDebugUnitTest :app:lintDebug` 做本地检查。想改智能体，可以从 [DSH 运行包](android/harness/README.md) 和 [轻量引擎](android/engine/README.md) 看起。
