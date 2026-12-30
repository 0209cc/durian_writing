#!/usr/bin/env python3
"""Build upstream tawcroot for both Android ABIs, or verify the packaged files offline."""

import argparse
import hashlib
import io
import os
from pathlib import Path
import re
import struct
import subprocess
import sys
import tempfile
import urllib.request
import zipfile

HERE = Path(__file__).resolve().parent
JNI = HERE.parents[1] / 'app/src/main/jniLibs'
NAME = 'libtawcroot.so'
COMMIT = 'a49a4075228f4801dadc1eee584aed33fe8ea4ce'
URL = 'https://codeload.github.com/wmww/tawc/zip/' + COMMIT
SOURCE_SHA256 = '74487243bde86c303e786e79cd4a13e98c3279cae4ab7725dcf5fa51c0b530c1'
NDK = '28.2.13676358'
# Clang target, ELF machine, fixed upstream load address.
TARGETS = {
    'arm64-v8a': ('aarch64', 183, 0x2000000000),
    'x86_64': ('x86_64', 62, 0x40000000),
}


def license_text():
    return (HERE / 'LICENSE.MIT').read_bytes().replace(b'\r\n', b'\n')


def unpack(work, archive):
    if archive:
        data = archive.read_bytes()
    else:
        with urllib.request.urlopen(URL, timeout=90) as response:
            data = response.read()
    if hashlib.sha256(data).hexdigest() != SOURCE_SHA256:
        raise ValueError('Wrong SHA-256 for tawc source archive')
    root = f'tawc-{COMMIT}/'
    prefix = root + 'tawcroot/'
    with zipfile.ZipFile(io.BytesIO(data)) as z:
        if z.comment != COMMIT.encode() or z.read(root + 'LICENSE.MIT') != license_text():
            raise ValueError('Unexpected source revision or MIT notice')
        for name in z.namelist():
            if name.startswith((prefix + 'src/', prefix + 'include/')) and not name.endswith('/'):
                out = work / name[len(prefix):]
                out.parent.mkdir(parents=True, exist_ok=True)
                out.write_bytes(z.read(name))
        # Retain production link order from the verified build script without executing it.
        script = z.read(prefix + 'build.sh').decode()
        prod = script.split('SRC_C_PROD=(\n', 1)[1].split('\n)', 1)[0]
        return re.findall(r'"\$TAWCROOT_DIR/(src/\w+\.c)"', prod)


def compile_one(ndk, work, sources, abi):
    host = {'win32': 'windows', 'darwin': 'darwin', 'linux': 'linux'}[sys.platform]
    tools = ndk / f'toolchains/llvm/prebuilt/{host}-x86_64/bin'
    arch, _, base = TARGETS[abi]
    clang = [str(tools / 'clang'), f'--target={arch}-linux-android29']
    flags = ['-O2', '-ffreestanding', '-fvisibility=hidden', '-fno-strict-aliasing',
             '-fno-stack-protector', '-fno-exceptions', '-fno-asynchronous-unwind-tables',
             '-Wall', '-Wextra', '-Werror', '-Wframe-larger-than=1024', '-Iinclude']
    if arch == 'aarch64':
        flags.append('-mno-outline-atomics')
    objdir = work / abi
    objdir.mkdir()
    objs = []
    for src in sources + [f'src/arch/{arch}_stub.S', f'src/arch/{arch}_loader_jump.S']:
        obj = str(objdir / (Path(src).name + '.o'))
        subprocess.run(clang + flags + ['-c', src, '-o', obj], cwd=work, check=True)
        objs.append(obj)
    out = objdir / NAME
    subprocess.run(clang + ['-static', '-nostdlib', '-nostartfiles', '-fuse-ld=lld',
                            '-Wl,--build-id=none,-z,noexecstack,-z,relro,-z,max-page-size=16384',
                            f'-Wl,--image-base={base:#x},-soname,{NAME}', *objs, '-o', str(out)],
                   cwd=work, check=True)
    # Keep the copyright and permission notice with each APK binary, outside PT_LOAD.
    (work / 'LICENSE.MIT').write_bytes(license_text())
    subprocess.run([str(tools / 'llvm-objcopy'), '--strip-all', '--remove-section=.comment',
                    '--add-section=.tawcroot.license=LICENSE.MIT', str(out)], cwd=work, check=True)
    return out.read_bytes()


def verify(abi, data):
    _, machine, base = TARGETS[abi]
    kind, cpu, _, entry, phoff = struct.unpack_from('<HHIQQ', data, 16)
    size, count = struct.unpack_from('<HH', data, 54)
    if data[:6] != b'\x7fELF\x02\x01' or (kind, cpu, size) != (2, machine, 56):
        raise ValueError(f'{abi}: expected a little-endian 64-bit ET_EXEC')
    loads = []
    for i in range(count):
        tag, flags, offset, addr, _, filesz, _, align = struct.unpack_from('<II6Q', data, phoff + i * size)
        if tag in (2, 3):
            raise ValueError(f'{abi}: unexpected PT_DYNAMIC or PT_INTERP')
        if tag == 1:
            if align < 16384 or align % 16384 or (addr - offset) % 16384:
                raise ValueError(f'{abi}: invalid PT_LOAD alignment')
            loads.append((addr, filesz, flags))
    if not loads or min(loads)[0] != base or not any(
            flags & 1 and addr <= entry < addr + n for addr, n, flags in loads):
        raise ValueError(f'{abi}: unexpected load address or entry point')
    if license_text() not in data:
        raise ValueError(f'{abi}: MIT notice missing')
    digest = hashlib.sha256(data).hexdigest()
    expected = dict(line.split() for line in (HERE / 'SHA256SUMS').read_text().splitlines())
    if expected.get(digest) != f'{abi}/{NAME}':
        raise ValueError(f'{abi}: unexpected binary SHA-256: {digest}')
    print(f'{abi}: {len(data)} bytes, entry={entry:#x}, SHA-256={digest}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--verify', action='store_true', help='check existing files without NDK or network')
    parser.add_argument('--archive', type=Path, help='use the pinned source ZIP instead of fetching it')
    parser.add_argument('--ndk', type=Path, default=os.getenv('ANDROID_NDK_HOME'), help=f'Android NDK {NDK}')
    args = parser.parse_args()
    if args.verify:
        for abi in TARGETS:
            verify(abi, (JNI / abi / NAME).read_bytes())
        return
    if not args.ndk:
        parser.error('Pass --ndk or set ANDROID_NDK_HOME')
    ndk = args.ndk.resolve()
    properties = (ndk / 'source.properties').read_text()
    if not re.search(r'^Pkg\.Revision\s*=\s*' + re.escape(NDK) + r'\s*$', properties, re.M):
        parser.error('Expected Android NDK ' + NDK)
    with tempfile.TemporaryDirectory(prefix='tawcroot-') as tmp:
        work = Path(tmp).resolve()
        sources = unpack(work, args.archive)
        outputs = {abi: compile_one(ndk, work, sources, abi) for abi in TARGETS}
        for abi, data in outputs.items():
            verify(abi, data)
        for abi, data in outputs.items():
            dest = JNI / abi / NAME
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_bytes(data)


if __name__ == '__main__':
    main()
