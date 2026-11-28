"""Native participant service: FrameClock owns balances; the host owns perception/history.

No Minecraft launch, world query, semantic memory or CLI quota fallback. The
OpenAI endpoint is a deliberately closed chat-completion transport, not a general
purpose proxy. All game-side changes go through the private owner-thread queue.
"""
from __future__ import annotations
import base64, copy, hashlib, hmac, http.client, json, os, re, secrets, sys, threading, time
from pathlib import Path
from urllib.parse import urlencode, urlsplit
ROOT=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(ROOT/'sdk/src'))
from rsagi_harness.control import control_settings, native_fields
from rsagi_harness.protocol import API_VERSION, PERCEPTION_POLICY, ProtocolError, require, shape, integer, identifier, validate_model_decision

SENTINEL=[{'role':'user','content':'rsagi:observe'}]
RULES='''Control your own Minecraft player using only original attached first-person images, visible HUD/GUI/F3 and native sound subtitle text. No external tools, retrieval, stored notes or classical planning. Return exactly one JSON decision with action and a short why (<=300 characters), not private chain of thought. Compact action: {"vel":[forward,right,turn]} each -1..1; optional look:[relative yaw,pitch] in degrees, do:none/mine/attack/use/hold_use, ticks:1..80 default5, slot:1..9, mode:walk/sprint/sneak, jump:boolean. {} stops old controls. Other actions: {"type":"WAIT"}, {"type":"KEY_PRESS","key":"f3"|"inventory"|"escape"}, {"type":"GUI_CLICK","x":0..1279,"y":0..719,"button":"left"|"right","shift":boolean}, {"type":"CHAT","text":"normal chat without slash commands"}. Example {"action":{"vel":[0,0,0.1]},"why":"Turn slightly to inspect the visible opening."}. Optional harness_update:{roles:[observer,reasoner,actor,reviewer subset],next_call_credits:1..16} may reorganize the next call, without encoding world notes.'''

def opaque(prefix):return prefix+'_'+secrets.token_hex(16)
def unique_json(raw):
    def unique(pairs):
        value={}
        for key,item in pairs:
            if key in value:raise ValueError('Duplicate JSON key')
            value[key]=item
        return value
    return json.loads(raw,object_pairs_hook=unique,parse_constant=lambda _:(_ for _ in ()).throw(ValueError('Nonfinite JSON')))

class ControlError(RuntimeError):pass
class NativeControl:
    """Organizer-private HTTP adapter; credentials never reach participant responses."""
    def __init__(self,url,token):
        self.url=urlsplit(url)
        if self.url.scheme not in ('http','https') or not self.url.hostname or self.url.username or self.url.password or self.url.query or self.url.fragment:
            raise ValueError('Plain organizer control endpoint required')
        if not re.fullmatch('[0-9a-f]{64}',token):raise ValueError('Invalid organizer token')
        self.token=token
    def __call__(self,op,**fields):
        connection=(http.client.HTTPSConnection if self.url.scheme=='https' else http.client.HTTPConnection)(self.url.hostname,self.url.port,timeout=19)
        try:
            connection.request('POST',self.url.path or '/control',urlencode({'op':op,**fields}).encode(),{'Authorization':'Bearer '+self.token,'Content-Type':'application/x-www-form-urlencoded'})
            response=connection.getresponse();raw=response.read(2*1024*1024+1)
            if len(raw)>2*1024*1024:raise ControlError('CONTROL_RESPONSE_TOO_LARGE')
            value=unique_json(raw)
            if response.status!=200 or value.get('ok') is not True:raise ControlError(str(value.get('error','CONTROL_FAILED')))
            return value['result']
        finally:connection.close()

