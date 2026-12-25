<div align="center">

<img src="android/app/src/main/res/drawable-nodpi/quill.png" width="96" alt="墨羽与朱印" />

# 榴莲写作

在 Android 手机上写长篇小说。书稿保存在本机，离线也能写。

[下载安卓版](https://github.com/0209cc/durian_writing/releases/latest)　·　[快速上手](GUIDE.md)　·　[开源许可](LICENSE)

</div>

| 正文编辑 | 水墨主题 | 码字统计 |
| :---: | :---: | :---: |
| <img src="docs/editor.png" width="230" alt="在正文上方查阅章纲与便签"> | <img src="docs/theme-picker.png" width="230" alt="预览不同纸色和水墨小景"> | <img src="docs/stats-options.png" width="230" alt="选择和排列每天想看的码字数据"> |

- **写作**：分章编辑，随手记下灵感，按习惯调整字体、排版和每日统计。
- **构思**：用角色卡、时间线和手绘地图整理故事，把图片与参考小说放进素材库。
- **审稿**：可选接入自己的模型，让内置 DSH 智能体查找伏笔、核对人物与润色选段。
- **备份**：支持本地文件、每日自动备份和 WebDAV。

适用于 Android 8.0 及以上。无需注册；使用 AI 时，相关内容会发送给你选择的模型服务，可能产生费用。

> 从调试版迁移？正式版签名不同，不能直接覆盖。请先[备份并检查书库](GUIDE.md#备份与迁移)，再卸载旧版。

## 从源码构建

使用 JDK 21、Android SDK 37 和 Python 3.11+。从 GitHub 克隆后，先还原并校验 Node.js 运行文件，再编译：

```sh
cd android
python runtime/native.py --node-only
./gradlew :app:assembleDebug
```

Windows 下使用 `gradlew.bat`。完整源码包已包含运行文件，可跳过还原步骤。

## 许可

项目自有代码采用 [GPL-3.0-only](LICENSE)，书稿权利归作者。感谢 [DeepSeek Harness](android/harness/NOTICES.txt)、[Node.js](android/app/src/main/assets/native-notices.txt)、[Lucide](android/app/src/main/assets/lucide-license.txt)、[霞鹜文楷](android/app/src/main/assets/LXGWWenKaiGBScreen-OFL-1.1.txt) 和 [Noto Serif SC](android/app/src/main/assets/NotoSerifSC-OFL-1.1.txt)。第三方组件及素材保留各自许可。
