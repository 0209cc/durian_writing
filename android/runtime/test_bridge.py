"""测试时依次传入运行程序的路径和解压后的运行环境目录"""

import json
import pathlib
import subprocess
import sys

here = pathlib.Path(__file__).resolve().parent
node, root = sys.argv[1], pathlib.Path(sys.argv[2])
subprocess.run([sys.executable, str(here / "prepare.py"), str(root)], check=True)
lib = root / "node_modules/@deepseek-ai/dsh-agent-loop/lib"
(lib / "novel.mjs").write_bytes(
    (lib / "index.js").read_bytes() + b"\nexport { ReactLoopAgent, inboxProjectionDefinition }\n"
)

# 后面的测试直接修改本轮数据和工具调用所以输入列表会跟着更新
turn = dict(
    model="test",
    system="测试",
    history=[],
    notes="",
    chapters=[dict(title="一", body="窗边的猫", summary="")],
    currentIndex=0,
    prompt="测试",
)
call = dict(id="r1", type="function", function=dict(name="read_chapter", arguments="{}"))
inputs = [
    turn,
    dict(choices=[dict(message=dict(tool_calls=[call]), finish_reason="tool_calls")]),
    dict(choices=[dict(message=dict(content="OK"), finish_reason="stop")]),
]

# 章节正文应出现在下一次请求里但不能出现在事件记录里
result = subprocess.run(
    [node, "bridge.mjs"],
    cwd=root,
    input="".join(json.dumps(i) + "\n" for i in inputs),
    stdout=subprocess.PIPE,
    encoding="utf8",
    timeout=25,
    check=True,
)
raw = list(map(json.loads, result.stdout.splitlines()))
events = [json.loads(r["value"]) for r in raw if r["type"] == "event"]
assert events[-1]["type"] == "turn/end" and events[-1]["detail"] == "completed"
assert "窗边的猫" not in str(events)
rows = [r for r in raw if r["type"] != "event"]
print([r["type"] for r in rows])
assert [r["type"] for r in rows] == ["ready", "request", "trace", "request", "answer"]
assert "窗边的猫" in rows[3]["value"] and rows[4]["value"] == "OK"

# 修改附件后应先收到改好的副本再收到最终回复
turn["files"] = [dict(name="原稿.md", text="窗边的猫")]
call["function"] = dict(name="edit_file", arguments=json.dumps(dict(name="原稿.md", before="猫", after="灯")))
result = subprocess.run(
    [node, "bridge.mjs"],
    cwd=root,
    input="".join(json.dumps(i) + "\n" for i in inputs),
    stdout=subprocess.PIPE,
    encoding="utf8",
    timeout=25,
    check=True,
)
raw = list(map(json.loads, result.stdout.splitlines()))
events = [json.loads(r["value"]) for r in raw if r["type"] == "event"]
assert events[-1]["type"] == "turn/end" and events[-1]["detail"] == "completed"
assert "窗边的猫" not in str(events)
rows = [r for r in raw if r["type"] != "event"]
assert [r["type"] for r in rows] == ["ready", "request", "trace", "request", "file", "answer"]
assert json.loads(rows[4]["value"]) == dict(name="原稿.md", text="窗边的灯")
print("Node attachment edit passed")

# 官方运行环境和轻量智能体都应在调用技能后才发送技能正文
name = "中文小说创作"
turn["skills"] = [dict(name=name, description="用于续写和拆书", body="核实人物所知与伏笔回收条件。")]
call["function"] = dict(name="skill", arguments=json.dumps(dict(name=name)))
result = subprocess.run(
    [node, "bridge.mjs"],
    cwd=root,
    input="".join(json.dumps(i) + "\n" for i in inputs),
    stdout=subprocess.PIPE,
    encoding="utf8",
    timeout=25,
    check=True,
)
rows = [r for r in map(json.loads, result.stdout.splitlines()) if r["type"] != "event"]
assert [r["type"] for r in rows] == ["ready", "request", "trace", "request", "answer"]
assert name in rows[1]["value"] and "伏笔回收条件" not in rows[1]["value"]
assert rows[2]["value"] == "使用技能 · " + name
assert "伏笔回收条件" in rows[3]["value"] and rows[-1]["value"] == "OK"
print("Node built-in skill lookup passed")
