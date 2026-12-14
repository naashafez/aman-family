"""Fictional data only. Run with two empty PostgreSQL databases or --sqlite-local."""
import argparse,os,sys,tempfile
from pathlib import Path
ROOT=Path(__file__).resolve().parents[1];sys.path[:0]=[str(ROOT),str(ROOT/'tests')]
from sqlalchemy import inspect
from cryptography.fernet import InvalidToken
from fastapi.testclient import TestClient
from aman import db
from aman.main import create_app
from scripts.staging_recovery import backup_database,restore_database,empty_target
from scripts.transfer_staging_db import fingerprint
from scripts.init_keys import create
from test_core import make_family,patch,getpol,code,pair,HEAD,PASS

def run(src_url,dst_url,tmp):
    src,dst=db.make_engine(src_url),db.make_engine(dst_url)
    try:
        assert src.url!=dst.url
        empty_target(src);empty_target(dst)
        with TestClient(create_app(src_url,False),headers=HEAD) as c:
            path,cid=make_family(c);assert patch(c,path,cid).status_code==200
            with TestClient(c.app,headers=HEAD) as k:
                assert pair(k,code(c,path,cid)).status_code==201
                assert k.post('/api/device/help').status_code==200
        key=tmp/'backup.key';wrong=tmp/'other.key';archive=tmp/'backup.enc';create(key);create(wrong)
        counts=backup_database(src,archive,key);assert counts['families']==1
        assert b'SQLite format' not in archive.read_bytes() and b'Sample family' not in archive.read_bytes()
        try:backup_database(src,archive,key);raise AssertionError('overwrite allowed')
        except FileExistsError:pass
        try:restore_database(archive,dst,wrong);raise AssertionError('wrong key allowed')
        except InvalidToken:pass
        assert not inspect(dst).get_table_names()
        bad=tmp/'bad.enc';v=bytearray(archive.read_bytes());v[len(v)//2]^=1;bad.write_bytes(v)
        try:restore_database(bad,dst,key);raise AssertionError('tampering allowed')
        except InvalidToken:pass
        assert not inspect(dst).get_table_names()
        assert restore_database(archive,dst,key)==counts
        with src.connect() as s,dst.connect() as d:
            for table in db.metadata.sorted_tables:assert fingerprint(s,table)==fingerprint(d,table)
        try:restore_database(archive,dst,key);raise AssertionError('nonempty restore allowed')
        except ValueError:pass
        with TestClient(create_app(dst_url,False),headers=HEAD) as c:
            assert c.post('/api/login',json={'email':'owner@example.test','password':PASS}).status_code==200
            assert getpol(c,path,cid)['daily_minutes']==75
            assert c.get(path+'/notification-center').json()['unread']==1
        print('PASS: '+src.dialect.name+' encrypted offline backup, wrong key/tamper rejection, verified restored content, restored application login and policy, no overwrite.')
    finally:src.dispose();dst.dispose()
if __name__=='__main__':
    p=argparse.ArgumentParser();p.add_argument('--sqlite-local',action='store_true');a=p.parse_args()
    with tempfile.TemporaryDirectory(prefix='aman-recovery-acceptance-') as d:
        tmp=Path(d)
        if a.sqlite_local:urls=['sqlite:///'+str(tmp/x) for x in ('source.db','target.db')]
        else:
            urls=[os.environ['AMAN_RECOVERY_SOURCE_URL'],os.environ['AMAN_RECOVERY_TARGET_URL']]
            if not all(x.startswith('postgresql') for x in urls):raise ValueError('PostgreSQL acceptance requires PostgreSQL URLs')
        run(*urls,tmp)
