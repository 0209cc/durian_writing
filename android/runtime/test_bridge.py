"""Usage: python test_bridge.py /path/to/node /path/to/extracted-harness"""
import json, pathlib, subprocess, sys
here = pathlib.Path(__file__).resolve().parent
node, root = sys.argv[1], pathlib.Path(sys.argv[2])
subprocess.run([sys.executable, str(here/'prepare.py'), str(root)], check=True)
lib = root/'node_modules/@deepseek-ai/dsh-agent-loop/lib'
(lib/'novel.mjs').write_bytes((lib/'index.js').read_bytes() + b'\nexport { ReactLoopAgent, inboxProjectionDefinition }\n')
turn = dict(model='test',system='测试',history=[],notes='',chapters=[dict(title='一',body='窗边的猫',summary='')],currentIndex=0,prompt='测试')
call = dict(id='r1',type='function',function=dict(name='read_chapter',arguments='{}'))
inputs = [turn,dict(choices=[dict(message=dict(tool_calls=[call]),finish_reason='tool_calls')]), dict(choices=[dict(message=dict(content='OK'),finish_reason='stop')])]
result = subprocess.run([node,'bridge.mjs'], cwd=root, input=''.join(json.dumps(i)+'\n' for i in inputs),stdout=subprocess.PIPE,encoding='utf8',timeout=25,check=True)
raw = list(map(json.loads,result.stdout.splitlines()))
events = [json.loads(r['value']) for r in raw if r['type']=='event']
assert events[-1]['type']=='turn/end' and events[-1]['detail']=='completed'
assert '窗边的猫' not in str(events)
rows = [r for r in raw if r['type']!='event']
print([r['type'] for r in rows])
assert [r['type'] for r in rows]==['ready','request','trace','request','answer']
assert '窗边的猫' in rows[3]['value'] and rows[4]['value']=='OK'
turn['files'] = [dict(name='原稿.md',text='窗边的猫')]
call['function'] = dict(name='edit_file', arguments=json.dumps(dict(name='原稿.md',before='猫',after='灯')))
result = subprocess.run([node,'bridge.mjs'], cwd=root, input=''.join(json.dumps(i)+'\n' for i in inputs),stdout=subprocess.PIPE,encoding='utf8',timeout=25,check=True)
raw = list(map(json.loads,result.stdout.splitlines()))
events = [json.loads(r['value']) for r in raw if r['type']=='event']
assert events[-1]['type']=='turn/end' and events[-1]['detail']=='completed'
assert '窗边的猫' not in str(events)
rows = [r for r in raw if r['type']!='event']
assert [r['type'] for r in rows]==['ready','request','trace','request','file','answer']
assert json.loads(rows[4]['value']) == dict(name='原稿.md',text='窗边的灯')
print('Node attachment edit passed')

# The official runtime and the lightweight agent share the same lazy skill contract.
name = '中文小说创作'
turn['skills'] = [dict(name=name, description='用于续写和拆书', body='核实人物所知与伏笔回收条件。')]
call['function'] = dict(name='skill', arguments=json.dumps(dict(name=name)))
result = subprocess.run([node, 'bridge.mjs'], cwd=root, input=''.join(json.dumps(i)+'\n' for i in inputs),
                        stdout=subprocess.PIPE, encoding='utf8', timeout=25, check=True)
rows = [r for r in map(json.loads, result.stdout.splitlines()) if r['type'] != 'event']
assert [r['type'] for r in rows] == ['ready', 'request', 'trace', 'request', 'answer']
assert name in rows[1]['value'] and '伏笔回收条件' not in rows[1]['value']
assert rows[2]['value'] == '使用技能 · ' + name
assert '伏笔回收条件' in rows[3]['value'] and rows[-1]['value'] == 'OK'
print('Node built-in skill lookup passed')
