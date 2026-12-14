"""Offline release-readiness audit. Does not replace canonical Java validation/review."""
import argparse,json,math,re
from exam_tool_common import read_json,write_json_new,require

def audit(bundle,min_ipa=95):
 require(math.isfinite(min_ipa) and 0<=min_ipa<=100,'IPA threshold0..100 required');require(isinstance(bundle,list) and 1<=len(bundle)<=500,'Expected1..500 videos');items=[]
 for v in bundle:
  require(isinstance(v,dict),'Video object required')
  if v.get('catalogActive') is False:continue
  errors=[];cues=v.get('cues',[]);require(isinstance(cues,list) and len(cues)<=2000,'Invalid cue array');total=covered=translated=0;end=0
  if not cues:errors.append('no_timed_cues')
  if v.get('captions',{}).get('timingVerified') is not True:errors.append('timing_not_reviewed')
  for c in cues:
   require(isinstance(c,dict),'Cue object required');text=c.get('textEn');start,stop=c.get('startMs'),c.get('endMs');duration=v.get('durationMs')
   if not (type(start) is int and type(stop) is int and start>=end and stop>start and type(duration) is int and stop<=duration):errors.append('invalid_or_unbounded_timing')
   else:end=stop
   if not isinstance(text,str) or not text.strip():errors.append('missing_english');continue
   vi=c.get('textVi');translated+=isinstance(vi,str) and bool(vi.strip()) and len(vi)<=2000 and not re.search(r'<[^>]+>',vi)
   words=c.get('words',[]);tokens=text.split();total+=len(tokens)
   if not isinstance(words,list) or any(not isinstance(w,dict) for w in words) or [w.get('text') for w in words]!=tokens:errors.append('word_token_parity');continue
   covered+=sum(isinstance(w.get('ipa'),str) and 0<len(w['ipa'].strip())<=300 for w in words)
  coverage=round(100*covered/total,3) if total else None
  if translated!=len(cues):errors.append('incomplete_vietnamese')
  if not total or 100*covered<total*min_ipa:errors.append('ipa_below_threshold')
  items.append({'youtubeId':v.get('youtubeId'),'cueCount':len(cues),'translatedCueCount':translated,'totalTokens':total,'tokensWithIpa':covered,'coveragePercent':coverage,'ready':not errors,'errors':sorted(set(errors))})
 return {'ready':bool(items) and all(x['ready'] for x in items),'minimumIpaPercent':min_ipa,'items':items,'scope':'Structural readiness only; canonical Java validation and actual editorial/timing/rights review still required.'}
def main():
 p=argparse.ArgumentParser();p.add_argument('bundle');p.add_argument('--min-ipa',type=float,default=95);p.add_argument('--report');a=p.parse_args();result=audit(read_json(a.bundle),a.min_ipa)
 if a.report:write_json_new(a.report,result,[a.bundle])
 print(json.dumps(result));return 0 if result['ready'] else 1
if __name__=='__main__':raise SystemExit(main())
