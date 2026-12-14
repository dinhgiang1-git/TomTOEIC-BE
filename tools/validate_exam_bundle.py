"""TOEIC authoring validation. Default offline; Java ExamBundleValidator remains engine authority."""
import argparse,ipaddress,json,re,socket,time,urllib.request,urllib.error
from collections import Counter
from urllib.parse import urlsplit
from exam_tool_common import read_json,write_json_new,require,https
COUNTS={1:6,2:25,3:39,4:30,5:30,6:16,7:54}
def strlen(s):return len(s.encode('utf-16-le'))//2

def validate(bundle,profile='engine'):
 errors=[];warnings=[]
 def need(ok,path,message):
  if not ok:errors.append({'path':path,'message':message})
  return bool(ok)
 def text(n,k,max_len,required,path):
  v=n.get(k)
  if v is None:need(not required,path+'.'+k,'Required string');return None
  if not need(isinstance(v,str),path+'.'+k,'Expected string'):return None
  v=v.strip();need(strlen(v)<=max_len and (not required or bool(v)),path+'.'+k,'Blank or exceeds text limit');return v
 def integer(n,k,lo,hi,path):
  v=n.get(k);need(type(v) is int and lo<=v<=hi,path+'.'+k,'Integer out of bounds');return v if type(v) is int and lo<=v<=hi else None
 def url(v,path):
  if not v:return
  try:https(v)
  except (ValueError,TypeError):need(False,path,'HTTPS URL without credentials required')
 if not isinstance(bundle,dict):return {'valid':False,'profile':profile,'questionCount':0,'partCounts':{},'mediaCount':0,'media':[],'errors':[{'path':'$','message':'Object required'}],'warnings':[]}
 n=bundle;s=text(n,'slug',120,True,'$');typ=text(n,'testType',16,True,'$');need(bool(s and re.fullmatch('[a-z0-9-]+',s)),'$.slug','Invalid slug');need(typ in ('FULL_TEST','MINI_TEST','PART_DRILL'),'$.testType','Invalid testType');duration=integer(n,'durationMinutes',5,150,'$');text(n,'title',200,True,'$')
 for k in ('isPremium','published','mediaReviewed'):need(type(n.get(k)) is bool,'$.'+k,'Boolean required')
 published=n.get('published') is True;source=text(n,'sourceUrl',1000,False,'$');right=text(n,'rightsNote',2000,False,'$');url(source,'$.sourceUrl');groups=n.get('groups')
 if not need(isinstance(groups,list) and len(groups)<=200,'$.groups','Array <=200 required'):groups=[]
 numbers=set();sources=set();positions=set();parts=set();counts=Counter();keys=Counter();ordered=[];media=[]
 for gi,g in enumerate(groups):
  gp=f'$.groups[{gi}]'
  if not need(isinstance(g,dict),gp,'Object required'):continue
  sk=text(g,'sourceKey',120,True,gp);need(bool(sk and re.fullmatch('[a-zA-Z0-9_-]+',sk) and sk not in sources),gp+'.sourceKey','Invalid or duplicate sourceKey');sources.add(sk);part=integer(g,'part',1,7,gp);position=integer(g,'position',0,199,gp);need((part,position) not in positions,gp+'.position','Duplicate part position');positions.add((part,position));parts.add(part)
  fields={k:text(g,k,max_len,False,gp) for k,max_len in [('instructions',5000),('passage',30000),('audioUrl',500),('imageUrl',500),('transcript',30000)]}
  for k in ('audioUrl','imageUrl'):
   url(fields[k],gp+'.'+k)
   if fields[k]:media.append({'kind':'audio' if k=='audioUrl' else 'image','url':fields[k],'path':gp+'.'+k})
  qs=g.get('questions')
  if not need(isinstance(qs,list) and 1<=len(qs)<=200,gp+'.questions','Array1..200 required'):qs=[]
  local=[]
  for qi,q in enumerate(qs):
   qp=gp+f'.questions[{qi}]'
   if not need(isinstance(q,dict),qp,'Object required'):continue
   num=integer(q,'questionNumber',1,200,qp);need(num not in numbers,qp+'.questionNumber','Duplicate question number');numbers.add(num);local.append(num);counts[part]+=1
   skill=text(q,'skillTag',64,True,qp);need(bool(skill and re.fullmatch('[a-z0-9_]+',skill)),qp+'.skillTag','Invalid skillTag');text(q,'prompt',5000,True,qp);text(q,'explanationVi',10000,True,qp);correct=text(q,'correctKey',4,True,qp);keys[correct]+=1;opts=q.get('options');allowed='ABC' if part==2 else 'ABCD'
   if not need(isinstance(opts,list) and len(opts)==len(allowed),qp+'.options','Incorrect option count'):opts=[]
   seen=set()
   for oi,o in enumerate(opts):
    op=qp+f'.options[{oi}]'
    if not need(isinstance(o,dict),op,'Object required'):continue
    k=text(o,'key',1,True,op);need(isinstance(k,str) and k in allowed and k not in seen,op+'.key','Invalid or duplicate key');seen.add(k);text(o,'text',2000,part is not None and part>2,op)
   need(correct in seen,qp+'.correctKey','Correct key not in options')
  if part is not None and position is not None:ordered.append((part,position,sorted(v for v in local if v is not None)))
  if published:
   if part is not None and part<=4:need(bool(fields['audioUrl']) and n.get('mediaReviewed') is True,gp,'Listening needs reviewed audio')
   if part==1:need(bool(fields['imageUrl']),gp+'.imageUrl','Part1 image required')
   if part is not None and part>=6:need(bool(fields['passage']),gp+'.passage','Reading passage required')
   if typ=='FULL_TEST' and part in range(1,7):need(len(qs)==({3:3,4:3,6:4}.get(part,1)),gp+'.questions','Invalid full-test group size')
  if profile=='release':
   if part is not None and part<=4:need(bool(fields['transcript']),gp+'.transcript','Release needs actual listening transcript')
   if part==7:need(2<=len(qs)<=5,gp+'.questions','Release Part7 group should contain2..5 questions')
 if published:
  need(bool(numbers) and None not in numbers and min(numbers)==1 and max(numbers)==len(numbers),'$.groups','Published numbering must be continuous from1');need(bool(source and right),'$','Published source/rights note required')
  if typ=='PART_DRILL':need(len(parts)==1,'$.groups','Part drill has exactly1 part')
  if typ=='FULL_TEST':need(duration==120,'$.durationMinutes','Full test120minutes');need(dict(counts)==COUNTS,'$.groups','Full test counts6/25/39/30/30/16/54');need([x for _,_,nums in sorted(ordered) for x in nums]==list(range(1,201)),'$.groups','Full numbering follows sorted Part/position')
 if profile=='release':
  need(published,'$.published','Release validation requires an intentionally published-ready document (tool does not publish it)');need(bool(source and right),'$','Real source/rights assertion required')
  if numbers:
   for k,total in keys.items():
    if total/len(numbers)>.35:warnings.append({'path':'$.groups','message':f'Answer key distribution {k} exceeds35%; editorial review, not engine rejection'})
  if n.get('mediaReviewed') is True and not any(type(g.get('part')) is int and g['part']<=4 for g in groups if isinstance(g,dict)):warnings.append({'path':'$.mediaReviewed','message':'No listening media; flag is author assertion only'})
 return {'valid':not errors,'profile':profile,'questionCount':sum(counts.values()),'partCounts':dict(counts),'mediaCount':len(media),'errors':errors,'warnings':warnings,'media':media}

