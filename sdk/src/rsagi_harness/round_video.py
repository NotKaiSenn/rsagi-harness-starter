"""Render a faithful, private round-by-round video from organizer audit journals.

Each model screenshot is verified against its recorded SHA-256. WAIT rounds do
not invent an observation. The server audit distinguishes submitted actions
from rounds that actually completed. This is a sequence of decision snapshots,
not a continuous ReplayMod camera rendering.
"""
from __future__ import annotations
import argparse,base64,hashlib,io,json,math,os,re,subprocess,sys,tempfile
from pathlib import Path

class TraceError(ValueError):pass

def read_chain(path: Path):
    previous='0'*64;sequence=0
    with Path(path).open('r',encoding='utf8') as f:
        for line in f:
            try:row=json.loads(line);payload=row['payload'];number=row['sequence']
            except (ValueError,KeyError,TypeError) as e:raise TraceError('Invalid audit record') from e
            if type(number) is not int or number!=sequence+1 or row.get('previous')!=previous or not isinstance(payload,str):raise TraceError('Audit chain order mismatch')
            digest=hashlib.sha256((str(number)+'|'+previous+'|'+payload).encode()).hexdigest()
            if row.get('hash')!=digest:raise TraceError('Audit chain hash mismatch')
            try:value=json.loads(payload)
            except ValueError as e:raise TraceError('Invalid audit payload') from e
            if not isinstance(value,dict) or not isinstance(value.get('data'),dict):raise TraceError('Invalid audit event')
            sequence=number;previous=digest;yield value

def collect_rounds(gateway: Path,server: Path,team: str,frame_dir: Path):
    if not re.fullmatch(r'[A-Za-z0-9_-]{1,64}',team):raise TraceError('Invalid team')
    rounds={}
    def row(n):
        if type(n) is not int or n<1 or n>10_000_000:raise TraceError('Invalid round number')
        return rounds.setdefault(n,{'round':n,'frame':None,'response':None,'action':None,'completed':False,'credits':None,'usage':None})
    for e in read_chain(gateway):
        d=e['data'];kind=e.get('type')
        if d.get('team')!=team or kind not in ('MODEL_REQUEST','MODEL_RESPONSE','PARTICIPANT_COMMIT'):continue
        r=row(d.get('round'))
        if kind=='MODEL_REQUEST':
            if r['frame'] is not None:raise TraceError('Duplicate model observation in round')
            receipt=d.get('frame');messages=d.get('messages')
            if not isinstance(receipt,dict) or not isinstance(messages,list) or not messages:raise TraceError('Missing model observation')
            last=messages[-1]
            if not isinstance(last,dict) or last.get('role')!='user' or not isinstance(last.get('content'),list):raise TraceError('Invalid model observation message')
            urls=[v.get('image_url',{}).get('url') for v in last['content'] if isinstance(v,dict) and v.get('type')=='image_url' and isinstance(v.get('image_url'),dict)]
            if len(urls)!=1 or not isinstance(urls[0],str) or not urls[0].startswith('data:image/png;base64,'):raise TraceError('Missing original PNG')
            try:raw=base64.b64decode(urls[0].split(',',1)[1],validate=True)
            except (ValueError,TypeError) as e:raise TraceError('Invalid encoded PNG') from e
            if not raw.startswith(b'\x89PNG\r\n\x1a\n') or hashlib.sha256(raw).hexdigest()!=receipt.get('sha256'):raise TraceError('Model screenshot hash mismatch')
            path=frame_dir/(str(r['round'])+'.png');path.write_bytes(raw);r['frame']=path;r['credits']=d.get('credits')
        elif kind=='MODEL_RESPONSE':
            if r['response'] is not None:raise TraceError('Duplicate model response in round')
            try:content=d['response']['choices'][0]['message']['content']
            except (KeyError,IndexError,TypeError) as e:raise TraceError('Missing model response') from e
            if not isinstance(content,str):raise TraceError('Invalid model response')
            r['response']=content;r['usage']=d['response'].get('usage')
        elif d.get('path')=='/v1/wait':
            r['wait_requested']=True
    for e in read_chain(server):
        d=e['data'];kind=e.get('type')
        if kind=='ROUND_COMPLETE':row(d.get('round'))['completed']=True
        elif kind in ('WAIT_SUBMITTED','ACTION_SUBMITTED') and d.get('team')==team:
            try:n=int(d['round'])
            except (KeyError,ValueError,TypeError) as e:raise TraceError('Invalid action round') from e
            r=row(n)
            if r['action'] is not None:raise TraceError('Duplicate server action in round')
            if kind=='WAIT_SUBMITTED':r['action']={'action':'WAIT'}
            else:r['action']={k:v for k,v in d.items() if k not in ('op','team','round','uuid')}
    if not rounds:raise TraceError('No rounds found for selected team')
    result=[rounds[k] for k in sorted(rounds)];last_frame=None
    for r in result:
        if r['frame'] is not None:last_frame=r['frame']
        elif last_frame is not None and (r.get('wait_requested') or (r.get('action') or {}).get('action')=='WAIT'):
            r['wait_frame']=last_frame
    return result

