// Only project explicitly enabled packages into this process's private profile.
// Each installation has a separate dependency tree; the DSH distribution is never an npm target.
import { mkdirSync, readFileSync, realpathSync, symlinkSync, writeFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { loadProfileDirectory } from '@deepseek-ai/dsh-app-boot'

const json = file => JSON.parse(readFileSync(file, 'utf8'))
export const expectedEntries = new Set()

export function mountBundles(profile, plugins, cli) {
  const manifest = resolve(profile, 'package.json')
  const data = json(manifest)
  const roots = new Map()
  for (const { name, version, slot } of plugins) {
    if (!/^(?:@[a-z0-9][a-z0-9._-]*\/)?[a-z0-9][a-z0-9._-]*$/.test(name) ||
        !/^[a-f0-9-]{36}$/.test(slot) || roots.has(name)) throw Error('Invalid writing plugin')
    const root = resolve('plugins', slot, 'node_modules', name)
    const pkg = json(resolve(root, 'package.json'))
    if (pkg.name !== name || pkg.version !== version || !pkg.dsh?.bundle) throw Error(`Invalid DSH bundle: ${name}`)
    const dest = resolve(profile, 'node_modules', name)
    mkdirSync(dirname(dest), { recursive: true })
    symlinkSync(root, dest, 'junction')
    roots.set(name, realpathSync(root))
  }
  data.dependencies = Object.fromEntries(plugins.map(p => [p.name, p.version]))
  data.dsh.profile.bundles = [...roots.keys()]
  writeFileSync(manifest, JSON.stringify(data))
  const anchor = resolve(dirname(cli), '../package.json')
  const { layers, skippedBundles, patches } = loadProfileDirectory('dsh', profile, anchor)
  if (skippedBundles.length) throw Error(skippedBundles.map(b => b.reason).join('; '))
  if (layers.length !== roots.size) throw Error('DSH rejected a bundle')
  const reserved = new Set(patches.flatMap(p => (p.insert ?? []).map(row => row.id)))
  for (const layer of layers) {
    const name = layer.packageName
    if (realpathSync(layer.packageDir) !== roots.get(name)) throw Error(`Built-in package collision: ${name}`)
    // Do not allow a market layer to replace Web authentication, the loopback server or writing tools.
    const rows = layer.patches.flatMap(p => p.insert ?? [])
    if (!rows.length || layer.patches.some(p => !Array.isArray(p.insert) || p.id || p.remove))
      throw Error(`Expected an additive Host plugin: ${name}`)
    for (const row of rows) {
      if (!row.id || !row.name || row.disabled || reserved.has(row.id) || expectedEntries.has(row.id) ||
          /(?:^|\/)dsh-client-|^@local\//.test(row.name)) throw Error(`Unsupported plugin entry: ${name}`)
      expectedEntries.add(row.id)
    }
  }
}
