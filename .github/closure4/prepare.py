"""Prepare an immutable private staging source; never download untrusted archives."""
import argparse, hashlib, json, stat, zipfile, shutil
from pathlib import Path, PurePosixPath
from unified_rc import apply_unified
BASE_SHA='cab591c95b6b24ec3ebab2305ac18e4509b58632d2a622d8dd22a1c20f7772f7'

def replace_once(text,old,new):
    if text.count(old)!=1: raise RuntimeError('Unexpected source context: '+old[:65])
    return text.replace(old,new,1)

def prepare(archive,source):
    if hashlib.sha256(archive.read_bytes()).hexdigest()!=BASE_SHA: raise RuntimeError('Wrong Closure 4 ZIP')
    if source.exists(): raise RuntimeError('Use a new extraction destination')
    with zipfile.ZipFile(archive) as z:
        items=z.infolist(); names=set()
        if len(items)>1000 or sum(i.file_size for i in items)>25*1024*1024: raise RuntimeError('Unexpected archive size')
        for i in items:
            p=PurePosixPath(i.filename)
            if p.is_absolute() or '..' in p.parts or '\\' in i.filename or stat.S_ISLNK(i.external_attr>>16) or p in names: raise RuntimeError('Invalid archive path')
            names.add(p)
        if z.testzip() is not None: raise RuntimeError('Corrupt ZIP')
        source.mkdir();z.extractall(source)
    p=source/'aman/static/calls.js';s=p.read_text(encoding='utf-8')
    s=replace_once(s,'let muted=false,requesting=false,accepting=false,mediaCheck=null;',r'''Object.assign(words,{callNoRoute:['لا يوجد مسار اتصال صوتي متاح؛ توقف الميكروفون.','Ses bağlantısı için ağ yolu yok; mikrofon kapatıldı.','No audio network path available; microphone stopped.']});
let muted=false,requesting=false,accepting=false,mediaCheck=null;
function hasCandidate(sdp){return typeof sdp==='string'&&/^a=candidate:[^\r\n]+/m.test(sdp);}''')
    s=replace_once(s,'await gather(p);if(generation!==epoch||p!==pc)return;await extAPI','await gather(p);if(generation!==epoch||p!==pc)return;if(!hasCandidate(p.localDescription?.sdp))throw Error("no_route");await extAPI')
    s=replace_once(s,'remoteSet=true;await pc.setRemoteDescription(r.sdp);','if(!hasCandidate(r.sdp.sdp))throw Error("no_route");remoteSet=true;await pc.setRemoteDescription(r.sdp);')
    s=replace_once(s,"catch(e){if(generation===epoch&&room)cleanup('callFailure');}finally{polling=false;}","catch(e){if(generation===epoch&&room)cleanup(e.message==='no_route'?'callNoRoute':'callFailure');}finally{polling=false;}")
    p.write_text(s,encoding='utf-8')
    p=source/'android/app/build.gradle.kts';s=p.read_text();p.write_text(replace_once(s,'versionCode = 1002; versionName = "0.999-master-local-trial"','versionCode = 1004; versionName = "0.999-closure4-integration2"'))
    p=source/'aman/release.py';s=p.read_text();p.write_text(replace_once(s,"VERSION='0.999-closure4'","VERSION='0.999-closure4-integration2'"))
    for name in ('browser_rtp_http.py','voice_route_vectors.js','browser_no_route.py'):
        shutil.copyfile(Path(__file__).with_name(name),source/'tests'/name)
    apply_unified(source)
    print(json.dumps({'archive_sha256':BASE_SHA,'integration':'1.0.0-rc-private','production_ready':False,'android_version_code':1005}))

if __name__=='__main__':
    parser=argparse.ArgumentParser();parser.add_argument('--archive',type=Path,required=True);parser.add_argument('--source',type=Path,required=True);a=parser.parse_args();prepare(a.archive,a.source)