def choose_font(explicit=None):
    if explicit:
        p=Path(explicit)
        if not p.is_file():raise TraceError('Specified font not found')
        return p
    candidates=[]
    if os.name=='nt':candidates += [Path(os.environ.get('WINDIR',r'C:\Windows'))/'Fonts/msyh.ttc',Path(os.environ.get('WINDIR',r'C:\Windows'))/'Fonts/simhei.ttf']
    if sys.platform=='darwin':candidates += [Path('/System/Library/Fonts/PingFang.ttc'),Path('/System/Library/Fonts/Hiragino Sans GB.ttc')]
    candidates += [Path('/usr/share/fonts/truetype/noto/NotoSansCJK-Regular.ttc'),Path('/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf')]
    return next((p for p in candidates if p.is_file()),None)

def safe_text(value):
    return ''.join(c if c in '\n\t' or ord(c)>=32 else '�' for c in str(value)).replace('\t','    ')

def wrap_text(draw,text,font,width):
    lines=[]
    for paragraph in safe_text(text).split('\n'):
        if not paragraph:lines.append('');continue
        current=''
        for ch in paragraph:
            candidate=current+ch
            if current and draw.textlength(candidate,font=font)>width:
                lines.append(current);current=ch
            else:current=candidate
        lines.append(current)
    return lines or ['']

def presentation(r):
    """Return only recorded, publicly visible decision fields and confirmed actions."""
    response=r.get('response');decision=None
    if response is not None:
        try:decision=json.loads(response)
        except (TypeError,ValueError):pass
    if not isinstance(decision,dict):decision={}
    reasoning=decision.get('reasoning_summary') or decision.get('reasoning')
    if not isinstance(reasoning,str) or not reasoning.strip():reasoning='模型未提供可展示的推理摘要'
    why=decision.get('why')
    if not isinstance(why,str) or not why.strip():why='未提供行动原因' if response is not None else '本轮未调用模型'
    if response is not None and not decision:reasoning='模型输出：'+response
    action=r.get('action');names={'action':'动作类型','forward':'前后移动','right':'左右移动','turn':'转向','yaw':'水平视角','pitch':'垂直视角','jump':'跳跃','mode':'移动模式','hold_ticks':'持续 tick','interaction':'交互','slot':'快捷栏','key':'按键','x':'横坐标','y':'纵坐标','button':'鼠标按键','shift':'潜行','text':'聊天内容'}
    if action is None:action_text='没有服务器动作记录'
    elif action.get('action')=='WAIT':action_text='等待（不调用模型）'
    else:
        action_text='\n'.join(f"{names.get(k,k)}：{json.dumps(v,ensure_ascii=False) if isinstance(v,(dict,list)) else v}" for k,v in action.items() if k!='why') or '无动作字段'
        if not r.get('completed'):action_text='已提交，尚未确认执行\n'+action_text
    usage=r.get('usage') if isinstance(r.get('usage'),dict) else {}
    def number(v):return str(v) if type(v) is int and v>=0 else '未知'
    details=usage.get('completion_tokens_details');details=details if isinstance(details,dict) else {}
    credit=number(r.get('credits'));output=number(usage.get('completion_tokens'));input_tokens=number(usage.get('prompt_tokens'));reason_tokens=number(details.get('reasoning_tokens'))
    if response is None and r.get('credits') is None:meter='本轮未调用模型'
    else:meter=f'额度 {credit} 份  ·  输出 {output} token\n输入 {input_tokens}  ·  其中推理 {reason_tokens} token'
    return {'meter':meter,'reasoning':reasoning,'why':why,'action':action_text}

