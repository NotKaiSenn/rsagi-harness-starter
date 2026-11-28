"""Run a single local RSAGI training match with a player's own Minecraft client.

Runs only explicitly selected local files. It is a training tool, not a
sandbox, official result, or a replacement for the competition evaluator.
"""
from __future__ import annotations
import argparse, hashlib, json, os, re, secrets, shutil, signal, socket, subprocess, sys, time, zipfile
from urllib import request
from pathlib import Path

ROOT=Path(__file__).resolve().parents[1];HERE=Path(__file__).resolve().parent
sys.path[:0]=[str(HERE/'runtime'),str(ROOT/'sdk/src')]
from native_arena import NativeArena,NativeControl,Journal
from native_http import NativeHTTPServer
from openai_provider import OpenAIProvider
from rsagi_harness import ModClient

FILES={'rsagi-server-local.jar':'15befd8e35a6e3323c9b780af01f92030851e74a85223f884a2cdc87b5c4cd4c',
       'rsagi-client-local.jar':'597c1a994b6b2eed314d822ec7696c7e4ecb1f6322a65c8316cfe75c9b948072',
       'flagship-datapack.zip':'23fbca890e9ef48c70769dc474e9803de9fa6375ae002b043b3b4a9e2fd90f91'}
INSTALLER_URL='https://maven.fabricmc.net/net/fabricmc/fabric-installer/1.1.2/fabric-installer-1.1.2.jar'
INSTALLER_SHA512='3cbe7b69498c44d814fc95e71cd9ce9c12c45a9e1dcf01085cb3e9aaf6fe63134b701065167be1fa6e4c2df19dfa5400bc5b6b1b7fb5e99e334d24dcdca55c20'
class LocalError(RuntimeError):pass

def check_vendor():
    for name,expected in FILES.items():
        path=HERE/'vendor'/name
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest()!=expected:
            raise LocalError('Bundled artifact missing or checksum mismatch: '+name)

def properties(path):
    result={}
    if path.exists():
        for line in path.read_text(encoding='utf8').splitlines():
            line=line.strip()
            if line and not line.startswith(('#','!')) and '=' in line:
                k,v=line.split('=',1);result[k.strip()]=v.strip()
    return result

def private_write(path,text):
    path.parent.mkdir(parents=True,exist_ok=True,mode=0o700)
    fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600)
    with os.fdopen(fd,'w',encoding='utf8',newline='\n') as f:f.write(text)

def check_java(java):
    try:r=subprocess.run([java,'-version'],capture_output=True,text=True,timeout=15,check=False)
    except (OSError,subprocess.TimeoutExpired) as e:raise LocalError('Java 25 not found; pass --java') from e
    text=r.stdout+'\n'+r.stderr
    if r.returncode or not re.search(r'version\s+"25(?:[.\"+\-])',text):raise LocalError('Minecraft 26.3 requires Java 25; pass --java')

def conflicting_client_mods(mods,destination):
    conflicts=[]
    for path in mods.glob('*.jar') if mods.exists() else ():
        if path==destination:continue
        if path.name.lower().startswith('rsagi-client'):conflicts.append(path);continue
        try:
            with zipfile.ZipFile(path) as z:
                item=z.getinfo('fabric.mod.json')
                if item.file_size<=65536 and json.loads(z.read(item)).get('id')=='rsagi_client':conflicts.append(path)
        except (KeyError,ValueError,zipfile.BadZipFile,OSError,TypeError):pass
    return conflicts

def download_installer():
    last=None
    for attempt in range(3):
        try:
            with request.urlopen(INSTALLER_URL,timeout=60) as response:
                data=response.read(16*1024*1024+1)
            if len(data)>16*1024*1024 or hashlib.sha512(data).hexdigest()!=INSTALLER_SHA512:raise LocalError('Fabric installer checksum mismatch')
            return data
        except LocalError:raise
        except (OSError,TimeoutError) as e:
            last=e
            if attempt<2:time.sleep(attempt+1)
    raise LocalError('Could not download the official Fabric installer; use --fabric-installer with a local copy') from last

