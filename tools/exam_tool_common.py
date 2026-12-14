"""Shared offline exam tooling. No network or DB action on import."""
import hashlib,json,re
from pathlib import Path,PureWindowsPath
from urllib.parse import urlsplit

def require(ok,message):
 if not ok:raise ValueError(message)
def no_duplicates(pairs):
 out={}
 for k,v in pairs:
  require(k not in out,'Duplicate JSON field');out[k]=v
 return out
def read_json(path,max_bytes=10_000_000):
 p=Path(path);require(p.is_file() and p.stat().st_size<=max_bytes,'Input must be a bounded regular JSON file')
 return json.loads(p.read_text(encoding='utf-8-sig'),object_pairs_hook=no_duplicates,parse_constant=lambda _:(_ for _ in ()).throw(ValueError('Nonfinite JSON number')))
def write_json_new(path,value,protected=()):
 p=Path(path).resolve();require(p not in {Path(x).resolve() for x in protected},'Output cannot overwrite an input');require(not p.exists(),'Output exists; choose a new path');p.parent.mkdir(parents=True,exist_ok=True)
 with p.open('x',encoding='utf-8') as f:json.dump(value,f,ensure_ascii=False,indent=2);f.write('\n')
def sha(path):
 with Path(path).open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def slug(value):require(isinstance(value,str) and re.fullmatch(r'[a-z0-9-]{1,120}',value),'Invalid exam slug');return value
def key(value):require(isinstance(value,str) and re.fullmatch(r'[a-zA-Z0-9_-]{1,120}',value),'Invalid source key');return value
def https(value,max_len=1000):
 require(isinstance(value,str) and len(value)<=max_len,'Invalid HTTPS URL');u=urlsplit(value)
 try:port=u.port
 except ValueError:raise ValueError('Invalid HTTPS URL') from None
 require(u.scheme=='https' and u.hostname and u.username is None and u.password is None,'HTTPS without credentials required');return u

def rights(value,review=False):
 require(isinstance(value,dict),'Rights manifest required');https(value.get('sourceUrl'));note=value.get('rightsNote');require(isinstance(note,str) and 1<=len(note.strip())<=2000,'Real rights note required')
 if review:
  from datetime import date
  require(isinstance(value.get('reviewer'),str) and 1<=len(value['reviewer'].strip())<=200,'Reviewer required');date.fromisoformat(value.get('reviewedOn',''))
 return value

def local_path(root,relative):
 root=Path(root).resolve();require(root.is_dir(),'Media root must exist');require(isinstance(relative,str) and 1<=len(relative)<=500,'Invalid media path');w=PureWindowsPath(relative)
 require(not Path(relative).is_absolute() and not w.is_absolute() and not w.drive and '..' not in w.parts and '..' not in Path(relative).parts,'Relative path without traversal required');p=(root/relative).resolve();require(p.is_relative_to(root) and p.is_file(),'Media must be a file inside media root');return p

MIME={'.mp3':'audio/mpeg','.png':'image/png','.webp':'image/webp','.jpg':'image/jpeg','.jpeg':'image/jpeg'}
def asset_file(path,kind):
 p=Path(path);ext=p.suffix.lower();require(ext in MIME and (kind=='audio' and ext=='.mp3' or kind=='image' and ext!='.mp3'),'Unsupported asset kind/extension');require(0<p.stat().st_size<=(50_000_000 if kind=='audio' else 10_000_000),'Asset exceeds size limit')
 with p.open('rb') as f:magic=f.read(16)
 valid=(ext=='.mp3' and (magic.startswith(b'ID3') or len(magic)>1 and magic[0]==255 and magic[1]&224==224) or ext=='.png' and magic.startswith(b'\x89PNG\r\n\x1a\n') or ext in ('.jpg','.jpeg') and magic.startswith(b'\xff\xd8\xff') or ext=='.webp' and magic.startswith(b'RIFF') and magic[8:12]==b'WEBP')
 require(valid,'Asset signature does not match extension');return MIME[ext]
