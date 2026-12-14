"""Audit actual APK permissions and private unsigned AAB structure. No signing or publishing."""
import argparse,hashlib,json,re,subprocess,zipfile,xml.etree.ElementTree as ET
from pathlib import Path
A='{http://schemas.android.com/apk/res/android}'
EXPECTED={'android.permission.INTERNET','android.permission.PACKAGE_USAGE_STATS'}
def run(aapt,apk,aab,manifest):
    out=subprocess.check_output([str(aapt),'dump','permissions',str(apk)],text=True)
    permissions=set(re.findall(r"uses-permission(?:-sdk-\d+)?: name='([^']+)'",out))
    if permissions!=EXPECTED:raise ValueError('Unexpected APK permissions')
    root=ET.parse(manifest).getroot();app=root.find('application')
    if app is None or app.get(A+'allowBackup')!='false':raise ValueError('Unsafe backup configuration')
    if app.findall('service') or app.findall('provider'):raise ValueError('Unexpected service/provider')
    exported={n.get(A+'name') for n in app if n.get(A+'exported')=='true'}
    if exported!={'.MainActivity','.AmanTestAdmin'}:raise ValueError('Unexpected exported component')
    if app.find('receiver').get(A+'permission')!='android.permission.BIND_DEVICE_ADMIN':raise ValueError('Missing demo receiver restriction')
    with zipfile.ZipFile(aab) as z:
        names=set(z.namelist())
        if not {'BundleConfig.pb','base/manifest/AndroidManifest.xml'}<=names or z.testzip() is not None:raise ValueError('Invalid bundle')
        if any(re.fullmatch(r'META-INF/[^/]+\.(RSA|DSA|EC)',n,re.I) for n in names):raise ValueError('Expected unsigned private bundle')
    print(json.dumps({'apk_sha256':hashlib.sha256(apk.read_bytes()).hexdigest(),'unsigned_aab_sha256':hashlib.sha256(aab.read_bytes()).hexdigest(),'permissions':sorted(permissions),'production_approved':False}))
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--aapt',type=Path,required=True);p.add_argument('--apk',type=Path,required=True);p.add_argument('--aab',type=Path,required=True);p.add_argument('--manifest',type=Path,required=True);a=p.parse_args();run(a.aapt,a.apk,a.aab,a.manifest)
