"""Reify the release lock with npm ci for Linux, not host-platform npm defaults."""
import base64
import hashlib
import json
import os
import platform
import sys
import shutil
import subprocess
from pathlib import Path

from linux_rootfs import File, NPM

DSH = '0.4.0-rc.2'
LOCK = Path(__file__).resolve().parent / 'locks'
ENTRY = 'opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js'
SRI = 'sha512-n5YMXGD3N7V6EtogLmrHo7zGZvLMU6NbLnDn5yFBEaZAyGocSGbWIiLa/Yr0mksP9BAbniGJtEMszHIwIQPNyg=='


def lock_for(cpu):
    pkg = json.loads((LOCK / 'package.json').read_bytes())
    lock = json.loads((LOCK / 'package-lock.json').read_bytes())
    pkgs = lock['packages']
    cli = pkgs['node_modules/@deepseek-ai/dsh']
    if cli['version'] != DSH or cli['integrity'] != SRI:
        raise ValueError('Unexpected DSH release')
    # Keep only Linux/glibc optional binaries used by CLI/IPC, persistence,
    # filesystem search and Web attachments, not Office, voice or desktop CUA.
    for name in (f'node-addon-require-builtin-linux-{cpu}-gnu',
                 f'@deepseek-ai/node-addon-system-linux-{cpu}',
                 f'@koromix/koffi-linux-{cpu}', f'@vscode/ripgrep-linux-{cpu}',
                 f'@img/sharp-linux-{cpu}', f'@img/sharp-libvips-linux-{cpu}'):
        meta = pkgs['node_modules/' + name]
        del meta['optional']
        for top in (pkg, pkgs['']):
            top['dependencies'][name] = meta['version']
    for key, meta in pkgs.items():
        if key and (not key.startswith('node_modules/') or '..' in key.split('/') or '\\' in key or
                    not meta['resolved'].startswith('https://registry.npmjs.org/') or
                    not meta['integrity'].startswith('sha512-')):
            raise ValueError('Unexpected lock entry: ' + key)
    return pkg, lock


def seed(cache, sources, packages):
    # Content-addressed copy only. npm verifies each cache entry against lockfile integrity.
    for meta in packages:
        if meta.get('optional') or 'integrity' not in meta:
            continue
        key = base64.b64decode(meta['integrity'][7:], validate=True).hex()
        rel = f'_cacache/content-v2/sha512/{key[:2]}/{key[2:4]}/{key[4:]}'
        target = cache / rel
        if target.exists():
            continue
        for src in sources:
            origin = src / rel
            if origin.is_file():
                with origin.open('rb') as f:
                    if hashlib.file_digest(f, 'sha512').hexdigest() == key:
                        target.parent.mkdir(parents=True, exist_ok=True)
                        shutil.copyfile(origin, target)
                        break


def host_npm(node_tree, cache):
    # Use exactly the npm CLI shipped by the verified Node distribution.
    npm = cache / ('npm-cli-' + NPM)
    base = 'opt/node/lib/node_modules/npm/'
    for name, entry in node_tree.items():
        if not name.startswith(base) or not isinstance(entry, File):
            continue
        rel = name[len(base):]
        if '..' in rel.split('/') or ':' in rel or '\\' in rel or rel.startswith('/'):
            raise ValueError(rel)
        target = npm / rel
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(entry.data)
    return npm / 'bin/npm-cli.js'


def install(cache, node, cli, cpu, offline, sources):
    work = cache / ('dsh-' + cpu)
    work.mkdir(exist_ok=True)
    pkg, lock = lock_for(cpu)
    for name, data in [('package.json', pkg), ('package-lock.json', lock)]:
        (work / name).write_bytes((json.dumps(data, indent=2) + '\n').encode())
    npm_cache = cache / 'npm'
    seed(npm_cache, sources, lock['packages'].values())
    env = {k: v for k, v in os.environ.items() if k.upper() in {
        'PATH', 'SYSTEMROOT', 'COMSPEC', 'PATHEXT', 'WINDIR', 'HTTP_PROXY', 'HTTPS_PROXY', 'NO_PROXY'}}
    for key in ('HOME', 'USERPROFILE', 'TMP', 'TEMP', 'TMPDIR', 'APPDATA', 'LOCALAPPDATA'):
        env[key] = str(cache)
    args = [node, cli, 'ci', '--os=linux', '--cpu=' + cpu, '--libc=glibc', '--ignore-scripts',
            '--no-bin-links', '--no-audit', '--no-fund', '--update-notifier=false',
            '--omit=dev', '--omit=optional', '--cache=' + str(npm_cache),
            '--registry=https://registry.npmjs.org/', '--loglevel=error', '--maxsockets=24',
            '--fetch-timeout=45000', '--fetch-retry-mintimeout=1500',
            '--offline' if offline else '--prefer-offline']
    # npm checks promoted packages against the host even with --os/--cpu.
    # The platform is fixed above, and the resulting ELF headers are audited.
    if sys.platform != 'linux' or platform.machine() != {'x64': 'x86_64', 'arm64': 'aarch64'}[cpu]:
        args.append('--force')
    print('npm ci', NPM, 'linux', cpu, flush=True)
    subprocess.run(args, cwd=work, env=env, check=True, timeout=900)
    for key, meta in lock['packages'].items():
        if key and not meta.get('optional'):
            if json.loads((work / key / 'package.json').read_bytes())['version'] != meta['version']:
                raise ValueError('Incorrect installation: ' + key)
    return work


def dsh_tree(work, cpu):
    tree = {}
    lock = json.loads((work / 'package-lock.json').read_bytes())
    licenses = []
    for key, meta in sorted(lock['packages'].items()):
        if not key or meta.get('optional'):
            continue
        licenses.append(f"{key}\t{meta['version']}\t{meta.get('license', 'see package')}\t{meta['resolved']}")
    tree['opt/dsh/THIRD-PARTY.txt'] = File(('\n'.join(licenses) + '\n').encode())
    for name in ('package.json', 'package-lock.json'):
        tree['opt/dsh/' + name] = File((work / name).read_bytes())
    for path in (work / 'node_modules').rglob('*'):
        if path.is_symlink():
            raise ValueError(path)
        if not path.is_file():
            continue
        rel = path.relative_to(work).as_posix()
        if rel == 'node_modules/.package-lock.json':
            continue
        if rel.endswith(('.map', '.pdb', '.dll', '.exe', '.dylib', '.tsbuildinfo')):
            continue
        if '/typescript/' not in rel and rel.endswith(('.d.ts', '.d.cts', '.d.mts')):
            continue
        if '/prebuilds/' in rel and f'/prebuilds/linux-{cpu}/' not in rel:
            continue
        if '/bin/musl/' in rel or '/node-pty/third_party/conpty/' in rel:
            continue
        data = path.read_bytes()
        if data.startswith(b'\x7fELF') and b'ld-musl-' in data:
            continue
        tree['opt/dsh/' + rel] = File(data, data.startswith((b'#!', b'\x7fELF')))
    for path in (ENTRY, 'opt/dsh/node_modules/ws/package.json',
                 'opt/dsh/node_modules/@deepseek-ai/dsh-llm/lib/types/message.js'):
        if path not in tree:
            raise ValueError('Missing entry: ' + path)
    if not tree[ENTRY].executable:
        raise ValueError('Missing CLI shebang')
    return tree
