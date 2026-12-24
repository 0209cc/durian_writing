import { extractTextContent } from './node_modules/@deepseek-ai/dsh-llm/lib/types/message.js'
import { isAgentLoopRequest } from '@deepseek-ai/dsh-llm'

const maxRounds = 8

function toWire(message) {
  const { role, content } = message
  const wire = { role, content: extractTextContent(content) }
  if (role === 'tool') wire.tool_call_id = message.toolCallId
  if (role === 'assistant') {
    const calls = content.filter(block => block.type === 'tool-call')
    if (calls.length) {
      wire.tool_calls = calls.map(block => ({
        id: block.id,
        type: 'function',
        function: { name: block.name, arguments: block.arguments },
      }))
      // 只有请求调用工具的回复才需要把推理内容带回给模型
      const reasoning = content.find(block => block.type === 'reasoning')
      if (reasoning) wire.reasoning_content = reasoning.text
    }
  }
  return wire
}

function nonempty(value) {
  return typeof value === 'string' && value.trim().length > 0
}

// 把模型的一次完整回复拆成智能体按顺序接收的消息片段
function* completionChunks(response) {
  if (response?.error) throw Error(response.error.message || '模型请求失败')
  const choice = response?.choices?.[0]
  const message = choice?.message
  if (!message || (message.role && message.role !== 'assistant')) throw Error('无效的模型响应')
  const calls = message.tool_calls ?? []
  if (!Array.isArray(calls) || calls.length > 16) throw Error('模型返回的工具调用数量或格式不正确')
  const reason = choice.finish_reason
  if (reason === 'length') {
    yield { type: 'finish', reason: { kind: 'max-tokens' } }
    return
  }
  if (reason && reason !== 'stop' && reason !== 'tool_calls') throw Error(`模型未正常完成：${reason}`)
  if (reason === 'tool_calls' && !calls.length) throw Error('模型返回的工具调用不完整')
  if (!calls.length && !nonempty(message.content)) throw Error('模型没有返回正文')
  let index = 0
  if (calls.length && typeof message.reasoning_content === 'string') {
    yield { type: 'reasoning-delta', index: index++, text: message.reasoning_content }
  }
  if (typeof message.content === 'string' && message.content.length) {
    yield { type: 'text-delta', index: index++, text: message.content }
  }
  const ids = new Set()
  for (const call of calls) {
    const fn = call?.function
    if (
      !nonempty(call?.id) ||
      ids.has(call.id) ||
      call.type !== 'function' ||
      !nonempty(fn?.name) ||
      typeof fn.arguments !== 'string' ||
      fn.arguments.length > 4096
    )
      throw Error('模型返回的工具调用无效')
    ids.add(call.id)
    yield { type: 'tool-call-delta', index: index++, id: call.id, name: fn.name, argumentsDelta: fn.arguments }
  }
  yield { type: 'finish', reason: { kind: calls.length ? 'tool-calls' : 'stop' } }
}

export function openAI() {
  let rounds = 0
  async function* stream(request) {
    if (!isAgentLoopRequest(request)) throw Error('拒绝非官方循环生成的请求')
    if (++rounds > maxRounds) throw Error(`请求已达 ${maxRounds} 轮上限，请缩小问题范围后重试`)
    const body = {
      model: request.model,
      messages: request.messages.map(toWire),
      tools: request.tools.map(schema => ({ type: 'function', function: schema })),
    }
    const json = await globalThis.request(JSON.stringify(body))
    yield* completionChunks(JSON.parse(json))
  }
  return { prepareCall: config => ({ config, stream }) }
}