class Journal:
    """Organizer-only original records, exclusive creation; never reused as retrieval."""
    def __init__(self,path):
        self.lock=threading.Lock();self.sequence=0;self.previous='0'*64
        self.file=os.fdopen(os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL,0o600),'w',encoding='utf-8')
    def write(self,kind,data):
        with self.lock:
            payload=json.dumps({'type':kind,'data':data},ensure_ascii=False,separators=(',',':'),allow_nan=False)
            self.sequence+=1;digest=hashlib.sha256((str(self.sequence)+'|'+self.previous+'|'+payload).encode()).hexdigest()
            self.file.write(json.dumps({'sequence':self.sequence,'previous':self.previous,'hash':digest,'payload':payload},ensure_ascii=False)+'\n');self.file.flush();os.fsync(self.file.fileno());self.previous=digest
    def close(self):
        with self.lock:self.file.close()

def capture_message(client):
    frame=client.capture();receipt=frame.receipt
    expected={'frame_id','client_ticks','width','height','sha256','source','display_mode','sound_observation','sound_hints','sound_subtitles_in_image'}
    require(type(receipt) is dict and set(receipt)==expected,'INVALID_NATIVE_RECEIPT',502)
    require(receipt['source']=='vanilla_gpu_render_target' and receipt['width']==1280 and receipt['height']==720 and receipt['sound_observation']=='native_subtitle_text_v1' and receipt['sound_subtitles_in_image'] is False,'INVALID_NATIVE_CAPTURE',502)
    hints=receipt['sound_hints']
    require(type(hints) is list and len(hints)<=128 and all(type(s) is str for s in hints) and sum(len(s.encode()) for s in hints)<=8192,'INVALID_NATIVE_SOUND_HINTS',502)
    require(type(receipt['client_ticks']) is int and receipt['client_ticks']>=0 and type(receipt['frame_id']) is str and re.fullmatch(r'frame-[0-9]{8}',receipt['frame_id']) is not None,'INVALID_NATIVE_FRAME_ID',502)
    require(frame.png.startswith(b'\x89PNG\r\n\x1a\n') and hashlib.sha256(frame.png).hexdigest()==receipt['sha256'],'NATIVE_FRAME_CHECKSUM_MISMATCH',502)
    return {'role':'user','content':[{'type':'text','text':'Original native sound_hints: '+json.dumps(hints,ensure_ascii=False)},{'type':'image_url','image_url':{'url':'data:image/png;base64,'+base64.b64encode(frame.png).decode(),'detail':'high'}}]},receipt

def executable(decision):
    action=decision['action'];kind=action.get('type')
    if kind is None:
        fields=native_fields(action);fields['action']=fields.pop('type')
    else:
        fields={key:str(value).lower() if type(value) is bool else str(value) for key,value in action.items() if key!='type'};fields['action']=kind
    fields['why']=decision.get('why') or decision['explanation']['reason'][:300]
    return fields

