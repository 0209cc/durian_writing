"""为应用准备直接运行所需的程序和动态库"""

import argparse
import hashlib
import io
import pathlib
import tarfile
import urllib.request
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
    # 缓存里的文件也要校验
    # 新下载的文件通过校验后才换成正式文件名
    p = cache / url.split("/")[-1]
    download = not p.exists()
    candidate = p.with_suffix(p.suffix + ".part") if download else p
    if download:
        urllib.request.urlretrieve(url, candidate)
    actual = hashlib.sha256(candidate.read_bytes()).hexdigest()
    expected = sha or hashes.get(p.name)
    if expected != actual:
        raise ValueError(f"{p.name} sha256: {actual}")
    if download:
        candidate.replace(p)
    return p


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
