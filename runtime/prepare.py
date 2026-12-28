"""把安卓端的标准输入输出接入脚本放到指定版本的官方依赖旁边"""

from pathlib import Path
import sys
import shutil

here = Path(__file__).resolve().parent
engine = here.parent / "engine"
out = Path(sys.argv[1]) if len(sys.argv) > 1 else here.parent / "app/src/main/assets/bridge"
out.mkdir(exist_ok=True, parents=True)
for name in ["bridge.mjs", "agent.mjs", "cordis.patch.yml", "package.json"]:
    shutil.copyfile(here / name, out / name)
shutil.copyfile(engine / "book.js", out / "book.mjs")


def adapt(name):
    # 下面按原文替换导入语句所以要保留源码里对应的空格和逗号
    text = (engine / f"{name}.js").read_text("utf8")
    return (
        "import { extractTextContent } from './node_modules/@deepseek-ai/dsh-llm/lib/types/message.js'\n"
        + text.replace(", extractTextContent }", " }").replace("extractTextContent, ", "")
    )


(out / "openai.mjs").write_text(adapt("openai"), "utf8")
