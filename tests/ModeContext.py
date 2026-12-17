"""Synthetic on-disk fixture, isolated app-server, loopback test responder. No account or model."""
import os,sys,threading,json,subprocess,queue,shutil,uuid
from pathlib import Path
from http.server import HTTPServer,BaseHTTPRequestHandler
import datetime
cli=shutil.which('codex.exe')
if not __debug__ or not cli or len(sys.argv)!=4:raise RuntimeError('Run via ModeContext.ps1')
root=Path(sys.argv[1]).resolve()
assert root.is_dir() and root.name.startswith('.stage-') and root.parent==Path(__file__).resolve().parents[1]/'build'
home=root/'empty-profile'; home.mkdir()
sample=root/'synthetic';sample.mkdir()
(sample/'fixture.only').touch()
def readout(p):return json.dumps(p,separators=(',',':'),ensure_ascii=False)
requests=[]
def policy(body):
    messages=body['input']
    # Check what would reach a model, including the original developer message.
    rules=[str(m) for m in messages if m.get('role')=='developer']
    assert any('OLD_RULE' in m for m in rules)
    active=[m for m in messages if m.get('role')=='developer' and '<habitat-mode>' in str(m)]
    if not active:raise AssertionError('No mode reached the developer channel')
    return '\n'.join(c['text'] for c in active[-1]['content'])
model='habitat-fixture'
class Local(BaseHTTPRequestHandler):
    def log_message(self,*args):pass
    def do_POST(self):
        if self.path!='/v1/responses' or self.headers.get('Authorization'):self.send_error(403);return
        body=json.loads(self.rfile.read(int(self.headers['Content-Length'])))
        if body['model']!=(model+'-b' if len(requests)==2 else model):self.send_error(400);return
        requests.append(body)
        self.send_response(200)
        self.send_header('Content-Type','text/event-stream')
        self.send_header('Connection','close')
        self.end_headers()
        def reply(kind,**event):
            data=readout(dict(type=kind,**event))
            self.wfile.write(('event: '+kind+'\ndata: '+data+'\n\n').encode())
        rid='resp_'+str(len(requests))
        reply('response.created',response=dict(id=rid,status='in_progress'))
        if len(requests)==1:
            # No preprogrammed tool parameters. Extract the exact index call from the IDE's contract.
            rules=policy(body)
            assert 'MODE: PAIR.' in rules and 'No listed files means' not in rules
            assert any(t.get('name')=='inspect_code' for t in body['tools'])
            assert not any(t.get('name')=='habitat_ide' for t in body['tools'])
            args=next(s for s in rules.splitlines() if s.startswith('{"file":'))
            reply('response.output_item.done',item=dict(type='function_call',id='fc_index',name='inspect_code',
                  call_id='call_index',arguments=args,status='completed'))
        else:
            reply('response.output_item.done',item=dict(type='message',id='msg_'+str(len(requests)),role='assistant',
                  status='completed',content=[dict(type='output_text',text='fixture reply')]))
        reply('response.completed',response=dict(id=rid,status='completed'))
        self.wfile.flush()
