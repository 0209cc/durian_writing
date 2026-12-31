// One authenticated WebSocket owns one DSH Agent and one in-memory Session.
import { randomUUID } from 'node:crypto'
import { WebSocket, WebSocketServer } from 'ws'
import { getDshRuntimeVersion } from '@deepseek-ai/dsh-app-boot'
import { LlmAdapter, createUserMessage } from '@deepseek-ai/dsh-llm'
import { extractTextContent } from '@deepseek-ai/dsh-llm/message'
import { bookTools } from './book.mjs'
import { openAI } from './openai.mjs'
import { expectedEntries } from './plugins.mjs'

export const name = 'writing'
export const inject = ['llm', 'tools', 'agents', 'sessions', 'agentLoop', 'webServer', 'connection', 'appExit']

async function run(ctx, input, { signal, emit, exchange }) {
  if (!input?.model?.trim() || !input.prompt?.trim() || !Array.isArray(input.history) ||
      !input.history.every(m => ['user', 'assistant'].includes(m.role) && typeof m.content === 'string'))
    throw Error('Invalid input')

  const tools = bookTools(input, {
    mcpCall: body => exchange('mcp', JSON.stringify(body)),
    publishFile: json => emit('file', json),
  })
  const transport = openAI(body => {
    // Android owns the previous turns; do not replay them as new session events.
    const prefix = input.system ? [{ role: 'system', content: input.system }] : []
    while (body.messages[0]?.role === 'system') prefix.push(body.messages.shift())
    body.messages.unshift(...prefix, ...input.history)
    return exchange('request', JSON.stringify(body))
  })
  class AndroidAdapter extends LlmAdapter {
    stream(options) { return transport.stream(options) }
  }

  // Adapters are host-wide, whereas tools are scoped. A child Agent may be
  // serving an MCP call while the parent's adapter is still waiting for it.
  const id = randomUUID()
  const provider = `android-${id}`
  const unregister = ctx.llm.registerAdapter([provider], new AndroidAdapter())
  let handle
  function cancel() { handle?.agent.cancel({ kind: 'user' }) }
  try {
    handle = await ctx.agents.create({
      sessionId: `writing-${id}`, meta: { cwd: process.cwd() }, signal,
      agentOptions: { provider, model: input.model },
    })
    const { agent } = handle
    signal.addEventListener('abort', cancel, { once: true })
    await agent.whenIdle()
    signal.throwIfAborted()
    const localNames = new Set()
    let budget = 16
    for (const entry of tools.getAll()) {
      const { name, description, parameters } = entry
      if (!name.startsWith('mcp_')) localNames.add(name)
      agent.ctx.tools.register({ name, description, parameters,
        output: { schema: { type: 'object' }, render: (_, value) => [{ type: 'text', text: JSON.stringify(value) }] },
        async execute(args) {
          signal.throwIfAborted()
          if (--budget < 0) throw Error('工具调用已达上限')
          const value = await entry.read(args)
          emit('trace', entry.label(args))
          return value
        },
      })
    }
    let answer, reason
    agent.ctx.on('session/event', (session, event) => {
      if (session !== agent.session || signal.aborted) return
      const { seq, type, time, data } = event
      if (type === 'assistant/message') answer = extractTextContent(data.message.content)
      if (type === 'turn/end') reason = data.reason
      // No prompt, model text, arbitrary tool name or tool payload in the trace.
      const detail = type === 'turn/end' ? reason?.kind : type === 'tool/call' && localNames.has(data.name) ? data.name : ''
      emit('event', JSON.stringify({ seq, type, time, detail }))
    })
    agent.followup(createUserMessage({ content: [{ type: 'text', text: input.prompt }], source: { kind: 'user' } }))
    await agent.whenIdle()
    signal.throwIfAborted()
    await ctx.sessions.flush(agent.session)
    if (reason?.kind !== 'completed' || !answer?.trim() || budget < 0) throw Error('Incomplete turn')
    tools.publish()
    return answer
  } finally {
    signal.removeEventListener('abort', cancel)
    try { await handle?.dispose() } finally { unregister() }
  }
}

