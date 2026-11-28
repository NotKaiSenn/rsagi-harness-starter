"""Bounded loopback participant HTTP facade. Put a TLS reverse proxy in front remotely."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json, threading
from urllib.parse import urlsplit
from native_arena import ProtocolError, require, unique_json

class _BoundedServer(ThreadingHTTPServer):
    daemon_threads=True
    request_queue_size=64
    def __init__(self,*args,**kwargs):
        self.slots=threading.BoundedSemaphore(64);super().__init__(*args,**kwargs)
    def process_request(self,request,address):
        if not self.slots.acquire(blocking=False):
            try:request.sendall(b'HTTP/1.0 429 Too Many Requests\r\nContent-Length: 0\r\nConnection: close\r\n\r\n')
            finally:self.shutdown_request(request)
            return
        try:super().process_request(request,address)
        except BaseException:self.slots.release();raise
    def process_request_thread(self,*args):
        try:super().process_request_thread(*args)
        finally:self.slots.release()

class NativeHTTPServer:
    def __init__(self,arena,*,host='127.0.0.1',port=0):
        if host not in ('127.0.0.1','::1','localhost'):raise ValueError('Bind loopback; remote access requires TLS reverse proxy')
        self.arena=arena
        class Handler(BaseHTTPRequestHandler):
            def setup(self):super().setup();self.connection.settimeout(190)
            def log_message(self,*args):pass
            def do_GET(self):self.handle_request('GET')
            def do_POST(self):self.handle_request('POST')
            def handle_request(self,method):
                dispatched=False
                try:
                    team=arena.authenticate(self.headers.get('Authorization'));url=urlsplit(self.path)
                    require(not url.query and not url.fragment,'INVALID_QUERY')
                    if url.path!='/v1/session':require(self.headers.get('X-RSAGI-Match')==arena.match_id,'MATCH_MISMATCH',409)
                    body=None
                    if method=='POST':
                        require(self.headers.get('Content-Type','').split(';')[0].strip()=='application/json','JSON_REQUIRED',415)
                        require(self.headers.get('Transfer-Encoding') is None,'CONTENT_LENGTH_REQUIRED')
                        length=self.headers.get('Content-Length','');require(length.isdigit(),'CONTENT_LENGTH_REQUIRED');length=int(length);require(0<length<=65536,'BODY_TOO_LARGE',413)
                        raw=self.rfile.read(length);require(len(raw)==length,'INCOMPLETE_BODY')
                        body=unique_json(raw)
                    dispatched=True
                    status,value=arena.dispatch(team,method,url.path,body,self.headers.get('Idempotency-Key'))
                except ProtocolError as ex:status,value=ex.status,{'error':{'code':ex.code,'message':ex.code,'type':'rsagi_error'}}
                except (ValueError,UnicodeError,RecursionError):status,value=400,{'error':{'code':'INVALID_JSON','message':'INVALID_JSON','type':'rsagi_error'}}
                except (OSError,TimeoutError):
                    if dispatched:arena._abort('NATIVE_CONTROL_FAULT')
                    status,value=408,{'error':{'code':'REQUEST_TRANSPORT_FAILED','message':'REQUEST_TRANSPORT_FAILED','type':'rsagi_error'}}
                except Exception:
                    if dispatched:arena._abort('GATEWAY_INTERNAL_FAULT')
                    status,value=(503 if dispatched else 400),{'error':{'code':'MATCH_ABORTED' if dispatched else 'INVALID_REQUEST','message':'Request failed','type':'rsagi_error'}}
                raw=json.dumps(value,separators=(',',':'),allow_nan=False).encode()
                self.send_response(status);self.send_header('Content-Type','application/json');self.send_header('Content-Length',str(len(raw)));self.send_header('Cache-Control','no-store');self.end_headers()
                try:self.wfile.write(raw)
                except (OSError,TimeoutError):pass
        self.server=_BoundedServer((host,port),Handler);self.url='http://'+host+':'+str(self.server.server_address[1]);self.thread=None
    def __enter__(self):
        self.thread=threading.Thread(target=self.server.serve_forever,kwargs={'poll_interval':.05},daemon=True);self.thread.start();return self
    def __exit__(self,*args):
        self.arena.close();self.server.shutdown();self.server.server_close()
        if self.thread:self.thread.join(timeout=2)
