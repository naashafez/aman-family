"""Reproducible private RC fixes applied after integration2; no production activation."""
from pathlib import Path
import shutil, py_compile

def one(s, old, new):
    if s.count(old)!=1: raise RuntimeError('RC context mismatch: '+old[:100])
    return s.replace(old,new,1)

def apply_unified(source):
    source=Path(source)
    p=source/'android/app/src/main/java/com/amanfamily/lab/FamilyTrialActivity.kt';s=p.read_text()
    s=one(s,'    private var busy = false','''    private var busy = false
    private val lockedButtons = mutableListOf<Button>()
    private fun setBusy(value:Boolean){
        busy=value
        if(value){
            lockedButtons.clear()
            fun lock(v:View){if(v is Button && v.isEnabled){lockedButtons.add(v);v.isEnabled=false};if(v is android.view.ViewGroup)for(i in 0 until v.childCount)lock(v.getChildAt(i))}
            lock(root)
        }else{lockedButtons.forEach{it.isEnabled=true};lockedButtons.clear()}
    }''')
    s=one(s,'if(busy)return;busy=true;status.setText','if(busy)return;setBusy(true);status.setText')
    s=one(s,'if(!isDestroyed){busy=false;if(reply.status','if(!isDestroyed){setBusy(false);if(reply.status')
    s=one(s,'if(!isDestroyed){busy=false;status.setText','if(!isDestroyed){setBusy(false);status.setText')
    p.write_text(s)
    p=source/'android/app/src/androidTest/java/com/amanfamily/lab/test/PrivateAcceptanceRunner.kt';s=p.read_text()
    s=one(s,'it.text.toString().contains(text) }','it !is EditText && it.text.toString().contains(text) }')
    s=one(s,'tap(family,R.string.net_children);tap(family,R.string.net_logout); expect(family, R.string.net_login)','tap(family,R.string.net_children);await("family list after workflow") { has(family,argument("child")) && views(family).filterIsInstance<Button>().any { it.isEnabled && it.text.toString()==family.getString(R.string.net_logout) } };tap(family,R.string.net_logout); expect(family, R.string.net_login)')
    s=one(s,'await("extra pending") { has(family,family.getString(R.string.net_extra)) }','await("extra pending") { views(family).filterIsInstance<Button>().any { it.isEnabled && it.text.toString()==family.getString(R.string.net_cancel) } }')
    p.write_text(s)
    p=source/'tests/compose_acceptance.py';s=p.read_text()
    s=one(s,"a=p.parse_args()","p.add_argument('--keep-state',action='store_true');a=p.parse_args()")
    s=one(s,"fid=f.json()['id'];a.state.write_text(json.dumps({'email':email,'family_id':fid}));os.chmod(a.state,0o600)","""fid=f.json()['id']
        child=c.post('/api/families/'+fid+'/children',json={'nickname':'Fictional CI child','age_band':'10-12','guardian':True});assert child.status_code==201
        cid=child.json()['id'];path='/api/families/'+fid+'/children/'+cid+'/policy'
        policy=c.put(path,json={'version':1,'daily_minutes':75,'routine':'study','paused':False,'blocked_categories':['games']});assert policy.status_code==200
        a.state.write_text(json.dumps({'email':email,'family_id':fid,'child_id':cid}));os.chmod(a.state,0o600)""")
    s=one(s,"assert c.get('/api/families/'+v['family_id']).json()['name']=='Fictional CI family'", """me=c.get('/api/me');assert me.status_code==200
        assert any(f['id']==v['family_id'] and f['name']=='Fictional CI family' and f['role']=='owner' for f in me.json()['families'])
        overview=c.get('/api/families/'+v['family_id']);assert overview.status_code==200
        matches=[k for k in overview.json()['children'] if k['id']==v['child_id']]
        assert len(matches)==1 and matches[0]['nickname']=='Fictional CI child'
        assert matches[0]['policy']['daily_minutes']==75 and matches[0]['policy']['version']==2
        assert matches[0]['policy']['blocked_categories']==['games']""")
    s=one(s,"a.state.unlink();print('PASS: private staging account and family survive container restart; logout and release guard.')","if not a.keep_state:a.state.unlink()\n        print('PASS: private staging account, family, child and policy survive container restart/recreation; logout and release guard.')")
    p.write_text(s)
    p=source/'ios/LocalWellbeing/AmanWellbeing.swift';s=p.read_text()
    s=one(s,'NavigationLink("net_title"){FamilyTrialView()}','NavigationLink("net_title"){FamilyTrialView()}.accessibilityIdentifier("aman.family.open")')
    s=one(s,'NavigationLink("webtrial_title"){WebsiteTrial()}','NavigationLink("webtrial_title"){WebsiteTrial()}.accessibilityIdentifier("aman.restriction.open")')
    s=one(s,'.accessibilityLabel(Text("wb_remaining"))','.accessibilityLabel(Text("wb_remaining")).accessibilityValue(Text(String(format:"%02d:%02d",remaining/60,remaining%60))).accessibilityIdentifier("aman.focus.remaining")')
    s=one(s,'Button("wb_start15"){start(15)}','Button("wb_start15"){start(15)}.accessibilityIdentifier("aman.focus.start")')
    s=one(s,'Button("wb_stop",role:.destructive){deadline=0;remaining=0}','Button("wb_stop",role:.destructive){deadline=0;remaining=0}.accessibilityIdentifier("aman.focus.stop")')
    p.write_text(s)
    p=source/'ios/LocalWellbeing/FamilyTrialView.swift';s=p.read_text()
    s=one(s,'TextField("net_email",text:$email).textInputAutocapitalization','TextField("net_email",text:$email).accessibilityIdentifier("aman.family.email").textInputAutocapitalization')
    s=one(s,'SecureField("net_password",text:$password).environment','SecureField("net_password",text:$password).accessibilityIdentifier("aman.family.password").environment')
    p.write_text(s)
    p=source/'ios/LocalWellbeing/project.yml';s=p.read_text();s=one(s,'          - ScreenTimeEnd\n','          - ScreenTimeEnd\n          - UITests\n');s+='''  AMANLocalWellbeingUITests:
    type: bundle.ui-testing
    platform: iOS
    sources: [UITests]
    dependencies:
      - target: AMANLocalWellbeing
    settings:
      base:
        PRODUCT_BUNDLE_IDENTIFIER: com.amanfamily.localwellbeing.uitests
        GENERATE_INFOPLIST_FILE: YES
        CODE_SIGN_ENTITLEMENTS: ""
        TEST_TARGET_NAME: AMANLocalWellbeing
schemes:
  AMANLocalWellbeing:
    build:
      targets:
        AMANLocalWellbeing: all
    test:
      targets:
        - AMANLocalWellbeingUITests
''';p.write_text(s)
    p=source/'ios/LocalWellbeing/UITests';p.mkdir(exist_ok=False);shutil.copyfile(Path(__file__).with_name('PrivateSmokeTests.swift'),p/'PrivateSmokeTests.swift')
    p=source/'android/app/build.gradle.kts';s=p.read_text();p.write_text(one(s,'versionCode = 1004; versionName = "0.999-closure4-integration2"','versionCode = 1005; versionName = "1.0.0-rc-private"'))
    p=source/'aman/release.py';s=p.read_text();p.write_text(one(s,"VERSION='0.999-closure4-integration2'","VERSION='1.0.0-rc-private'"))
    for f in ('tests/compose_acceptance.py',):py_compile.compile(str(source/f),doraise=True)
