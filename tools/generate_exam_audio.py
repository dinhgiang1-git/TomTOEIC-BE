"""Offline audio plan/compose. Network synthesis ONLY with explicit flags and supplied voices."""
import argparse,json,math,re,shutil,subprocess,tempfile
from pathlib import Path
from exam_tool_common import read_json,write_json_new,require,slug,key,rights,local_path,sha
LOCALES={'en-US','en-GB','en-AU','en-CA'}
def validate_script(n,media_root):
 require(isinstance(n,dict) and n.get('schemaVersion')==1,'schemaVersion1 required');slug(n.get('examSlug'));rights(n.get('rights'));voices=n.get('voices',{});require(isinstance(voices,dict) and len(voices)<=24,'Invalid voice map');groups=n.get('groups');require(isinstance(groups,list) and 1<=len(groups)<=100,'groups1..100 required');seen=set();outputs=set();total_segments=0
 for ident,v in voices.items():
  key(ident);require(isinstance(v,dict) and v.get('locale') in LOCALES and isinstance(v.get('voice'),str) and re.fullmatch(re.escape(v['locale'])+r'-[a-zA-Z0-9-]{1,100}',v['voice']),'Explicit supported locale/voice required')
 for g in groups:
  require(isinstance(g,dict),'Invalid audio group');sk=key(g.get('sourceKey'));require(sk not in seen and type(g.get('part')) is int and 1<=g['part']<=4,'Duplicate/invalid listening group');seen.add(sk);out=g.get('output');require(isinstance(out,str) and re.fullmatch(r'[a-zA-Z0-9_-]{1,100}\.mp3',out) and out not in outputs,'Unique MP3 basename required');outputs.add(out);segments=g.get('segments');require(isinstance(segments,list) and 1<=len(segments)<=100,'segments1..100 required');total_segments+=len(segments);require(total_segments<=2000,'At most2000 audio segments')
  for s in segments:
   require(isinstance(s,dict),'Invalid segment');present=[k for k in ('text','clip','silenceMs') if k in s];require(len(present)==1,'Each segment has exactly one text,clip,silenceMs')
   if 'text' in s:require(isinstance(s['text'],str) and 1<=len(s['text'].strip())<=4000 and s.get('speaker') in voices,'Text needs supplied voice speaker')
   elif 'clip' in s:require(local_path(media_root,s['clip']).suffix.lower() in ('.wav','.mp3','.m4a'), 'Only local audio clips allowed')
   else:require(type(s['silenceMs']) is int and 0<=s['silenceMs']<=30000,'Silence0..30000ms required')
 return {'groups':len(groups),'segments':total_segments,'textSegments':sum('text' in s for g in groups for s in g['segments']),'localClips':sum('clip' in s for g in groups for s in g['segments']),'plannedLocales':sorted({v['locale'] for v in voices.values()}),'createdFiles':0,'networkCalled':False}

def run(command,timeout=60):
 try:result=subprocess.run(command,stdout=subprocess.PIPE,stderr=subprocess.PIPE,timeout=timeout,check=False)
 except (OSError,subprocess.TimeoutExpired):raise ValueError('Audio command unavailable or timed out') from None
 require(result.returncode==0,'Audio command failed; provider/private output is not logged');require(len(result.stdout)<=65536,'Unexpected tool output');return result.stdout

def duration(path,ffprobe):
 data=json.loads(run([ffprobe,'-v','error','-protocol_whitelist','file,pipe','-show_entries','format=duration','-of','json',str(path)],10));value=float(data['format']['duration']);require(math.isfinite(value) and 0<value<=600,'Audio duration must be0..600s');return value

