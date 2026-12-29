"""打包官方 npm CLI 和按 integrity 寻址的离线缓存。安装由手机上的 Linux Node 执行。"""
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
import tarfile
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
DEST = HERE.parent / 'app/src/main/assets/harness.zip'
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


def pack(work):
    cache = work / 'cache'
    with tempfile.TemporaryDirectory(dir=work) as tmp:
        path = Path(tmp)
        with zipfile.ZipFile(path / 'npm.zip', 'w') as z:
            for name, data in files(NPM, cache):
                write(z, '.install/npm/' + name, data)
        with zipfile.ZipFile(path / 'harness.zip', 'w') as z:
            inputs = {}
            for arch in ('arm64', 'x64'):
                package, lock = manifests(arch)
                for name, obj in (('package.json', package), ('package-lock.json', lock)):
                    write(z, f'.install/{arch}/{name}', json.dumps(obj, separators=(',', ':')).encode())
                for key, meta in lock['packages'].items():
                    if key and not meta.get('optional'):
                        if not check_path(key).startswith('node_modules/') or meta.get('link'):
                            raise ValueError(key)
                        inputs[cache_path(meta)] = meta
            for rel, meta in sorted(inputs.items()):
                write(z, '.install/cache/' + rel, tarball(meta, cache), compress=False)
            write(z, 'NOTICES.txt', (HERE / 'NOTICES.txt').read_text('utf-8').encode())
        for name in ('harness.zip', 'npm.zip'):
            src = path / name
            with zipfile.ZipFile(src) as z:
                if z.testzip() or src.stat().st_size >= 100 * 1024 * 1024:
                    raise ValueError(name)
                print(name, len(z.infolist()), src.stat().st_size, hashlib.sha256(src.read_bytes()).hexdigest())
            shutil.copyfile(src, DEST.with_name(name))


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--work', type=Path, required=True)
    work = cli.parse_args().work.resolve()
    work.mkdir(exist_ok=True, parents=True)
    pack(work)
