"""Exercise no-route cleanup through the real call UI; synthetic media and fictional records."""
import os,sys,shutil,tempfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];sys.path[:0]=[str(ROOT),str(ROOT/'tests')]
from fastapi.testclient import TestClient
from playwright.sync_api import sync_playwright,expect
from aman.main import create_app
from test_core import make_family,pair,code,HEAD
STATIC=ROOT/'aman/static'
FAKE=r'''()=>{
 window.fetch=async(path,opts={})=>{const r=await window.bridge(path,opts.method||'GET',opts.body?JSON.parse(opts.body):null);return {ok:r.status>=200&&r.status<300,json:async()=>r.body};};
 window.starts=0;window.stops=0;window.closedCount=0;
 const track={enabled:true,stop(){window.stops++;}};
 Object.defineProperty(navigator,'mediaDevices',{configurable:true,value:{getUserMedia:async()=>{window.starts++;return {getTracks:()=>[track],getAudioTracks:()=>[track]};}}});
 window.RTCPeerConnection=class {constructor(){this.connectionState='new';this.iceGatheringState='complete'}addTrack(){}close(){window.closedCount++;}async setRemoteDescription(){}async createAnswer(){return {type:'answer',sdp:'v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n'};}async setLocalDescription(x){this.localDescription=x;}async getStats(){return new Map();}};
}'''
with tempfile.TemporaryDirectory() as tmp,TestClient(create_app('sqlite:///'+str(Path(tmp)/'test.db'),False),headers=HEAD) as owner,sync_playwright() as pw:
    family,cid=make_family(owner);kid=TestClient(owner.app,headers=HEAD);did=pair(kid,code(owner,family,cid)).json()['id'];fid=family.rsplit('/',1)[-1]
    browser=pw.chromium.launch(executable_path=os.getenv('CHROMIUM_PATH') or shutil.which('chromium'),args=['--no-sandbox'])
    try:
        for remote_candidate in (False,True):
            r=owner.post('/api/calls/start',json={'family_id':fid,'device_id':did,'consent':True});assert r.status_code==201,r.text;rid=r.json()['id']
            page=browser.new_page();errors=[];page.on('pageerror',lambda e:errors.append(str(e)))
            html=(STATIC/'calls.html').read_text().replace('<link rel="stylesheet" href="/assets/style.css">','')
            for a in ('i18n','extension','calls'):html=html.replace(f'<script defer src="/assets/{a}.js"></script>','')
            def bridge(url,method,body):
                response=kid.request(method,url,**({'json':body} if body is not None else {}));return {'status':response.status_code,'body':response.json()}
            page.expose_function('bridge',bridge);page.set_content(html);page.evaluate(FAKE);page.add_script_tag(content='\n'.join((STATIC/(n+'.js')).read_text() for n in ('i18n','extension','calls')))
            page.select_option('#lang','en');page.locator('#childRole').click();page.locator('#accept').wait_for();assert page.evaluate('starts')==0
            page.locator('#accept').click();expect(page.locator('#connect')).to_be_enabled();assert page.evaluate('starts')==0
            assert owner.post('/api/calls/'+rid+'/parent/ready',json={'consent':True}).status_code==200
            page.locator('#connect').click();page.wait_for_function('starts===1 && !joining')
            sdp='v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n'
            if remote_candidate:sdp+='a=candidate:1 1 udp 2122260223 192.0.2.1 5000 typ host\r\n'
            assert owner.post('/api/calls/'+rid+'/parent/signal',json={'type':'offer','sdp':sdp}).status_code==200
            expect(page.locator('#status')).to_have_text('No audio network path available; microphone stopped.',timeout=12000)
            assert page.evaluate('stops===1 && closedCount===1 && stream===null && pc===null && !connected')
            assert owner.get('/api/calls/'+rid+'/parent').status_code==404
            assert not errors,errors;page.close()
            print('PASS: '+('local answer' if remote_candidate else 'remote offer')+' lacks ICE candidate; synthetic track closed and room deleted.')
    finally:browser.close()
