"""Convert original author turns to render script only after explicit operator voice choices."""
import argparse,hashlib,json
from exam_tool_common import read_json,write_json_new,require,key,rights
from generate_exam_audio import validate_script

def role_id(group,turn):return group+'_'+hashlib.sha256((turn['speaker']+'|'+turn['locale']).encode('utf-8')).hexdigest()[:12]
def voice_template(n):
 roles={}
 for g in n['audioScripts']:
  group=key(g['groupSourceKey'])
  for t in g['turns']:
   ident=role_id(group,t);roles[ident]={'speaker':t['speaker'],'groupSourceKey':group,'locale':t['locale'],'voice':None}
 return {'schemaVersion':1,'examSlug':n['examSlug'],'voices':roles}
def prepare(n,selection,media_root):
 template=voice_template(n);require(selection.get('schemaVersion')==1 and selection.get('examSlug')==n['examSlug'],'Voice selection must match exam');chosen=selection.get('voices');require(isinstance(chosen,dict) and set(chosen)==set(template['voices']),'Supply every required speaker identity, no foreign identities');voices={}
 for ident,role in template['voices'].items():
  v=chosen[ident];require(isinstance(v,dict) and v.get('locale')==role['locale'],'Voice locale must match planned speaker');voices[ident]={'locale':v['locale'],'voice':v.get('voice')}
 # Renderer accepts <=24 voice identities per script. Full tests can have more characters;
 # deduplicate by explicitly selected locale/voice, without choosing a provider voice automatically.
 identities={};aliases={};dedup={}
 for ident,v in voices.items():
  pair=(v['locale'],v['voice']);alias=identities.setdefault(pair,'voice_'+str(len(identities)+1));aliases[ident]=alias;dedup[alias]=v
 require(len(dedup)<=24,'At most24 distinct explicit voices');groups=[]
 for g in n['audioScripts']:
  group=key(g['groupSourceKey']);segments=[]
  for t in g['turns']:
   segments.append({'text':t['text'],'speaker':aliases[role_id(group,t)]});pause=t.get('pauseAfterMs',0);require(type(pause) is int and 0<=pause<=30000,'Pause0..30000 required')
   if pause:segments.append({'silenceMs':pause})
  groups.append({'sourceKey':group,'part':g['part'],'output':group+'.mp3','segments':segments})
 out={'schemaVersion':1,'examSlug':n['examSlug'],'rights':rights(n.get('rights')),'voices':dedup,'groups':groups};validate_script(out,media_root);return out

def main():
 p=argparse.ArgumentParser();p.add_argument('authoring');p.add_argument('--voices');p.add_argument('--template',action='store_true');p.add_argument('--media-root',default='.');p.add_argument('--output',required=True);a=p.parse_args();n=read_json(a.authoring);protected=[a.authoring]
 if a.template:out=voice_template(n)
 else:
  require(a.voices,'Explicit completed voice selection required');protected.append(a.voices);out=prepare(n,read_json(a.voices),a.media_root)
 write_json_new(a.output,out,protected);print(json.dumps({'written':True,'template':a.template,'networkCalled':False}));return 0
if __name__=='__main__':raise SystemExit(main())