async function serve(ctx, ws) {
  const controller = new AbortController()
  const { signal } = controller
  let waiting
  // OkHttp bounds its outgoing queue. Large manuscript snapshots arrive as a
  // series of '+' text slices and a final '=' slice before the first exchange.
  let slices = []
  let inputBytes = 0
  function abort() {
    slices = undefined
    controller.abort()
    waiting?.reject(signal.reason)
    waiting = undefined
  }
  function emit(type, value) {
    if (!signal.aborted && ws.readyState === WebSocket.OPEN) ws.send(JSON.stringify({ type, value }))
  }
  function exchange(type, payload) {
    signal.throwIfAborted()
    if (waiting) throw Error('Overlapping requests')
    waiting = Promise.withResolvers()
    emit(type, payload)
    return waiting.promise
  }
  ws.once('close', abort)
  ws.on('error', abort)
  ws.on('message', (data, binary) => {
    if (binary || !waiting) return abort()
    const part = data[0] === 43 // '+'
    const last = data[0] === 61 // '='
    if (part || last) {
      if (!slices || slices.length >= 1024) return abort()
      inputBytes += data.length - 1
      if (inputBytes > 128 * 1024 * 1024) return abort()
      slices.push(data.toString('utf8', 1))
      if (part) return
    }
    let reply
    try { reply = JSON.parse(last ? slices.join('') : data.toString()) } catch { return abort() }
    if (reply?.type === 'cancel') return abort()
    if (slices?.length && !last) return abort()
    slices = undefined
    waiting.resolve(reply)
    waiting = undefined
  })
  try {
    const input = await exchange('ready', getDshRuntimeVersion())
    const answer = await run(ctx, input, { signal, emit, exchange })
    emit('answer', answer)
  } catch (error) {
    // Only our own fixed messages are safe to print; provider errors can echo a manuscript.
    if (!signal.aborted) {
      const kind = error instanceof TypeError ? 'TypeError' : error instanceof SyntaxError ? 'SyntaxError' : 'Error'
      const detail = ['Invalid input', 'Incomplete turn', 'Overlapping requests'].includes(error?.message)
        ? `: ${error.message}` : ''
      const frames = String(error?.stack ?? '').split('\n').filter(line => /^    at .+/.test(line))
      console.error([`DSH turn failed: ${kind}${detail}`, ...frames].join('\n'))
    }
    emit('failed', 'DSH')
  } finally {
    ws.close(1000)
  }
}

export function apply(ctx) {
  ctx.effect(() => ctx.webServer.register({
    kind: 'exact', path: '/api/writing/health', auth: 'required',
    handler(req, res) {
      if (req.method !== 'POST') return res.writeHead(405, { Allow: 'POST' }).end()
      if (expectedEntries.size) {
        // Cordis ACTIVE = 2 in the bundled DSH. Optional rows can be skipped without failing Web startup.
        const missing = new Set(expectedEntries)
        for (const entry of ctx.loader.entries()) if (entry.fiber?.state === 2) missing.delete(entry.options.id)
        if (missing.size) {
          console.error('Inactive writing plugins:', [...missing].join(', '))
          return res.writeHead(503).end()
        }
      }
      res.writeHead(200, { 'Content-Type': 'application/json', 'Cache-Control': 'no-store' })
      res.end(JSON.stringify({ type: 'ready', value: getDshRuntimeVersion() }))
    },
  }))
  const server = new WebSocketServer({ noServer: true, maxPayload: 32 * 1024 * 1024 })
  ctx.effect(() => () => {
    for (const ws of server.clients) ws.terminate()
    server.close()
  })
  ctx.effect(() => ctx.webServer.registerUpgrade({
    path: '/api/writing/turn', auth: 'required',
    handler(req, socket, head) {
      server.handleUpgrade(req, socket, head, ws => { void serve(ctx, ws) })
    },
  }))
  // stdin is only a parent-lifetime pipe, never a data or authentication channel.
  const shutdown = () => ctx.appExit(0)
  process.stdin.once('end', shutdown).resume()
  ctx.effect(() => () => { process.stdin.off('end', shutdown).pause() })
}
