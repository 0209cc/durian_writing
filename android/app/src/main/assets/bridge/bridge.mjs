// 每个进程只处理一轮对话并通过标准输入输出逐行收发消息
// 密钥和服务地址都留在安卓端
import { createInterface } from 'node:readline'
import { DatabaseSync } from 'node:sqlite'
import { readFileSync } from 'node:fs'
import './agent.mjs'

const lines = createInterface({ input: process.stdin, crlfDelay: Infinity })
const iterator = lines[Symbol.asyncIterator]()

async function next() {
  const line = await iterator.next()
  if (line.done) throw Error('Android disconnected')
  return line.value
}

function emit(type, value) {
  process.stdout.write(JSON.stringify({ type, value }) + '\n')
}

globalThis.trace = text => emit('trace', text)
globalThis.dshEvent = json => emit('event', json)
globalThis.mcpCall = async json => {
  emit('mcp', json)
  return next()
}
globalThis.publishFile = json => emit('file', json)
globalThis.request = async body => {
  emit('request', body)
  return next()
}

try {
  const version = JSON.parse(readFileSync('./node_modules/@deepseek-ai/dsh/package.json', 'utf8')).version
  if (version !== '0.3.0-rc.3' || !DatabaseSync || !process.version.startsWith('v24.'))
    throw Error('Incompatible environment')
  emit('ready', version)
  emit('answer', await globalThis.runAgent(await next()))
} catch (error) {
  // 错误日志只记错误类型避免写入服务返回的原文和参数或书稿
  console.error('DSH turn failed:', error?.name ?? 'Error')
  emit('failed', 'DSH')
  process.exitCode = 1
} finally {
  lines.close()
  process.stdin.pause()
}
