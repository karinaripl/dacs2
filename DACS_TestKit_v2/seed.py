#!/usr/bin/env python3
"""Prepare DACS v2 fixtures. No delete operations; upload only to newly created buckets."""
import argparse, hashlib, json, mimetypes, os, uuid
from datetime import datetime, timedelta, timezone
from pathlib import Path
ROOT=Path(__file__).resolve().parent
DATA=ROOT/'data'
ROWS=json.loads((ROOT/'manifest.json').read_text(encoding='utf-8'))
PREFIX='dacs-fixture-v2/'

def iso(d): return d.isoformat(timespec='seconds').replace('+00:00','Z')
def write_json(p, obj): p.write_text(json.dumps(obj,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
def event(bucket,path,when,i):
    return {'time':iso(when),'api':{'name':'GetObject','bucket':bucket,'object':PREFIX+path,'statusCode':200},'requestID':f'dacs-v2-{i}'}
def audit_file(p, events):
    p.write_text(''.join(json.dumps(e,ensure_ascii=False)+'\n' for e in sorted(events,key=lambda e:e['time'])),encoding='utf-8')
def client(args):
    try:
        import boto3
        from botocore.config import Config
    except ImportError: raise SystemExit('Install requirements: python -m pip install -r requirements.txt')
    if not os.getenv('AWS_ACCESS_KEY_ID') or not os.getenv('AWS_SECRET_ACCESS_KEY'):
        raise SystemExit('Set AWS_ACCESS_KEY_ID and AWS_SECRET_ACCESS_KEY in environment.')
    return boto3.client('s3',endpoint_url=args.endpoint,region_name=args.region,config=Config(s3={'addressing_style':'path'},retries={'max_attempts':3}))
def verify():
    actual={p.relative_to(DATA).as_posix() for p in DATA.rglob('*') if p.is_file()}
    expected={r['path'] for r in ROWS}
    if actual!=expected: raise SystemExit('Fixture folder differs from manifest. Use a fresh extraction (phase2 copy not yet applied).')
    for r in ROWS:
        p=DATA/r['path'];b=p.read_bytes()
        if len(b)!=r['bytes'] or hashlib.sha256(b).hexdigest()!=r['sha256']:
            raise SystemExit('Fixture mismatch: '+r['path'])
def main():
    ap=argparse.ArgumentParser(description=__doc__)
    ap.add_argument('--upload',action='store_true',help='Create fresh test buckets and upload fixtures. Never deletes or uses existing buckets.')
    ap.add_argument('--endpoint',default=os.getenv('S3_ENDPOINT','http://localhost:9000'))
    ap.add_argument('--agent-endpoint',help='Endpoint accessible from DACS container, if different from upload endpoint.')
    ap.add_argument('--region',default=os.getenv('AWS_DEFAULT_REGION','us-east-1'))
    ap.add_argument('--output',default='output',help='Folder for manifests, audit and config. Relative to kit root.')
    ap.add_argument('--restore-fs-times',action='store_true',help='Set historical mtime/atime only on verified files inside data/. No creation time emulation.')
    args=ap.parse_args(); verify()
    now=datetime.now(timezone.utc).replace(microsecond=0)
    start=now-timedelta(days=400); end=now-timedelta(hours=2); partial_start=now-timedelta(days=14)
    out=Path(args.output); out=out if out.is_absolute() else ROOT/out
    out.mkdir(parents=True,exist_ok=True)
    if args.upload:
        # UUID names ensure no reuse/overwrite of a user's existing buckets.
        suffix=uuid.uuid4().hex[:12]
        bucket=f'dacs-v2-data-{suffix}'; aud=f'dacs-v2-audit-{suffix}'; arc=f'dacs-v2-archive-{suffix}'
    else: bucket='dacs-v2-data-example';aud='dacs-v2-audit-example';arc='dacs-v2-archive-example'
    if args.restore_fs_times:
        for r in ROWS:
            t=(now-timedelta(days=r['modified_days_ago'])).timestamp();os.utime(DATA/r['path'],(t,t))
    events=[]
    for i,r in enumerate(ROWS):
        if r['last_read_days_ago'] is not None:
            events.append(event(bucket,r['path'],now-timedelta(days=r['last_read_days_ago']),i))
    partial=[e for e in events if partial_start<=datetime.fromisoformat(e['time'].replace('Z','+00:00'))<=end]
    phase2=events+[event(bucket,'Projects/lifecycle/revived.txt',now-timedelta(days=1),'phase2')]
    for name,ev in [('minio_audit_full.jsonl',events),('minio_audit_partial.jsonl',partial),('minio_audit_phase2.jsonl',phase2)]:audit_file(out/name,ev)
    config={'endpoint':args.agent_endpoint or args.endpoint,'region':args.region,'bucket':bucket,'prefix':PREFIX,'accessKey':'<YOUR_ACCESS_KEY>','secretKey':'<YOUR_SECRET_KEY>','sessionToken':None,'archiveBucket':arc}
    variants={}
    for name,fn,s in [('full','minio_audit_full.jsonl',start),('partial','minio_audit_partial.jsonl',partial_start),('phase2','minio_audit_phase2.jsonl',start)]:
        variants[name]={**config,'auditLog':{'bucket':aud,'key':PREFIX+fn,'coverageStart':iso(s),'coverageEnd':iso(end)}}
    variants['no-audit']={**config,'auditLog':None}
    for name,conf in variants.items():write_json(out/f'agent-source-config.{name}.example.json',conf)
    run={'uploaded':False,'base_utc':iso(now),'data_bucket':bucket,'audit_bucket':aud,'archive_bucket':arc,'prefix':PREFIX,'objects':len(ROWS),'audit_events_full':len(events),'audit_events_partial':len(partial),'audit_events_phase2':len(phase2),'endpoint':args.endpoint,'region':args.region}
    if args.upload:
        s3=client(args)
        # Always stop if a bucket already exists. Never write into an existing one.
        for b in (bucket,aud,arc):
            from botocore.exceptions import ClientError
            try:
                s3.head_bucket(Bucket=b)
            except ClientError as exc:
                if str(exc.response.get('Error',{}).get('Code')) not in ('404','NoSuchBucket','NotFound'):
                    raise
            else:
                raise SystemExit('Refusing to use existing bucket: '+b)
            kw={'Bucket':b}
            if args.region!='us-east-1':kw['CreateBucketConfiguration']={'LocationConstraint':args.region}
            s3.create_bucket(**kw)
            print('Created:',b,flush=True)
        for r in ROWS:
            data=(DATA/r['path']).read_bytes(); meta={'creation-time':iso(now-timedelta(days=r['created_days_ago'])),'fixture-modification-time':iso(now-timedelta(days=r['modified_days_ago'])),'dacs-fixture-scenario':r['scenario']}
            if r['last_read_days_ago'] is not None:meta['last-access-time']=iso(now-timedelta(days=r['last_read_days_ago']))
            s3.put_object(Bucket=bucket,Key=PREFIX+r['path'],Body=data,Metadata=meta,ContentType=mimetypes.guess_type(r['path'])[0] or 'application/octet-stream')
        for name in ('minio_audit_full.jsonl','minio_audit_partial.jsonl','minio_audit_phase2.jsonl'):
            s3.put_object(Bucket=aud,Key=PREFIX+name,Body=(out/name).read_bytes(),ContentType='application/x-ndjson')
        run['uploaded']=True
    write_json(out/'run.json',run)
    print(json.dumps(run,ensure_ascii=False,indent=2)); print('S3 LastModified is actual upload time. Historical mtime works only on local filesystem. Audit events are synthetic.')
if __name__=='__main__':main()