server=HTTPServer(('127.0.0.1',0),Local)
threading.Thread(target=server.serve_forever,daemon=True).start()
url=f'http://127.0.0.1:{server.server_port}/v1'
(home/'config.toml').write_text(f'''
model_provider = "fixture"
model = "{model}"
check_for_update_on_startup = false
web_search = "disabled"
[analytics]
enabled = false
[feedback]
enabled = false
[model_providers.fixture]
name = "Offline fixture"
base_url = "{url}"
wire_api = "responses"
requires_openai_auth = false
request_max_retries = 0
stream_max_retries = 0
''',encoding='utf8')
env={k:os.environ[k] for k in ('SystemRoot','WINDIR','COMSPEC','PATH','PATHEXT','SYSTEMDRIVE') if k in os.environ}
env.update({k:str(home) for k in ['HOME','USERPROFILE','APPDATA','LOCALAPPDATA','CODEX_HOME','XDG_CONFIG_HOME','XDG_DATA_HOME','XDG_CACHE_HOME']})
scratch=root/'scratch';scratch.mkdir()
env.update(TEMP=str(scratch),TMP=str(scratch))
env.update(OPENAI_BASE_URL=url,HTTP_PROXY='http://127.0.0.1:1',HTTPS_PROXY='http://127.0.0.1:1',ALL_PROXY='http://127.0.0.1:1',NO_PROXY='127.0.0.1,localhost')
tid=str(uuid.uuid4()); uid=str(uuid.uuid4())
when=datetime.datetime.now(datetime.timezone.utc)
stamp=when.isoformat(timespec='milliseconds').replace('+00:00','Z')
tools=[dict(type='function',name='inspect_code',description='Read an approved snapshot.',inputSchema=dict(type='object',properties={'file':{'type':'string'},'start':{'type':'integer'},'end':{'type':'integer'}},required=['file','start','end'],additionalProperties=False))]
record=home/'sessions'/when.strftime('%Y/%m/%d')/('rollout-'+when.strftime('%Y-%m-%dT%H-%M-%S')+'-'+tid+'.jsonl')
record.parent.mkdir(parents=True)
def row(kind,**payload):return readout(dict(timestamp=stamp,type=kind,payload=payload))+'\n'
def msg(role,text):return row('response_item',type='message',role=role,content=[dict(type='output_text' if role=='assistant' else 'input_text',text=text)])
record.write_text(row('session_meta',id=tid,session_id=tid,timestamp=stamp,cwd=str(sample),originator='offline-fixture',cli_version='0.177.1',source='cli',model_provider='fixture',base_instructions=dict(text='Synthetic test fixture.'),dynamic_tools=tools)+row('event_msg',type='task_started',turn_id=uid)+msg('developer','OLD_RULE Only read approved snapshots. No other access.')+row('turn_context',turn_id=uid,cwd=str(sample),model=model,approval_policy='never',sandbox_policy={'type':'read-only'},summary='auto')+msg('user','old synthetic question')+msg('assistant','old synthetic reply')+row('event_msg',type='task_complete',turn_id=uid,last_agent_message='old synthetic reply'),encoding='utf8')

