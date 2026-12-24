import assert from 'node:assert/strict'
import { readFile } from 'node:fs/promises'
import test from 'node:test'
import { getQuickJS } from 'quickjs-emscripten'

const source = await readFile(new URL('../app/src/main/assets/agent.js', import.meta.url), 'utf8')
const engine = await getQuickJS()
const input = {
  model: 'test',
  system: '写作助手',
  prompt: '续写',
  currentIndex: 1,
  history: [
    { role: 'user', content: '你好' },
    { role: 'assistant', content: '在的' },
  ],
  chapters: [
    { title: '开篇', body: '月下，门前一棵树。', summary: '初识' },
    { title: '再访', body: '她再次敲门。', summary: '重逢' },
  ],
  notes: '设定：月亮是绿色的。',
}
const call = (id, name, args = {}) => ({
  id,
  type: 'function',
  function: { name, arguments: typeof args === 'string' ? args : JSON.stringify(args) },
})
const response = (content, calls, finish = calls ? 'tool_calls' : 'stop') => ({
  choices: [
    {
      finish_reason: finish,
      message: {
        role: 'assistant',
        content,
        tool_calls: calls,
        reasoning_content: '模型思考',
      },
    },
  ],
})
const done = response('  树影晃了晃。\n')

// 在独立环境里运行随应用发布的脚本
// 先移除新版内置方法再模拟安卓端提供的接口
async function run(replies, data = input) {
  const vm = engine.newContext()
  const evaluate = code => vm.unwrapResult(vm.evalCode(code))
  try {
    evaluate(`
      delete Promise.withResolvers; delete Array.prototype.at; delete Array.prototype.toReversed;
      delete Object.hasOwn; delete globalThis.structuredClone; delete globalThis.AggregateError;
      const requests = [], traces = [], replies = ${JSON.stringify(replies)};
      globalThis.request = async json => {
        if (typeof json !== 'string') throw Error('expected string');
        const next = replies[requests.length];
        requests.push(JSON.parse(json));
        if (!next) throw Error('unexpected request');
        await Promise.resolve();
        if (next.reject) throw Error(next.reject);
        return typeof next === 'string' ? next : JSON.stringify(next);
      };
      globalThis.mcpCall = async json => JSON.stringify({result: JSON.parse(json).args});
      const files = [];
      globalThis.publishFile = json => files.push(JSON.parse(json));
      globalThis.trace = text => traces.push(text);
    `).dispose()
    evaluate(source).dispose()
    const arg = typeof data === 'string' ? data : JSON.stringify(data)
    const promise = evaluate(`runAgent(${JSON.stringify(arg)}).then(
      value => ({value, requests, traces, files}),
      error => ({error: String(error), requests, traces})
    )`)
    try {
      const settled = vm.resolvePromise(promise)
      vm.unwrapResult(vm.runtime.executePendingJobs())
      const result = vm.unwrapResult(await settled)
      try {
        return vm.dump(result)
      } finally {
        result.dispose()
      }
    } finally {
      promise.dispose()
    }
  } finally {
    vm.dispose()
  }
}

test('QuickJS: skill body is lazy and MCP results are awaited', async () => {
  const data = {
    ...input,
    skills: [{ name: 'plot', description: '检查', body: '时间线细则' }],
    remote: [
      {
        name: 'mcp_1_lookup',
        description: '查询',
        parameters: { type: 'object', properties: { q: { type: 'string' } } },
      },
    ],
  }
  const r = await run(
    [response(null, [call('s', 'skill', { name: 'plot' }), call('m', 'mcp_1_lookup', { q: '桥边' })]), done],
    data
  )
  assert.equal(r.error, undefined)
  assert(!JSON.stringify(r.requests[0]).includes('时间线细则'))
  assert.match(r.requests[1].messages.at(-2).content, /时间线细则/)
  assert.match(r.requests[1].messages.at(-1).content, /桥边/)
})

test('QuickJS: plain assistant result preserves text; no book data sent eagerly', async () => {
  const { value, requests, traces, error } = await run([done])
  assert.equal(error, undefined)
  assert.equal(value, '  树影晃了晃。\n')
  assert.equal(requests.length, 1)
  assert.equal(requests[0].model, input.model)
  assert.deepEqual(requests[0].messages, [
    { role: 'system', content: input.system },
    ...input.history,
    { role: 'user', content: input.prompt },
  ])
  assert.deepEqual(
    requests[0].tools.map(t => t.function.name),
    ['list_chapters', 'read_chapter', 'read_notes', 'search_book', 'list_files', 'read_file', 'write_file', 'edit_file']
  )
  assert(!JSON.stringify(requests).includes(input.notes))
  assert.deepEqual(traces, [])
})

