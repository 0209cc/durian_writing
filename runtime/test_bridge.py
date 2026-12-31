"""Offline integration test. Usage: python test_bridge.py NODE SCRATCH_DIR [DSH_PACKAGE_DIR].

Use the packaged CLI in SCRATCH_DIR/node_modules or supply an npm installation.
The JS test client uses the same `ws` dependency as DSH. Only model/MCP replies
are fixtures; the CLI, HTTP authentication, WS, session and agent loop are real.
"""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile


CLIENT = r'''
import assert from 'node:assert/strict'
import { spawn } from 'node:child_process'
import { once } from 'node:events'
import { existsSync, readdirSync, readFileSync, mkdirSync, writeFileSync } from 'node:fs'
import { createInterface } from 'node:readline'
import { WebSocket } from 'ws'

const [cli, version] = process.argv.slice(2)
const slot = '01234567-aaaa-bbbb-cccc-0123456789ab'
const bundle = `plugins/${slot}/node_modules/writing-test`
mkdirSync(bundle, {recursive:true})
writeFileSync(bundle+'/package.json', JSON.stringify({name:'writing-test',version:'1.0.0',main:'./index.mjs',dsh:{bundle:{patch:'./cordis.patch.yml'}}}))
writeFileSync(bundle+'/cordis.patch.yml', '- insert:\n    - id: writing-test\n      name: writing-test\n')
writeFileSync(bundle+'/index.mjs', `export const inject = ['tools']
export function apply(ctx) {
  ctx.tools.register({name:'market_test',description:'Test',parameters:{type:'object',properties:{}},
    output:{schema:{type:'object'},render:(_,v)=>[{type:'text',text:v.value}]},
    async execute(){return {value:'plugin-executed'}}})
}`)
process.env.WRITING_PLUGINS = JSON.stringify([{name:'writing-test',version:'1.0.0',slot}])
const proc = spawn(process.execPath, ['--import', './bridge.mjs', cli, 'web',
  '--host', '127.0.0.1', '--port', '0', '--no-open'])
const exited = once(proc, 'exit')
const home = `turn-${proc.pid}`
const ready = {type: 'ready', value: version}
const logs = []
const boot = Promise.withResolvers()
const deadline = setTimeout(() => proc.kill(), 45000)
proc.once('exit', () => boot.reject(Error('Web exited before ready: '+logs.join('\n'))))
for (const input of [proc.stdout, proc.stderr]) {
  createInterface({input}).on('line', line => {
    if (line.startsWith('dsh web: http://')) boot.resolve(new URL(line.slice('dsh web: '.length)))
    else logs.push(line)
  })
}

const sample = {
  model: 'test', prompt: '测试', system: '写作', history: [{role: 'assistant', content: '上一轮'}],
  notes: '', currentIndex: 0, chapters: [{title: '一', body: '窗边的猫', summary: ''}],
}
const skill = {name: '中文小说创作', description: '用于续写和拆书', body: '核实人物所知与伏笔回收条件。'}
const remote = {name: 'mcp_subagent', description: '测试子代理', parameters: {type: 'object', properties: {}}}
const privateText = /窗边的猫|原稿\.md|上一轮|伏笔回收条件|嵌套结果/
const completion = content => ({choices: [{message: {content}, finish_reason: 'stop'}]})
function invoke(name, args = {}) {
  const call = {id: 'r1', type: 'function', function: {name, arguments: JSON.stringify(args)}}
  return {choices: [{message: {tool_calls: [call]}, finish_reason: 'tool_calls'}]}
}

async function connect(url, headers, turn, split = false) {
  const ws = new WebSocket(url, {headers})
  const frames = []
  const events = []
  let pending
  ws.on('message', data => {
    const frame = JSON.parse(data)
    if (pending) { pending.resolve(frame); pending = undefined }
    else frames.push(frame)
  })
  ws.on('close', () => pending?.reject(Error('unexpected close')))
  await once(ws, 'open')
  const send = value => ws.send(JSON.stringify(value))
  async function read(type) {
    while (true) {
      if (!frames.length) assert.equal(ws.readyState, WebSocket.OPEN)
      const frame = frames.length ? frames.shift() : await (pending = Promise.withResolvers()).promise
      if (frame.type !== 'event') {
        assert.equal(frame.type, type)
        return frame.value
      }
      assert(!privateText.test(frame.value))
      const event = JSON.parse(frame.value)
      assert.equal(event.seq, events.length)
      events.push(event)
    }
  }
  assert.equal(await read('ready'), version)
  if (split) {
    const raw = JSON.stringify(turn)
    assert(Buffer.byteLength(raw) > 16 * 1024 * 1024)
    for (let offset = 0; offset < raw.length; offset += 1000000) {
      const end = offset + 1000000
      const piece = (end < raw.length ? '+' : '=') + raw.slice(offset, end)
      await new Promise((resolve, reject) => ws.send(piece, error => error ? reject(error) : resolve()))
    }
  } else send(turn)
  return {ws, send, read, events,
    request: async () => JSON.parse(await read('request')),
    finish: async (text = 'OK', file) => {
      send(completion(text))
      if (file) assert.deepEqual(JSON.parse(await read('file')), file)
      assert.equal(await read('answer'), text)
      assert.equal(events.at(-1).type, 'turn/end')
      assert.equal(events.at(-1).detail, 'completed')
      ws.close()
    },
  }
}

try {
  const launch = await boot.promise
  const origin = launch.origin
  assert.equal(launch.hostname, '127.0.0.1')
  assert(launch.searchParams.has('token'))
  const health = origin + '/api/writing/health'
  const url = origin.replace('http:', 'ws:') + '/api/writing/turn'
  assert.equal((await fetch(health, {method: 'POST'})).status, 401)
  const unauth = new WebSocket(url)
  const [, denial] = await once(unauth, 'unexpected-response')
  assert.equal(denial.statusCode, 401)
  denial.resume()
  const login = await fetch(launch, {redirect: 'manual'})
  assert.equal(login.status, 303)
  const headers = {Cookie: login.headers.get('set-cookie').split(';', 1)[0], Origin: origin}
  const probe = await fetch(health, {method: 'POST', headers})
  assert.equal(probe.status, 200)
  assert.deepEqual(await probe.json(), ready)
  console.log('Authenticated DSH Web', version, 'HTTP and WS admission passed')
  const start = input => connect(url, headers, input)
  const market = await start(sample)
  assert((await market.request()).tools.some(t => t.function.name === 'market_test'))
  market.send(invoke('market_test'))
  assert(JSON.stringify(await market.request()).includes('plugin-executed'))
  await market.finish()
  console.log('Profile bundle mounted and writing tool executed')
  const parent = await start({...sample, remote: [remote], skills: [skill]})
  const request = await parent.request()
  assert.deepEqual(request.messages.map(m => m.content), ['写作', '上一轮', '测试'])
  assert.equal(request.model, 'test')
  assert(JSON.stringify(request).includes(skill.name) && !JSON.stringify(request).includes(skill.body))
  parent.send(invoke(remote.name))
  assert.deepEqual(JSON.parse(await parent.read('mcp')), {name: remote.name, args: {}})

  // The parent is blocked awaiting Android's MCP reply. A nested call must
  // still progress on the same Web process without seeing its parent's tools.
  const child = await start({...sample, model: 'other', history: [], chapters: [{title: '二', body: '夜灯'}]})
  const nested = await child.request()
  assert.equal(nested.model, 'other')
  assert(!privateText.test(JSON.stringify(nested)))
  assert.deepEqual(nested.tools.map(t => t.function.name).sort(), [
    'edit_file','list_chapters','list_files','market_test','read_chapter','read_file','read_notes','search_book','write_file',
  ])
  child.send(invoke('read_chapter'))
  await child.read('trace')
  const nested2 = await child.request()
  assert(JSON.stringify(nested2).includes('夜灯') && !privateText.test(JSON.stringify(nested2)))
  await child.finish('嵌套结果')
  parent.send({result: '嵌套结果'})
  await parent.read('trace')
  const followup = await parent.request()
  assert.equal(followup.model, 'test')
  assert(JSON.stringify(followup).includes('嵌套结果'))
  await parent.finish()
  console.log('Nested MCP, model, tool and session isolation passed')

  for (const [name, args, input, expected] of [
    ['read_chapter', {}, {}, '窗边的猫'],
    ['edit_file', {name: '原稿.md', before: '猫', after: '灯'}, {files: [{name: '原稿.md', text: '窗边的猫'}]}, '已生成副本'],
    ['skill', {name: skill.name}, {skills: [skill]}, skill.body],
  ]) {
    const turn = await start({...sample, ...input})
    const initial = await turn.request()
    assert(!JSON.stringify(initial).includes(expected))
    turn.send(invoke(name, args))
    const trace = await turn.read('trace')
    if (name === 'skill') assert.equal(trace, '使用技能 · ' + skill.name)
    assert(JSON.stringify(await turn.request()).includes(expected))
    assert(turn.events.some(e => e.type === 'tool/call' && e.detail === name))
    await turn.finish('OK', input.files && {name: '原稿.md', text: '窗边的灯'})
  }
  console.log('Chapter, attachment copy, skill, and redacted DSH events passed')

  const large = await connect(url, headers, {...sample, chapters: [
    {title: '长篇', body: '字'.repeat(6000000) + '正文终点'},
  ]}, true)
  await large.request()
  large.send(invoke('read_chapter', {offset: 6000000}))
  await large.read('trace')
  assert(JSON.stringify(await large.request()).includes('正文终点'))
  await large.finish()
  console.log('Multipart initial manuscript over 16 MiB passed')

  const dropped = await start(sample)
  await dropped.request()
  dropped.ws.terminate()
  const cancelled = await start({...sample, remote: [remote]})
  await cancelled.request()
  cancelled.send(invoke(remote.name))
  await cancelled.read('mcp')
  const closing = once(cancelled.ws, 'close')
  cancelled.send({type: 'cancel'})
  await closing
  const retry = await start(sample)
  assert(!(await retry.request()).tools.some(t => t.function.name === remote.name))
  await retry.finish()
  assert(existsSync(home))
  for (const path of readdirSync(home, {recursive: true, withFileTypes: true})) {
    if (path.isFile()) assert(!privateText.test(readFileSync(`${path.parentPath}/${path.name}`, 'utf8')))
  }
  console.log('Disconnect, cancel, retry and memory-only data passed')
  const interrupted = await start(sample)
  await interrupted.request()
  proc.stdin.end()
  assert.deepEqual(await exited, [0, null])
  assert(!existsSync(home))
  assert(!privateText.test(logs.join('\n')))
  console.log('Parent EOF during active request, shutdown and cleanup passed')
} catch (error) {
  console.error(logs.join('\n').replace(/token=\S+/g, 'token=<redacted>'))
  throw error
} finally {
  clearTimeout(deadline)
  if (proc.exitCode === null) proc.kill()
}
'''


