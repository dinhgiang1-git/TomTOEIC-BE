"""Offline exact-match IPA enrichment; never invents phonemes, timing or lemma morphology."""
import argparse,json,re,hashlib,unicodedata
from pathlib import Path

def lemma(text):
    return unicodedata.normalize('NFKC',text).replace('’',"'").strip(".,!?;:()[]{}\"“”'").casefold()

def enrich(source,lexicon):
    entries={}
    for row in lexicon.get('entries',[]):
        key=lemma(row.get('term',''));ipa=row.get('ipa')
        if key and isinstance(ipa,str) and ipa.strip():entries.setdefault(key,set()).add(ipa.strip())
    report={'videos':[],'accent':lexicon.get('accent') or lexicon.get('provenance',{}).get('accent'),'totalWords':0,'withIpa':0,'unknown':{},'ambiguous':{},'lexiconSha256':hashlib.sha256(json.dumps(lexicon,sort_keys=True,ensure_ascii=False).encode()).hexdigest(),'provenance':lexicon.get('provenance',{})}
    def words(sentence,old=None):
        output=[]
        for i,text in enumerate(sentence.split()):
            key=lemma(text);options=entries.get(key,set());row={'text':text};report['totalWords']+=1
            if key:row['lemma']=key
            if len(options)==1:row['ipa']=next(iter(options));report['withIpa']+=1
            else:
                bucket=report['ambiguous' if len(options)>1 else 'unknown'];bucket[key]=bucket.get(key,0)+1
            # Preserve already reviewed timings only when token text and inventory are identical.
            if old and [w.get('text') for w in old]==sentence.split():
                for k in ['startMs','endMs']:
                    if k in old[i]:row[k]=old[i][k]
            output.append(row)
        return output
    if isinstance(source,list):
        for video in source:
            before_total,before_ipa=report['totalWords'],report['withIpa'];before_unknown=dict(report['unknown']);before_ambiguous=dict(report['ambiguous'])
            for cue in video.get('cues',[]):cue['words']=words(cue['textEn'],cue.get('words'))
            total=report['totalWords']-before_total;covered=report['withIpa']-before_ipa
            report['videos'].append({'youtubeId':video.get('youtubeId'),'cueCount':len(video.get('cues',[])),'translatedCueCount':sum(bool((c.get('textVi') or '').strip()) for c in video.get('cues',[])),'totalWords':total,'withIpa':covered,'coveragePercent':round(100*covered/total,3) if total else None,'unknown':{k:v-before_unknown.get(k,0) for k,v in report['unknown'].items() if v>before_unknown.get(k,0)},'ambiguous':{k:v-before_ambiguous.get(k,0) for k,v in report['ambiguous'].items() if v>before_ambiguous.get(k,0)}})
            video['wordsProvenance']={'method':'offline_exact_lexicon','lexiconSha256':report['lexiconSha256'],'accent':report['accent'],'source':report['provenance']}
    else:
        for segment in source.get('segments',[]):segment['words']=words(segment['textEn']);segment['provenance']={'method':'offline_exact_lexicon','lexiconSha256':report['lexiconSha256'],'source':report['provenance']}
    report['coveragePercent']=round(100*report['withIpa']/report['totalWords'],3) if report['totalWords'] else None
    return source,report

def main():
    p=argparse.ArgumentParser();p.add_argument('--input',required=True);p.add_argument('--lexicon',required=True);p.add_argument('--output',required=True);p.add_argument('--report',required=True);a=p.parse_args()
    source_path,lexicon_path=Path(a.input),Path(a.lexicon);out=Path(a.output);report_path=Path(a.report)
    inputs={source_path.resolve(),lexicon_path.resolve()}
    if out.resolve() in inputs or report_path.resolve() in inputs or out.resolve()==report_path.resolve():p.error('Output/report must be distinct and must not overwrite source files.')
    if out.exists() or report_path.exists():p.error('Output/report already exist; choose new paths.')
    if source_path.stat().st_size>50_000_000 or lexicon_path.stat().st_size>256_000_000:p.error('Source/lexicon exceed resource bounds.')
    lexicon=json.loads(lexicon_path.read_text(encoding='utf-8-sig'))
    if not lexicon.get('provenance',{}).get('source') or not lexicon.get('provenance',{}).get('license'):p.error('Lexicon provenance must include source and license statement.')
    result,report=enrich(json.loads(source_path.read_text(encoding='utf-8-sig')),lexicon)
    for path,value in [(out,result),(report_path,report)]:path.parent.mkdir(parents=True,exist_ok=True);path.write_text(json.dumps(value,ensure_ascii=False,indent=2)+'\n',encoding='utf-8')
    print(json.dumps({k:v for k,v in report.items() if k not in ['unknown','ambiguous','provenance']},ensure_ascii=False))
if __name__=='__main__':main()
