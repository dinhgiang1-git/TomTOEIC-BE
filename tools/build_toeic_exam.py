"""Bind verified group media to supplied original/licensed content; never generates answers/rights."""
import argparse,copy,json
from exam_tool_common import read_json,write_json_new,require,slug,https
from validate_exam_bundle import validate

def bind(bundle,media):
 require(isinstance(bundle,dict) and isinstance(media,dict),'Objects required');require(media.get('schemaVersion')==1 and media.get('examSlug')==bundle.get('slug'),'Media belongs to another exam');result=copy.deepcopy(bundle);groups=result.get('groups',[]);require(isinstance(groups,list),'groups array required');by_key={g.get('sourceKey'):g for g in groups if isinstance(g,dict)};require(len(by_key)==len(groups),'Duplicate group keys');seen=set();assets=media.get('assets');require(isinstance(assets,list) and len(assets)<=400,'Invalid media map');require(not (bundle.get('published') or bundle.get('mediaReviewed')) or media.get('uploaded') is True,'Reviewed/published bundle cannot bind a dry-run upload map')
 for a in assets:
  require(isinstance(a,dict),'Invalid asset map');key=a.get('groupSourceKey');kind=a.get('kind');require(key in by_key and kind in ('audio','image') and (key,kind) not in seen,'Foreign/duplicate mapped group asset');seen.add((key,kind));url=a.get('url');https(url,500);by_key[key]['audioUrl' if kind=='audio' else 'imageUrl']=url
 report=validate(result,'engine');require(report['valid'],'Bound document fails engine mirror; run validator for details');return result

def blueprint(exam_slug):
 # Authoring checklist, intentionally NOT an ExamDraft and not playable/importable.
 groups=[];number=0
 for part,counts in {1:[1]*6,2:[1]*25,3:[3]*13,4:[3]*10,5:[1]*30,6:[4]*4,7:[2,2,2,2,3,3,3,4,4,4,5,5,5,5,5]}.items():
  for pos,count in enumerate(counts):
   numbers=list(range(number+1,number+count+1));number+=count;groups.append({'sourceKey':f'p{part}_{pos+1:02}','part':part,'position':pos,'questionNumbers':numbers,'needsAudio':part<=4,'needsImage':part==1,'needsPassage':part>=6,'contentAuthored':False})
 require(number==200,'Internal blueprint count error');return {'schemaVersion':1,'kind':'AUTHORING_BLUEPRINT_NOT_EXAM','examSlug':slug(exam_slug),'testType':'FULL_TEST','durationMinutes':120,'questionCount':200,'groups':groups,'rightsProvided':False,'contentAuthored':False,'mediaCreated':False,'published':False}

def main():
 p=argparse.ArgumentParser();p.add_argument('--input');p.add_argument('--media-map');p.add_argument('--blueprint-slug');p.add_argument('--output',required=True);a=p.parse_args()
 if a.blueprint_slug:require(not a.input and not a.media_map,'Choose blueprint or bind');out=blueprint(a.blueprint_slug);protected=[]
 else:require(a.input and a.media_map,'--input and --media-map required');out=bind(read_json(a.input),read_json(a.media_map));protected=[a.input,a.media_map]
 write_json_new(a.output,out,protected);print(json.dumps({'written':True,'kind':out.get('kind','ExamDraft'),'published':out.get('published',False)}));return 0
if __name__=='__main__':raise SystemExit(main())