def frames_for_round(r,font_path):
    try:from PIL import Image,ImageDraw,ImageFont
    except ImportError as e:raise RuntimeError('Install the optional Pillow video dependency') from e
    if font_path is None:raise TraceError('No usable font found; pass --font')
    font=ImageFont.truetype(str(font_path),26);small=ImageFont.truetype(str(font_path),22);heading=ImageFont.truetype(str(font_path),35)
    img=Image.new('RGB',(1920,1080),'#0b1514');draw=ImageDraw.Draw(img)
    draw.text((38,30),'远征杯  /  决策回放',font=heading,fill='#d9efe2')
    draw.text((39,84),f"第 {r['round']} 轮  ·  {'已推进' if r['completed'] else '未确认推进'}",font=font,fill='#93bda8')
    draw.rounded_rectangle((32,135,1264,836),radius=18,fill='#101f1c',outline='#34584a',width=2)
    display_frame=r['frame'] or r.get('wait_frame')
    if display_frame:
        with Image.open(display_frame) as frame:
            if frame.size!=(1280,720):raise TraceError('Unexpected screenshot dimensions')
            frame=frame.convert('RGB');frame.thumbnail((1200,675));img.paste(frame,(48,148))
        if r.get('wait_frame') and not r['frame']:
            wait_font=ImageFont.truetype(str(font_path),72)
            draw.rounded_rectangle((70,170,335,260),radius=14,fill='#102722',outline='#a7cbb7',width=2)
            draw.text((94,173),'WAIT',font=wait_font,fill='#e4f5e9')
            caption='等待轮：显示上一张截图，本轮未向模型发送画面'
        else:caption='本轮实际发送给模型的画面  ·  第一人称原图'
    else:
        is_wait=r.get('wait_requested') or (r.get('action') or {}).get('action')=='WAIT'
        if is_wait:
            wait_font=ImageFont.truetype(str(font_path),84)
            for y,text_,ft,color in [(390,'WAIT',wait_font,'#d9efe2'),(505,'等待中 · 本轮未调用模型',font,'#a7cbb7')]:
                width=draw.textlength(text_,font=ft)
                draw.text((648-width/2,y),text_,font=ft,fill=color)
            caption='等待轮：没有向模型发送画面'
        else:caption='本轮没有可用的模型画面记录'
    draw.text((48,858),caption,font=font,fill='#bed8ca')
    draw.text((48,905),'逐轮静态快照；完整动态场景可使用服务器 Replay 文件。',font=small,fill='#819c8e')
    info=presentation(r);lines=[]
    for title,key in [('额度与用量','meter'),('推理摘要','reasoning'),('行动原因','why'),('实际动作' if r['completed'] else '动作状态','action')]:
        lines.append((True,title));lines.extend((False,x) for x in wrap_text(draw,info[key],small,530));lines.append((False,''))
    per_page=25;pages=max(1,math.ceil(len(lines)/per_page))
    for page in range(pages):
        canvas=img.copy();d=ImageDraw.Draw(canvas);d.rounded_rectangle((1300,135,1888,1005),radius=18,fill='#142722',outline='#34584a',width=2)
        for i,(is_heading,line) in enumerate(lines[page*per_page:(page+1)*per_page]):
            d.text((1320,155+i*32),line,font=small,fill='#b8e2c9' if is_heading else '#f0f4ef')
        d.text((1320,969),f'{page+1} / {pages}',font=small,fill='#8aa89a')
        yield canvas

def export(gateway: Path,server: Path,output: Path,*,team='alpha',ffmpeg='ffmpeg',font=None,seconds=3):
    if not 1<=seconds<=30:raise TraceError('Seconds per page must be 1..30')
    output=Path(output)
    if output.exists():raise FileExistsError('Output already exists')
    output.parent.mkdir(parents=True,exist_ok=True)
    partial=output.with_name(output.stem+'.partial.mp4')
    if partial.exists():raise FileExistsError('Partial output already exists')
    with tempfile.TemporaryDirectory(prefix='.rsagi-video-',dir=output.parent) as td:
        rounds=collect_rounds(Path(gateway),Path(server),team,Path(td));font_path=choose_font(font)
        command=[str(ffmpeg),'-hide_banner','-loglevel','error','-y','-f','image2pipe','-framerate',f'1/{seconds}','-vcodec','png','-i','pipe:0','-an','-c:v','libx264','-threads','2','-preset','veryfast','-crf','24','-pix_fmt','yuv420p','-movflags','+faststart',str(partial)]
        proc=subprocess.Popen(command,stdin=subprocess.PIPE,stdout=subprocess.DEVNULL,stderr=subprocess.PIPE)
        pages=0
        try:
            for r in rounds:
                for frame in frames_for_round(r,font_path):
                    buf=io.BytesIO();frame.save(buf,format='PNG',compress_level=2);proc.stdin.write(buf.getvalue());pages+=1
            proc.stdin.close();stderr=proc.stderr.read(4096);code=proc.wait()
            if code!=0 or not partial.is_file() or partial.stat().st_size==0:raise RuntimeError('Video encoding failed')
            os.replace(partial,output)
        except BaseException:
            if proc.poll() is None:proc.kill()
            proc.wait()
            if partial.exists():partial.unlink()
            raise
    return {'rounds':len(rounds),'pages':pages,'seconds_per_page':seconds,'file':str(output)}

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('--gateway-journal',required=True,type=Path);p.add_argument('--server-audit',required=True,type=Path);p.add_argument('--output',required=True,type=Path);p.add_argument('--team',default='alpha');p.add_argument('--ffmpeg',default='ffmpeg');p.add_argument('--font');p.add_argument('--seconds-per-page',type=int,default=3);a=p.parse_args()
    print(json.dumps(export(a.gateway_journal,a.server_audit,a.output,team=a.team,ffmpeg=a.ffmpeg,font=a.font,seconds=a.seconds_per_page),ensure_ascii=False))
if __name__=='__main__':main()