def render(n,media_root,output_root,synthesize=False,allow_network=False,provider=None,runner=run,probe=duration):
 plan=validate_script(n,media_root);require(not plan['textSegments'] or synthesize and allow_network and provider=='edge','Text synthesis needs --synthesize --allow-network --provider edge; no default provider')
 ffmpeg=shutil.which('ffmpeg');ffprobe=shutil.which('ffprobe');require(ffmpeg and ffprobe,'Install ffmpeg and ffprobe before rendering');edge=shutil.which('edge-tts') if plan['textSegments'] else None;require(not plan['textSegments'] or edge,'Install optional edge-tts before explicit synthesis');root=Path(output_root).resolve();root.mkdir(parents=True,exist_ok=True);require(all(not (root/g['output']).exists() for g in n['groups']),'Output audio exists; refusing overwrite');assets=[]
 # TemporaryDirectory is generated inside the checked output root, never a caller-supplied deletion target.
 with tempfile.TemporaryDirectory(prefix='exam-audio-',dir=root) as temp:
  stage=Path(temp).resolve();require(stage.is_relative_to(root),'Invalid stage path');completed=[]
  for gi,g in enumerate(n['groups']):
   waves=[];seconds=0.0
   for si,s in enumerate(g['segments']):
    wave=stage/f'g{gi}-s{si}.wav'
    if 'silenceMs' in s:
     if s['silenceMs']==0:continue
     seconds+=s['silenceMs']/1000;runner([ffmpeg,'-v','error','-nostdin','-n','-f','lavfi','-i','anullsrc=channel_layout=mono:sample_rate=24000','-t',str(s['silenceMs']/1000),'-c:a','pcm_s16le',str(wave)],30)
    else:
     if 'clip' in s:clip=local_path(media_root,s['clip'])
     else:
      clip=stage/f'tts-{gi}-{si}.mp3';v=n['voices'][s['speaker']];runner([edge,'--voice',v['voice'],'--text',s['text'],'--write-media',str(clip)],60)
     seconds+=probe(clip,ffprobe);require(seconds<=600,'Group audio exceeds10minutes');runner([ffmpeg,'-v','error','-nostdin','-n','-protocol_whitelist','file,pipe','-i',str(clip),'-vn','-ac','1','-ar','24000','-c:a','pcm_s16le',str(wave)],60)
    waves.append(wave)
   require(waves and seconds<=600,'Empty or oversized audio group');concat=stage/f'concat-{gi}.txt';concat.write_text(''.join("file '"+w.name+"'\n" for w in waves),encoding='utf-8');mp3=stage/g['output'];runner([ffmpeg,'-v','error','-nostdin','-n','-protocol_whitelist','file,pipe','-f','concat','-safe','1','-i',str(concat),'-vn','-ac','1','-ar','24000','-b:a','80k',str(mp3)],90);measured=probe(mp3,ffprobe);completed.append((mp3,root/g['output']));assets.append({'id':g['sourceKey']+'-audio','kind':'audio','groupSourceKey':g['sourceKey'],'path':g['output'],'sha256':sha(mp3),'durationMs':round(measured*1000)})
  # Do not expose partially rendered outputs as a completed bundle.
  for src,dest in completed:
   with src.open('rb') as source,dest.open('xb') as target:shutil.copyfileobj(source,target)
 return {'schemaVersion':1,'examSlug':n['examSlug'],'rights':n['rights'],'audioProvenance':{'provider':'edge' if plan['textSegments'] else 'licensed-local-clips','networkCalled':bool(plan['textSegments']),'reviewed':False},'assets':assets}

def main():
 p=argparse.ArgumentParser();p.add_argument('script');p.add_argument('--media-root',required=True);p.add_argument('--output-root');p.add_argument('--report');p.add_argument('--render',action='store_true');p.add_argument('--synthesize',action='store_true');p.add_argument('--allow-network',action='store_true');p.add_argument('--provider',choices=['edge']);a=p.parse_args();n=read_json(a.script);plan=validate_script(n,a.media_root);result=plan
 if a.render:
  require(a.output_root and a.report,'Render needs output-root and a new report');require(not Path(a.report).exists() and Path(a.report).resolve()!=Path(a.script).resolve(),'Report must be new and distinct');require(Path(a.report).resolve() not in {(Path(a.output_root)/g['output']).resolve() for g in n['groups']},'Report cannot alias generated audio');result=render(n,a.media_root,a.output_root,a.synthesize,a.allow_network,a.provider)
 if a.report:write_json_new(a.report,result,[a.script])
 print(json.dumps(plan if a.render else result));return 0
if __name__=='__main__':raise SystemExit(main())