def prepare(args):
    check_vendor();check_java(args.java)
    client=Path(args.client_dir).expanduser().resolve();target=Path(args.workdir).expanduser().resolve()
    if not client.is_dir():raise LocalError('Client game directory does not exist')
    if target.exists():raise LocalError('Work directory already exists; choose a new empty path')
    if client==target or client in target.parents or target in client.parents:raise LocalError('Work directory and client instance must be separate')
    installer=Path(args.fabric_installer).expanduser().resolve() if args.fabric_installer else None
    if installer is not None and not installer.is_file():raise LocalError('Fabric installer JAR not found')
    mods=client/'mods';config=client/'config/rsagi';config_path=config/'runtime.properties';token_path=config/'token'
    dst=mods/'rsagi-client-local.jar';source=HERE/'vendor/rsagi-client-local.jar'
    if dst.exists() and (not dst.is_file() or hashlib.sha256(dst.read_bytes()).hexdigest()!=FILES[source.name]):raise LocalError('A different client mod already exists at the destination')
    # Avoid loading the same mod twice in an existing instance.
    duplicates=conflicting_client_mods(mods,dst)
    if duplicates:raise LocalError('Use a dedicated Fabric client instance without another RSAGI client mod')
    existing=properties(config_path)
    if existing and (existing.get('control.bind','127.0.0.1')!='127.0.0.1' or existing.get('control.port','25672')!='25672'):
        raise LocalError('Existing client control settings differ; use a dedicated local instance')
    if token_path.exists() and not re.fullmatch(r'[0-9a-f]{64}',token_path.read_text(encoding='utf8').strip()):raise LocalError('Invalid existing client token')
    target.mkdir(parents=True,mode=0o700);server=target/'server';server.mkdir(mode=0o700)
    try:
        with zipfile.ZipFile(HERE/'vendor/flagship-datapack.zip') as z:
            for item in z.infolist():
                p=Path(item.filename)
                if p.is_absolute() or '..' in p.parts or not item.filename.startswith('world/datapacks/rsagi-flagship/'):raise LocalError('Unsafe datapack entry')
            z.extractall(server)
        (server/'mods').mkdir();shutil.copyfile(HERE/'vendor/rsagi-server-local.jar',server/'mods/rsagi-server-local.jar')
        mods.mkdir(parents=True,exist_ok=True)
        if not dst.exists():shutil.copyfile(source,dst)
        config.mkdir(parents=True,exist_ok=True,mode=0o700)
        if not token_path.exists():private_write(token_path,secrets.token_hex(32)+'\n')
        if not config_path.exists():private_write(config_path,'control.port=25672\ncontrol.bind=127.0.0.1\n')
        server_cfg=server/'config/rsagi-server';server_cfg.mkdir(parents=True,mode=0o700)
        private_write(server_cfg/'runtime.properties',
            'control.port=28766\nflagship.enabled=true\nflagship.border=2560\nflagship.teams=2\n'
            'flagship.enhanced-eye-chance=0.35\nflagship.weather-rate=1.5\nflagship.training.allow-unpregenerated=true\n'
            'client.control.url=http://127.0.0.1:25672/control\nclient.token.file='+token_path.as_posix()+'\n'
            'competition.max_logical_ticks='+str(args.ticks)+'\n')
        (server/'server.properties').write_text('server-ip=127.0.0.1\nserver-port=25565\nonline-mode=true\nwhite-list=false\nenforce-whitelist=false\nlevel-seed=1\ngenerate-structures=true\ngamemode=survival\ndifficulty=normal\nspawn-protection=0\nview-distance=5\nsimulation-distance=5\npause-when-empty-seconds=0\n',encoding='utf8')
        # The participant must separately accept the official Minecraft EULA.
        (server/'eula.txt').write_text('eula=false\n',encoding='utf8')
        metadata={'format':1,'client_dir':str(client),'java':args.java,'ticks':args.ticks,'score_version':'rsagi-speedrun-v1','server_jar_sha256':FILES['rsagi-server-local.jar']}
        private_write(target/'local-test.json',json.dumps(metadata,ensure_ascii=False,indent=2)+'\n')
        if installer is None:
            print('正在从 Fabric 官方站点下载安装器并校验文件……',flush=True)
            installer=target/'fabric-installer-1.1.2.jar'
            data=download_installer()
            with installer.open('xb') as f:f.write(data)
        print('正在为新的本地测试目录安装 Fabric 服务端……',flush=True)
        r=subprocess.run([args.java,'-jar',str(installer),'server','-dir',str(server),'-mcversion','26.3','-loader','0.19.5','-downloadMinecraft'],cwd=server,check=False)
        if r.returncode!=0:raise LocalError('Fabric installation failed; inspect the new work directory')
        if not (server/'fabric-server-launch.jar').is_file():raise LocalError('Fabric installer did not create fabric-server-launch.jar')
        print('本地测试目录已准备：',target,flush=True)
        print('请先阅读 Minecraft EULA，同意后在此文件中设置 eula=true：',server/'eula.txt',flush=True)
    except BaseException:
        print('准备未完成，文件已保留以供排查：',target,file=sys.stderr,flush=True)
        raise

