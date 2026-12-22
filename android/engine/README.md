# Android 写作 Agent · QuickJS

从 `android/engine` 目录复现（开发环境 Node.js 24、npm 11，保留 npm 默认的 peer 和平台可选依赖）：

```sh
npm ci --ignore-scripts --no-audit --no-fund
npm run build
npm test
```

`npm run build` 从 npm 发布的 TypeScript 源码生成 `../app/src/main/assets/agent.js`（单个 ES2020 IIFE）和 `../app/src/main/assets/agent-notices.txt`（实际入包依赖的版本及 MIT 许可）。这两份文件可直接随应用分发；手机端不需要 Node、npm、WASM、模块加载器或 Gradle 构建脚本中的 npm 步骤。`npm test` 用 quickjs-emscripten 的裸 QuickJS 执行已打包文件，模拟异步 Kotlin 桥，不访问真实模型；这不是 Android 仪器测试。

## 哪部分是真正的官方循环

- 锁定 `@deepseek-ai/dsh-agent-loop@0.3.0-rc.3`。`agent.js` 实例化官方 `ReactLoopAgent`，提交一次 `followup` 并等待 `whenIdle`。由官方 `turn` / `step` 执行请求、构造 assistant 消息、分派工具、决定继续或结束；适配层不另写模型循环。
- `build.mjs` 使用精简的模块出口代替桌面服务入口；官方驱动及其步进代码不改动。构建检查 esbuild 元数据，要求实际包含驱动、流处理、消息组装器与 `ToolStep`，且没有外部导入。`openai.js` 的传输只接受官方 `isAgentLoopRequest` 标记的请求，并将已完成的响应拆为官方内容块事件。
- 宿主只实现单次内存会话、投影与事件接口、固定工具集、平台兼容及传输。没有 Cordis 插件加载、磁盘持久化、子代理或桌面工具。QuickJS 与 V8 对原生构造函数的字符串表示不同，因此构建时把官方工具 JSON Schema 校验器中的一处源码字符串比较换成同一 realm 的构造函数身份比较；不改 `node_modules`。

## Kotlin 与 JS 的边界

加载脚本后，调用 `globalThis.runAgent(inputJson)`。参数是一个 JSON 字符串：

```json
{"model":"example","system":"写作助手","history":[{"role":"user","content":"早安"},{"role":"assistant","content":"你好"}],"prompt":"请续写当前章。","chapters":[{"title":"序","body":"天亮了。","summary":"黎明"}],"notes":"初春","currentIndex":0}
```

- `currentIndex` 是零基下标，未选择可用 `-1`。工具给模型的章节序号从 1 开始。历史不包含本次 `prompt`。
- 注入 `globalThis.request(jsonString): Promise<string>`，收 OpenAI Chat Completions 的 `{model,messages,tools}` 请求体。端点、凭据、超时、取消与是否使用 SSE 全由 Kotlin 管理；返回标准完整响应的 JSON 字符串，不是 SSE 行。工具轮保留 `message.tool_calls` 的 ID、字符串形式的 `function.arguments` 和可选 `reasoning_content`。注入同步 `globalThis.trace(text)` 接收简短的工具动作提示。
- 接口成功时 Promise 直接给出最后一条 assistant 正文，保留空格及换行；输入无效、传输错误、无正文、截断或超限时 reject。一次调用最多 8 次模型请求、累计 16 次工具调用。每次运行的会话独立。
- 可选 `files` 是本轮 `{name,text}` 的数组。`list_files`、`read_file`、`write_file` 和 `edit_file` 只操作这一轮的内存副本，成功结束时同步 `globalThis.publishFile(jsonString)` 逐个交回最终版本。修改共享工具后还需从 android 目录执行 `python runtime/prepare.py`，并更新 Harness 的安装标记。
- 书稿工具仅有 `list_chapters`（每页 16 章及摘要）、`read_chapter`、`read_notes`（两者每页 4096 UTF-16 代码单元，支持 `nextOffset` 续读）和 `search_book`（字面区分大小写，每章首处命中，每页 10 章）。只读传入的书籍快照。工具结果会送入下一轮模型请求；未知工具和非法参数仅返回工具错误，不执行任何外部动作。
- 可选 `skills` 提供按需加载的 `skill` 工具；`remote` 为已启用 MCP 工具的名称、说明与参数结构，不含服务凭据。`globalThis.mcpCall` 异步转交宿主逐次确认和发送，`globalThis.dshEvent` 接收官方循环的会话事件元数据。
