const fs=require('node:fs'), vm=require('node:vm'), assert=require('node:assert/strict');
const raw=fs.readFileSync('aman/static/calls.js','utf8');
const match=raw.match(/^function hasCandidate\(sdp\)\{[^\n]+\}/m);
assert.ok(match,'Missing actual candidate validator');
const context=vm.createContext({});vm.runInContext(match[0],context);
const check=context.hasCandidate;
for(const v of [null,undefined,'','v=0\r\nm=audio 9 UDP/TLS/RTP/SAVPF 111\r\n','x-a=candidate:1'])assert.equal(check(v),false);
assert.equal(check('v=0\r\na=candidate:1 1 udp 2122260223 192.0.2.1 5000 typ host\r\n'),true);
console.log('PASS: 6 missing/present ICE-candidate vectors; no live network or microphone.');
