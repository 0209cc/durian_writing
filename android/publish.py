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

ROOT = Path(__file__).resolve().parent.parent
APP = ROOT / "android"
OUT = ROOT / "artifacts"
APK = "durian_writing-1.0.0-debug.apk"
SOURCE = "durian_writing-Android-1.0.0-source.zip"
SHOTS = (
    "editor",
    "editor-plan",
    "editor-resume",
    "book-bin",
    "book-bin-night",
    "knowledge",
    "setting",
    "blueprint",
    "agent-tag",
    "characters",
    "character-form",
    "character-list",
    "shelf-actions",
    "workshop",
    "workshop-arts",
    "chat",
    "parchment",
    "parchment-night",
    "writing-skill",
    "skill-summary",
    "editor-actions",
    "rich",
    "usage",
    "model-picker",
    "atmosphere",
    "atlas",
    "atlas-grid",
    "engine-console",
    "material-picture",
    "materials-list",
    "reference-contents",
    "reference-reading",
    "study",
    "mine",
    "custom-names",
    "study-cards",
    "about",
    "book-actions",
    "model-editor",
    "model-capabilities",
    "writing-settings",
    "workspace",
    "subagents",
    "study-empty",
    "study-online",
    "search-works",
    "search-detail",
    "import-compact",
    "source-manager",
    "source-form",
    "source-confirm",
    "source-import",
    "title-generator",
    "atlas-draft",
    "choose-book",
    "study-ranking",
    "study-intro",
    "study-confirm",
    "study-opening",
    "story-memory",
    "timeline",
    "relationships",
    "agent-tasks",
    "agent-list",
    "agent-child",
    "typography",
    "preferences",
    "permissions",
    "search-settings",
    "ambient",
    "birthday",
    "agent-tools",
    "agent-plus",
    "agent-plus-night",
    "workspace-folder",
    "library-backup",
    "swipe-catalog-before",
    "swipe-catalog-drag",
    "swipe-catalog-open",
    "swipe-drawer-open",
    "studio-multi",
    "memo-edit",
    "memo-inks",
    "memo-preview",
    "materials-213",
    "materials-add",
    "mine-213",
    "reading-shelf",
    "reading-chapter",
    "reading-directory",
    "reading-fold",
    "typography-drag",
    "rank-download",
    "rank-body",
    "rank-range",
    "manuscript",
    "manuscript-night",
    "delete-confirm",
    "font-import",
    "theme-picker",
    "theme-night",
    "stats-options",
)
EXTRA = """.editorconfig .gitignore app/.gitignore app/proguard-rules.pro app/build.gradle art/ink.py build.gradle
engine/.gitignore engine/agent.js engine/agent.test.mjs engine/book.js engine/build.mjs
engine/compat.js engine/openai.js engine/package-lock.json engine/package.json engine/platform.js
gradle.properties gradle/wrapper/gradle-wrapper.jar gradle/wrapper/gradle-wrapper.properties gradlew gradlew.bat
harness/NOTICES.txt harness/build.py harness/package-lock.json harness/package.json harness/smoke.py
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
    src = inputs(APP)
    check(src and src == inputs(build), "Build mirror file list differs")
    for rel in src | {
        Path(s) for s in ("app/build.gradle", "app/proguard-rules.pro", "settings.gradle", "build.gradle", "gradle.properties")
    }:
        check(filecmp.cmp(APP / rel, build / rel, shallow=False), rel)
    with ZipFile(target, "x", ZIP_DEFLATED, compresslevel=5) as z:
        check((ROOT / "LICENSE").read_bytes() == (APP / "app/src/main/assets/GPL-3.0.txt").read_bytes(), "License mismatch")
        for name in ("LICENSE", "README.md", "GUIDE.md"):
            z.write(ROOT / name, name)
        # 只打包首页引用的截图，避免漏图或收进未发布的素材。
        readme = (ROOT / "README.md").read_text(encoding="utf-8")
        for name in sorted(set(re.findall(r'<img\s+src="(docs/[a-z0-9-]+\.png)"', readme))):
            path = ROOT / name
            check(path.resolve() == path, path)
            z.write(path, name)
        for rel in sorted(src | set(map(Path, EXTRA))):
            path = APP / rel
            check(
                path.resolve() == path
                and path.suffix not in (".jks", ".keystore")
                and path.name != "local.properties",
                path,
            )
            name = path.relative_to(ROOT).as_posix()
            z.write(path, name)
            if name == "android/gradlew":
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
        line = tool("aapt", "dump", "badging", path).splitlines()[0]
        print(path.name, line)
        return re.match(
            r"package: name='com\.liulian\.writing' versionCode='(\d+)' versionName='([^']+)'", line
        ).groups()

    code, name = version(apk)
    check(name == "1.0.0", "Display version must be 1.0.0")
    cert = signer(apk)
    tool("zipalign", "-c", "-P", "16", "4", apk)
    previous = OUT / APK
    for old_name in ("Novel-1.0.0-debug.apk", "Novel-2.13.0-debug.apk"):
        if previous.exists():
            break
        previous = OUT / old_name
    if previous.exists():
        check(signer(previous) == cert, "Different signing certificate")
        check(int(code) >= int(version(previous)[0]), "Cannot install over previous version")
    print("Verified signer:", cert)


def local(path, parent):
    check(
        parent.resolve() == parent
        and path.parent == parent
        and path.resolve() == path
        and not path.is_symlink(),
        path,
    )
    return path


def retire_old():
    # 只清理本项目之前导出的文件以免误删其他项目
    count = 0
    for path in list(OUT.iterdir()):
        if path.name in (APK, SOURCE):
            continue
        if re.fullmatch(
            r"durian_writing-(?:Android-(?:\d+\.\d+\.\d+-)?source\.zip|\d+\.\d+\.\d+-(?:debug\.apk|[\w-]+\.(?:png|jpg)))",
            path.name,
        ):
            local(path, OUT).unlink()
            count += 1
        elif re.fullmatch(r"preview-2\.(11|12|13)\.0", path.name):
            for image in local(path, OUT).iterdir():
                if image.is_file() and image.suffix == ".png" and image.stem in LEGACY_SHOTS:
                    local(image, path).unlink()
                    count += 1
            if not any(path.iterdir()):
                local(path, OUT).rmdir()
    print("Retired previous files:", count)


LEGACY_SHOTS = set(
    """chapters cover-remix cover-remix-local shelf-actions paper-picker publishing-menu publishing-style
