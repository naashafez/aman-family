"""Offline fictional-data staging backup and recovery; not production certified.
Stop applications before running. Keep the separate MFA key securely.
"""
import argparse, os, sys, tempfile
from pathlib import Path
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from sqlalchemy import inspect
from aman import db
from scripts.transfer_staging_db import copy_database
from scripts.encrypted_backup import encrypt_backup,decrypt_backup
from scripts.ops_check import check

def empty_target(engine):
    if inspect(engine).get_table_names():
        raise ValueError('Restoration requires a new empty database')

def backup_database(source,target,key):
    target=Path(target)
    if target.exists(): raise FileExistsError('Choose a new backup path')
    if not check(source)['ok']: raise RuntimeError('Source integrity check failed')
    with tempfile.TemporaryDirectory(prefix='aman-recovery-') as tmp:
        snapshot=Path(tmp)/'snapshot.db'
        engine=db.make_engine('sqlite:///'+str(snapshot))
        try:
            counts=copy_database(source,engine)
            if not check(engine)['ok']:raise RuntimeError('Snapshot integrity check failed')
        finally:engine.dispose()
        encrypt_backup(snapshot,target,key)
    return counts

def restore_database(source,target,key):
    empty_target(target)
    with tempfile.TemporaryDirectory(prefix='aman-recovery-') as tmp:
        snapshot=Path(tmp)/'snapshot.db'
        decrypt_backup(source,snapshot,key)
        engine=db.make_engine('sqlite:///'+str(snapshot))
        try:
            if not check(engine)['ok']:raise RuntimeError('Snapshot integrity check failed')
            counts=copy_database(engine,target)
            if not check(target)['ok']:raise RuntimeError('Destination integrity check failed')
        finally:engine.dispose()
    return counts

def main():
    p=argparse.ArgumentParser(description=__doc__);p.add_argument('command',choices=['backup','restore']);p.add_argument('archive',type=Path);p.add_argument('--key-file',required=True,type=Path);p.add_argument('--confirm-offline-fictional-data',action='store_true');a=p.parse_args()
    if not a.confirm_offline_fictional_data:p.error('Stop all apps and confirm isolated fictional data')
    engine=None
    try:
        engine=db.make_engine(os.environ['AMAN_RECOVERY_DB_URL'])
        if engine.dialect.name!='postgresql':raise ValueError('CLI requires an isolated PostgreSQL database')
        counts=backup_database(engine,a.archive,a.key_file) if a.command=='backup' else restore_database(a.archive,engine,a.key_file)
        print('PASS: verified encrypted staging operation; tables='+str(len(counts)))
    except Exception as exc:
        print('Recovery failed; inspect privately. Error type: '+type(exc).__name__,file=sys.stderr);return 1
    finally:
        if engine is not None:engine.dispose()
    return 0
if __name__=='__main__':raise SystemExit(main())
