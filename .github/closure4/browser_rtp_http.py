"""Actual loopback HTTP + browser WebRTC with generated tone; no physical microphone."""
import os, sys, subprocess, tempfile, time, socket, shutil
from pathlib import Path
import httpx
from playwright.sync_api import sync_playwright, expect
ROOT=Path(__file__).resolve().parents[1]
SYNTHETIC=r'''(() => {
  const trace={starts:0,stops:0,states:[],candidates:0};window.amanTestMedia=trace;
  const Native=window.RTCPeerConnection;
  window.RTCPeerConnection=class extends Native {
    constructor(...args){super(...args);this.addEventListener('icecandidate',e=>{if(e.candidate)trace.candidates++;});this.addEventListener('connectionstatechange',()=>trace.states.push(this.connectionState));}
  };
  Object.defineProperty(navigator.mediaDevices,'getUserMedia',{configurable:true,value:async opts=>{
    if(!opts.audio||opts.video)throw Error('audio only');
    const ctx=new AudioContext();await ctx.resume();const osc=ctx.createOscillator(),gain=ctx.createGain(),dest=ctx.createMediaStreamDestination();gain.gain.value=.02;osc.connect(gain);gain.connect(dest);osc.start();
    const track=dest.stream.getAudioTracks()[0],stop=track.stop.bind(track);let stopped=false;
    track.stop=()=>{if(stopped)return;stopped=true;trace.stops++;stop();osc.stop();ctx.close();};trace.starts++;return dest.stream;
  }});
})();'''

def wait(page,predicate,seconds=12):
    end=time.monotonic()+seconds
    while time.monotonic()<end:
        if page.evaluate(predicate):return
        page.wait_for_timeout(200)
    raise RuntimeError('Timed out awaiting browser state')

def run(base):
    with sync_playwright() as pw:
        browser=pw.chromium.launch(executable_path=os.getenv('CHROMIUM_PATH') or shutil.which('chromium'),args=['--no-sandbox'])
        errors=[];pages=[]
        try:
            contexts=[browser.new_context(locale='en-US') for _ in range(2)]
            headers={'Origin':base,'X-AMAN-Request':'1'}
            parent,kid=(c.request for c in contexts)
            def post(api,path,body):
                r=api.post(base+path,data=body,headers=headers)
                if not r.ok:raise RuntimeError('Fixture request failed: '+path+' '+str(r.status))
                return r.json()
            post(parent,'/api/register',{'email':'rtp-test@example.test','password':'fictional-rtp-test-password-2026','adult':True,'locale':'en'})
            f=post(parent,'/api/families',{'name':'Fictional media test'})['id'];path='/api/families/'+f
            c=post(parent,path+'/children',{'nickname':'Fictional linked endpoint','age_band':'10-12','guardian':True})['id']
            raw=post(parent,path+'/children/'+c+'/pairings',{})['code'];post(kid,'/api/device/pair',{'code':raw,'label':'Synthetic browser endpoint','locale':'en','acknowledged':True})
            for context in contexts:
                context.add_init_script(SYNTHETIC);p=context.new_page();pages.append(p);p.on('pageerror',lambda e:errors.append(type(e).__name__))
                response=p.goto(base+'/calls');assert response.status==200
                assert "'unsafe-eval'" not in response.headers['content-security-policy'];assert 'microphone=(self)' in response.headers['permissions-policy']
                p.select_option('#lang','en')
            p,k=pages;p.locator('#parentRole').click();k.locator('#childRole').click();p.locator('#request button').click();k.locator('#accept').wait_for(timeout=15000)
            assert all(x.evaluate('()=>amanTestMedia.starts===0') for x in pages)
            k.locator('#accept').click();expect(p.locator('#connect')).to_be_enabled(timeout=10000)
            assert all(x.evaluate('()=>amanTestMedia.starts===0') for x in pages)
            p.locator('#connect').click();k.locator('#connect').click()
            for x in pages:wait(x,"async()=>{if(!pc||pc.connectionState!=='connected')return false;return [...(await pc.getStats()).values()].some(s=>s.type==='inbound-rtp'&&(s.kind||s.mediaType)==='audio'&&s.bytesReceived>100)}",30)
            for x in pages:
                wait(x,'()=>connected && amanTestMedia.starts===1 && statusKey==="callActive"',12)
                expect(x.locator('#status')).to_have_text(x.evaluate('()=>extT("callActive")'))
            k.locator('#end').click()
            for x in pages:wait(x,'()=>amanTestMedia.stops===1',10)
            assert not errors,errors
            print('PASS: actual HTTP cookies, mutual consent, real synthetic audio RTP in both directions, both tracks stopped.')
        except Exception:
            for x in pages:
                try: print('peer:',x.evaluate('()=>({status:typeof statusKey==="undefined"?null:statusKey,media:window.amanTestMedia})'))
                except Exception:pass
            print('browser error count:',len(errors));raise
        finally:
            for x in pages:
                try:
                    if x.locator('#end').is_visible():x.locator('#end').click(timeout=1000)
                except Exception:pass
            browser.close()

if __name__=='__main__':
    with socket.socket() as s:s.bind(('127.0.0.1',0));port=s.getsockname()[1]
    base=f'http://127.0.0.1:{port}'
    with tempfile.TemporaryDirectory() as tmp:
        env={**os.environ,'AMAN_MODE':'staging','AMAN_DATABASE_URL':'sqlite:///'+str(Path(tmp)/'rtp.db'),'AMAN_PUBLIC_ORIGIN':base,'AMAN_SECURE_COOKIES':'0','AMAN_ENABLE_GPS_CHECKIN':'0'}
        env.pop('AMAN_OPERATOR_TOKEN',None)
        server=subprocess.Popen([sys.executable,'-m','uvicorn','aman.main:app','--host','127.0.0.1','--port',str(port),'--no-access-log'],cwd=ROOT,env=env,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        try:
            with httpx.Client(trust_env=False,timeout=2) as client:
                for _ in range(60):
                    try:
                        if client.get(base+'/api/health').status_code==200:break
                    except httpx.HTTPError:pass
                    time.sleep(.2)
                else:raise RuntimeError('Loopback server not reachable')
            run(base)
        finally:
            server.terminate();server.wait(timeout=10)
