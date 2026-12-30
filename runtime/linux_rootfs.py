"""Pinned Ubuntu Base + upstream Node distributions. Never extract POSIX paths on Windows."""
import hashlib
import io
import json
import posixpath
import shutil
import subprocess
import tarfile
import urllib.request
from dataclasses import dataclass
from pathlib import Path


NODE = '24.22.3'
NPM = '11.19.1'
UBUNTU = '24.04.5'
# SHA256SUMS at cdimage.ubuntu.com and SHASUMS256.txt at nodejs.org.
ARCH = {
    'x86_64': ('amd64', 'x64', 62,
               'e77b6f10c2590cef872b33ee9f635a0e3fd1f57fb074c0e52b5c7f56147a0c86',
               '4f2b175a6d53a5c617a80dba2676238a0688cef28c6da4eba35c7d844e66fcfb'),
    'arm64-v8a': ('arm64', 'arm64', 183,
                  'a91d5a93010193712d346d761372b7c9db6dfcf093893161c64ca107f05914f2',
                  '6e51a2ada00f0011cc266f65d98922b403d7ad88f809ca2aa615a5fe1ce6e86c'),
}
# Ubuntu noble-updates/main, architecture all. Only import data, not dpkg state or scripts.
DATA = {
    'pool/main/c/ca-certificates/ca-certificates_20261130ubuntu0.24.04.1_all.deb':
        '6feae1120bdccd6ed2c8895b965f83868e6d9bbe02ea95a37c1546ac86608364',
    'pool/main/t/tzdata/tzdata_2026f-0ubuntu0.24.04.1_all.deb':
        '9e6592d18ebbe2ac04f931089bb1d01836fc9702eb2514e3ad4a65eac5b50ca3',
}


def sha256(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f, 'sha256').hexdigest()


def fetch(cache, name, digest, bases, offline):
    out = cache / Path(name).name
    if out.is_file() and sha256(out) == digest:
        return out
    if offline:
        raise ValueError('Missing or corrupt cached input: ' + str(out))
    part = out.with_suffix(out.suffix + '.part')
    for base in bases:
        url = base + name
        try:
            print('Downloading', url, flush=True)
            with urllib.request.urlopen(url, timeout=45) as response, part.open('wb') as f:
                shutil.copyfileobj(response, f)
            if sha256(part) != digest:
                raise ValueError('Incorrect SHA-256')
            part.replace(out)
            return out
        except (OSError, ValueError) as err:
            print(url, err, flush=True)
    raise RuntimeError('No verified copy of ' + name)


@dataclass(frozen=True, slots=True)
class File:
    data: bytes
    executable: bool = False


# A str is a guest symlink target; None is an explicit directory.
def add_tar(tree, tar, prefix='', strip='', select=None):
    hard = {}
    for item in tar:
        rel = item.name.removeprefix('./').rstrip('/')
        if rel in ('', '.', strip):
            continue
        if strip:
            if not rel.startswith(strip + '/'):
                raise ValueError(item.name)
            rel = rel[len(strip) + 1:]
        if select and not rel.startswith(select):
            continue
        path = prefix + rel
        if item.isdir():
            value = None
        elif item.issym():
            value = item.linkname
        elif item.islnk():
            hard[path] = prefix + item.linkname.removeprefix('./').removeprefix(strip + '/')
            continue
        elif item.isfile():
            value = File(tar.extractfile(item).read(), bool(item.mode & 0o111))
        else:
            raise ValueError(f'Unsupported tar entry: {item.name}')
        if path in tree and (value is not None or tree[path] is not None):
            raise ValueError(f'Duplicate tar entry: {path}')
        tree[path] = value
    for path, target in hard.items():
        if path in tree or not isinstance(tree[target], File):
            raise ValueError(path)
        tree[path] = tree[target]


