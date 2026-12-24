"""只用标准库和发布的依赖压缩包为安卓应用准备无界面运行环境"""

import argparse
import base64
import hashlib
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
DEST = HERE.parent / "app/src/main/assets/harness.zip"
ENTRY = "node_modules/@deepseek-ai/dsh/lib/bin.js"
VERSION = "0.3.0-rc.3"
REGISTRY = "https://registry.npmjs.org/"


def check_path(name):
    if not name or ":" in name or "\\" in name or any(ord(c) < 32 for c in name):
        raise ValueError(name)
    for part in name.split("/"):
        if not part or part.endswith((" ", ".")) or PureWindowsPath(part).is_reserved():
            raise ValueError(name)
    return name


def locked_packages():
    packages = json.loads((HERE / "package-lock.json").read_text("utf-8"))["packages"]
    del packages[""]
    if packages["node_modules/@deepseek-ai/dsh"]["version"] != VERSION:
        raise ValueError("unexpected CLI version")
    for name, meta in packages.items():
        if (
            not check_path(name).startswith("node_modules/")
            or meta.get("link")
            or not meta["resolved"].startswith(REGISTRY)
            or not meta["integrity"].startswith("sha512-")
        ):
            raise ValueError("untrusted dependency: " + name)
    return packages


def isolated_env(home):
    env = {
        k: os.environ[k] for k in ("PATH", "SYSTEMROOT", "WINDIR", "PATHEXT", "COMSPEC") if k in os.environ
    }
    for key in ("HOME", "USERPROFILE", "TMPDIR", "TMP", "TEMP", "APPDATA", "LOCALAPPDATA"):
        env[key] = str(home)
    env["DSH_HOME"] = str(home / "dsh")
    return env


def install(root, cache):
    for name in ("package.json", "package-lock.json"):
        shutil.copyfile(HERE / name, root / name)
    env = isolated_env(root)
    env.update(
        npm_config_userconfig=str(root / "unused-user"),
        npm_config_globalconfig=str(root / "unused-global"),
        npm_config_cache=str(cache),
    )
    npm = shutil.which("npm.cmd" if os.name == "nt" else "npm")
    subprocess.run(
        [
            npm,
            "ci",
            "--ignore-scripts",
            "--no-bin-links",
            "--no-fund",
            "--no-audit",
            "--omit=optional",
            "--omit=dev",
            "--prefer-offline",
            "--os=linux",
            "--cpu=arm64",
            "--registry=" + REGISTRY,
        ],
        env=env,
        cwd=root,
        check=True,
    )


def native_files(key, packages, cache):
    # 每次安装只能指定一种处理器架构
    # 其他架构所需的预编译文件也只从同一份锁定清单里取
    meta = packages[key]
    archive = cache / (hashlib.sha256(meta["integrity"].encode()).hexdigest() + ".tgz")
    if archive.exists():
        data = archive.read_bytes()
    else:
        with urllib.request.urlopen(meta["resolved"], timeout=90) as response:
            data = response.read()
    if "sha512-" + base64.b64encode(hashlib.sha512(data).digest()).decode() != meta["integrity"]:
        raise ValueError("bad SRI for " + key)
    if not archive.exists():
        archive.write_bytes(data)
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as tar:
        for info in tar:
            if info.isdir():
                continue
            if not info.isfile() or not info.name.startswith("package/"):
                raise ValueError(info.name)
            name = check_path(info.name[8:])
            if not name.startswith(("bin/musl/", "bin/landlock-run", "README")):
                yield key + "/" + name, tar.extractfile(info).read()


def native_packages():
    for arch in ("arm64", "x64"):
        yield "node_modules/node-addon-require-builtin-linux-" + arch + "-gnu"
        yield "node_modules/@deepseek-ai/node-addon-system-linux-" + arch