settings-after-paper-night chat parchment catalog-213 mine-213 materials-213 editor-pace editor-plan editor-landscape""".split()
)


def publish(build, tools):
    OUT.mkdir(exist_ok=True)
    check(OUT.resolve() == OUT, OUT)
    compiled = build / "app/build"
    apk = compiled / "outputs/apk/debug/app-debug.apk"
    verify(apk, tools)
    preview = local(OUT / "preview-1.0.0", OUT)
    preview.mkdir(exist_ok=True)
    with tempfile.TemporaryDirectory(dir=str(OUT), prefix=".novel-") as tmp:
        stage = Path(tmp)
        pack(build, stage / SOURCE)
        shutil.copyfile(apk, stage / APK)
        check(digest(apk) == digest(stage / APK), "APK copy differs")
        names = [s + ".png" for s in SHOTS]
        for name in names:
            shutil.copyfile(compiled / "screens" / name, stage / name)
        for name in [APK, SOURCE] + names:
            folder = preview if name in names else OUT
            dest = local(folder / name, folder)
            local(stage / name, stage).replace(dest)
            print(dest, dest.stat().st_size)
    retire_old()


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit("python android/publish.py <Android project containing build> <SDK build-tools directory>")
    publish(Path(sys.argv[1]).resolve(), Path(sys.argv[2]).resolve())