def android_node(data, cpu):
    # Node v24.22.3 deps/uv/src/unix/linux.c: Android forbids io_uring_setup.
    # UV_USE_IO_URING=0 disables SQPOLL, not the epoll batching path. Mirror
    # Android libuv's early return in uv__iou_init; pin both input and result.
    offset, prologue, ret, digest = {
        'arm64': (21999040, 'fd7bb0a9fd030091', 'c0035fd6',
                  '68b4ec1b6350db2fe19846cf7f6ddb3627d108198f9d38b774cfd704d15cf494'),
        'x64': (23379632, '554889e541574189', 'c3',
                '7f10f51c4f52fd7e977c50878e863bc09d3e82fa2ea0daf37768860c07647712'),
    }[cpu]
    if data[offset:offset + 8].hex() != prologue:
        raise ValueError('Unexpected libuv version')
    code = bytes.fromhex(ret)
    result = data[:offset] + code + data[offset + len(code):]
    if hashlib.sha256(result).hexdigest() != digest:
        raise ValueError('Unexpected Android Node checksum')
    return File(result, True)


def rootfs(cache, abi, offline):
    ub, cpu, _, ubu_hash, node_hash = ARCH[abi]
    base = fetch(cache, f'ubuntu-base-{UBUNTU}-base-{ub}.tar.gz', ubu_hash, [
        'https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage/ubuntu-base/releases/24.04/release/',
        'https://cdimage.ubuntu.com/ubuntu-base/releases/24.04/release/'], offline)
    name = f'node-v{NODE}-linux-{cpu}'
    node = fetch(cache, name + '.tar.xz', node_hash, [
        f'https://nodejs.org/dist/v{NODE}/', f'https://npmmirror.com/mirrors/node/v{NODE}/'], offline)
    tree = {}
    with tarfile.open(base) as tar:
        add_tar(tree, tar)
    with tarfile.open(node) as tar:
        add_tar(tree, tar, 'opt/node/', name)
    tree['opt/node/bin/node'] = android_node(tree['opt/node/bin/node'].data, cpu)
    if json.loads(tree['opt/node/lib/node_modules/npm/package.json'].data)['version'] != NPM:
        raise ValueError('Unexpected bundled npm')
    return tree


def extra_data(cache, node, offline):
    tree = {}
    for name, digest in DATA.items():
        path = fetch(cache, name, digest, ['https://mirrors.tuna.tsinghua.edu.cn/ubuntu/',
                                          'https://archive.ubuntu.com/ubuntu/'], offline)
        raw = path.read_bytes()
        if not raw.startswith(b'!<arch>\n'):
            raise ValueError(name)
        start = raw.index(b'data.tar.zst')
        end = start + 60 + int(raw[start + 48:start + 58])
        # Node 24 ships zstd, so Python 3.13 needs no external wheel or system tool.
        js = 'process.stdout.write(require("node:zlib").zstdDecompressSync(require("node:fs").readFileSync(0)))'
        body = subprocess.check_output([node, '-e', js], input=raw[start + 60:end])
        with tarfile.open(fileobj=io.BytesIO(body)) as tar:
            add_tar(tree, tar, select=('usr/share/ca-certificates/', 'usr/share/zoneinfo/',
                                       'usr/share/doc/ca-certificates/', 'usr/share/doc/tzdata/'))
    certs = [tree[p].data.rstrip() + b'\n' for p in sorted(tree) if p.endswith('.crt')]
    if len(certs) < 100 or 'usr/share/zoneinfo/Etc/UTC' not in tree:
        raise ValueError('Missing CA roots or time zones')
    tree['etc/ssl/certs/ca-certificates.crt'] = File(b''.join(certs))
    tree['etc/ssl/cert.pem'] = 'certs/ca-certificates.crt'
    tree['etc/localtime'] = '../usr/share/zoneinfo/Etc/UTC'
    tree['etc/timezone'] = File(b'Etc/UTC\n')
    tree['etc/hosts'] = File(b'127.0.0.1 localhost\n::1 localhost ip6-localhost ip6-loopback\n')
    tree['etc/hostname'] = File(b'localhost\n')
    tree['etc/resolv.conf'] = File(b'# Populated from device DNS at launch\n')
    for cmd in ('node', 'npm', 'npx', 'corepack'):
        tree[f'usr/local/bin/{cmd}'] = '../../../opt/node/bin/' + cmd
    tree['usr/local/bin/dsh'] = '../../../opt/dsh/node_modules/@deepseek-ai/dsh/lib/bin.js'
    return tree
