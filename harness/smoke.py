"""打包后离线检查命令行能否启动不用发送提示词或提供密钥也不用启动网站"""

import argparse
import os
from pathlib import Path
import shutil
import stat
import subprocess
import sys
import tempfile
import zipfile

sys.dont_write_bytecode = True
from build import DEST, ENTRY, VERSION, check_path, isolated_env, manifests, files


def extract(asset, root):
    with zipfile.ZipFile(asset) as z:
        for info in z.infolist():
            if not stat.S_ISREG(info.external_attr >> 16):
                raise ValueError(info.filename)
            path = root / check_path(info.filename)
            path.parent.mkdir(parents=True, exist_ok=True)
            with z.open(info) as src, path.open("xb") as dst:
                shutil.copyfileobj(src, dst)


def install(node, root, home, arch):
    work = root / '.install'
    for name in ('package.json', 'package-lock.json'):
        shutil.copyfile(work / arch / name, root / name)
    subprocess.run([node, '.install/npm/bin/npm-cli.js', 'ci', '--offline', '--ignore-scripts',
                    '--omit=optional', '--omit=dev', '--no-bin-links', '--no-audit', '--no-fund',
                    '--update-notifier=false', '--cache=.install/cache', '--os=linux', '--libc=glibc',
                    '--cpu=' + arch] + (['--force'] if os.name == 'nt' else []),  # Windows 测试机仅解包 Linux 依赖
                   env=isolated_env(home), cwd=root, check=True, timeout=300)
    for package in manifests(arch)[0]['dependencies']:
        assert (root / 'node_modules' / package / 'package.json').is_file(), package


def smoke(node, root, home, cache):
    env = isolated_env(home)

    def run(*argv):
        result = subprocess.run(
            [node, *argv],
            cwd=root,
            env=env,
            stdin=subprocess.DEVNULL,
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            timeout=90,
        )
        if result.returncode:
            print(result.stderr.decode("utf-8", errors="replace"), file=sys.stderr)
            result.check_returncode()
        return result.stdout.decode("utf-8").strip()

    print("host:", run("-p", "[process.version,process.platform,process.arch].join(' ')"))
    version = run(ENTRY, "--version")
    if VERSION not in version:
        raise ValueError(version)
    print("dsh --version:", version)
    print(
        run(
            "--input-type=module",
            "-e",
            """
        import { AgentLoop } from '@deepseek-ai/dsh-agent-loop';
        import { Context } from '@deepseek-ai/cordis';
        import { extractTextContent } from './node_modules/@deepseek-ai/dsh-llm/lib/types/message.js';
        if (![AgentLoop, Context, extractTextContent].every(x => typeof x === 'function')) throw Error('missing runtime');
        console.log('AgentLoop + Cordis + extractTextContent imports: OK');
    """,
        )
    )
    config = run(ENTRY, "headless", "--dump-default-config")
    if "@deepseek-ai/dsh-" not in config:
        raise ValueError("missing default config")
    print("headless --dump-default-config: OK")
    if os.name == "nt":
        # 这份依赖只供本机测试加载配置时使用不会打进安卓包
        for key in ('node_modules/node-addon-require-builtin-win32-x64-msvc', 'node_modules/@koromix/koffi-win32-x64'):
            for rel, data in files(manifests('x64')[1]['packages'][key], cache):
                path = root / key / rel
                path.parent.mkdir(parents=True, exist_ok=True)
                path.write_bytes(data)
        print("Windows host fixture installed for headless --help")
    help_text = run(ENTRY, "headless", "--help")
    if "--json" not in help_text or "--session-id" not in help_text:
        raise ValueError(help_text)
    print("headless --help:", help_text.splitlines()[0])


if __name__ == "__main__":
    parser = argparse.ArgumentParser(
        description="Offline CLI startup smoke. Run after build.py; no prompts, API keys or web servers."
    )
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--node", default=shutil.which("node"))
    parser.add_argument("--asset", type=Path, default=DEST)
    parser.add_argument('--arch', choices=['arm64', 'x64'], default='x64')
    args = parser.parse_args()
    work = args.work.resolve()
    cache = work / "cache"
    cache.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=work) as tmp:
        root = Path(tmp) / "app"
        extract(args.asset, root)
        extract(args.asset.with_name('npm.zip'), root)
        home = Path(tmp) / "home"
        home.mkdir()
        node = str(Path(args.node).resolve())
        install(node, root, home, args.arch)
        smoke(node, root, home, cache)
        subprocess.run([sys.executable, str(Path(__file__).resolve().parents[1] / 'runtime/test_bridge.py'),
                        node, str(root)], check=True)
