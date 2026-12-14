"""Apply integration fixes to the immutable Closure 4 private test archive."""
import argparse, hashlib, json, stat, zipfile
from pathlib import Path, PurePosixPath

BASE_SHA = 'cab591c95b6b24ec3ebab2305ac18e4509b58632d2a622d8dd22a1c20f7772f7'

def replace_once(text, old, new):
    if text.count(old) != 1:
        raise RuntimeError('Unexpected source context; refusing partial update')
    return text.replace(old, new, 1)

def prepare(archive, source):
    if hashlib.sha256(archive.read_bytes()).hexdigest() != BASE_SHA:
        raise RuntimeError('Wrong Closure 4 archive; use the original, unmodified ZIP')
    if source.exists():
        raise RuntimeError('Extraction requires a new destination')
    source.mkdir()
    with zipfile.ZipFile(archive) as z:
        if len(z.infolist()) > 1000 or sum(i.file_size for i in z.infolist()) > 25*1024*1024:
            raise RuntimeError('Unexpected archive size')
        names = set()
        for i in z.infolist():
            p = PurePosixPath(i.filename)
            if p.is_absolute() or '..' in p.parts or '\\' in i.filename or stat.S_ISLNK(i.external_attr >> 16) or p in names:
                raise RuntimeError('Invalid archive path')
            names.add(p)
        if z.testzip() is not None:
            raise RuntimeError('Corrupt ZIP')
        z.extractall(source)
    p = source/'aman/static/calls.js'
    s = p.read_text()
    s = replace_once(s,"let muted=false,requesting=false,accepting=false,mediaCheck=null;", """Object.assign(words,{callNoRoute:['لا يوجد مسار اتصال صوتي متاح؛ توقف الميكروفون.','Ses bağlantısı için ağ yolu yok; mikrofon kapatıldı.','No audio network path available; microphone stopped.']});
let muted=false,requesting=false,accepting=false,mediaCheck=null;
function hasCandidate(sdp){return typeof sdp==='string'&&/^a=candidate:[^\\r\\n]+/m.test(sdp);} """)
    s = replace_once(s,"await gather(p);if(generation!==epoch||p!==pc)return;await extAPI", "await gather(p);if(generation!==epoch||p!==pc)return;if(!hasCandidate(p.localDescription?.sdp))throw Error('no_route');await extAPI")
    s = replace_once(s,"catch(e){if(generation===epoch&&room)cleanup('callFailure');}finally{polling=false;}", "catch(e){if(generation===epoch&&room)cleanup(e.message==='no_route'?'callNoRoute':'callFailure');}finally{polling=false;}")
    p.write_text(s)
    p = source/'tests/browser_voice_media.py';s = p.read_text()
    s = replace_once(s,'window.mediaStarted=0;window.mediaStopped=0;window.contexts=[];', '''window.mediaStarted=0;window.mediaStopped=0;window.contexts=[];window.mediaTrace=[];
const NativePeer=window.RTCPeerConnection;
window.RTCPeerConnection=class extends NativePeer {
    constructor(...args){super(...args);let n=0;for(const event of ['iceconnectionstatechange','connectionstatechange','signalingstatechange','icegatheringstatechange'])this.addEventListener(event,()=>mediaTrace.push([event,this.connectionState,this.iceConnectionState,this.signalingState,this.iceGatheringState]));this.addEventListener('icecandidate',e=>{if(e.candidate)n++;else mediaTrace.push(['gathered',n]);});}
};''')
    s = replace_once(s,'except Exception:\n        print(','''except Exception as exc:
        print('RTP test failure:',type(exc).__name__)
        for page in (p,k): print('peer state transitions and candidate count:',page.evaluate('mediaTrace'))
        print('page error count:',len(errors))
        print(''')
    p.write_text(s)
    (source/'tests/voice_route_vectors.js').write_text('''const fs=require('node:fs'), vm=require('node:vm'), assert=require('node:assert/strict');
const raw=fs.readFileSync('aman/static/calls.js','utf8');
const match=raw.match(/^function hasCandidate\\(sdp\\)\\{[^\\n]+\\}/m);
assert.ok(match,'Missing actual candidate validator');
const context=vm.createContext({});vm.runInContext(match[0],context);
const check=context.hasCandidate;
for(const v of [null,undefined,'','v=0\\r\\nm=audio 9 UDP/TLS/RTP/SAVPF 111\\r\\n','x-a=candidate:1'])assert.equal(check(v),false);
assert.equal(check('v=0\\r\\na=candidate:1 1 udp 2122260223 192.0.2.1 5000 typ host\\r\\n'),true);
console.log('PASS: 6 missing/present ICE-candidate vectors; no live network or microphone.');
''')
    p=source/'android/app/build.gradle.kts';s=p.read_text()
    s=replace_once(s,'versionCode = 1002; versionName = "0.999-master-local-trial"','versionCode = 1003; versionName = "0.999-closure4-integration1"');p.write_text(s)
    print(json.dumps({'archive_sha256':BASE_SHA,'integration':'closure4-integration1','production_ready':False,'android_version_code':1003}))

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--archive',type=Path,required=True);parser.add_argument('--source',type=Path,required=True);a=parser.parse_args();prepare(a.archive,a.source)