def wait_for(fn,timeout,process=None,label='operation'):
    until=time.monotonic()+timeout;last=None
    while time.monotonic()<until:
        if process is not None and process.poll() is not None:raise LocalError('Game server exited while waiting for '+label)
        try:
            value=fn()
            if value:return value
        except LocalError:raise
        except (OSError,ValueError,KeyError,RuntimeError) as e:last=type(e).__name__
        time.sleep(.5)
    raise LocalError('Timed out waiting for '+label+(' ('+last+')' if last else ''))

def settle(seconds,process):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        if process.poll() is not None:raise LocalError('Game server exited during terrain loading')
        time.sleep(min(1,max(0,end-time.monotonic())))

def run(args):
    check_vendor();work=Path(args.workdir).expanduser().resolve();server=work/'server'
    metadata=json.loads((work/'local-test.json').read_text(encoding='utf8'))
    limit=metadata.get('ticks')
    if metadata.get('format')!=1 or metadata.get('server_jar_sha256')!=FILES['rsagi-server-local.jar'] or type(limit) is not int or limit<5 or limit>36000 or limit%5:raise LocalError('Unrecognized local test directory')
    if properties(server/'eula.txt').get('eula','').lower()!='true':raise LocalError('Read the Minecraft EULA and set eula=true in '+str(server/'eula.txt'))
    if (work/'.run-started').exists() or (work/'gateway-audit.jsonl').exists():raise LocalError('This run has already been used; prepare a fresh work directory')
    server_mod=server/'mods/rsagi-server-local.jar';client_dir=Path(metadata['client_dir']);client_mod=client_dir/'mods/rsagi-client-local.jar'
    for path,name in ((server_mod,'rsagi-server-local.jar'),(client_mod,'rsagi-client-local.jar')):
        if not path.is_file() or hashlib.sha256(path.read_bytes()).hexdigest()!=FILES[name]:raise LocalError('Installed RSAGI mod missing or changed: '+name)
    if conflicting_client_mods(client_mod.parent,client_mod):raise LocalError('Another RSAGI client mod is present')
    if not (server/'fabric-server-launch.jar').is_file():raise LocalError('Fabric server launcher is missing')
    server_settings=properties(server/'server.properties');bridge_settings=properties(server/'config/rsagi-server/runtime.properties');client_settings=properties(client_dir/'config/rsagi/runtime.properties')
    if server_settings.get('server-ip')!='127.0.0.1' or server_settings.get('server-port')!='25565' or bridge_settings.get('control.port')!='28766' or bridge_settings.get('client.control.url')!='http://127.0.0.1:25672/control' or bridge_settings.get('competition.max_logical_ticks')!=str(limit) or Path(bridge_settings.get('client.token.file','')).resolve()!=(client_dir/'config/rsagi/token').resolve() or client_settings.get('control.bind','127.0.0.1')!='127.0.0.1' or client_settings.get('control.port','25672')!='25672':
        raise LocalError('Local server or bridge configuration changed; prepare a fresh directory')
    if not re.fullmatch(r'[A-Za-z0-9_]{1,16}',args.player):raise LocalError('Invalid Minecraft player name')
    if not re.fullmatch(r'[A-Za-z_][A-Za-z0-9_]*',args.key_env):raise LocalError('Invalid API key environment variable name')
    key=os.environ.get(args.key_env)
    if not key:raise LocalError('Set the model API key in environment variable '+args.key_env)
    if not args.no_video:
        try:import PIL  # noqa: F401
        except ImportError as e:raise LocalError('Install Pillow from sdk/video-requirements.txt, or pass --no-video') from e
        if not shutil.which(args.ffmpeg) and not Path(args.ffmpeg).is_file():raise LocalError('FFmpeg not found; install it or pass --no-video')
    package=None;package_dir=None
    if args.submission_zip:
        if args.command or args.harness_dir:raise LocalError('--submission-zip cannot be combined with --command or --harness-dir')
        archive=Path(args.submission_zip).expanduser().resolve()
        if not archive.is_file() or archive.stat().st_size>20*1024*1024:raise LocalError('Submission ZIP must exist and be at most 20 MB')
        digest=hashlib.sha256()
        with archive.open('rb') as source:
            for chunk in iter(lambda:source.read(1024*1024),b''):digest.update(chunk)
        from submission_package import stage_submission
        package_dir=work/'submission';package=stage_submission(archive,package_dir,digest.hexdigest())
    for port in (25565,25672,28766,28800):
        with socket.socket() as sock:
            try:sock.bind(('127.0.0.1',port))
            except OSError as e:
                # The user's Minecraft client is expected to own its own control port.
                if port!=25672:raise LocalError('Local port already in use: '+str(port)) from e
    client_token=(client_dir/'config/rsagi/token').read_text(encoding='utf8').strip()
    client=ModClient('http://127.0.0.1:25672',client_token)
    api_key=key;del key
    env=os.environ.copy()
    for name in {args.key_env,'OPENAI_API_KEY','RSAGI_MODEL_API_KEY','DEEPSEEK_API_KEY'}:env.pop(name,None)
    java=args.java or metadata['java'];check_java(java)
    provider=OpenAIProvider(args.api_base,api_key,args.model,dialect=args.dialect,reasoning_effort=args.reasoning_effort,
        returned_models=args.returned_model,require_reasoning_tokens=not args.allow_no_reasoning_usage,proxy_url=args.proxy,stream_upstream=True,max_request_bytes=32*1024*1024+65536)
    logfile=(work/'server.log').open('ab',buffering=0);process=None;arena=None;child=None;control=None;attached=False
    try:
        private_write(work/'.run-started','started\n')
        process=subprocess.Popen([java,'-Xms256M','-Xmx2G','-jar','fabric-server-launch.jar','nogui'],cwd=server,env=env,stdin=subprocess.PIPE,stdout=logfile,stderr=subprocess.STDOUT)
        server_token=server/'config/rsagi-server/token'
        wait_for(lambda:server_token.is_file(),120,process,'server control token')
        control=NativeControl('http://127.0.0.1:28766/control',server_token.read_text(encoding='utf8').strip())
        wait_for(lambda:control('status'),180,process,'server control')
        control('flagship',args='prepare')
        def map_ready():
            result=control('flagship',args='status');state=result.get('map',{})
            if state.get('error'):raise LocalError('Map preparation failed')
            return state.get('ready') is True
        print('正在准备本地世界，这可能需要几分钟……',flush=True)
        wait_for(map_ready,1200,process,'world preparation')
        print('请启动专用 Fabric 客户端，使用以下游戏名加入 127.0.0.1:25565：'+args.player+'，并进入世界。',flush=True)
        client_state=wait_for(lambda:(lambda s:s if s.get('connected') and s.get('screen')=='none' else None)(client.status()),600,process,'Minecraft client connection')
        if client_state.get('armed'):raise LocalError('Client is already controlled; detach it or start a fresh instance')
        control('flagship',args='register alpha '+args.player)
        # The server rejects the start if the supplied player is not connected.
        camps=json.loads((server/'config/rsagi-server/flagship-map.json').read_text(encoding='utf8'))['camps']
        if len(camps)!=2:raise LocalError('Unexpected local training camp configuration')
        x=round(sum(c['spawn']['x'] for c in camps)/2);z=round(sum(c['spawn']['z'] for c in camps)/2);y=max(c['spawn']['y'] for c in camps)+8
        if any(abs(c['spawn']['x']-x)>48 or abs(c['spawn']['z']-z)>48 for c in camps):raise LocalError('Candidate camps are too far apart for terrain preloading')
        control('console',command='gamemode spectator '+args.player);control('console',command=f'tp {args.player} {x} {y} {z}')
        print('正在开局前加载地形……',flush=True);settle(90,process)
        client.attach();attached=True;control('flagship',args='synchronized-start confirm')
        wait_for(lambda:(lambda v:v if v.get('phase')=='COLLECTING' and v.get('clientBridge',{}).get('boundaryAcknowledged') else None)(control('status')),90,process,'round barrier')
        settle(60,process)
        journal=Journal(work/'gateway-audit.jsonl')
        try:arena=NativeArena(control,{'alpha':client},provider,journal=journal,tokens_per_credit=512,seconds_per_credit=10,context_bytes=32*1024*1024)
        except BaseException:journal.close();raise
        with NativeHTTPServer(arena,port=28800) as service:
            child_env=env.copy();child_env.update({'RSAGI_API_URL':service.url,'RSAGI_TEAM_TOKEN':arena.tokens['alpha'],'RSAGI_MATCH_ID':arena.match_id})
            child_env['PYTHONPATH']=str(ROOT/'sdk/src')+(os.pathsep+child_env['PYTHONPATH'] if child_env.get('PYTHONPATH') else '')
            command=args.command or [sys.executable,str(ROOT/'sdk/examples/baseline.py')]
            if package is not None:
                argv=list(package['entrypoint']);program=argv.pop(0)
                if program=='py' and argv and argv[0]=='-3':argv.pop(0)
                command=[sys.executable,*argv]
            if command and command[0]=='--':command=command[1:]
            if not command:raise LocalError('Harness command is empty')
            cwd=package_dir if package_dir is not None else (Path(args.harness_dir).expanduser().resolve() if args.harness_dir else ROOT)
            print('正在启动本地 Harness，模型调用使用你的 API 密钥。',flush=True)
            child=subprocess.Popen(command,cwd=cwd,env=child_env)
            while child.poll() is None and not arena.aborted and not arena.finished:
                if process.poll() is not None:raise LocalError('Game server stopped')
                time.sleep(.5)
            if arena.aborted:raise LocalError('Local match aborted; review local logs')
            if child.poll() is None:
                try:child.wait(timeout=30)
                except subprocess.TimeoutExpired:child.terminate();child.wait(timeout=10)
            if child.returncode!=0:raise LocalError('Harness exited unsuccessfully')
            if not arena.finished:raise LocalError('Harness exited before the match ended')
            score=control('flagship',args='score');row=score.get('teamResults',{}).get('alpha',{})
            ticks=score.get('logicalTicks');limit=metadata.get('ticks');reason=score.get('reason')
            if score.get('phase')!='FINISHED' or score.get('scoreVersion')!='rsagi-speedrun-v1' or reason not in ('GAME_TIME_LIMIT','DRAGON_DEFEATED') or type(ticks) is not int or type(limit) is not int or not 0<=ticks<=limit or (reason=='GAME_TIME_LIMIT' and ticks!=limit):raise LocalError('Server did not return a valid sealed score')
            from local_score import validate_score
            detail=validate_score(row.get('scoreBreakdown'),row.get('gameScore'))
            report={'mode':'local_training_unranked','strict_certified':False,'score_version':score['scoreVersion'],'game_score':row.get('gameScore'),'score_breakdown':detail,'review_pending':True,'logical_ticks':score.get('logicalTicks'),'reason':score.get('reason')}
            if package is not None:report['submission_sha256']=package['digest']
            private_write(work/'result.json',json.dumps(report,ensure_ascii=False,indent=2)+'\n')
            print('本局游戏分：',report['game_score'],'/ 80；解释分待审核。',flush=True)
        arena=None
        if not args.no_video:
            from rsagi_harness.round_video import export
            audits=list((server/'config/rsagi-server/runs').glob('*/audit.jsonl'))
            if len(audits)!=1:raise LocalError('Expected exactly one server audit; video not generated')
            result=export(work/'gateway-audit.jsonl',audits[0],work/'round-video.mp4',ffmpeg=args.ffmpeg)
            print('逐轮视频：',result['file'],flush=True)
        print('本地结果：',work/'result.json',flush=True)
    finally:
        if child and child.poll() is None:
            child.terminate()
            try:child.wait(timeout=10)
            except subprocess.TimeoutExpired:child.kill();child.wait()
        if arena is not None:
            try:arena.close()
            except Exception:pass
        if attached:
            try:client.release();client.detach()
            except Exception:print('无法自动释放客户端控制；如仍无法操作，请重新连接游戏。',file=sys.stderr,flush=True)
        if process and process.poll() is None:
            try:process.stdin.write(b'stop\n');process.stdin.flush();process.wait(timeout=120)
            except Exception:process.kill();process.wait()
        logfile.close()

