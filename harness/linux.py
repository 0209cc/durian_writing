"""Build a minimal Debian userland with npm (no bundled DSH or registry cache) for tawcroot."""
import argparse
import hashlib
import io
import json
from pathlib import Path
import tarfile
import urllib.request
from zipfile import ZipFile
from build import ABIS, DEST, HERE, NPM, files, write

DASH = {'arm64': '542980a48d96c1124a9664cae06dbb8b813417daa1de1b6ed4cb49e0766da932',
        'amd64': '0a4cc532fbf2c78cb4090a659fb73560981e626849532e6186f3a3ac6a45b3bc'}


def shell(cpu, cache):
    name = f'dash_0.5.11+git20200708+dd9ef66-5_{cpu}.deb'
    path = cache / name
    if not path.exists():
        with urllib.request.urlopen('https://deb.debian.org/debian/pool/main/d/dash/' + name, timeout=60) as r:
            path.write_bytes(r.read())
    if hashlib.sha256(path.read_bytes()).hexdigest() != DASH[cpu]:
        raise ValueError(name)
    with path.open('rb') as f:
        if f.read(8) != b'!<arch>\n':
            raise ValueError(name)
        while header := f.read(60):
            n = int(header[48:58]); data = f.read(n); f.read(n % 2)
            if header.startswith(b'data.tar'):
                with tarfile.open(fileobj=io.BytesIO(data)) as t:
                    yield 'bin/sh', t.extractfile('./bin/dash').read()
                    yield 'usr/share/doc/dash/copyright', t.extractfile('./usr/share/doc/dash/copyright').read()
                return
    raise ValueError(name)


def pack(cache, out):
    cache.mkdir(exist_ok=True, parents=True)
    out.mkdir(exist_ok=True, parents=True)
    layers = {}
    def layer(name, data):
        path = out / (name + '.zip')
        with ZipFile(path, 'w') as z:
            for k, v in sorted(data.items()):
                write(z, k, v, not v.startswith(b'\x1f\x8b'))
        with ZipFile(path) as z:
            if z.testzip() or path.stat().st_size >= 100 * 1024**2:
                raise ValueError(path)
        layers[name] = dict(asset=path.name, bytes=path.stat().st_size, uncompressedBytes=sum(map(len, data.values())),
                            sha256=hashlib.sha256(path.read_bytes()).hexdigest())
        print(name, layers[name], flush=True)
    npm = {'opt/npm/' + k: v for k, v in files(NPM, cache)}
    npm['etc/os-release'] = b'ID=debian\nVERSION_ID="11"\nPRETTY_NAME="Debian 11 (minimal writing runtime)"\n'
    npm['etc/passwd'] = b'root:x:0:0:root:/root:/bin/sh\n'
    npm['etc/group'] = b'root:x:0:\n'
    npm['etc/hosts'] = b'127.0.0.1 localhost\n'
    npm['usr/share/doc/dsh/NOTICES.txt'] = (HERE / 'NOTICES.txt').read_bytes()
    npm['usr/share/doc/tawcroot/LICENSE'] = (HERE.parent / 'runtime/tawcroot/LICENSE.MIT').read_bytes()
    layer('linux', npm)
    for abi in ABIS:
        layer('linux-' + abi, dict(shell('arm64' if abi.startswith('arm') else 'amd64', cache)))
    manifest = dict(schema=2, nodeVersion='24.22.3', npmVersion='11.17.0', layers=layers)
    (out / 'manifest.json').write_bytes(json.dumps(manifest, indent=2).encode() + b'\n')


if __name__ == '__main__':
    cli = argparse.ArgumentParser(description=__doc__)
    cli.add_argument('--work', type=Path, required=True)
    cli.add_argument('--out', type=Path, default=DEST.parent / 'linux')
    args = cli.parse_args()
    pack(args.work.resolve() / 'cache', args.out.resolve())
