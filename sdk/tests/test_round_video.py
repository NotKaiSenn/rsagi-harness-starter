import base64,hashlib,importlib.util,io,json,sys,tempfile,unittest
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/'src'))
from rsagi_harness.round_video import TraceError,collect_rounds,frames_for_round,choose_font,presentation

def journal(path,events):
 prev='0'*64;lines=[]
 for seq,event in enumerate(events,1):
  payload=json.dumps(event,ensure_ascii=False,separators=(',',':'))
  digest=hashlib.sha256((str(seq)+'|'+prev+'|'+payload).encode()).hexdigest()
  lines.append(json.dumps({'sequence':seq,'previous':prev,'payload':payload,'hash':digest},ensure_ascii=False));prev=digest
 path.write_text('\n'.join(lines)+'\n',encoding='utf8')

class VideoTraceTest(unittest.TestCase):
 @unittest.skipIf(importlib.util.find_spec("PIL") is None,"optional Pillow not installed")
 def test_original_frame_and_confirmed_action_are_correlated(self):
  from PIL import Image
  with tempfile.TemporaryDirectory() as td:
   root=Path(td);buf=io.BytesIO();Image.new('RGB',(1280,720),'#294331').save(buf,format='PNG');raw=buf.getvalue();sha=hashlib.sha256(raw).hexdigest()
   url='data:image/png;base64,'+base64.b64encode(raw).decode()
   gateway=[{'type':'PARTICIPANT_COMMIT','data':{'team':'alpha','round':1,'path':'/v1/wait','body':{'round_id':1}}},
    {'type':'MODEL_REQUEST','data':{'team':'alpha','round':2,'credits':2,'frame':{'sha256':sha},'messages':[{'role':'user','content':[{'type':'image_url','image_url':{'url':url}}]}]}},
    {'type':'MODEL_RESPONSE','data':{'team':'alpha','round':2,'response':{'choices':[{'message':{'content':'{"action":{"vel":[1,0,0]},"why":"前进"}'}}], 'usage':{'prompt_tokens':100,'completion_tokens':23,'completion_tokens_details':{'reasoning_tokens':7}}}}},
    {'type':'PARTICIPANT_COMMIT','data':{'team':'alpha','round':3,'path':'/v1/wait'}}]
   server=[{'type':'WAIT_SUBMITTED','data':{'team':'alpha','round':'1'}},{'type':'ROUND_COMPLETE','data':{'round':1}},
    {'type':'ACTION_SUBMITTED','data':{'team':'alpha','round':'2','action':'ACT','forward':'1'}},{'type':'ROUND_COMPLETE','data':{'round':2}},
    {'type':'WAIT_SUBMITTED','data':{'team':'alpha','round':'3'}},{'type':'ROUND_COMPLETE','data':{'round':3}}]
   g=root/'g.jsonl';s=root/'s.jsonl';journal(g,gateway);journal(s,server)
   rows=collect_rounds(g,s,'alpha',root)
   self.assertEqual(len(rows),3);self.assertIsNone(rows[0]['frame']);self.assertNotIn('wait_frame',rows[0]);self.assertEqual(rows[0]['action']['action'],'WAIT')
   self.assertEqual(rows[1]['frame'].read_bytes(),raw);self.assertTrue(rows[1]['completed']);self.assertEqual(rows[1]['action']['forward'],'1')
   self.assertIn('前进',rows[1]['response']);self.assertGreaterEqual(len(list(frames_for_round(rows[1],choose_font()))),1)
   shown=presentation(rows[1]);self.assertIn('2 份',shown['meter']);self.assertIn('输出 23',shown['meter']);self.assertIn('推理 7',shown['meter'])
   self.assertEqual(shown['why'],'前进');self.assertIn('未提供',shown['reasoning']);self.assertIn('前后移动：1',shown['action'])
   self.assertNotIn('why',shown['action']);self.assertEqual(presentation(rows[0])['meter'],'本轮未调用模型')
   self.assertIsNone(rows[2]['frame']);self.assertEqual(rows[2]['wait_frame'],rows[1]['frame']);self.assertEqual(len(list(frames_for_round(rows[2],choose_font()))),1)
 def test_tampered_journal_is_rejected(self):
  with tempfile.TemporaryDirectory() as td:
   root=Path(td);g=root/'g';s=root/'s';journal(g,[{'type':'PARTICIPANT_COMMIT','data':{'team':'alpha','round':1,'path':'/v1/wait'}}]);journal(s,[{'type':'ROUND_COMPLETE','data':{'round':1}}])
   g.write_text(g.read_text().replace('/v1/wait','/v1/fake'))
   with self.assertRaises(TraceError):collect_rounds(g,s,'alpha',root)
 def test_observation_hash_mismatch_is_rejected(self):
  with tempfile.TemporaryDirectory() as td:
   root=Path(td);raw=b'\x89PNG\r\n\x1a\nnot-a-real-image';url='data:image/png;base64,'+base64.b64encode(raw).decode()
   journal(root/'g',[{'type':'MODEL_REQUEST','data':{'team':'alpha','round':1,'frame':{'sha256':'0'*64},'messages':[{'role':'user','content':[{'type':'image_url','image_url':{'url':url}}]}]}}]);journal(root/'s',[])
   with self.assertRaises(TraceError):collect_rounds(root/'g',root/'s','alpha',root)
if __name__=='__main__':unittest.main()
