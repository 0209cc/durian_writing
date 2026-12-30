<div align="center">

<img src="app/src/main/res/drawable-nodpi/quill.png" width="96" alt="墨羽与朱印" />

# 榴莲写作

在 Android 手机上写长篇小说。离线写正文，随手整理素材，也可以请 AI 帮你审稿。

[下载安卓版](https://github.com/0209cc/durian_writing/releases/latest)　·　[功能一览](#功能一览)　·　[快速上手](GUIDE.md)　·　[开源许可](LICENSE)

</div>

适用于 Android 8.0 及以上，无需注册。书库可在本地备份，也可每天自动备份或上传到 WebDAV。使用 AI 时，相关内容会发送给你选择的模型服务，可能产生费用。

> 从调试版迁移？正式版签名不同，不能直接覆盖。请先[备份并检查书库](GUIDE.md#备份与迁移)，再卸载旧版。

## [1.0.1 · 构建 61](https://github.com/0209cc/durian_writing/releases/tag/v1.0.1-build.61)

**更新**：智能体可调整目录、书名、简介和封面。新建大纲卡、情节卡和角色卡改用小幅水墨按钮。本机引擎使用国内 npm 镜像，可在日志下查看运行环境。

**修复**：解决部分设备安装时的 `getaddrinfo EBUSY`。从书架重新打开作品默认进入章节，返回子页面的上一级时保留当前标签。恢复码字设置、模型和技能说明。更多变化见「我的 → 关于与更新 → 更新与修复」。

## 功能一览

### 从灵感到正文

| 创作工作流 | 正文编辑 | AI 写作智能体 |
| :---: | :---: | :---: |
| <img src="docs/writing-flow.png" width="230" alt="填写故事灵感，选择逐章确认或连续写作"> | <img src="docs/editor.png" width="230" alt="正文上方的章纲与便签"> | <img src="docs/writing-agent.png" width="230" alt="智能体的续写、润色、大纲和灵感入口"> |
| 从一句灵感开始，逐章确认或连续写作。 | 边写边看章纲，随手记下伏笔。 | 请 AI 续写、润色，或检查前后情节是否矛盾。 |

### 参考与创作工具

| AI 拆书 | 地图绘制 | 封面制作 |
| :---: | :---: | :---: |
| <img src="docs/book-ranking.png" width="230" alt="番茄榜单中的分类、搜索和拆正文入口"> | <img src="docs/map-creator.png" width="230" alt="新建地图时预览山河图，切换疆域或空白画布"> | <img src="docs/cover-maker.png" width="230" alt="封面底图、排版和导出选项"> |
| 按题材找书，选一章分析情节和写法。 | 手绘山川、城池和路线。新版还可自动生成山河图或疆域图。 | 选用本地图片或内置山景，排好书名后导出。 |

### 写作偏好

| 水墨主题 | 环境音 | 码字统计 |
| :---: | :---: | :---: |
| <img src="docs/theme-picker.png" width="230" alt="纸色与水墨主题预览"> | <img src="docs/ambient-sound.png" width="230" alt="环境音列表和音量调节滑杆"> | <img src="docs/stats-options.png" width="230" alt="码字统计的显示与排序选项"> |
| 预览不同纸色和水墨小景，切换全局主题。 | 挑一段雨声、海浪或鸟鸣，调到合适的音量。 | 选择每天想看的数据，拖动调整顺序。 |

### 素材与写作工具

| 创意工坊 | 拆书卡片 | 写作技能与 MCP |
| :---: | :---: | :---: |
| <img src="docs/workshop.png" width="230" alt="创意工坊的写作工具"> | <img src="docs/study-cards.png" width="230" alt="拆书分析卡片"> | <img src="docs/skills-mcp.png" width="230" alt="内置写作技能和自定义伏笔核对开关"> |
| 给作品起名，用时间线和关系图梳理故事。 | 回看拆书笔记，比较不同章节的写法。 | 启用伏笔核对等技能，或用 MCP 连接外部工具。 |

**素材库**可以收集灵感便签、图片和人物设定。已有书稿可导入 TXT、Markdown 或未加密的 EPUB，预览分章后再保存。

## 从源码构建

使用 JDK 21、Android SDK 37 和 Python 3.11+。Android Studio 可直接打开仓库根目录。从 GitHub 克隆后，在根目录还原并校验 Node.js 运行文件，再编译：

```sh
python runtime/native.py --node-only
./gradlew :app:assembleDebug
```

Windows 下使用 `gradlew.bat`。完整源码包已包含运行文件，可跳过还原步骤。

本机引擎仅支持 Android 10+ 的 ARM64 和 x86_64 设备。应用通过 [tawcroot](runtime/tawcroot/README.md) 启动最小 Debian 11 环境，在设备上用 Node 24.22.3 和 npm 11.17.0 执行 `npm install -g @deepseek-ai/dsh`，从 [npmmirror 国内镜像](https://registry.npmmirror.com/) 下载[官方 CLI](https://github.com/deepseek-ai/deepseek-harness)。仅在安装时将 Android 解析的镜像站和 CDN 地址提供给 npm，保留 TLS 证书校验。沿用手机网络、VPN 和系统 HTTP 代理，不使用电脑上的固定地址。禁用安装脚本、审计和捐赠提示。版本由 npm 解析，升级后若与写作桥不兼容，启动校验会失败。

校验全局命令、版本与 `writing` 配置启动结果后才启用。按需启动 CLI，不开放本地网络端口。tawcroot 不是安全沙箱，不向模型开放 shell。安装大小为 DSH 包目录及依赖的普通文件字节总和，不含 Linux、Node、npm、下载缓存或文件系统开销。日志保留最近 300 行经脱敏的进程输出、退出状态和真实会话事件。QuickJS 仅用于 JVM 回归测试，不进 APK。

重制 Linux 层用 `python harness/linux.py --work <缓存目录>`；更新写作桥用 `python runtime/prepare.py`。用 `python runtime/tawcroot/build.py --verify` 核对双架构启动文件。设备测试请加 `-PisolatedEngineTest`，使用独立测试包，不覆盖正式书库。

## 许可

项目自有代码采用 [GPL-3.0-only](LICENSE)，书稿权利归作者。感谢 [DeepSeek Harness](harness/NOTICES.txt)、[Node.js](app/src/main/assets/native-notices.txt)、[Lucide](app/src/main/assets/lucide-license.txt)、[霞鹜文楷](app/src/main/assets/LXGWWenKaiGBScreen-OFL-1.1.txt) 和 [Noto Serif SC](app/src/main/assets/NotoSerifSC-OFL-1.1.txt)。第三方组件及素材保留各自许可。
