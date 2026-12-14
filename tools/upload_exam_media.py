"""R2/S3 media upload. Default validates local assets + plans immutable URLs, NO network."""
import argparse,json,os
from pathlib import Path
from urllib.parse import quote
from exam_tool_common import read_json,write_json_new,require,slug,key,https,rights,local_path,asset_file,sha

def prepare(manifest,root):
 require(isinstance(manifest,dict) and manifest.get('schemaVersion')==1,'schemaVersion1 required');exam=slug(manifest.get('examSlug'));base=manifest.get('publicBaseUrl');u=https(base);require(not u.query and not u.fragment and u.port in (None,443),'Stable HTTPS public base without query/fragment required');rights(manifest.get('rights'),review=True);assets=manifest.get('assets');require(isinstance(assets,list) and 1<=len(assets)<=400,'assets1..400 required');seen=set();groups=set();prepared=[]
 for a in assets:
  require(isinstance(a,dict),'Asset object required');ident=key(a.get('id'));group=key(a.get('groupSourceKey'));kind=a.get('kind');require(kind in ('audio','image') and ident not in seen and (group,kind) not in groups,'Duplicate asset identity/group kind');seen.add(ident);groups.add((group,kind));path=local_path(root,a.get('path'));mime=asset_file(path,kind);digest=sha(path);require(a.get('sha256')==digest,'Asset checksum mismatch');object_key=f'exams/{exam}/{kind}/{ident}.{digest[:16]}{path.suffix.lower()}';url=base.rstrip('/')+'/'+quote(object_key,safe='/');require(len(url)<=500,'Final media URL exceeds engine limit');prepared.append({'id':ident,'groupSourceKey':group,'kind':kind,'path':str(path),'mime':mime,'sha256':digest,'key':object_key,'url':url,'bytes':path.stat().st_size})
 return {'schemaVersion':1,'examSlug':exam,'rights':manifest['rights'],'uploaded':False,'assets':prepared}

def upload(prepared,client,bucket):
 # Every path/checksum was validated before network work; recheck all first to catch edits since planning.
 for a in prepared['assets']:require(sha(a['path'])==a['sha256'],'Media changed since validation')
 for a in prepared['assets']:
  with Path(a['path']).open('rb') as f:client.put_object(Bucket=bucket,Key=a['key'],Body=f,ContentType=a['mime'],CacheControl='public,max-age=31536000,immutable',Metadata={'sha256':a['sha256']})
 return {**prepared,'uploaded':True}

def client_from_environment():
 names=('R2_ENDPOINT','R2_ACCESS_KEY_ID','R2_SECRET_ACCESS_KEY','R2_BUCKET');require(all(os.environ.get(k) for k in names),'Explicit R2 environment configuration required');u=https(os.environ['R2_ENDPOINT']);require(not u.query and not u.fragment and u.path in ('','/') and u.port in (None,443),'Invalid R2 endpoint')
 try:import boto3;from botocore.config import Config
 except ImportError:raise ValueError('Install optional boto3 before explicit upload') from None
 return boto3.client('s3',endpoint_url=os.environ['R2_ENDPOINT'],region_name='auto',aws_access_key_id=os.environ['R2_ACCESS_KEY_ID'],aws_secret_access_key=os.environ['R2_SECRET_ACCESS_KEY'],config=Config(connect_timeout=5,read_timeout=15,retries={'max_attempts':2})),os.environ['R2_BUCKET']

def main():
 p=argparse.ArgumentParser();p.add_argument('manifest');p.add_argument('--media-root',required=True);p.add_argument('--output',required=True);p.add_argument('--upload',action='store_true');a=p.parse_args();target=Path(a.output).resolve();require(not target.exists() and target!=Path(a.manifest).resolve(),'Output must be new and distinct');prepared=prepare(read_json(a.manifest),a.media_root)
 if a.upload:
  client,bucket=client_from_environment()
  try:prepared=upload(prepared,client,bucket)
  except Exception:raise ValueError('Upload failed; no success map written. Check provider privately; credentials/bodies are not logged.') from None
 # Output retains rights + identity/checksum, but strips local absolute paths and provider object keys.
 public={**prepared,'assets':[{k:v for k,v in x.items() if k!='path'} for x in prepared['assets']]};write_json_new(a.output,public,[a.manifest,*[x['path'] for x in prepared['assets']]]);print(json.dumps({'assets':len(prepared['assets']),'uploaded':prepared['uploaded']}));return 0
if __name__=='__main__':raise SystemExit(main())
