import { build } from 'esbuild'
import { mkdir, readFile, writeFile } from 'node:fs/promises'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import assert from 'node:assert/strict'

const root = dirname(fileURLToPath(import.meta.url))
const output = resolve(root, '../app/src/main/assets')
const read = path => readFile(resolve(root, path), 'utf8')
const version = '0.3.0-rc.3'

// 直接用已发布的源码并保留原有的智能体循环和执行步骤
// 跳过框架初始化和桌面端会话存储以及模型服务的统一入口
const sources = {
  'dsh-agent-loop': ['agent-loop/agent', 'agent-loop/inbox'],
  'dsh-agent': ['agent/model-selection', 'agent/dispatch'],
  'dsh-llm': ['llm/assembler', 'llm/assistant-stream', 'llm/call-config', 'llm/message', 'llm/error'],
  'dsh-session': ['session/repair', 'session/surface'],
  'dsh-session-store': ['session-store/request-header'],
  'dsh-tools': ['tools/registry', 'tools/json-schema'],
  'dsh-tools/pipeline': ['tools/step'],
  'dsh-brand': ['brand/index'],
  'dsh-error': ['error/index'],
  'dsh-util-values': ['util-values/index'],
  'dsh-scope': ['scope/store'],
  'dsh-system-prompt': [],
  'dsh-util-crypto': [],
}
const adapters = {
  'dsh-scope': 'createScope, scopeTarget',
  'dsh-system-prompt': 'renderContextSections',
  'dsh-util-crypto': 'randomUUID',
  'dsh-llm': 'LlmError',
}
const mobileModules = {
  name: 'quickjs-dsh',
  setup(builder) {
    // 不同引擎把内置构造函数转成文字时写法不同
    // 这里共用同一个运行环境所以直接比较函数本身
    builder.onLoad({ filter: /dsh-tools[\\/]src[\\/]json-schema\.ts$/ }, async ({ path }) => {
      const ts = await read(path)
      const v8 = 'Function.prototype.toString.call(constructor) === `function ${name}() { [native code] }`'
      assert.equal(ts.split(v8).length, 2)
      return { loader: 'ts', contents: ts.replace(v8, `constructor === (name === 'Array' ? Array : Object)`) }
    })
    // 两处推算会话状态的代码只用到了经典版的校验规则构造函数
    builder.onResolve({ filter: /^zod$/ }, () => ({ path: 'schemas', namespace: 'zod-lite' }))
    builder.onLoad({ filter: /.*/, namespace: 'zod-lite' }, () => ({
      contents: `export * as z from './node_modules/zod/v4/classic/schemas.js'`,
      resolveDir: root,
    }))
    // 只有未用到的工具组合代码才依赖作用域注册表
    // 跳过这里的入口以免连同框架的上下文一起打包
    builder.onResolve({ filter: /^\.\/index\.ts$/ }, ({ importer }) => {
      if (/dsh-scope[\\/]src[\\/]store\.ts$/.test(importer)) return { path: 'scope-only', namespace: 'unused' }
    })
    builder.onLoad({ filter: /.*/, namespace: 'unused' }, () => ({
      contents: `export function scopeOf(){throw Error('No Cordis scope')} export {scopeOf as scopeChainOf}`,
    }))
    builder.onResolve({ filter: /^@deepseek-ai\// }, ({ path }) => {
      const name = path.slice('@deepseek-ai/'.length)
      if (!Object.hasOwn(sources, name)) throw Error(`Unexpected dependency: ${path}`)
      return { path: name, namespace: 'mobile' }
    })
    builder.onLoad({ filter: /.*/, namespace: 'mobile' }, ({ path }) => {
      const lines = sources[path].map(file => {
        const [pkg, name] = file.split('/')
        return `export * from './node_modules/@deepseek-ai/dsh-${pkg}/src/${name}.ts'`
      })
      if (adapters[path]) lines.push(`export { ${adapters[path]} } from './platform.js'`)
      return { contents: lines.join('\n'), resolveDir: root }
    })
  },
}
const result = await build({
  absWorkingDir: root,
  entryPoints: ['agent.js'],
  bundle: true,
  write: false,
  platform: 'neutral',
  format: 'iife',
  target: 'es2020',
  charset: 'utf8',
  inject: ['./compat.js'],
  plugins: [mobileModules],
  metafile: true,
  banner: { js: `/*! @deepseek-ai/dsh-agent-loop@${version} | Android QuickJS | see agent-notices.txt */` },
  minifyWhitespace: true,
  minifySyntax: true,
  legalComments: 'inline',
})
const meta = Object.values(result.metafile.outputs)[0]
assert.equal(meta.imports.length, 0, 'bundle must be standalone')
const used = Object.keys(meta.inputs).filter(path => meta.inputs[path].bytesInOutput > 0)
for (const module of [
  'agent-loop/src/agent',
  'agent-loop/src/assistant-stream',
  'llm/src/assembler',
  'tools/src/step',
]) {
  assert(used.includes(`node_modules/@deepseek-ai/dsh-${module}.ts`), `missing ${module}`)
}
const dependencies = new Set(used.map(file => file.match(/^node_modules\/((?:@[^/]+\/)?[^/]+)\//)?.[1]).filter(Boolean))
const notices = new Map()
for (const name of [...dependencies].sort()) {
  const base = 'node_modules/' + name
  const pkg = JSON.parse(await read(base + '/package.json'))
  if (name.startsWith('@deepseek-ai/')) assert.equal(pkg.version, version)
  const license = (await read(base + '/LICENSE')).replace(/\r\n/g, '\n').trim()
  if (!notices.has(license)) notices.set(license, [])
  notices.get(license).push(`${name}@${pkg.version} (${pkg.license})`)
}
const notice = [...notices].map(([text, packages]) => `${packages.join('\n')}\n\n${text}\n`).join('\n')
await mkdir(output, { recursive: true })
await writeFile(resolve(output, 'agent-notices.txt'), notice)
await writeFile(resolve(output, 'agent.js'), result.outputFiles[0].contents)
console.log(`Standalone QuickJS bundle: ${meta.bytes} bytes; licenses: ${[...dependencies].sort().join(', ')}`)
