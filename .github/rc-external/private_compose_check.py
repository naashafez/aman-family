"""Validate private staging compose config without applying it or printing secrets."""
import json,sys
def validate(config):
    services=config.get('services',{})
    if set(services)!= {'app','db'}:raise ValueError('Unexpected services')
    app,db=services['app'],services['db']
    if db.get('ports') or any(s.get('network_mode')=='host' or s.get('privileged') for s in services.values()):raise ValueError('Public or privileged database/application')
    ports=app.get('ports',[])
    if len(ports)!=1 or ports[0].get('host_ip')!='127.0.0.1' or str(ports[0].get('target'))!='8000':raise ValueError('App must be loopback-only')
    if app.get('read_only') is not True or 'ALL' not in app.get('cap_drop',[]) or 'no-new-privileges:true' not in app.get('security_opt',[]):raise ValueError('Container hardening missing')
    if 'postgres_password' not in config.get('secrets',{}) or 'mfa_key' not in config.get('secrets',{}):raise ValueError('Secret declarations missing')
    return {'private_staging_config':True,'public_deployment':False,'production_approved':False}
if __name__=='__main__':
    try:print(json.dumps(validate(json.load(sys.stdin))))
    except Exception:print('Private compose preflight failed.',file=sys.stderr);sys.exit(1)
