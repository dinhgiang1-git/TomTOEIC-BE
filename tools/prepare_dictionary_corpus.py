"""Prepare licensed viwiktionary raw JSONL(.gz) offline. No DB/network/media/AI access."""
import argparse,gzip,hashlib,json,re,unicodedata,urllib.parse
from pathlib import Path
from collections import Counter
SOURCE='https://kaikki.org/viwiktionary/rawdata.html'
LICENSE='CC-BY-SA / GFDL (Wiktionary; https://kaikki.org/viwiktionary/)'
def sha(path):
 with path.open('rb') as f:return hashlib.file_digest(f,'sha256').hexdigest()
def convert(source,output,report):
 source,output,report=map(lambda p:Path(p).resolve(),(source,output,report))
 if len({source,output,report})!=3 or output.exists() or report.exists():raise ValueError('Distinct paths required; never overwrite input/output/report')
 checksum=sha(source);counts=Counter();rows={}
 opener=gzip.open if source.suffix=='.gz' else open
 with opener(source,'rt',encoding='utf-8') as f:
  for line in f:
   counts['rawRecords']+=1
   if len(line)>2000000:raise ValueError('Oversized JSONL line')
   n=json.loads(line)
   if n.get('lang_code')!='en':continue
   counts['englishRecords']+=1;word=n.get('word','').strip();pos=n.get('pos','').strip()
   if not re.fullmatch(r"[A-Za-z][A-Za-z '-]{0,119}",word) or not pos or len(pos)>70:counts['invalidHeadwordOrPOS']+=1;continue
   gloss=None
   for sense in n.get('senses',[]):
    if sense.get('form_of') or 'form-of' in sense.get('tags',[]):continue
    for raw in sense.get('glosses',[]):
     # Keep one real, complete, short Vietnamese gloss. Never truncate or generate a meaning.
     g=' '.join(raw.split())
     if 1<=len(g)<=250 and re.search(r'[^\x00-\x7F]',g) and not re.search(r'[<>]|https?://',g):gloss=g;break
    if gloss:break
   if not gloss:counts['noEligibleCompleteVietnameseGloss']+=1;continue
   key=(unicodedata.normalize('NFKC',word).lower(),pos)
   if key in rows:counts['duplicateHeadwordPOS']+=1;continue
   row={'headword':word,'partOfSpeech':pos,'meaningVi':gloss,'sourceUrl':'https://vi.wiktionary.org/wiki/'+urllib.parse.quote(word,safe='')+'#Ti%E1%BA%BFng_Anh'}
   for s in n.get('sounds',[]):
    ipa=s.get('ipa');tags=s.get('tags',[])
    if not isinstance(ipa,str) or len(ipa)>100 or not (ipa.startswith('/') and ipa.endswith('/') or ipa.startswith('[') and ipa.endswith(']')):continue
    if 'US' in tags:row.setdefault('ipaUs',ipa)
    if 'UK' in tags:row.setdefault('ipaUk',ipa)
   rows[key]=row
 entries=sorted(rows.values(),key=lambda r:(r['headword'].lower(),r['partOfSpeech']))
 manifest={'schemaVersion':1,'sourceName':'Kaikki viwiktionary English','sourceUrl':SOURCE,'license':LICENSE,'sourceChecksum':checksum,'attribution':'Vietnamese Wiktionary contributors; extracted by Wiktextract/Kaikki. Each entry links to Wiktionary page history. Adapted: English only, first eligible Vietnamese gloss, field bounds, regional IPA only when explicitly tagged. Retain CC-BY-SA/GFDL notice when distributing adapted corpus.','entries':entries}
 output.parent.mkdir(parents=True,exist_ok=True);output.write_text(json.dumps(manifest,ensure_ascii=False),encoding='utf-8')
 counts.update({'entries':len(entries),'distinctHeadwords':len({r['headword'].lower() for r in entries}),'withRegionalIPA':sum('ipaUs' in r or 'ipaUk' in r for r in entries)})
 result={**dict(counts),'sourceUrl':SOURCE,'sourceSha256':checksum,'preparedSha256':sha(output),'outputBytes':output.stat().st_size,'policy':'No source media downloaded; no invented meanings/IPA/examples; source edition gloss language trusted, non-ASCII complete gloss filter is conservative, not human editorial review.'}
 report.parent.mkdir(parents=True,exist_ok=True);report.write_text(json.dumps(result,ensure_ascii=False,indent=2),encoding='utf-8');return result
if __name__=='__main__':
 p=argparse.ArgumentParser();p.add_argument('--input',required=True);p.add_argument('--output',required=True);p.add_argument('--report',required=True);a=p.parse_args();print(json.dumps(convert(a.input,a.output,a.report)))
