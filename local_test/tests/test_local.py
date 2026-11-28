import hashlib, importlib.util, io, json, os, shutil, sys, tempfile, unittest, zipfile
from pathlib import Path
from types import SimpleNamespace
from unittest.mock import patch

MODULE=Path(__file__).resolve().parents[1]/'run.py'
spec=importlib.util.spec_from_file_location('rsagi_local_test',MODULE);local=importlib.util.module_from_spec(spec);spec.loader.exec_module(local)

class PrepareTests(unittest.TestCase):
 def setUp(self):
  self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup);self.root=Path(self.temp.name)
  self.client=self.root/'client';self.client.mkdir();self.installer=self.root/'installer.jar';self.installer.write_bytes(b'test')
 def args(self):return SimpleNamespace(client_dir=str(self.client),workdir=str(self.root/'run'),java='java',fabric_installer=str(self.installer),ticks=20)
 def test_prepare_writes_separate_world_and_refuses_overwrite(self):
  a=self.args()
  def installer(command,**kwargs):
   (Path(a.workdir)/'server/fabric-server-launch.jar').write_bytes(b'fixture')
   return SimpleNamespace(returncode=0)
  with patch.object(local,'check_java'),patch.object(local.subprocess,'run',side_effect=installer):local.prepare(a)
  work=Path(a.workdir);meta=json.loads((work/'local-test.json').read_text())
  self.assertEqual(meta['ticks'],20);self.assertNotIn('key',str(meta).lower());self.assertEqual(local.properties(work/'server/eula.txt')['eula'],'false')
  self.assertEqual((self.client/'mods/rsagi-client-local.jar').read_bytes(),(local.HERE/'vendor/rsagi-client-local.jar').read_bytes())
  self.assertEqual(len((self.client/'config/rsagi/token').read_text().strip()),64)
  self.assertIn('competition.max_logical_ticks=20',(work/'server/config/rsagi-server/runtime.properties').read_text())
  with patch.object(local,'check_java'),self.assertRaises(local.LocalError):local.prepare(a)
 def test_existing_other_mod_is_not_replaced(self):
  (self.client/'mods').mkdir();(self.client/'mods/rsagi-client-older.jar').write_bytes(b'data')
  with patch.object(local,'check_java'),self.assertRaises(local.LocalError):local.prepare(self.args())
  self.assertFalse((self.root/'run').exists());self.assertEqual((self.client/'mods/rsagi-client-older.jar').read_bytes(),b'data')
 def test_non_loopback_client_settings_are_rejected(self):
  cfg=self.client/'config/rsagi';cfg.mkdir(parents=True);(cfg/'runtime.properties').write_text('control.bind=0.0.0.0\n')
  with patch.object(local,'check_java'),self.assertRaises(local.LocalError):local.prepare(self.args())
  self.assertFalse((self.root/'run').exists())
 def test_renamed_existing_client_mod_is_detected(self):
  mods=self.client/'mods';mods.mkdir()
  with zipfile.ZipFile(mods/'renamed.jar','w') as z:z.writestr('fabric.mod.json',json.dumps({'id':'rsagi_client'}))
  with patch.object(local,'check_java'),self.assertRaises(local.LocalError):local.prepare(self.args())
  self.assertFalse((self.root/'run').exists())
 def test_default_installer_download_is_hash_checked(self):
  a=self.args();a.fabric_installer=None;raw=b'fabric-installer-fixture'
  def installer(command,**kwargs):
   self.assertEqual(Path(command[2]).read_bytes(),raw)
   (Path(a.workdir)/'server/fabric-server-launch.jar').write_bytes(b'fixture')
   return SimpleNamespace(returncode=0)
  with patch.object(local,'check_java'),patch.object(local,'INSTALLER_SHA512',hashlib.sha512(raw).hexdigest()),patch.object(local.request,'urlopen',return_value=io.BytesIO(raw)),patch.object(local.subprocess,'run',side_effect=installer):local.prepare(a)
  self.assertEqual((Path(a.workdir)/'fabric-installer-1.1.2.jar').read_bytes(),raw)
 def test_wrong_installer_hash_fails_before_execution(self):
  a=self.args();a.fabric_installer=None
  with patch.object(local,'check_java'),patch.object(local.request,'urlopen',return_value=io.BytesIO(b'wrong')),patch.object(local.subprocess,'run') as launch:
   with self.assertRaisesRegex(local.LocalError,'checksum'):local.prepare(a)
   launch.assert_not_called()

