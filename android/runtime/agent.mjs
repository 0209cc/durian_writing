// Writing is a Cordis application, not a second implementation of the agent loop.
import { createInterface } from 'node:readline'
import { randomUUID } from 'node:crypto'
import { LlmAdapter, createUserMessage } from '@deepseek-ai/dsh-llm'
import { extractTextContent } from './node_modules/@deepseek-ai/dsh-llm/lib/types/message.js'
import { bookTools } from './book.mjs'
import { openAI } from './openai.mjs'

export const name = 'writing'
export const inject = ['llm', 'tools', 'agents', 'sessions', 'agentLoop', 'appReady', 'appExit']
// Keep real CLI stdout separate from private transport frames.
const emit = (type, value) => process.stdout.write('DSH/1 ' + JSON.stringify({ type, value }) + '\n')

async function run(ctx, lines) {
  const iterator = lines[Symbol.asyncIterator]()
  async function next() {
    const line = await iterator.next()
    if (line.done) throw Error('Android disconnected')
    return line.value
  }
  console.log('dsh: writing ready · agent-loop + session-store + tool-registry-native')
  emit('ready', '0.3.0-rc.3')
  const input = JSON.parse(await next())
  if (!input.model?.trim() || !input.prompt?.trim() || !Array.isArray(input.history) ||
      !input.history.every(m => ['user', 'assistant'].includes(m.role) && typeof m.content === 'string'))
    throw Error('Invalid input')
  globalThis.mcpCall = async json => { emit('mcp', json); return next() }
  globalThis.publishFile = json => emit('file', json)
  globalThis.request = async json => {
    const body = JSON.parse(json)
    // Android owns the previous turns. Do not persist them again as new DSH events.
    const prefix = input.system ? [{ role: 'system', content: input.system }] : []
    while (body.messages[0]?.role === 'system') prefix.push(body.messages.shift())
    body.messages.unshift(...prefix, ...input.history)
    emit('request', JSON.stringify(body))
    return next()
  }
  const transport = openAI().prepareCall({})
  class AndroidAdapter extends LlmAdapter {
    stream(options) { return transport.stream(options) }
  }
  ctx.llm.registerAdapter(['android'], new AndroidAdapter())
  const tools = bookTools(input)
  let budget = 16
  for (const entry of tools.getAll()) {
    const { name, description, parameters } = entry
    ctx.tools.register({ name, description, parameters,
      output: { schema: { type: 'object' }, render: (_, value) => [{ type: 'text', text: JSON.stringify(value) }] },
      async execute(args) {
        if (--budget < 0) throw Error('工具调用已达上限')
        const value = await entry.read(args)
        emit('trace', entry.label(args))
        return value
      },
    })
  }
  const { agent } = await ctx.agents.create({
    sessionId: `writing-${randomUUID()}`, meta: { cwd: process.cwd() },
    agentOptions: { provider: 'android', model: input.model },
  })
  await agent.whenIdle()
  let answer, reason
  const stop = agent.ctx.on('session/event', (session, event) => {
    if (session !== agent.session) return
    const { seq, type, time, data } = event
    if (type === 'assistant/message') answer = extractTextContent(data.message.content)
    if (type === 'turn/end') reason = data.reason
    const detail = type === 'turn/end' ? reason?.kind : type === 'tool/call' ? data.name : ''
    emit('event', JSON.stringify({ seq, type, time, detail }))
    console.log(`dsh: #${seq} ${type}${type === 'turn/end' ? ' ' + reason?.kind : ''}`)
  })
  try {
    agent.followup(createUserMessage({ content: [{ type: 'text', text: input.prompt }], source: { kind: 'user' } }))
    await agent.whenIdle()
    await ctx.sessions.flush(agent.session)
    if (reason?.kind !== 'completed' || !answer?.trim() || budget < 0) throw Error(reason?.error?.message || 'Incomplete turn')
    tools.publish()
    emit('answer', answer)
  } finally { stop() }
}

export function apply(ctx) {
  ctx.appReady.onReady(async () => {
    const lines = createInterface({ input: process.stdin, crlfDelay: Infinity })
    let code = 0
    try { await run(ctx, lines) }
    catch (error) {
      code = 1
      console.error('DSH turn failed:', error?.name ?? 'Error')
      emit('failed', 'DSH')
    } finally {
      lines.close()
      process.stdin.destroy()
      // Android keeps the input pipe open until it receives the last frame. Flush both
      // streams before shutdown; a pending native pipe read must not strand a finished turn.
      await Promise.all([process.stdout, process.stderr].map(stream =>
        new Promise(resolve => stream.write('', resolve))))
      setTimeout(() => process.exit(code), 500).unref()
      ctx.appExit(code)
    }
  })
}
