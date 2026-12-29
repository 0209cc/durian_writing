"""按 DSH Go 的构建流程，在主机安装 Linux 依赖，分层打包可直接启动的 CLI。"""
import argparse
import base64
import hashlib
import http.client
import io
import json
import os
from pathlib import Path, PureWindowsPath
import shutil
import stat
import subprocess
import tarfile
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
DEST = HERE.parent / 'app/src/main/assets/runtime'
ABIS = {'arm64-v8a': 'arm64', 'x86_64': 'x64'}
ENTRY = 'node_modules/@deepseek-ai/dsh/lib/bin.js'
VERSION = '0.3.0-rc.3'
REGISTRY = 'https://registry.npmjs.org/'
MIRROR = 'https://registry.npmmirror.com/'
NPM = dict(resolved=REGISTRY + 'npm/-/npm-11.17.0.tgz',
           integrity='sha512-PurxiZexEHDTE4SSaLI3ZrnbAGiZfeyUcQcxcP5D+hfytNAze/D1IzDuInTn9XVLIbAQUnQuSPXJx02LHjLvQw==')


def check_path(name):
    if not name or ':' in name or '\\' in name or any(ord(c) < 32 for c in name):
        raise ValueError(name)
    for part in name.split('/'):
        if part in ('', '.', '..') or part.endswith((' ', '.')) or PureWindowsPath(part).is_reserved():
            raise ValueError(name)
    return name


def isolated_env(home):
    env = {k: os.environ[k] for k in ('PATH', 'SYSTEMROOT', 'WINDIR', 'PATHEXT', 'COMSPEC') if k in os.environ}
    for key in ('HOME', 'USERPROFILE', 'TMPDIR', 'TMP', 'TEMP', 'APPDATA', 'LOCALAPPDATA'):
        env[key] = str(home)
    env['DSH_HOME'] = str(home / 'dsh')
    return env


def cache_path(meta):
    sri = meta['integrity']
    if not meta['resolved'].startswith(REGISTRY) or not sri.startswith('sha512-'):
        raise ValueError('Expected pinned registry tarball')
    key = base64.b64decode(sri[7:], validate=True).hex()
    if len(key) != 128:
        raise ValueError(sri)
    return f'_cacache/content-v2/sha512/{key[:2]}/{key[2:4]}/{key[4:]}'


def tarball(meta, cache):
    rel = cache_path(meta)
    extra = hashlib.sha256(meta['integrity'].encode()).hexdigest() + '.tgz'
    target = cache / rel
    def valid(data):
        return 'sha512-' + base64.b64encode(hashlib.sha512(data).digest()).decode() == meta['integrity']

    for path in (target, cache / extra, cache / Path(meta['resolved']).name, Path.home() / 'AppData/Local/npm-cache' / rel):
        if path.is_file():
            data = path.read_bytes()
            if valid(data):
                if path == target:
                    return data
                break
    else:
        for registry in (MIRROR, REGISTRY):
            url = registry + meta['resolved'][len(REGISTRY):]
            try:
                with urllib.request.urlopen(url, timeout=30) as response:
                    data = response.read()
                if not valid(data):
                    raise ValueError('bad SRI: ' + url)
                break
            except (OSError, http.client.HTTPException, ValueError):
                if registry == REGISTRY:
                    raise
                print('Mirror unavailable, using npm:', meta['resolved'])
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(data)
    return data


def files(meta, cache):
    with tarfile.open(fileobj=io.BytesIO(tarball(meta, cache)), mode='r:gz') as tar:
        for info in tar:
            if info.isdir():
                continue
            if not info.isfile() or not info.name.startswith('package/'):
                raise ValueError(info.name)
            yield check_path(info.name[8:]), tar.extractfile(info).read()


def write(z, name, data, compress=True):
    info = zipfile.ZipInfo(check_path(name), date_time=(2026, 1, 1, 0, 0, 0))
    info.create_system = 3
    info.external_attr = (stat.S_IFREG | 0o644) << 16
    z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED if compress else zipfile.ZIP_STORED, compresslevel=9 if compress else None)


def manifests(arch):
    lock = json.loads((HERE / 'package-lock.json').read_bytes())
    package = json.loads((HERE / 'package.json').read_bytes())
    packages = lock['packages']
    if packages['node_modules/@deepseek-ai/dsh']['version'] != VERSION:
        raise ValueError('unexpected CLI version')
    # 仅提升本架构需要的两个原生包；保留所有官方依赖包原文和完整性摘要。
    for name in (f'node-addon-require-builtin-linux-{arch}-gnu', f'@deepseek-ai/node-addon-system-linux-{arch}'):
        meta = packages['node_modules/' + name]
        del meta['optional']
        for root in (package, packages['']):
            root['dependencies'][name] = meta['version']
    return package, lock


