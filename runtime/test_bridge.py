"""在 Linux 测试环境传入 Node 路径及独立工作目录，使用 npm 全局安装的 DSH。"""

import json
import os
import pathlib
import subprocess
import sys
import threading

here = pathlib.Path(__file__).resolve().parent
node, root = sys.argv[1], pathlib.Path(sys.argv[2])
subprocess.run([sys.executable, str(here / "prepare.py"), str(root)], check=True)
pkg = pathlib.Path(subprocess.check_output(["npm", "root", "-g"], text=True).strip()) / "@deepseek-ai/dsh"
version = json.loads((pkg / "package.json").read_text("utf8"))["version"]
modules = root / "node_modules"
if not modules.exists():
    modules.symlink_to(pkg / "node_modules", target_is_directory=True)
assert modules.resolve() == (pkg / "node_modules").resolve()
os.environ["WRITING_LINUX"] = "tawcroot"
cli = [node, "--import", "./bridge.mjs", str(pkg / "lib/bin.js"), "--profile", "writing"]


def frames(result):
    lines = result.stdout.splitlines()
    logs = [line for line in lines if not line.startswith("DSH/1 ")]
    assert not any(line.startswith("dsh: writing ready") for line in logs)
    assert not any("窗边的猫" in line or "原稿.md" in line for line in logs)
    rows = [json.loads(line[6:]) for line in lines if line.startswith("DSH/1 ")]
    assert rows[0] == dict(type="ready", value=version)
    return rows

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
    cli,
    cwd=root,
    input="".join(json.dumps(i) + "\n" for i in inputs),
    stdout=subprocess.PIPE,
    encoding="utf8",
    timeout=25,
    check=True,
)
raw = frames(result)
events = [json.loads(r["value"]) for r in raw if r["type"] == "event"]
assert any(e['type'] == 'tool/call' and e['detail'] == 'read_chapter' for e in events)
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
    cli,
    cwd=root,
    input="".join(json.dumps(i) + "\n" for i in inputs),
    stdout=subprocess.PIPE,
    encoding="utf8",
    timeout=25,
    check=True,
)
raw = frames(result)
events = [json.loads(r["value"]) for r in raw if r["type"] == "event"]
assert events[-1]["type"] == "turn/end" and events[-1]["detail"] == "completed"
assert "窗边的猫" not in str(events)
rows = [r for r in raw if r["type"] != "event"]
assert [r["type"] for r in rows] == ["ready", "request", "trace", "request", "file", "answer"]
assert json.loads(rows[4]["value"]) == dict(name="原稿.md", text="窗边的灯")
print("Node attachment edit passed")

# 仅在调用技能后发送技能正文
name = "中文小说创作"
turn["skills"] = [dict(name=name, description="用于续写和拆书", body="核实人物所知与伏笔回收条件。")]
call["function"] = dict(name="skill", arguments=json.dumps(dict(name=name)))
result = subprocess.run(
    cli,
    cwd=root,
    input="".join(json.dumps(i) + "\n" for i in inputs),
    stdout=subprocess.PIPE,
    encoding="utf8",
    timeout=25,
    check=True,
)
rows = [r for r in frames(result) if r["type"] != "event"]
assert [r["type"] for r in rows] == ["ready", "request", "trace", "request", "answer"]
assert name in rows[1]["value"] and "伏笔回收条件" not in rows[1]["value"]
assert rows[2]["value"] == "使用技能 · " + name
assert "伏笔回收条件" in rows[3]["value"] and rows[-1]["value"] == "OK"
print("Node built-in skill lookup passed")

# 模拟真实手机的交互管道，而非预先把整轮输入写入并关闭。
with subprocess.Popen(cli, cwd=root, stdin=subprocess.PIPE, stdout=subprocess.PIPE,
                      stderr=subprocess.PIPE, encoding='utf8') as proc:
    errors = []
    stderr = threading.Thread(target=lambda: errors.extend(proc.stderr))
    stderr.start()
    deadline = threading.Timer(25, proc.kill)
    deadline.start()
    try:
        turn['history'] = [dict(role='assistant', content='上一轮')]
        events = []
        for line in proc.stdout:
            if not line.startswith('DSH/1 '):
                continue
            frame = json.loads(line[6:])
            if frame['type'] == 'ready':
                assert frame['value'] == version
                response = turn
            elif frame['type'] == 'event':
                events.append(json.loads(frame['value']))
                continue
            elif frame['type'] == 'request':
                body = json.loads(frame['value'])
                assert [m['content'] for m in body['messages']] == ['测试', '上一轮', '测试']
                response = inputs[-1]
            elif frame['type'] == 'answer':
                assert frame['value'] == 'OK'
                proc.stdin.close()
                break
            else:
                continue
            proc.stdin.write(json.dumps(response) + '\n')
            proc.stdin.flush()
        else:
            raise AssertionError('CLI exited without an answer')
        assert proc.wait(4) == 0
        assert events[-1]['type'] == 'turn/end' and events[-1]['detail'] == 'completed'
        stderr.join()
        assert '上一轮' not in ''.join(errors)
        assert not (root / f'turn-{proc.pid}').exists()
        print('Interactive CLI history, logs, exit and cleanup passed')
    finally:
        deadline.cancel()
        if proc.poll() is None:
            proc.kill()
        stderr.join()
