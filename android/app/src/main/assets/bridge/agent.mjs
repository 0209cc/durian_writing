import { extractTextContent } from './node_modules/@deepseek-ai/dsh-llm/lib/types/message.js'
import { ReactLoopAgent, inboxProjectionDefinition } from './node_modules/@deepseek-ai/dsh-agent-loop/lib/novel.mjs'
import { modelSelectionProjectionDefinition } from '@deepseek-ai/dsh-agent'
import { createSystemMessage, createUserMessage, createAssistantMessage } from '@deepseek-ai/dsh-llm'
import { bookTools } from './book.mjs'
import { openAI } from './openai.mjs'

const userMessage = text => createUserMessage({ content: [{ type: 'text', text }], source: { kind: 'user' } })

// A fresh, append-only session for each Kotlin invocation. The host supplies
// previous plain chat messages; the current turn's events never leave this run.
function memorySession(messages) {
  const events = [], listeners = new Set()
  let inbox = inboxProjectionDefinition.init()
  let selection = modelSelectionProjectionDefinition.init()
  let header, context, end
  const session = {
    id: 'book', surface: { nodes: [], contentGeneration: 0 },
    snapshotEvents: () => events.slice(),
    requestHeader: () => header,
    requestContext: () => context,
    toolHistory: () => [],
    deriveMessages: () => messages.slice(),
    append(type, data, intent) {
      const event = { type, data, seq: events.length + 1, time: Date.now(), ...intent }
      events.push(event)
      // Forward actual session metadata, never a message, arguments or result body.
      const detail = type === 'turn/end' ? data.reason?.kind : type === 'tool/call' ? data.name : ''
      globalThis.dshEvent?.(JSON.stringify({ seq: event.seq, type, time: event.time, detail }))
      inbox = inboxProjectionDefinition.apply(inbox, event)
      selection = modelSelectionProjectionDefinition.apply(selection, event)
      if (type === 'request/header') header = data.header
      if (type === 'request/context') context = data
      if (type === 'turn/end') end = data.reason
      if (intent?.surfaceOp === 'append') {
        session.surface.nodes.push(event.seq)
        messages.push(type === 'user/message' ? data : data.message)
      }
      for (const listener of listeners) listener(session, event)
      return event
    },
  }
  return {
    session,
    projections: { inbox: () => inbox, modelSelection: () => selection },
    on(name, listener) {
      if (name !== 'session/event') throw Error(`Unexpected listener: ${name}`)
      listeners.add(listener)
      return () => listeners.delete(listener)
    },
    result() {
      // ReactLoopAgent contains exceptions at kick(); turn/end is authoritative.
      if (end?.kind === 'max-tokens') throw Error('模型输出达到长度上限，正文不完整')
      if (end?.kind !== 'completed') throw Error(end?.error?.message || '智能体未正常完成')
      const last = messages[messages.length - 1]
      if (last?.role !== 'assistant') throw Error('模型没有返回正文')
      return extractTextContent(last.content)
    },
  }
}

function validate(input) {
  const text = value => typeof value === 'string'
  if (!text(input?.model) || !input.model.trim() || !text(input.system) || !text(input.prompt) || !input.prompt.trim()
    || !text(input.notes) || !Number.isSafeInteger(input.currentIndex)
    || !Array.isArray(input.history) || !input.history.every(m => ['user', 'assistant'].includes(m?.role) && text(m.content))
    || !Array.isArray(input.chapters) || !input.chapters.every(c => text(c?.title) && text(c.body) && text(c.summary))) {
    throw Error('智能体输入格式错误')
  }
}

globalThis.runAgent = async function runAgent(inputJson) {
  const input = JSON.parse(inputJson)
  validate(input)
  const options = { provider: 'openai', model: input.model }
  const messages = input.system ? [createSystemMessage(input.system)] : []
  for (const { role, content } of input.history) {
    messages.push(role === 'user' ? userMessage(content) : createAssistantMessage({
      content: [{ type: 'text', text: content }], source: options,
    }))
  }
  const { session, projections, on, result } = memorySession(messages)
  const ctx = {
    on,
    plugin: () => ({ ctx: { extend: tags => Object.assign(Object.create(ctx), tags) }, dispose() {} }),
    events: { dispatch: () => [] },
    serial: async () => {},
    waterfall: (_subject, _name, _payload, next) => next(),
    agents: { withInitiator: (_agent, run) => run() },
    agentLoop: { config: { maxParallelToolCalls: { get: () => 1 } } },
    systemPrompt: {
      assemble: ({ toolStep }) => ({
        tools: toolStep.declarations.map(({ name, description, parameters }) => ({ name, description, parameters })),
        contexts: [], systemUpdates: () => [],
      }),
      refreshContext: assembly => assembly,
    },
    tools: bookTools(input), llm: openAI(),
  }
  const agent = new ReactLoopAgent(ctx, session.id, options, session, projections, 0, new AbortController().signal)
  agent.followup(userMessage(input.prompt))
  await agent.whenIdle()
  const answer = result()
  ctx.tools.publish()
  return answer
}