def install(node, path, cache, arch):
    prefix = path / arch
    prefix.mkdir()
    package, lock = manifests(arch)
    for name, obj in (('package.json', package), ('package-lock.json', lock)):
        (prefix / name).write_bytes(json.dumps(obj, separators=(',', ':')).encode())
    for key, meta in lock['packages'].items():
        if key and not meta.get('optional'):
            if not check_path(key).startswith('node_modules/') or meta.get('link'):
                raise ValueError(key)
            tarball(meta, cache)
    subprocess.run([node, str(path / 'npm/bin/npm-cli.js'), 'ci', '--offline', '--ignore-scripts',
                    '--omit=optional', '--omit=dev', '--no-bin-links', '--no-audit', '--no-fund',
                    '--update-notifier=false', '--cache=' + str(cache), '--os=linux', '--libc=glibc',
                    '--cpu=' + arch] + (['--force'] if os.name == 'nt' else []),
                   env=isolated_env(path), cwd=prefix, check=True, timeout=600)
    for name, version in package['dependencies'].items():
        if json.loads((prefix / 'node_modules' / name / 'package.json').read_bytes())['version'] != version:
            raise ValueError(name)
    return prefix / 'node_modules'


def payload(root):
    result = {}
    for path in root.rglob('*'):
        if path.is_symlink():
            raise ValueError(path)
        if not path.is_file() or path.name.endswith(('.map', '.d.ts', '.d.mts', '.pdb')):
            continue
        name = path.relative_to(root).as_posix()
        if name == '.package-lock.json' or name.startswith(('node-pty/prebuilds/win32-', 'node-pty/prebuilds/darwin-')):
            continue
        result['node_modules/' + check_path(name)] = path
    return result


def layers(roots, out):
    trees = {abi: payload(root) for abi, root in roots.items()}
    arm, x64 = trees.values()
    common = arm.keys() & x64.keys()
    if ENTRY not in common:
        raise ValueError(ENTRY)
    manifest = dict(schema=2, dshVersion=VERSION, nodeVersion='24.22.3', layers={})
    for name, keys in [('base', common)] + [('engine-' + abi, tree.keys() - common) for abi, tree in trees.items()]:
        archive = out / (name + '.zip')
        with zipfile.ZipFile(archive, 'w') as z:
            for key in sorted(keys):
                if name == 'base':
                    data = arm[key].read_bytes()
                    if data != x64[key].read_bytes():
                        raise ValueError('Unexpected ABI-dependent file: ' + key)
                else:
                    data = trees[name[7:]][key].read_bytes()
                write(z, key, data)
            if name == 'base':
                write(z, 'NOTICES.txt', (HERE / 'NOTICES.txt').read_text('utf-8').encode())
        with zipfile.ZipFile(archive) as z:
            if z.testzip() or archive.stat().st_size >= 100 * 1024 * 1024:
                raise ValueError(name)
            entry = dict(asset=archive.name, bytes=archive.stat().st_size,
                         uncompressedBytes=sum(i.file_size for i in z.infolist()),
                         sha256=hashlib.sha256(archive.read_bytes()).hexdigest())
            manifest['layers'][name] = entry
            print(name, len(keys), entry)
    (out / 'manifest.json').write_bytes((json.dumps(manifest, indent=2) + '\n').encode())


def pack(work):
    node = shutil.which('node')
    if not node:
        raise RuntimeError('Node 24 required')
    cache = work / 'cache'
    with tempfile.TemporaryDirectory(dir=work) as tmp:
        path = Path(tmp)
        for name, data in files(NPM, cache):
            target = path / 'npm' / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(data)
        layers({abi: install(node, path, cache, arch) for abi, arch in ABIS.items()}, path)
        DEST.mkdir(exist_ok=True, parents=True)
        for name in ['base.zip', *['engine-' + abi + '.zip' for abi in ABIS], 'manifest.json']:
            shutil.copyfile(path / name, DEST / name)


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--work', type=Path, required=True)
    work = cli.parse_args().work.resolve()
    work.mkdir(exist_ok=True, parents=True)
    pack(work)
