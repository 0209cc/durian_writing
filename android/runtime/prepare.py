"""把安卓端的标准输入输出接入脚本放到指定版本的官方依赖旁边"""

from pathlib import Path
import sys
import shutil

here = Path(__file__).resolve().parent
engine = here.parent / "engine"
out = Path(sys.argv[1]) if len(sys.argv) > 1 else here.parent / "app/src/main/assets/bridge"
out.mkdir(exist_ok=True, parents=True)
shutil.copyfile(here / "bridge.mjs", out / "bridge.mjs")
for name in ["openai", "book"]:
    shutil.copyfile(engine / f"{name}.js", out / f"{name}.mjs")


def adapt(name):
    # 下面按原文替换导入语句所以要保留源码里对应的空格和逗号
    text = (engine / f"{name}.js").read_text("utf8")
    return (
        "import { extractTextContent } from './node_modules/@deepseek-ai/dsh-llm/lib/types/message.js'\n"
        + text.replace(", extractTextContent }", " }").replace("extractTextContent, ", "")
    )


(out / "openai.mjs").write_text(adapt("openai"), "utf8")
source = adapt("agent")
source = source.replace(
    "'@deepseek-ai/dsh-agent-loop'", "'./node_modules/@deepseek-ai/dsh-agent-loop/lib/novel.mjs'"
)
source = source.replace("./book.js", "./book.mjs").replace("./openai.js", "./openai.mjs")
# 沿用单个智能体的临时上下文不加载桌面插件
source = source.replace(
    "    events: { dispatch:",
    """    plugin: () => ({ ctx: { extend: tags => Object.assign(Object.create(ctx), tags) }, dispose() {} }),
    events: { dispatch:""",
)
(out / "agent.mjs").write_text(source, "utf8")