def main(argv=None):
    parser=argparse.ArgumentParser(description=__doc__);sub=parser.add_subparsers(dest='operation',required=True)
    prep=sub.add_parser('prepare',help='Create a new local training world and install the Fabric server')
    prep.add_argument('--workdir',required=True);prep.add_argument('--client-dir',required=True);prep.add_argument('--fabric-installer',help='Optional local Fabric installer JAR');prep.add_argument('--java',default='java')
    prep.add_argument('--ticks',type=int,default=36000,help='Game tick limit; 36000 means 30 game minutes')
    play=sub.add_parser('run',help='Start a local match with the prepared client and server')
    play.add_argument('--workdir',required=True);play.add_argument('--player',required=True);play.add_argument('--java');play.add_argument('--model',default='gpt-6.1-terra')
    play.add_argument('--api-base',default='https://api.openai.com/v1');play.add_argument('--dialect',choices=('openai','deepseek'),default='openai');play.add_argument('--reasoning-effort',default='medium')
    play.add_argument('--returned-model',action='append',help='Explicitly allow an upstream model alias in responses')
    play.add_argument('--key-env',default='OPENAI_API_KEY');play.add_argument('--proxy',help='Optional local HTTP proxy for the model only')
    play.add_argument('--allow-no-reasoning-usage',action='store_true');play.add_argument('--ffmpeg',default='ffmpeg');play.add_argument('--no-video',action='store_true')
    play.add_argument('--harness-dir');play.add_argument('--command',nargs=argparse.REMAINDER,help='Harness command and arguments; defaults to the bundled baseline')
    play.add_argument('--submission-zip',help='Validate and run a participant ZIP using its submission.json entrypoint')
    args=parser.parse_args(argv)
    try:
        if args.operation=='prepare':
            if args.ticks<5 or args.ticks>36000 or args.ticks%5:raise LocalError('--ticks must be a multiple of 5 between 5 and 36000')
            prepare(args)
        else:run(args)
    except (LocalError,ValueError,OSError,subprocess.SubprocessError) as e:
        print('本地测试出错：',str(e),file=sys.stderr);return 1
    return 0
if __name__=='__main__':raise SystemExit(main())