def run(occupied=False):
    messages=queue.Queue()
    def listen(name,stream):
        for line in stream:messages.put((name,json.loads(line)))
        messages.put((name,None))
    processes={}
    resumed=False
    denied=False
    starts=0
    def launch(name,cmd):
        process=subprocess.Popen(cmd,cwd=sample,env=env,stdin=subprocess.PIPE,stdout=subprocess.PIPE,
                encoding='utf8',text=True,creationflags=subprocess.CREATE_NO_WINDOW)
        processes[name]=process
        threading.Thread(target=listen,args=(name,process.stdout),daemon=True).start()
        return process
    try:
        app=launch('server',[cli,'app-server','--disable','shell_tool','--listen','stdio://'])
        client=launch('driver',[sys.argv[2],'-DhabitatOffline=true','-Dfile.encoding=UTF-8','-XX:ActiveProcessorCount=2',
                      '-cp',sys.argv[3],'habitat.ModeProbe',tid]+(['busy'] if occupied else []))
        while True:
            source,m=messages.get(timeout=24)
            if m is None:
                assert source=='driver' and client.wait(timeout=4)==0,'Fixture client stopped unexpectedly'
                break
            if source=='driver':
                method=m.get('method')
                assert method in {'initialize','initialized','account/read','modelProvider/list','model/list','thread/resume','turn/start',None}
                if method in ('account/read','modelProvider/list','model/list'):
                    assert not resumed and not starts and not requests and not occupied
                    if method=='account/read':assert m['params']=={'refreshToken':False}
                    if method=='model/list':assert m['params']['modelProvider']=='fixture' and not m['params']['includeHidden']
                if method=='thread/resume':
                    if not occupied:assert m['params']['modelProvider']=='fixture' and m['params']['model']==model
                    assert m['params']['threadId']==tid and 'dynamicTools' not in m['params'] and not resumed and not denied
                    # Resolve the synthetic record directly. Never look up a desktop thread.
                    m['params']['path']=str(record)
                    resume_id=m['id']
                if method=='turn/start':
                    assert not occupied and resumed and starts<6 and m['params']['threadId']==tid
                    assert m['params']['model']==(model+'-b' if starts==1 else model)
                    starts+=1
                if method is None:assert 'result' in m or 'error' in m
                target=app
            else:
                if 'error' in m:
                    if not occupied or m.get('id')!=resume_id or 'already has an active writer' not in m['error']['message']:
                        raise RuntimeError(str(m['error'])[:250])
                    denied=True
                if m.get('method')=='error':raise RuntimeError(str(m['params']['error'])[:250])
                if 'result' in m and 'thread' in m['result']:
                    assert not occupied
                    result=m['result']
                    assert m['id']==resume_id and result['thread']['id']==tid
                    assert result['model']==model and result['modelProvider']=='fixture'
                    resumed=True
                target=client
            target.stdin.write(readout(m)+'\n')
            target.stdin.flush()
        if occupied:
            assert denied and starts==0 and not requests
            print('PASS. Writer conflict returned by local CLI. No turn, no model traffic, binding kept.')
            return
        assert starts==6 and len(requests)==7
        assert [r['model'] for r in requests]==[model,model,model+'-b',model,model,model,model]
        assert any(m.get('type')=='function_call_output' and 'FixtureEntry.java' in str(m) for m in requests[1]['input'])
        for index,data in enumerate(requests):
            rules=policy(data)
            assert ("Audience: Pro." in rules)==(2<=index<=5)
            assert ("Audience: Learn." in rules)==(index<2 or index==6)
        print("PASS. Learn to Pro and back on the same binding, across request modes.")
        for data,mode in zip(requests,['PAIR','PAIR','EXPLAIN','WRITE','FEATURE','PAIR','PAIR']):
            active=policy(data)
            assert 'MODE: '+mode+'.' in active and '_INPUT_SENTINEL' not in active
            assert all('MODE: ' not in str(m) for m in data['input'] if m.get('role')=='user')
            if mode=='PAIR':
                assert '@habitat:files' in active and 'No listed files means' not in active
            else:
                assert '@habitat:' not in active and 'MODE: PAIR.' not in active
        assert 'This turn permits verify' in policy(requests[-2])
        assert 'Only action=verify' in policy(requests[-1]) and 'This turn permits verify' not in policy(requests[-1])
        print('PASS. Account, provider and model metadata before binding. Loopback saw A, B, A on the same fixture thread.')
        print('PASS. Synthetic legacy history, one resume, no thread/start. Six scripted turns, one real inspect_code protocol round trip.')
        print('Developer context verified at loopback: PAIR, EXPLAIN, WRITE, FEATURE, PAIR (test allowed), PAIR (test revoked).')
        print('All responses were fixed test data. No real account, project files or online model used.')
    finally:
        for process in processes.values():
            if process.poll() is None:
                process.stdin.close()
                try:process.wait(6)
                except subprocess.TimeoutExpired:process.kill();process.wait()
try:
    # Hold just the first byte of a synthetic lock under the disposable profile.
    # Close the handle before running the second client. No live account or second server.
    import msvcrt
    locks=home/'thread-writer-locks'
    locks.mkdir()
    with (locks/(tid+'.lock')).open('xb') as handle:
        msvcrt.locking(handle.fileno(),msvcrt.LK_NBLCK,1)
        run(occupied=True)
    run()
finally:server.shutdown();server.server_close()
