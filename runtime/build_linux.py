"""Build both Linux ZIPs + their common layer. Python 3.13, Node 24; no WSL/SDK required.

    py -3.13 runtime/build_linux.py --cache C:/temp/durian-linux
    py -3.13 runtime/build_linux.py --cache C:/temp/durian-linux --offline

The first invocation populates a dedicated disposable cache. Reuse it for offline
rebuilds. --seed can import verified content from an existing npm cache, read-only.
"""
import argparse
import json
import posixpath
import shutil
import sys
import zipfile
from pathlib import Path

from linux_rootfs import ARCH, NODE, NPM, UBUNTU, File, rootfs, extra_data, sha256
from linux_dsh import DSH, ENTRY, host_npm, install, dsh_tree

HERE = Path(__file__).resolve().parent
DEST = HERE.parent / 'app/src/main/assets/linux'
META = '.layer.json'


def validate(tree, machine):
    names = {}
    elf = []
    for path, entry in tree.items():
        parts = path.split('/')
        if (path == META or any(part in ('', '.', '..') for part in parts) or
                '\\' in path or any(ord(c) < 32 for c in path)):
            raise ValueError('Unsafe guest path: ' + path)
        if isinstance(entry, str) and (not entry or '\0' in entry):
            raise ValueError('Bad link: ' + path)
        if isinstance(entry, File) and entry.data.startswith(b'\x7fELF'):
            if entry.data[4:6] != b'\x02\x01' or int.from_bytes(entry.data[18:20], 'little') != machine:
                raise ValueError('Wrong architecture: ' + path)
            elf.append(path)
        for i in range(1, len(parts) + 1):
            prefix = '/'.join(parts[:i])
            if i < len(parts) and tree.get(prefix) is not None:
                raise ValueError(f'Non-directory parent: {prefix} in {path}')
            previous = names.setdefault(prefix.casefold(), prefix)
            if previous != prefix:
                raise ValueError(f'Case collision: {previous} / {prefix}')
    for required in [ENTRY, 'opt/node/bin/node', 'usr/bin/bash', 'usr/bin/apt', 'usr/bin/dpkg',
                     'opt/node/lib/node_modules/npm/bin/npm-cli.js']:
        if not tree[required].executable:
            raise ValueError('Not executable: ' + required)
    for name in ('/node-addon-require-builtin-linux-', '/node-addon-system-linux-'):
        if not any(name in p and p.endswith('.node') for p in elf):
            raise ValueError('Missing native dependency: ' + name)
    print(f'Validated {len(tree)} paths, {len(elf)} ELF binaries (e_machine {machine})', flush=True)


def save_layer(out, name, tree):
    paths = sorted(tree)
    meta = {
        'links': {p: tree[p] for p in paths if isinstance(tree[p], str)},
        'dirs': [p for p in paths if tree[p] is None],
        'executables': [p for p in paths if isinstance(tree[p], File) and tree[p].executable],
    }
    archive = out / (name + '.zip')
    temp = archive.with_suffix('.zip.part')
    total = 0
    with zipfile.ZipFile(temp, 'w') as z:
        def write(path, data, executable=False):
            info = zipfile.ZipInfo(path, date_time=(2026, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = (0o100755 if executable else 0o100644) << 16
            z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=6)
        write(META, json.dumps(meta, ensure_ascii=False, separators=(',', ':')).encode())
        for p in paths:
            item = tree[p]
            if isinstance(item, File):
                write(p, item.data, item.executable)
                total += len(item.data)
    with zipfile.ZipFile(temp) as z:
        if z.testzip() or z.namelist()[0] != META or json.loads(z.read(META)) != meta:
            raise ValueError('ZIP verification failed: ' + name)
        if sum(i.file_size for i in z.infolist()[1:]) != total:
            raise ValueError('Size mismatch: ' + name)
    result = dict(asset=archive.name, sha256=sha256(temp), bytes=temp.stat().st_size,
                  uncompressedBytes=total)
    temp.replace(archive)
    print(name, result, flush=True)
    return result


def build(cache, out, offline, seed):
    node = shutil.which('node')
    if not node:
        raise RuntimeError('Node 24 is required to run npm ci and decompress Ubuntu data')
    cache.mkdir(parents=True, exist_ok=True)
    out.mkdir(parents=True, exist_ok=True)
    extra = extra_data(cache, node, offline)
    trees = {}
    for abi, (_, cpu, machine, _, _) in ARCH.items():
        tree = rootfs(cache, abi, offline)
        tree.update(extra)
        if not trees:
            cli = host_npm(tree, cache)
        work = install(cache, node, cli, cpu, offline, seed)
        tree.update(dsh_tree(work, cpu))
        validate(tree, machine)
        trees[abi] = tree
    # Only share same-name, byte-identical files, modes and link targets.
    x64, arm = trees.values()
    common = {key: value for key, value in x64.items() if key in arm and value == arm[key]}
    if ENTRY not in common or 'opt/node/bin/node' in common:
        raise ValueError('Unexpected layer split')
    for tree in trees.values():
        for key in common:
            del tree[key]
    layers = {'linux': save_layer(out, 'linux', common)}
    for abi, tree in trees.items():
        name = 'linux-' + abi
        layers[name] = save_layer(out, name, tree)
    manifest = dict(schema=3, nodeVersion=NODE, npmVersion=NPM, dshVersion=DSH,
                    ubuntuVersion=UBUNTU, layers=layers)
    temp = out / 'manifest.json.part'
    temp.write_bytes((json.dumps(manifest, indent=2) + '\n').encode())
    temp.replace(out / 'manifest.json')


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument('--cache', type=Path, required=True, help='dedicated build/cache directory')
    parser.add_argument('--out', type=Path, default=DEST)
    parser.add_argument('--offline', action='store_true')
    parser.add_argument('--seed', type=Path, action='append', default=[])
    args = parser.parse_args()
    build(args.cache.resolve(), args.out.resolve(), args.offline, args.seed)