test('QuickJS: official loop executes four calls over three requests, preserving IDs and reasoning', async () => {
  const first = [call('a', 'list_chapters'), call('b', 'read_notes')]
  const second = [call('c', 'read_chapter'), call('d', 'search_book', { query: '门' })]
  const { error, requests, traces, value } = await run([response(null, first), response('再查一下', second), done])
  assert.equal(error, undefined)
  assert.equal(value, done.choices[0].message.content)
  assert.equal(requests.length, 3)
  assert.deepEqual(requests[1].messages[4].tool_calls, first)
  assert.equal(requests[1].messages[4].reasoning_content, '模型思考')
  assert.deepEqual(requests[2].messages[7].tool_calls, second)
  assert.equal(requests[2].messages[7].content, '再查一下')
  const tools = requests[2].messages.filter(m => m.role === 'tool')
  assert.deepEqual(
    tools.map(m => m.tool_call_id),
    ['a', 'b', 'c', 'd']
  )
  const [list, notes, chapter, search] = tools.map(m => JSON.parse(m.content))
  assert.equal(list.current, 2)
  assert.equal(list.items[0].summary, '初识')
  assert.equal(notes.text, input.notes)
  assert.equal(chapter.text, input.chapters[1].body)
  assert.deepEqual(
    search.hits.map(hit => hit.chapter),
    [1, 2]
  )
  assert.deepEqual(traces, ['查阅本书目录', '查阅本书设定', '查阅第 2 章', '检索本书正文'])
})

test('QuickJS: unauthorized calls and invalid arguments yield tool errors, not external actions', async () => {
  const calls = ['exec', 'fetch', 'write_file', 'constructor', '__proto__'].map(name => call(name, name))
  calls.push(
    call('a', 'read_chapter', { chapter: 0 }),
    call('b', 'read_notes', { path: 'foo' }),
    call('c', 'read_notes', '{'),
    call('d', 'search_book', { query: 5 }),
    call('e', 'read_chapter', { chapter: 5 })
  )
  const { requests, traces, error } = await run([response(null, calls), done])
  assert.equal(error, undefined)
  assert.equal(requests.length, 2)
  assert.equal(traces.length, calls.length)
  const replies = requests[1].messages.filter(m => m.role === 'tool')
  assert.equal(replies.length, calls.length)
  for (const reply of replies) assert(JSON.parse(reply.content).error)
  assert(!JSON.stringify(replies).includes(input.notes))
})

test('QuickJS: paged reads preserve surrogate pairs and literal search does not interpret regex', async () => {
  const notes = '文'.repeat(4095) + '🌙结束'
  const calls = [
    call('a', 'read_notes'),
    call('b', 'read_notes', { offset: 4095 }),
    call('c', 'search_book', { query: '.*' }),
  ]
  const { error, requests } = await run([response(null, calls), done], { ...input, notes })
  assert.equal(error, undefined)
  const [a, b, c] = requests[1].messages.slice(-3).map(m => JSON.parse(m.content))
  assert.equal(a.nextOffset, 4095)
  assert.equal(a.text + b.text, notes)
  assert.deepEqual(c.hits, [])
})

test('QuickJS: host, invalid input, malformed response and truncation reject', async () => {
  for (const [reply, pattern] of [
    [{ reject: '离线' }, /离线/],
    [{ error: { message: '服务不可用' } }, /服务不可用/],
    ['invalid JSON', /JSON|unexpected|invalid/i],
    [{}, /无效/],
    [response(' '), /没有返回正文/],
    [response('半句', undefined, 'length'), /长度上限/],
    [response(null, [call('a', 'read_notes'), call('a', 'read_notes')]), /无效/],
  ]) {
    const result = await run([reply])
    assert.match(result.error, pattern)
    assert.equal(result.requests.length, 1)
  }
  for (const data of ['{', { ...input, prompt: '' }]) {
    const { requests, error } = await run([], data)
    assert(error)
    assert.equal(requests.length, 0)
  }
})

test('files: isolated read, edit, append and safe outputs', async () => {
  const name = '序章.txt'
  const calls = [
    call('a', 'list_files'),
    call('b', 'read_file', { name }),
    call('c', 'edit_file', { name, before: '舟', after: '船', all: true }),
    call('d', 'write_file', { name: '大纲.md', text: '# 故事' }),
    call('e', 'write_file', { name: '大纲.md', text: '\n海港', append: true }),
    call('f', 'write_file', { name: '../x.txt', text: 'x' }),
    call('g', 'read_file', { name: 'other.txt' }),
  ]
  const { requests, files, error } = await run([response(null, calls), done], {
    ...input,
    files: [{ name, text: '小舟与渔舟' }],
  })
  assert.equal(error, undefined)
  assert(!JSON.stringify(requests[0]).includes('小舟与渔舟'))
  const results = requests[1].messages.slice(-7).map(m => JSON.parse(m.content))
  assert.equal(results[1].text, '小舟与渔舟')
  assert(results[5].error && results[6].error)
  assert.deepEqual(files, [
    { name, text: '小船与渔船' },
    { name: '大纲.md', text: '# 故事\n海港' },
  ])
})

test('QuickJS: cap at 8 requests or 16 tool calls, whichever comes first', async () => {
  const loop = n =>
    Array.from({ length: 9 }, (_, i) =>
      response(
        null,
        Array.from({ length: n }, (_, j) => call(`${i}-${j}`, 'read_notes'))
      )
    )
  const limit = await run(loop(1))
  assert.match(limit.error, /8 轮/)
  assert.equal(limit.requests.length, 8)
  const batch = await run(loop(4))
  assert.match(batch.error, /16 次/)
  assert.equal(batch.traces.length, 16)
  assert.equal(batch.requests.length, 5)
})