class RunTests(unittest.TestCase):
 def setUp(self):
  self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup);root=Path(self.temp.name);self.work=root/'run';self.server=self.work/'server';self.server.mkdir(parents=True)
  self.client=root/'client';cfg=self.client/'config/rsagi';cfg.mkdir(parents=True);(cfg/'token').write_text('a'*64);(cfg/'runtime.properties').write_text('control.bind=127.0.0.1\ncontrol.port=25672\n')
  (self.client/'mods').mkdir();shutil.copyfile(local.HERE/'vendor/rsagi-client-local.jar',self.client/'mods/rsagi-client-local.jar')
  (self.server/'mods').mkdir();shutil.copyfile(local.HERE/'vendor/rsagi-server-local.jar',self.server/'mods/rsagi-server-local.jar');(self.server/'fabric-server-launch.jar').write_bytes(b'fixture')
  (self.server/'eula.txt').write_text('eula=true\n');sc=self.server/'config/rsagi-server';sc.mkdir(parents=True);(sc/'token').write_text('b'*64)
  (self.server/'server.properties').write_text('server-ip=127.0.0.1\nserver-port=25565\n');(sc/'runtime.properties').write_text('control.port=28766\nclient.control.url=http://127.0.0.1:25672/control\ncompetition.max_logical_ticks=20\nclient.token.file='+str(cfg/'token')+'\n')
  (sc/'flagship-map.json').write_text(json.dumps({'camps':[{'spawn':{'x':0,'y':70,'z':0}},{'spawn':{'x':40,'y':70,'z':40}}]}))
  (self.work/'local-test.json').write_text(json.dumps({'format':1,'client_dir':str(self.client),'java':'java','ticks':20,'server_jar_sha256':local.FILES['rsagi-server-local.jar']}))
 def args(self):return SimpleNamespace(workdir=str(self.work),player='Fixture',java=None,model='test-model',api_base='http://127.0.0.1:9999',dialect='openai',reasoning_effort='medium',returned_model=None,key_env='OPENAI_API_KEY',proxy=None,allow_no_reasoning_usage=False,ffmpeg='ffmpeg',no_video=True,harness_dir=None,command=None,submission_zip=None)
 def test_run_keeps_provider_key_from_child_and_writes_valid_result(self):
  proc_calls=[];client_calls=[]
  class Client:
   def __init__(self,*a):pass
   def status(self):return {'connected':True,'screen':'none','armed':False}
   def attach(self):client_calls.append('attach')
   def release(self):client_calls.append('release')
   def detach(self):client_calls.append('detach')
  score={'progress':{'score':5,'observed_score':5,'route_floor_bonus':0,'milestones':['basic_materials']},'dragon_damage':0,'dragon_score':0,'initial_crystals':0,'crystal_score':0,'game_score':5}
  class Control:
   def __init__(self,*a):pass
   def __call__(self,op,**fields):
    if op=='status':return {'phase':'COLLECTING','clientBridge':{'boundaryAcknowledged':True}}
    if op=='flagship' and fields.get('args')=='status':return {'map':{'ready':True}}
    if op=='flagship' and fields.get('args')=='score':return {'phase':'FINISHED','reason':'GAME_TIME_LIMIT','scoreVersion':'rsagi-speedrun-v1','logicalTicks':20,'teamResults':{'alpha':{'gameScore':5,'scoreBreakdown':score}}}
    return {}
  class Process:
   def __init__(self,cmd,**kwargs):self.command=cmd;self.kwargs=kwargs;self.returncode=None;self.stdin=io.BytesIO();self.child='RSAGI_API_URL' in kwargs.get('env',{});proc_calls.append(self)
   def poll(self):
    if self.child:self.returncode=0
    return self.returncode
   def wait(self,timeout=None):self.returncode=0;return 0
   def terminate(self):self.returncode=0
   def kill(self):self.returncode=-9
  class Arena:
   def __init__(self,*a,**kw):self.finished=True;self.aborted=False;self.tokens={'alpha':'team-secret'};self.match_id='match-test';self.journal=kw['journal']
   def close(self):self.journal.close()
  class HTTP:
   def __init__(self,arena,port):self.arena=arena;self.url='http://127.0.0.1:28800'
   def __enter__(self):return self
   def __exit__(self,*a):self.arena.close()
  class Socket:
   def __enter__(self):return self
   def __exit__(self,*a):pass
   def bind(self,*a):pass
  archive=self.work.parent/'team.zip'
  with zipfile.ZipFile(archive,'w') as z:
   z.writestr('submission.json',json.dumps({'manifest_version':1,'api_version':'0.3.0','entrypoint':['python3','main.py']}));z.writestr('main.py','pass')
  args=self.args();args.submission_zip=str(archive)
  with patch.dict(os.environ,{'OPENAI_API_KEY':'fake-private-key'}),patch.object(local,'check_java'),patch.object(local,'settle'),patch.object(local,'ModClient',Client),patch.object(local,'NativeControl',Control),patch.object(local,'NativeArena',Arena),patch.object(local,'NativeHTTPServer',HTTP),patch.object(local,'OpenAIProvider',return_value=object()),patch.object(local.subprocess,'Popen',Process),patch.object(local.socket,'socket',return_value=Socket()):
   local.run(args)
  self.assertEqual(len(proc_calls),2)
  self.assertNotIn('OPENAI_API_KEY',proc_calls[0].kwargs['env']);self.assertNotIn('OPENAI_API_KEY',proc_calls[1].kwargs['env'])
  self.assertEqual(client_calls,['attach','release','detach'])
  self.assertEqual(proc_calls[1].command,[sys.executable,'main.py']);self.assertEqual(proc_calls[1].kwargs['cwd'],(self.work/'submission').resolve())
  result=json.loads((self.work/'result.json').read_text());self.assertEqual(result['game_score'],5);self.assertFalse(result['strict_certified']);self.assertEqual(len(result['submission_sha256']),64)
 def test_eula_must_be_explicitly_accepted(self):
  (self.server/'eula.txt').write_text('eula=false\n')
  with self.assertRaisesRegex(local.LocalError,'EULA'):local.run(self.args())
 def test_changed_server_mod_is_rejected(self):
  (self.server/'mods/rsagi-server-local.jar').write_bytes(b'changed')
  with self.assertRaisesRegex(local.LocalError,'changed'):local.run(self.args())
  self.assertFalse((self.work/'.run-started').exists())
 def test_submission_rejects_path_traversal_before_server_start(self):
  archive=self.work.parent/'unsafe.zip'
  with zipfile.ZipFile(archive,'w') as z:
   z.writestr('submission.json',json.dumps({'manifest_version':1,'api_version':'0.3.0','entrypoint':['python3','main.py']}));z.writestr('../escape.py','bad')
  args=self.args();args.submission_zip=str(archive)
  with patch.dict(os.environ,{'OPENAI_API_KEY':'fake-private-key'}),patch.object(local.subprocess,'Popen') as popen:
   with self.assertRaises(ValueError):local.run(args)
   popen.assert_not_called()
  self.assertFalse((self.work.parent/'escape.py').exists())

if __name__=='__main__':unittest.main()