def keep(key, rel):
    parts = rel.split("/")
    name = parts[-1].lower()
    if name.startswith(
        ("license", "licence", "notice", "copyright", "copying", "third-party", "third_party")
    ):
        return True
    if (
        name.endswith((".map", ".d.ts", ".d.mts", ".d.cts", ".exe", ".dll", ".so", ".node", ".pdb", ".pyc"))
        or name in (".npmrc", ".env", ".ds_store")
        or name.startswith(".env.")
        or parts[0] in ("test", "tests", "__tests__", "example", "examples", "docs", "coverage", ".github")
    ):
        return False
    if name.endswith(
        (".ts", ".tsx", ".tsbuildinfo", ".lib", ".cc", ".hh", ".h", ".swift", ".cs", ".a", ".gyp")
    ):
        return False
    # 技能可能要用到配图和网页文件所以只过滤技能目录以外的这些文件
    if "skills" not in parts and name.endswith(
        (".jpg", ".png", ".webp", ".svg", ".gif", ".css", ".html", ".avif", ".woff2")
    ):
        return False
    if "skills" not in parts and name.startswith(("changelog.", "history.", "contributing.")):
        return False
    if key == "node_modules/fontkit" and rel.startswith("dist/browser"):
        return False
    if key.startswith("node_modules/@deepseek-ai/"):
        if parts[0] in ("src", "dist", "client", "web", "public") or rel.startswith(
            ("lib/devtools/", "lib/assets/")
        ):
            return False
        if rel.startswith("lib/client.") or name.startswith("readme."):
            return False
        if name.endswith(".md") and "skills" not in parts:
            return False
    if key == "node_modules/@google/genai" and rel.startswith("dist/") and not rel.startswith("dist/node/"):
        return False
    if key in ("node_modules/node-pty", "node_modules/koffi") and parts[0] in (
        "prebuilds",
        "vendor",
        "third_party",
        "src",
        "deps",
    ):
        return False
    if rel.startswith(("build/esnext/", "build/esm/")) and key.startswith("node_modules/@opentelemetry/"):
        return False
    if parts[0] in ("src", "tests", "test", "__tests__") and key in (
        "node_modules/zod",
        "node_modules/openai",
        "node_modules/@anthropic-ai/sdk",
    ):
        return False
    return True


def sources(root, packages):
    result = {}
    for key, meta in packages.items():
        directory = root / key
        if not directory.is_dir() and (meta.get("optional") or meta.get("dev")):
            continue
        manifest = json.loads((directory / "package.json").read_text("utf-8"))
        if manifest["version"] != meta["version"]:
            raise ValueError(key)
        for path, dirs, files in os.walk(directory):
            if "node_modules" in dirs:
                dirs.remove("node_modules")
            for child in dirs + files:
                if (Path(path) / child).is_symlink():
                    raise ValueError("symlink in package: " + key)
            for name in files:
                file = Path(path) / name
                rel = check_path(file.relative_to(directory).as_posix())
                if keep(key, rel):
                    result[key + "/" + rel] = file
    return result


def pack(root, cache, out):
    packages = locked_packages()
    files = sources(root, packages)
    for key in native_packages():
        files.update(native_files(key, packages, cache))
    files["NOTICES.txt"] = (HERE / "NOTICES.txt").read_text("utf-8").encode()
    for required in (
        ENTRY,
        "node_modules/@deepseek-ai/dsh/LICENSE",
        "node_modules/@deepseek-ai/dsh-llm/lib/types/message.js",
        "node_modules/@deepseek-ai/dsh-agent-loop/lib/index.js",
    ):
        if required not in files:
            raise ValueError("missing file: " + required)
    # 固定文件顺序和时间及权限避免同样的内容打出不同的压缩包
    seen = set()
    with zipfile.ZipFile(out, "w", allowZip64=False) as z:
        for name, source in sorted(files.items()):
            if check_path(name).casefold() in seen:
                raise ValueError(name)
            seen.add(name.casefold())
            info = zipfile.ZipInfo(name, date_time=(2026, 1, 1, 0, 0, 0))
            info.create_system = 3
            info.external_attr = (stat.S_IFREG | 0o644) << 16
            data = source if isinstance(source, bytes) else source.read_bytes()
            z.writestr(info, data, compress_type=zipfile.ZIP_DEFLATED, compresslevel=9)
    print("SHA256:", hashlib.sha256(out.read_bytes()).hexdigest())
    with zipfile.ZipFile(out) as z:
        print(
            "files:",
            len(z.infolist()),
            "packed:",
            out.stat().st_size,
            "raw:",
            sum(i.file_size for i in z.infolist()),
        )
        if z.testzip() is not None:
            raise ValueError("CRC failure")


if __name__ == "__main__":
    cli = argparse.ArgumentParser(
        description="Build the APK's headless DSH asset from npm tarballs only. Python 3.8+ stdlib."
    )
    cli.add_argument(
        "--work", type=Path, required=True, help="external directory for scratch files and npm cache"
    )
    args = cli.parse_args()
    work = args.work.resolve()
    cache = work / "cache"
    cache.mkdir(exist_ok=True, parents=True)
    locked_packages()
    with tempfile.TemporaryDirectory(dir=work) as tmp:
        root = Path(tmp)
        install(root, cache)
        out = root / "harness.zip"
        pack(root, cache, out)
        DEST.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(out, DEST)