class NoRedirect(urllib.request.HTTPRedirectHandler):
 def redirect_request(self,*args,**kwargs):return None

def probe_media(media,allow_hosts,timeout=5,deadline_seconds=60,resolver=socket.getaddrinfo,opener=None):
 require(allow_hosts,'Explicit CDN allow-host required');hosts={h.lower().rstrip('.') for h in allow_hosts};require(len(media)<=100,'At most100 media probes per run');out=[];started=time.monotonic();open_fn=opener or urllib.request.build_opener(NoRedirect()).open
 for i,m in enumerate(media):
  u=https(m['url'],500);require(u.hostname.lower().rstrip('.') in hosts and u.port in (None,443),'Media host must match explicit allow-list on HTTPS443')
  addresses=resolver(u.hostname,443,type=socket.SOCK_STREAM);require(addresses and all(ipaddress.ip_address(a[4][0]).is_global for a in addresses),'Private/reserved media address rejected')
  remaining=deadline_seconds-(time.monotonic()-started);require(remaining>0,'Media probe deadline exceeded');request_timeout=min(timeout,remaining);status=None;mime=None
  try:
   try:response=open_fn(urllib.request.Request(m['url'],method='HEAD'),timeout=request_timeout)
   except urllib.error.HTTPError as e:
    if e.code not in (403,405,501):raise
    e.close()
    response=open_fn(urllib.request.Request(m['url'],headers={'Range':'bytes=0-1023'},method='GET'),timeout=request_timeout)
   with response as r:
    status=r.status;mime=r.headers.get('Content-Type','').split(';')[0].lower();require(status in (200,206),'Media response is not200/206');require(mime.startswith('audio/') if m['kind']=='audio' else mime in ('image/png','image/jpeg','image/webp'),'Unexpected media MIME')
    length=r.headers.get('Content-Length');require(length is None or int(length)<=(50_000_000 if m['kind']=='audio' else 10_000_000),'Media too large')
    r.read(1024)
   out.append({'index':i,'host':u.hostname,'status':status,'mime':mime,'reachable':True})
  except (OSError,ValueError,urllib.error.HTTPError):out.append({'index':i,'host':u.hostname,'status':status,'reachable':False})
 return out

def main():
 p=argparse.ArgumentParser();p.add_argument('bundle');p.add_argument('--profile',choices=['engine','release'],default='engine');p.add_argument('--check-media',action='store_true');p.add_argument('--allow-host',action='append',default=[]);p.add_argument('--report');a=p.parse_args();result=validate(read_json(a.bundle),a.profile);media=result.pop('media')
 if a.check_media and result['valid']:
  result['mediaChecks']=probe_media(media,a.allow_host);result['valid']=result['valid'] and all(x['reachable'] for x in result['mediaChecks'])
 if a.report:write_json_new(a.report,result,[a.bundle])
 print(json.dumps(result,ensure_ascii=True));return 0 if result['valid'] else 1
if __name__=='__main__':raise SystemExit(main())
