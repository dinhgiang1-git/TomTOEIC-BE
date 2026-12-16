"""Lint mixed-review packs before canonical JDBC validation. No publication or network."""
import json,sys,re
from pathlib import Path

def check(ok,message):
    if not ok:raise ValueError(message)

def validate(pack,src):
    check(pack['schemaVersion']==1 and pack['sourceSha256']==src['sourceSha256'] and pack['lessonId']==src['lesson']['id'] and pack['lessonSlug']==src['lesson']['slug'] and pack['bookSlug']==src['book']['slug'],'snapshot mismatch')
    check(not pack.get('published') or pack.get('verified') is True,'unverified')
    check(not re.search(r'</?[a-z][^>]*>|\b(?:TODO|TBD|FIXME|placeholder)\b',json.dumps(pack,ensure_ascii=False),re.I),'markup or placeholder')
    rows={r['pattern']['id']:r for r in src['patterns']}
    check(len(rows)==len(pack['patterns']) and set(rows)=={p['patternId'] for p in pack['patterns']},'coverage')
    refs={};seen=set()
    for p in pack['patterns']:
        pid=p['patternId']; r=rows[pid]
        sources={e['id']:e['exampleEn'] for e in r['examples']}
        sources.update({e['id']:e['sentenceEn'] for e in r['exercises']})
        for kind,field,count in [('mcq','mcq',4),('error_spot','errorSpots',3)]:
            check(len(p[field])>=count-2,'missing questions')
            for q in p[field]:
                source=q.get('exerciseId') or q.get('exampleId')
                s=sources[source];key=(pid,kind,q['sourceKey'])
                check(key not in refs,'duplicate sourceKey')
                refs[key]=(source,s)
                options=q['options' if count==4 else 'correctionOptions']
                check(len(options)==count==len({o.lower().strip() for o in options}) and all(0<len(o.strip())<=150 for o in options),'options')
                check(0<=q['correctIndex']<count,'bad key')
                v=options[q['correctIndex']]
                if count==4:
                    a,b=q['blankStart'],q['blankEnd']
                    check(0<=a<b<=len(s) and s[a:b]==v,'blank')
                    check(a!=0 or len({o[0].isupper() for o in options})==1,'capitalization leak')
                    reasons=q['explanations'];check(len(reasons)==4,'reasons')
                    signature=(kind,s,a,b)
                else:
                    a,b=q['errorTokenStart'],q['errorTokenEnd'];t=q['tokens']
                    check(0<=a<b<=len(t) and ' '.join(t[:a]+[v]+t[b:])==' '.join(s.split()) and ' '.join(t[a:b])!=v,'repair')
                    reasons=[q['explanationVi']];signature=(kind,' '.join(t))
                check(all(x.strip() and re.search('[À-ỹ]',x) for x in reasons),'explanationVi')
                check(signature not in seen,'duplicate question');seen.add(signature)
    grouped={pid:[] for pid in rows}
    for item in pack['bossQuiz']['items']:
        pid=item['patternId'];grouped[pid].append(refs[(pid,item['kind'],item['sourceKey'])])
    for pairs in grouped.values():
        check(len(pairs)==2 and pairs[0][0]!=pairs[1][0] and pairs[0][1]!=pairs[1][1],'boss sources')
def read(path):return json.loads(path.read_text(encoding='utf8'))
if __name__=='__main__':
    files=sorted(Path(sys.argv[1]).rglob('*.pack.json'));check(files,'no packs')
    for path in files:
        pack=read(path)
        try:validate(pack,read(Path(sys.argv[2])/pack['bookSlug']/(pack['lessonSlug']+'.source.json')))
        except Exception as e:raise ValueError(f'{path}: {e}') from e
    print(len(files),'packs checked')
