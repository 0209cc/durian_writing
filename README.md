<div align="center">

<img src="app/src/main/res/drawable-nodpi/quill.png" width="96" alt="墨羽与朱印" />

# 榴莲写作

在 Android 手机上写长篇小说。离线写正文，随手整理素材，也可以请 AI 帮你审稿。

[下载安卓版](https://github.com/0209cc/durian_writing/releases/latest)　·　[功能一览](#功能一览)　·　[快速上手](GUIDE.md)　·　[开源许可](LICENSE)

</div>

适用于 Android 8.0 及以上，无需注册。书库可在本地备份，也可每天自动备份或上传到 WebDAV。使用 AI 时，相关内容会发送给你选择的模型服务，可能产生费用。

> 从调试版迁移？正式版签名不同，不能直接覆盖。请先[备份并检查书库](GUIDE.md#备份与迁移)，再卸载旧版。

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

内置引擎采用 [DSH Go](https://github.com/ccch1mneyyy/dsh-Go) 的分层安装思路。构建机按锁文件预装官方 DSH，生成公共包、架构包和校验清单。手机使用随应用分发的 Linux Node 24，只解包公共层和对应架构层，校验并自检后启用，不在手机上运行 npm。

仓库已包含分层包，只有重制引擎才需运行 `python harness/build.py`。从构建 55 或更早的源码升级时，请重新还原 Node。还原 Node 和重制引擎时优先使用 [npmmirror](https://npmmirror.com/)，Node 另有[清华镜像](https://mirrors.tuna.tsinghua.edu.cn/nodejs-release/)备用。镜像失败后会回退到上游，所有来源均校验固定摘要。

## 许可

项目自有代码采用 [GPL-3.0-only](LICENSE)，书稿权利归作者。感谢 [DeepSeek Harness](harness/NOTICES.txt)、[Node.js](app/src/main/assets/native-notices.txt)、[Lucide](app/src/main/assets/lucide-license.txt)、[霞鹜文楷](app/src/main/assets/LXGWWenKaiGBScreen-OFL-1.1.txt) 和 [Noto Serif SC](app/src/main/assets/NotoSerifSC-OFL-1.1.txt)。第三方组件及素材保留各自许可。