def main():
    node, root = sys.argv[1], Path(sys.argv[2]).resolve()
    root.mkdir(parents=True, exist_ok=True)
    package = (Path(sys.argv[3]).resolve() if len(sys.argv) > 3 else root / 'node_modules/@deepseek-ai/dsh')
    if not package.is_dir() and len(sys.argv) == 3:
        package = Path(subprocess.check_output(['npm', 'root', '-g'], text=True).strip()) / '@deepseek-ai/dsh'
    version = json.loads((package / 'package.json').read_bytes())['version']
    assert version == '0.4.0-rc.2', version
    assets = Path(__file__).resolve().parents[1] / 'app/src/main/assets/bridge'
    with tempfile.TemporaryDirectory(dir=root) as directory:
        work = Path(directory)
        for file in assets.iterdir():
            if file.is_file():
                shutil.copyfile(file, work / file.name)
        modules = package / 'node_modules'
        if not (modules / '@deepseek-ai/dsh-llm').is_dir():
            modules = package.parents[1]
        if not (root / 'node_modules').resolve() == modules.resolve():
            (work / 'node_modules').symlink_to(modules, target_is_directory=True)
        env = {k: v for k, v in os.environ.items()
               if k.upper() in ('SYSTEMROOT', 'PATH', 'WINDIR', 'TEMP', 'TMP', 'COMSPEC', 'PATHEXT')}
        env.update(WRITING_LINUX='tawcroot', HOME=directory, USERPROFILE=directory, DSH_HOME=str(work / 'isolated'))
        subprocess.run([node, '--input-type=module', '-', str(package / 'lib/bin.js'), version],
                       input=CLIENT.encode('utf8'), cwd=work, env=env, check=True, timeout=55)


if __name__ == '__main__':
    main()
