"""检查通过后再替换上次交付的文件"""

import filecmp
import hashlib
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
from zipfile import ZipFile, ZIP_DEFLATED

ROOT = Path(__file__).resolve().parent
OUT = ROOT / "artifacts"
# 首个正式版（构建 47）的公开证书指纹。私钥和签名过程留在仓库外。
RELEASE_CERT = "a4f928ce7d78f188886acb4d72cd7fa686d2a6e032618de491cfa9321a876af6"
EXTRA = """.editorconfig .gitignore app/.gitignore app/proguard-rules.pro app/build.gradle art/ink.py build.gradle
engine/.gitignore engine/agent.js engine/agent.test.mjs engine/book.js engine/build.mjs
engine/compat.js engine/openai.js engine/package-lock.json engine/package.json engine/platform.js
gradle.properties gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties gradlew gradlew.bat
harness/NOTICES.txt harness/build.py harness/linux.py harness/package-lock.json harness/package.json harness/smoke.py
runtime/tawcroot/LICENSE.MIT runtime/tawcroot/README.md runtime/tawcroot/SHA256SUMS runtime/tawcroot/build.py
runtime/agent.mjs runtime/bridge.mjs runtime/cordis.patch.yml runtime/package.json
runtime/native.py runtime/native.sha256 runtime/prepare.py runtime/test_bridge.py settings.gradle publish.py""".split()


def check(condition, message):
    if not condition:
        raise RuntimeError(str(message))


def digest(path):
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(1024 * 1024), b""):
            h.update(chunk)
    return h.hexdigest()


def inputs(project):
    return {f.relative_to(project) for f in (project / "app/src").rglob("*") if f.is_file()}


def pack(build, target):
    src = inputs(ROOT)
    check(src and src == inputs(build), "Build mirror file list differs")
    for rel in src | {
        Path(s) for s in ("app/build.gradle", "app/proguard-rules.pro", "settings.gradle", "build.gradle", "gradle.properties")
    }:
        check(filecmp.cmp(ROOT / rel, build / rel, shallow=False), rel)
    with ZipFile(target, "x", ZIP_DEFLATED, compresslevel=5) as z:
        check((ROOT / "LICENSE").read_bytes() == (ROOT / "app/src/main/assets/GPL-3.0.txt").read_bytes(), "License mismatch")
        for name in ("LICENSE", "README.md", "GUIDE.md"):
            z.write(ROOT / name, name)
        # 只打包首页引用的截图，避免漏图或收进未发布的素材。
        readme = (ROOT / "README.md").read_text(encoding="utf-8")
        for name in sorted(set(re.findall(r'<img\s+src="(docs/[a-z0-9-]+\.png)"', readme))):
            path = ROOT / name
            check(path.resolve() == path, path)
            z.write(path, name)
        for rel in sorted(src | set(map(Path, EXTRA))):
            path = ROOT / rel
            check(
                path.resolve() == path
                and path.suffix not in (".jks", ".keystore")
                and path.name != "local.properties",
                path,
            )
            name = path.relative_to(ROOT).as_posix()
            z.write(path, name)
            if name == "gradlew":
                z.getinfo(name).create_system = 3
                z.getinfo(name).external_attr = 0o100755 << 16
    with ZipFile(target) as z:
        check(z.testzip() is None, "Source archive CRC failed")
        print("Source files:", len(z.namelist()))


def verify(apk, tools):
    def tool(name, *args):
        suffix = (".bat" if name == "apksigner" else ".exe") if os.name == "nt" else ""
        # 在文件所在目录运行以免工具认不出中文路径
        *options, path = args
        return subprocess.check_output(
            [str(tools / (name + suffix)), *options, path.name], cwd=str(path.parent)
        ).decode("utf-8", "replace")

    def signer(path):
        result = tool("apksigner", "verify", "--print-certs", path)
        certs = re.findall(r"Signer #\d+ certificate SHA-256 digest: ([a-fA-F0-9]{64})", result)
        check(len(certs) == 1, "Expected one signer")
        return certs[0]

    def version(path):
        metadata = tool("aapt", "dump", "badging", path)
        check("application-debuggable" not in metadata, "Debug APK cannot be published")
        line = metadata.splitlines()[0]
        print(path.name, line)
        match = re.match(
            r"package: name='com\.liulian\.writing' versionCode='(\d+)' versionName='([\d.]+)'", line
        )
        check(match, "Unexpected package ID or version name")
        return match.groups()

    code, name = version(apk)
    cert = signer(apk).lower()
    check(cert == RELEASE_CERT, "Different release signing certificate")
    tool("zipalign", "-c", "-P", "16", "4", apk)
    previous = [int(p.name[8:]) for p in OUT.glob("release-*") if p.is_dir() and p.name[8:].isdigit()]
    check(int(code) > max([47, *previous]), "Increase versionCode before publishing")
    print("Verified signer:", cert)
    return code, name


def local(path, parent):
    check(
        parent.resolve() == parent
        and path.parent == parent
        and path.resolve() == path
        and not path.is_symlink(),
        path,
    )
    return path


def publish(build, tools):
    OUT.mkdir(exist_ok=True)
    check(OUT.resolve() == OUT, OUT)
    compiled = build / "app/build"
    apk = compiled / "outputs/apk/release/app-release.apk"
    code, name = verify(apk, tools)
    dest = local(OUT / f"release-{code}", OUT)
    check(not dest.exists(), dest)
    with tempfile.TemporaryDirectory(dir=str(OUT), prefix=".novel-") as tmp:
        stage = Path(tmp) / dest.name
        stage.mkdir()
        package = stage / f"durian_writing-{name}-release.apk"
        source = stage / f"durian_writing-Android-{name}-source.zip"
        pack(build, source)
        shutil.copyfile(apk, package)
        check(digest(apk) == digest(package), "APK copy differs")
        (stage / "SHA256SUMS.txt").write_text(
            "".join(f"{digest(f)}  {f.name}\n" for f in (package, source)), encoding="ascii"
        )
        stage.rename(dest)
        print(dest / package.name)


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("python publish.py <Android project containing build> <SDK build-tools directory>")
    publish(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
