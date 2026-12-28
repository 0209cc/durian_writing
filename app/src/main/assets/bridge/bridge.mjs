// Loaded via node --import before the unmodified DSH CLI. Each turn has a private profile.
import { copyFileSync, mkdirSync, readFileSync, rmSync } from 'node:fs'
import { resolve } from 'node:path'

const version = JSON.parse(readFileSync('./node_modules/@deepseek-ai/dsh/package.json', 'utf8')).version
if (version !== '0.3.0-rc.3' || !process.version.startsWith('v24.')) throw Error('Incompatible environment')
const turn = process.env.WRITING_TURN ?? String(process.pid)
if (!/^[0-9a-f-]{1,36}$/.test(turn)) throw Error('Invalid turn id')
const home = resolve(`turn-${turn}`)
mkdirSync(home, { mode: 0o700 })
process.on('exit', () => rmSync(home, { recursive: true, force: true }))
process.env.DSH_HOME = home
process.env.DSH_TELEMETRY_DISABLED = '1'
const profile = resolve(home, 'profiles/writing')
mkdirSync(profile, { recursive: true })
for (const name of ['package.json', 'cordis.patch.yml']) copyFileSync(name, resolve(profile, name))
console.error(`dsh ${version} · ${process.release.name} ${process.version} · ${process.platform}/${process.arch} · pid=${process.pid}`)
