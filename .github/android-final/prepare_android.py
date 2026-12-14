"""Apply Android-only private RC overlay to the already accepted immutable source."""
import argparse, json, shutil, sys
from pathlib import Path
from xml.sax.saxutils import escape
HERE=Path(__file__).resolve().parent
sys.path.insert(0,str(HERE.parent/'closure4'))
from prepare import prepare

def one(s,a,b):
    if s.count(a)!=1:raise RuntimeError('Unexpected Android source context: '+a[:80])
    return s.replace(a,b,1)

def apply(source):
    src=source/'android/app/src/main/java/com/amanfamily/lab'
    for name in ('ScreenBudget.kt','RoutineAdvice.kt','WellbeingActivity.kt'):
        shutil.copyfile(HERE/name,src/name)
    for name in ('ScreenBudgetTest.kt','RoutineAdviceTest.kt'):
        shutil.copyfile(HERE/name,source/'android/jvm-tests'/name)
    labels=json.loads((HERE/'labels.json').read_text())
    for lang,strings in labels.items():
        file=source/'android/app/src/main/res'/('values' if lang=='en' else 'values-'+lang)/'strings.xml'
        text=file.read_text()
        for key in strings:
            if 'name="'+key+'"' in text:raise RuntimeError('Duplicate string: '+key)
        # Android resource strings require literal escaped line breaks.
        addition=''.join('    <string name="'+key+'">'+escape(value).replace('\n',r'\n')+'</string>\n' for key,value in strings.items())
        file.write_text(one(text,'</resources>',addition+'</resources>'))
    runner=source/'android/app/src/androidTest/java/com/amanfamily/lab/test/PrivateAcceptanceRunner.kt'
    text=runner.read_text()
    text=one(text,'            tap(focus, R.string.wb_refresh); expect(focus, R.string.wb_permission_needed)', '''            fill(focus,R.string.wb_goal,"0");tap(focus,R.string.wb_refresh);expect(focus,R.string.wb_goal_invalid)
            fill(focus,R.string.wb_goal,"180");tap(focus,R.string.wb_refresh);expect(focus,R.string.wb_permission_needed)
            fill(focus,R.string.wb_routine_start,"0");fill(focus,R.string.wb_routine_end,"0");tap(focus,R.string.wb_routine_review);expect(focus,R.string.invalid)
            fill(focus,R.string.wb_routine_start,"1320");fill(focus,R.string.wb_routine_end,"420");tap(focus,R.string.wb_routine_review)
            await("local routine preview") { has(focus,"Game demo:") && has(focus,"Family help:") }
            results.add("goal_validation_current_time_routine_preview")''')
    runner.write_text(text)
    p=source/'android/app/build.gradle.kts';p.write_text(one(p.read_text(),'versionCode = 1005; versionName = "1.0.0-rc-private"','versionCode = 1006; versionName = "1.0.0-rc-android"'))
    p=source/'aman/release.py';p.write_text(one(p.read_text(),"VERSION='1.0.0-rc-private'","VERSION='1.0.0-rc-android'"))
    shutil.copyfile(HERE/'audit_android.py',source/'scripts/audit_android.py')
    print(json.dumps({'android_build':1006,'scope':'private','production_approved':False}))
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--archive',type=Path,required=True);p.add_argument('--source',type=Path,required=True);a=p.parse_args()
    prepare(a.archive,a.source);apply(a.source)
