"""为应用准备直接运行所需的程序和动态库"""

import argparse
import hashlib
import io
import pathlib
import tarfile
import urllib.request
import http.client
import concurrent.futures
import shutil

here = pathlib.Path(__file__).resolve().parent
parser = argparse.ArgumentParser(
    description="Build the app's Direct runtime. Run from any cwd with Python 3.11+."
)
parser.add_argument("cache", nargs="?", type=pathlib.Path, default=here / ".cache")
parser.add_argument(
    "--node-only",
    action="store_true",
    help="Restore just the two Node executables missing from a Git checkout.",
)
args = parser.parse_args()
cache = args.cache
cache.mkdir(parents=True, exist_ok=True)
main = here.parent / "app/src/main"
lock = here / "native.sha256"
hashes = {line.split()[1]: line.split()[0] for line in lock.read_text().splitlines()} if lock.exists() else {}


def get(url, sha=None):
    p = cache / url.split("/")[-1]
    expected = sha or hashes.get(p.name)
    if not expected:
        raise ValueError('Missing checksum: ' + p.name)
    if p.is_file() and hashlib.sha256(p.read_bytes()).hexdigest() == expected:
        return p
    candidate = p.with_suffix(p.suffix + '.part')
    node = 'https://nodejs.org/dist/'
    mirrors = (['https://npmmirror.com/mirrors/node/', 'https://mirrors.tuna.tsinghua.edu.cn/nodejs-release/']
               if url.startswith(node) else ['https://mirrors.tuna.tsinghua.edu.cn/debian/'])
    suffix = url.removeprefix(node).removeprefix('https://deb.debian.org/debian/')
    for source in [mirror + suffix for mirror in mirrors] + [url]:
        try:
            print('Downloading', source, flush=True)
            with urllib.request.urlopen(source, timeout=40) as response, candidate.open('wb') as out:
                shutil.copyfileobj(response, out)
            if hashlib.sha256(candidate.read_bytes()).hexdigest() != expected:
                raise ValueError('SHA-256 mismatch')
            candidate.replace(p)
            return p
        except (OSError, http.client.HTTPException, ValueError) as exc:
            if source == url:
                raise
            print('Mirror failed:', exc, flush=True)


# Node v24.22.3 deps/uv/src/unix/linux.c: UV_USE_IO_URING=0 only disables
# SQPOLL, not epoll batching. Match libuv's Android backend: leave the ring
# uninitialized (uv__iou_init is void and normally returns early on Android).
# Only for these exact upstream releases; offsets are from ELF .symtab.
def android_node(path, arch):
    offset, prologue, ret, expected = {
        'arm64': (21999040, 'fd7bb0a9fd030091', 'c0035fd6', '68b4ec1b6350db2fe19846cf7f6ddb3627d108198f9d38b774cfd704d15cf494'),
        'x64': (23379632, '554889e541574189', 'c3', '7f10f51c4f52fd7e977c50878e863bc09d3e82fa2ea0daf37768860c07647712'),
    }[arch]
    with path.open('r+b') as node:
        node.seek(offset)
        if node.read(8).hex() != prologue:
            raise ValueError('Unexpected libuv version')
        node.seek(offset)
        node.write(bytes.fromhex(ret))
        node.seek(0)
        if hashlib.file_digest(node, 'sha256').hexdigest() != expected:
            raise ValueError('Unexpected Android Node checksum')


def deb(path):
    with path.open("rb") as f:
        assert f.read(8) == b"!<arch>\n"
        while header := f.read(60):
            n = int(header[48:58])
            data = f.read(n)
            # 数据长度为奇数时跳过末尾补齐的字节
            f.read(n % 2)
            if header.startswith(b"data.tar"):
                return tarfile.open(fileobj=io.BytesIO(data))
    raise ValueError(path)


def build(config):
    abi, arch, cpu, sha = config
    out = main / "jniLibs" / abi
    out.mkdir(parents=True, exist_ok=True)
    prefix = "node-v24.22.3-linux-" + arch
    path = get("https://nodejs.org/dist/v24.22.3/" + prefix + ".tar.xz", sha)
    with tarfile.open(path) as bundle:
        target = out / "libnovel_node.so"
        temp = target.with_suffix(".so.part")
        with temp.open("wb") as f:
            shutil.copyfileobj(bundle.extractfile(prefix + "/bin/node"), f)
        android_node(temp, arch)
        temp.replace(target)
        if args.node_only:
            return
        notices = [bundle.extractfile(prefix + "/LICENSE").read()]

    # 每找到一个需要的库就从清单里划掉最后再检查有没有缺漏
    names = {
        "ld-2.31.so": "loader",
        "libc-2.31.so": "c",
        "libm-2.31.so": "m",
        "libdl-2.31.so": "dl",
        "libpthread-2.31.so": "pthread",
        "librt-2.31.so": "rt",
        "libgcc_s.so.1": "gcc",
        "libstdc++.so.6.0.28": "stdcpp",
        "libresolv-2.31.so": "resolv",
    }
    for entry in [
        "g/glibc/libc6_2.31-13+deb11u11",
        "g/gcc-10/libstdc++6_10.2.1-6",
        "g/gcc-10/libgcc-s1_10.2.1-6",
    ]:
        url = "https://deb.debian.org/debian/pool/main/" + entry + "_" + cpu + ".deb"
        with deb(get(url)) as libs:
            for obj in libs:
                name = obj.name.split("/")[-1]
                if not obj.isfile():
                    continue
                if name in names:
                    (out / f"libnovel_{names.pop(name)}.so").write_bytes(libs.extractfile(obj).read())
                if name == "copyright":
                    notices.append(libs.extractfile(obj).read())
    if names:
        raise ValueError(names)
    if abi == "arm64-v8a":
        (main / "assets/native-notices.txt").write_bytes(b"\n\n".join(notices))


with concurrent.futures.ThreadPoolExecutor(2) as pool:
    list(
        pool.map(
            build,
            [
                (
                    "arm64-v8a",
                    "arm64",
                    "arm64",
                    "6e51a2ada00f0011cc266f65d98922b403d7ad88f809ca2aa615a5fe1ce6e86c",
                ),
                (
                    "x86_64",
                    "x64",
                    "amd64",
                    "4f2b175a6d53a5c617a80dba2676238a0688cef28c6da4eba35c7d844e66fcfb",
                ),
            ],
        )
    )
