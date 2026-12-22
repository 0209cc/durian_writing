# APK 内置 DSH 命令行运行包

目标产物 `../app/src/main/assets/harness.zip`，不是 Android Node 二进制、交互桥或 QuickJS 仿制品。唯一顶层依赖是 [@deepseek-ai/dsh@0.3.0-rc.3](https://registry.npmjs.org/@deepseek-ai/dsh/-/dsh-0.3.0-rc.3.tgz)，入口为 ZIP 内的 **`node_modules/@deepseek-ai/dsh/lib/bin.js`**。包内 JS 保留 npm 发布内容，无需安装、编译或联网下载模块。没有复制桌面安装目录、账号、配置、会话、密钥或个人插件。

## 重建及检查

从项目根目录运行（Python 3.8+ 标准库，npm 11.17.0，建议 Node 24.22.3；`--work` 为专用临时目录，不能指向用户配置目录）：

```powershell
$w = 'C:/android-toolchain/novel-dshpack'
python -B android/harness/build.py --work $w
python -B android/harness/smoke.py --work $w --node (Get-Command node.exe).Source
```

Linux glibc arm64/x64 也可以运行这两个脚本，传入机器自己的 `--work` 和 `--node` 绝对路径。首次构建需要访问 npm 官方源。`package-lock.json` 固定 737 项的版本、URL 和 SHA-512；`npm ci` 在空临时目录及隔离的 HOME 中运行，禁用生命周期脚本、bin 链接、审计、dev 与 optional 安装，得到 656 个包，再从同一锁文件按 SRI 取两个架构共 4 个原生包。只读取锁定目录，拒绝链接及异常路径；保留包内许可和声明并补充 `NOTICES.txt`。剔除 Web/DevTools 静态文件、源码映射、类型声明、测试、跨平台二进制等，保留 headless 默认配置依赖的插件入口和技能。不是 Web UI、语音、办公或终端的完整发行版。

ZIP 文件名排序、时间戳、权限固定；使用相同 Python/zlib 和 npm 版本复现字节流，其他压缩器可能生成不同哈希。本次使用 Python 3.8.6、npm 11.17.0；安装用 Node 24.19.0 仅解包并触发 engines 警告，运行测试另用符合要求的 24.22.3。产物：11,589 个普通文件，22,130,407 字节，展开 82,097,969 字节，SHA-256 `79be87e47b71f10ba5d05a6d67471de0183dc54432703b25c52417bca53d2993`。

## 调用

解压到应用私有的全新目录 `$ROOT`，设置单独、可写的 `HOME`、`DSH_HOME`、`TMPDIR`，工作目录选择应用允许的项目目录，不要在用户可写的共享存储中加载代码。以下为参数示意，宿主请用独立 argv 而非拼接 shell 字符串：

```sh
entry="$ROOT/node_modules/@deepseek-ai/dsh/lib/bin.js"
node "$entry" --version
node "$entry" headless --dump-default-config
node "$entry" headless --help
# 真正发送模型请求的调用示例，非 smoke；任务从 stdin 写入 UTF-8 后关闭。
node "$entry" headless --permission-mode read-only --json -
```

`headless` 一进程一任务，stdout 为 NDJSON，stderr 单独处理；首次从 `session` 事件取得 ID，以后在相同 cwd、DSH_HOME 下追加 `--session-id <已存在ID>`（放在 `-` 前）。需要实际推理时由宿主按需提供 `DEEPSEEK_API_KEY` 等合法配置，不要写进 APK。headless 默认不读取桌面登录。模型调用需要服务可达；包未启动 Web 服务。

## 兼容性边界

- 发布包声明 Node `^24.22.3 || >=26.13.1`。目标是 Android 中启动的 **Linux glibc Node 24.22.3**，进程报告 `linux` + `arm64` 或 `x64`；不是任意 Android/Bionic Node。`@deepseek-ai/cordis` 4.2.1、`@deepseek-ai/dsh-agent-loop` / `dsh-llm` 0.3.0-rc.3、`@earendil-works/pi-ai` 1.10.0、MCP client 2.2.0、undici 8.12.4 等均随包提供。
- `--version` 不验证原生扩展。加载完整 headless profile 需要 `node-addon-require-builtin` 0.1.10；另保留 `@deepseek-ai/node-addon-system` 0.1.2 的 glibc 文件锁扩展。宿主须能用匹配 ABI 与动态加载器 `dlopen` 应用私有路径内的 `.node`，并满足所需共享库、可执行映射及 SELinux 策略；Bionic、musl、32 位或 `process.platform === 'android'` 不适用。不要通过修改平台字符串冒充兼容。未含 Landlock 辅助程序、PTY、sharp、语音等可选原生组件，依赖它们的功能不可假定可用。`read-only` 并非 Android OS 隔离；没有可用的进程沙箱时不要开放通用 shell 或依赖沙箱的工具，更不要自动提升权限。
- 仅解压可信 APK 中的固定资源。解压器也应拒绝绝对路径、反斜杠、盘符、空路径段、`.`、`..`、重复路径和符号链接，核对规范路径位于目标目录内，限制总展开量；校验完再切换版本，不覆盖运行中的目录。
- 本次在 Windows x64 Node 24.22.3 对最终 ZIP 运行 `smoke.py`：无用户配置、密钥或模型请求，原包 `--version` 返回 `0.3.0-rc.3`，`headless --dump-default-config` 和 `AgentLoop`、`Context`、`extractTextContent` 导入通过。仅为在 Windows 进一步执行 `headless --help`，测试脚本从相同 npm 锁取 Windows N-API fixture 到临时解压树（首次未缓存需要网络），成功输出 `Usage: dsh --profile headless [options] [task...]`。此 fixture 不进 APK，Linux 测试不加 fixture。未运行模拟器，未验证 Android 真机加载、沙箱、模型调用或网络交互；请在目标环境至少再检查以上前三条命令。
