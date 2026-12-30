// Loaded via node --import before the unmodified DSH CLI. Each turn has a private profile.
import { copyFileSync, mkdirSync, rmSync } from 'node:fs'
import { resolve } from 'node:path'

if (process.platform !== 'linux' || process.env.WRITING_LINUX !== 'tawcroot') throw Error('Linux guest required')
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