class NativeArena:
    """One locked match. Participants never possess private client/server control keys."""
    def __init__(self,control,clients,provider,*,team_tokens=None,prompts=None,journal=None,tokens_per_credit=512,seconds_per_credit=10,context_bytes=128*1024*1024,poll_interval=.05):
        require(1<=len(clients)<=16,'INVALID_ROSTER')
        for team in clients:require(re.fullmatch(r'[A-Za-z0-9_-]{1,64}',team) is not None,'INVALID_TEAM')
        require(type(tokens_per_credit) is int and tokens_per_credit>0 and type(seconds_per_credit) in (int,float) and 0<seconds_per_credit<=60,'INVALID_QUOTA')
        self.control=control;self.clients=dict(clients);self.provider=provider;self.journal=journal
        self.tokens=team_tokens or {team:secrets.token_urlsafe(32) for team in clients}
        require(set(self.tokens)==set(clients) and len(set(self.tokens.values()))==len(clients) and all(type(v) is str and 16<=len(v)<=256 and not any(c in v for c in '\r\n') for v in self.tokens.values()),'INVALID_TEAM_CREDENTIALS')
        self.prompts=prompts or {};require(set(self.prompts)<=set(clients) and all(type(v) is str and len(v.encode())<=32768 for v in self.prompts.values()),'INVALID_APPROVED_PROMPT')
        self.condition=threading.Condition(threading.RLock());self.match_id=opaque('native');self.operations={};self.revisions={};self.idempotency={};self.workers=[]
        self.closed=False;self.aborted=False;self.finished=False;self.stepping=False;self.round_id=0;self.logical_tick=0;self.snapshot=None
        self.tokens_per_credit=tokens_per_credit;self.seconds_per_credit=seconds_per_credit;self.context_bytes=context_bytes;self.poll_interval=poll_interval
        self.teams={}
        for team in clients:
            revision=opaque('revision');self.revisions[revision]={'team':team,'roles':['actor'],'next_call_credits':4}
            self.teams[team]={'revision':revision,'disposition':'OPEN','operation':None,'receipt':None,'observation_ref':None,'history':[]}
        self._publish(control('status'),initial=True)
        self.thread=threading.Thread(target=self._poll,name='rsagi-native-coordinator',daemon=True);self.thread.start()
    def _record(self,kind,data):
        if self.journal:self.journal.write(kind,data)
    def authenticate(self,header):
        require(type(header) is str and header.startswith('Bearer '),'UNAUTHORIZED',401)
        for team,credential in self.tokens.items():
            if hmac.compare_digest(header[7:].encode('utf-8'),credential.encode('utf-8')):return team
        raise ProtocolError('UNAUTHORIZED',401)
    def _publish(self,status,initial=False):
        require(status.get('phase') in ('COLLECTING','FINISHED','ABORTED') and set(status.get('roster',{}))==set(self.teams),'NATIVE_MATCH_NOT_ARMED_OR_ROSTER_MISMATCH',409)
        require(status.get('clientBridge',{}).get('enabled') is True,'CLIENT_BRIDGE_REQUIRED',409)
        if status['phase']=='COLLECTING':require(status['clientBridge'].get('boundaryAcknowledged') is True,'CLIENT_BOUNDARY_NOT_ACKNOWLEDGED',409)
        if initial:
            require(status['phase']=='COLLECTING' and status.get('round')==1 and not status.get('reservations') and not status.get('ready'),'MATCH_MUST_START_FRESH',409)
        self.snapshot=copy.deepcopy(status);self.round_id=status['round'];self.logical_tick=status['logicalTicks'];self.finished=status['phase']=='FINISHED';self.aborted=status['phase']=='ABORTED'
        if not self.finished and not self.aborted:
            for state in self.teams.values():state.update(disposition='OPEN',operation=None,receipt=None,observation_ref=opaque('observation'))
        self.stepping=False;self.condition.notify_all() if not initial else None
    def _poll(self):
        while True:
            with self.condition:
                if self.closed or self.aborted or self.finished:return
            try:
                status=self.control('status')
                with self.condition:
                    if self.closed or self.aborted:return
                    if status['phase']=='ABORTED':self._abort('NATIVE_MATCH_ABORTED');return
                    if status['phase']=='FINISHED' or (self.stepping and status['phase']=='COLLECTING' and status['round']>self.round_id and status['clientBridge']['boundaryAcknowledged']):self._publish(status)
                    elif not self.stepping and status.get('round')!=self.round_id:raise ControlError('UNEXPECTED_EXTERNAL_ADVANCE')
            except Exception:self._abort('NATIVE_CONTROL_FAULT');return
            time.sleep(self.poll_interval)
    def _abort(self,reason):
        with self.condition:
            if self.aborted:return
            self.aborted=True;self.stepping=False
            for op in self.operations.values():
                if op['status']=='PENDING':op.update(status='FAILED',error='MATCH_ABORTED')
            self.condition.notify_all()
        try:self.control('abort',reason=reason)
        except Exception:pass
        for client in self.clients.values():
            try:client.release()
            except Exception:pass
        try:self._record('GLOBAL_ABORT',{'reason':reason,'round':self.round_id})
        except Exception:pass
    def _round(self,team):
        state=self.teams[team];policy=self.revisions[state['revision']]
        return {'mode':'native_training','phase':'ABORTED' if self.aborted else ('FINISHED' if self.finished else ('STEPPING' if self.stepping else 'COLLECTING')),'round_id':self.round_id,'logical_tick':self.logical_tick,'available_credits':self.snapshot['credits'][team],
          'observation_ref':None if self.finished else state['observation_ref'],'harness_revision':state['revision'],'recommended_call_credits':policy['next_call_credits'],'active_operation_id':state['operation'],'disposition':state['disposition'],'finished':self.finished}
    def _current(self,team,round_id):
        integer(round_id,1);require(not self.aborted,'MATCH_ABORTED',503);require(not self.finished,'MATCH_FINISHED',409)
        require(not self.stepping and round_id==self.round_id,'ROUND_MISMATCH',409);return self.teams[team]
    def _operation(self,team,operation_id):
        op=self.operations.get(operation_id);require(op is not None and op['team']==team,'NOT_FOUND',404)
        return {key:copy.deepcopy(op[key]) for key in ('mode','operation_id','round_id','status','receipt_id','proposed_revision_id','usage','error')}
    def _receipt(self,team,round_id,receipt_id):
        state=self._current(team,round_id);identifier(receipt_id)
        require(state['disposition']=='DECIDED' and state['receipt']==receipt_id,'INVALID_RECEIPT',409)
        op=self.operations[state['operation']];require(op['status']=='SUCCEEDED','INVALID_RECEIPT',409);return state,op
    def dispatch(self,team,method,path,body=None,request_id=None):
        with self.condition:
            require(team in self.teams,'UNAUTHORIZED',401)
            if method=='GET':
                if path=='/v1/session':return 200,{'api_version':API_VERSION,'mode':'native_training','match_id':self.match_id,'team_id':team,'perception_policy':PERCEPTION_POLICY,'ticks_per_round':5,'rounds_per_logical_second':4,'credit_cap':16,'tokens_per_credit':self.tokens_per_credit,'seconds_per_credit':self.seconds_per_credit,'max_model_calls_per_round':1,'f3_allowed':True,'screen':{'width':1280,'height':720},'character_control':control_settings(),'model':'rsagi','capabilities':{'human_view_capture':True,'native_game_execution':True,'real_model':getattr(self.provider,'real_model',False),'generation_cap_requested':True,'strict_certified':False,'self_organization_config':True,'arbitrary_code_hot_update':False}}
                if path=='/v1/round':return 200,self._round(team)
                if path.startswith('/v1/decisions/'):return 200,self._operation(team,path.removeprefix('/v1/decisions/'))
                if path=='/v1/models':return 200,{'object':'list','data':[{'id':'rsagi','object':'model','created':0,'owned_by':'rsagi'}]}
                raise ProtocolError('NOT_FOUND',404)
            require(method=='POST','METHOD_NOT_ALLOWED',405)
            require(path in ('/v1/decisions','/v1/wait','/v1/ready','/v1/harness/activate','/v1/chat/completions'),'NOT_FOUND',404)
            require(type(request_id) is str and re.fullmatch(r'[A-Za-z0-9_-]{8,128}',request_id) is not None,'IDEMPOTENCY_KEY_REQUIRED')
            fingerprint=json.dumps([method,path,body],sort_keys=True,separators=(',',':'),allow_nan=False);key=(team,request_id)
            if key in self.idempotency:
                prior=self.idempotency[key];require(prior[0]==fingerprint,'IDEMPOTENCY_CONFLICT',409)
                if path=='/v1/chat/completions':return self._await_completion(team,prior[1][1]['operation_id'])
                return copy.deepcopy(prior[1])
            if path=='/v1/chat/completions':
                shape(body,['model','messages','rsagi'],['stream','n'])
                require(body['model']=='rsagi' and body['messages']==SENTINEL and body.get('stream',False) is False and type(body.get('n',1)) is int and body.get('n',1)==1,'UNSUPPORTED_COMPLETION_OPTIONS')
                body=body['rsagi']
            if path in ('/v1/decisions','/v1/chat/completions'):
                shape(body,['round_id','observation_ref','credits','harness_revision']);state=self._current(team,body['round_id'])
                require(state['disposition']=='OPEN','ROUND_ALREADY_RESERVED_OR_READY',409)
                require(body['observation_ref']==state['observation_ref'],'OBSERVATION_MISMATCH',409);require(body['harness_revision']==state['revision'],'HARNESS_REVISION_MISMATCH',409)
                integer(body['credits'],1,16)
                require(body['credits']<=self.snapshot['credits'][team],'INSUFFICIENT_CREDITS',409)
                # One authoritative debit: Java FrameClock. No Python credit grant or refund.
                try:self.snapshot=self.control('reserve',team=team,round=self.round_id,credits=body['credits'])
                except Exception as ex:
                    if 'INSUFFICIENT_CREDITS' in str(ex) or 'spending exceeds balance' in str(ex):raise ProtocolError('INSUFFICIENT_CREDITS',409) from None
                    self._abort('NATIVE_RESERVATION_FAULT');raise ProtocolError('MATCH_ABORTED',503) from None
                operation_id=opaque('decision');state.update(disposition='PENDING',operation=operation_id)
                self.operations[operation_id]={'mode':'native_training','operation_id':operation_id,'team':team,'round_id':self.round_id,'status':'PENDING','receipt_id':None,'proposed_revision_id':None,'usage':None,'error':None,'credits_spent':body['credits'],'parent_revision':state['revision']}
                result=(202,{'mode':'native_training','operation_id':operation_id,'status':'PENDING'});self.idempotency[key]=(fingerprint,copy.deepcopy(result))
                worker=threading.Thread(target=self._compute,args=(operation_id,),name='rsagi-model-'+team,daemon=True);self.workers.append(worker);worker.start()
                return self._await_completion(team,operation_id) if path=='/v1/chat/completions' else result
            if path=='/v1/wait':
                shape(body,['round_id']);state=self._current(team,body['round_id']);require(state['disposition']=='OPEN','ROUND_ALREADY_RESERVED_OR_READY',409)
                try:self.snapshot=self.control('wait',team=team,round=self.round_id)
                except Exception:self._abort('NATIVE_WAIT_FAULT');raise ProtocolError('MATCH_ABORTED',503) from None
                state['disposition']='READY';result=(200,{'mode':'native_training','accepted_round':self.round_id,'disposition':'READY'})
            elif path=='/v1/ready':
                shape(body,['round_id','receipt_id']);state,op=self._receipt(team,body['round_id'],body['receipt_id'])
                try:self.snapshot=self.control('submit',team=team,round=self.round_id,**executable(op['decision']))
                except Exception:self._abort('NATIVE_ACTION_FAULT');raise ProtocolError('MATCH_ABORTED',503) from None
                state['disposition']='READY';result=(200,{'mode':'native_training','accepted_round':self.round_id,'disposition':'READY'})
            else:
                shape(body,['round_id','receipt_id','revision_id']);state,op=self._receipt(team,body['round_id'],body['receipt_id']);identifier(body['revision_id'])
                require(body['revision_id']==op['proposed_revision_id'] and body['revision_id'] in self.revisions and state['revision']==op['parent_revision'],'INVALID_REVISION',409)
                state['revision']=body['revision_id'];result=(200,{'mode':'native_training','accepted_round':self.round_id,'disposition':'REVISION_ACTIVATED'})
            self.idempotency[key]=(fingerprint,copy.deepcopy(result));self._record('PARTICIPANT_COMMIT',{'team':team,'round':self.round_id,'path':path,'body':body});self._advance_if_complete();return result
    def _await_completion(self,team,operation_id):
        op=self.operations[operation_id]
        while op['status']=='PENDING' and not self.closed and not self.aborted:self.condition.wait(timeout=.5)
        require(not self.aborted and not self.closed,'MATCH_ABORTED',503)
        require(op['status']=='SUCCEEDED',op.get('error') or 'MODEL_FAILED',422)
        result=copy.deepcopy(op['completion']);result['model']='rsagi'
        result['choices'][0]['message'].pop('reasoning_content',None)
        result['rsagi']={key:op[key] for key in ('operation_id','round_id','receipt_id','proposed_revision_id')};return 200,result
    def _compute(self,operation_id):
        try:
            with self.condition:
                op=self.operations[operation_id];team=op['team'];state=self.teams[team]
                if self.closed or self.aborted:return
                round_id=op['round_id'];policy=copy.deepcopy(self.revisions[op['parent_revision']])
            message,receipt=capture_message(self.clients[team])
            with self.condition:
                if self.closed or self.aborted:return
                # Preserve originals, never summaries or RAG. The role instruction contains no world notes.
                state['history'].append(message)
                messages=[{'role':'system','content':RULES+'\nApproved team Harness instructions:\n'+self.prompts.get(team,'')+'\nCurrent model-selected roles: '+json.dumps(policy['roles'])},*state['history']]
                require(len(json.dumps(messages,ensure_ascii=False).encode())<=self.context_bytes,'CONTEXT_LIMIT_NO_TRUNCATION',409)
                self._record('MODEL_REQUEST',{'team':team,'round':round_id,'credits':op['credits_spent'],'frame':receipt,'messages':messages})
            started=time.monotonic()
            response=self.provider.complete(messages,op['credits_spent']*self.tokens_per_credit,op['credits_spent']*self.seconds_per_credit)
            elapsed=time.monotonic()-started
            with self.condition:
                if self.closed or self.aborted or op['status']!='PENDING':return
                op['completion']=response;usage=response['usage'];op['usage']={'kind':'provider','input_tokens':usage['prompt_tokens'],'output_tokens':usage['completion_tokens'],'reasoning_tokens':usage.get('completion_tokens_details',{}).get('reasoning_tokens',0)}
                state['history'].append({'role':'assistant','content':response['choices'][0]['message']['content']})
                self._record('MODEL_RESPONSE',{'team':team,'round':round_id,'elapsed_seconds':elapsed,'response':response})
                try:decision=validate_model_decision(unique_json(response['choices'][0]['message']['content']))
                except (ValueError,ProtocolError):
                    op.update(status='FAILED',error='MODEL_OUTPUT_REJECTED')
                    # Metered but unusable output consumes its debit and explicitly releases old input.
                    self.snapshot=self.control('submit',team=team,round=round_id,action='ACT',why='Host release: metered model output rejected.',**{k:v for k,v in native_fields({}).items() if k!='type'})
                    state['disposition']='READY';self.condition.notify_all();self._advance_if_complete();return
                op.update(status='SUCCEEDED',receipt_id=opaque('receipt'),decision=decision);state.update(disposition='DECIDED',receipt=op['receipt_id'])
                update=decision.get('harness_update')
                if update is not None:
                    revision=opaque('revision');op['proposed_revision_id']=revision;self.revisions[revision]={'team':team,**copy.deepcopy(update),'parent':op['parent_revision'],'source_operation':operation_id}
                self.condition.notify_all()
        except Exception:self._abort('MODEL_OR_PERCEPTION_FAULT')
    def _advance_if_complete(self):
        if self.closed or self.aborted or self.finished or self.stepping:return
        if all(state['disposition']=='READY' for state in self.teams.values()):
            self.stepping=True
            try:self.control('advance')
            except Exception:self._abort('NATIVE_ADVANCE_FAULT')
    def close(self):
        if not self.finished:self._abort('GATEWAY_CLOSED')
        with self.condition:self.closed=True;self.condition.notify_all()
        self.thread.join(timeout=2)
        if self.journal:self.journal.close()
