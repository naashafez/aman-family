"""Reuse accepted call UI test with a loopback TURN relay. Never a production network test."""
import browser_rtp_http as base
old="constructor(...args){super(...args);"
new="""constructor(...args){super({iceServers:[{urls:'turn:127.0.0.1:3478?transport=udp',username:'fictional-rc',credential:'fictional-rc-only'}],iceTransportPolicy:'relay'});"""
if base.SYNTHETIC.count(old)!=1:raise RuntimeError('Unexpected accepted browser test context')
base.SYNTHETIC=base.SYNTHETIC.replace(old,new,1)
original=base.wait
def wait(page,predicate,seconds=12):
    original(page,predicate,seconds)
    if 'inbound-rtp' in predicate:
        original(page,"""async()=>{if(!pc)return false;const stats=await pc.getStats();return [...stats.values()].filter(x=>x.type==='transport'&&x.selectedCandidatePairId).some(t=>{const pair=stats.get(t.selectedCandidatePairId);return pair&&stats.get(pair.localCandidateId)?.candidateType==='relay'&&stats.get(pair.remoteCandidateId)?.candidateType==='relay';})}""",12)
        print('PASS: selected relay-to-relay candidate pair with inbound RTP.')
base.wait=wait
if __name__=='__main__':
    # Run the original module entry point against its normal temporary staging server.
    import os,sys,socket,tempfile,subprocess,time,httpx
    from pathlib import Path
    with socket.socket() as s:s.bind(('127.0.0.1',0));port=s.getsockname()[1]
    origin=f'http://127.0.0.1:{port}'
    with tempfile.TemporaryDirectory() as tmp:
        env={**os.environ,'AMAN_MODE':'staging','AMAN_DATABASE_URL':'sqlite:///'+str(Path(tmp)/'rtp.db'),'AMAN_PUBLIC_ORIGIN':origin,'AMAN_SECURE_COOKIES':'0','AMAN_ENABLE_GPS_CHECKIN':'0'}
        env.pop('AMAN_OPERATOR_TOKEN',None)
        server=subprocess.Popen([sys.executable,'-m','uvicorn','aman.main:app','--host','127.0.0.1','--port',str(port),'--no-access-log'],cwd=base.ROOT,env=env,stdout=subprocess.DEVNULL,stderr=subprocess.DEVNULL)
        try:
            with httpx.Client(trust_env=False,timeout=2) as client:
                for _ in range(60):
                    try:
                        if client.get(origin+'/api/health').status_code==200:break
                    except httpx.HTTPError:pass
                    time.sleep(.2)
                else:raise RuntimeError('Loopback server not reachable')
            base.run(origin)
        finally:server.terminate();server.wait(timeout=10)
