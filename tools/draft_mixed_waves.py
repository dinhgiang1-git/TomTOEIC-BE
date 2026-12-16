"""Offline candidates for editorial review only. Never sets verified/published."""
import json, re, random, sys
from pathlib import Path
from validate_grammar_studio_packs import validate,read

def classify(structure):
    for trap,pattern in [
        ('RELATIVE_CLAUSE',r'\b(who|whom|whose|which|whereby)\b'),
        ('CONJ_VS_PREP',r'\b(if|as|when|because|although|unless|after|while|since|until|whether|before|than)\b'),
        ('TENSE_VOICE',r'\b(v3|will|have|had|can|should|could|would|may|must|v-ing)\b'),
        ('SV_AGREEMENT',r'\b(is|are|am|was|were|does)\b'),
        ('DETERMINER',r'\b(much|many|some|any|an|the|each|either|both|all)\b'),
        ('PREPOSITION',r'\b(in|of|prep|for|at|to|from|by|on|with)\b'),
        ('PRONOUN_CASE',r'\b(my|mine|they|theirs|her|him|hers|his|ours|myself|itself)\b')]:
        if re.search(pattern,structure,re.I):return trap
    return 'WORD_FAMILY'

def candidates(r,used):
    words=set(re.findall(r"[a-z]{2,}",r['pattern']['structure'].lower()))-{'adj','adv','verb','noun','ing'}
    options=[]
    for e in r['examples']+r['exercises']:
        s=e.get('exampleEn') or e['sentenceEn']
        if ' '.join(s.split())!=s or not s.isascii():continue
        t=s.split()
        for i in range(1,len(t)-2):
            span=t[i:i+3]
            if not all(re.fullmatch("[A-Za-z]+(?:'[a-z]+)?",w) for w in span):continue
            if len(set(w.lower() for w in span))!=3:continue
            if t[i-1].lower() in ('an','a'):continue
            score=4*len(words.intersection(w.lower() for w in span))+2*(span[1].lower() in words)+int('exampleEn' in e)
            options.append((score,e,s,i))
    chosen=[]
    for opt in sorted(options,key=lambda x:-x[0]):
        if opt[2] not in used:
            chosen.append(opt);used.add(opt[2])
        if len(chosen)==3:return chosen
    raise ValueError(r['pattern']['slug'])

def exclamation(row,pack,r,rule):
    pid=row['patternId']
    for n,ex in enumerate(r['examples'][:3]):
        s=ex['exampleEn']; key=f'mixed-{pid}-{n}'
        first=s.split()[0]
        right=next((w for w in ('What a','What an') if s.startswith(w+' ')),first)
        opts=['What','How','What a','What an']
        random.Random(key).shuffle(opts)
        q=dict(exampleId=ex['id'],sourceKey=key,trap='DETERMINER')
        if n<2:
            row['mcq'].append(dict(**q,blankStart=0,blankEnd=len(right),options=opts,correctIndex=opts.index(right),
                explanations=[rule if v==right else f'«{v}» không phù hợp với «{s[len(right):].strip()}». '+rule for v in opts]))
        else:
            wrong='What' if first=='How' else 'How'
            opts.remove(wrong)
            row['errorSpots'].append(dict(**q,tokens=[wrong]+s[len(right):].split(),errorTokenStart=0,errorTokenEnd=1,
                correctionOptions=opts,correctIndex=opts.index(right),explanationVi=rule))
        if n!=1:pack['bossQuiz']['items'].append(dict(patternId=pid,sourceKey=key,kind='mcq' if n==0 else 'error_spot'))
def build(src):
    slug=src['lesson']['slug']
    pack=dict(schemaVersion=1,bookSlug=src['book']['slug'],lessonSlug=slug,lessonId=src['lesson']['id'],sourceSha256=src['sourceSha256'],
        published=False,verified=False,editorialReview={'kind':'draft_only','notes':'Review focus, trap, uniqueness, plausible distractors and explanations before use.'},patterns=[],bossQuiz={'items':[]})
    used=set()
    for r in src['patterns']:
        p=r['pattern'];pid=p['id'];structure=p['structure'];trap=classify(structure)
        rule=p['definition'][:750].strip() or p['shortMeaning']
        anchor=r['examples'][0]
        row=dict(patternId=pid,mcq=[],errorSpots=[],blueprint=dict(formulaTokens=[dict(text=structure,role='keyword')],anchorExampleId=anchor['id'],anchorSpans=[],
            bulletRules=[rule,'Đối chiếu thứ tự các thành phần với cấu trúc '+structure+'.'],mistakes=[],exampleHighlights={}))
        if slug=='a2-exclamation':
            exclamation(row,pack,r,rule)
            pack['patterns'].append(row)
            continue
        for n,(_,ex,s,i) in enumerate(candidates(r,used if slug=='a1-present-continuous-use' else set())):
            tokens=s.split();a,b,c=tokens[i:i+3]
            right=f'{a} {b} {c}'
            key='mixed-'+pid+'-'+str(n)
            q=dict(sourceKey=key,trap=trap)
            q['exampleId' if 'exampleEn' in ex else 'exerciseId']=ex['id']
            start=sum(len(w)+1 for w in tokens[:i]);end=start+len(right)
            if 'exampleEn' in ex:
                spans=[dict(start=start,end=end,role='keyword')]
                row['blueprint']['exampleHighlights'][ex['id']]=spans
                if ex==anchor:row['blueprint']['anchorSpans']=spans
            opts=[right,f'{b} {a} {c}',f'{a} {c} {b}',f'{c} {a} {b}']
            reasons=[f'Trong câu này dùng «{right}». '+rule,
                     f'Đặt «{a}» trước «{b}» trong cụm «{right}».',
                     f'«{c}» đứng sau «{b}» theo trật tự «{right}».',
                     f'«{c}» ở cuối cụm «{right}», sau «{b}».']
            rng=random.Random(key)
            if n<2:
                shuffled=opts.copy();rng.shuffle(shuffled)
                row['mcq'].append(dict(**q,blankStart=start,blankEnd=end,options=shuffled,correctIndex=shuffled.index(right),explanations=[reasons[opts.index(v)] for v in shuffled]))
            else:
                wrong=opts.pop(1);rng.shuffle(opts)
                tokens[i:i+3]=wrong.split()
                row['errorSpots'].append(dict(**q,tokens=tokens,errorTokenStart=i,errorTokenEnd=i+3,correctionOptions=opts,correctIndex=opts.index(right),explanationVi=reasons[1]+' '+rule))
            if n!=1:pack['bossQuiz']['items'].append(dict(patternId=pid,sourceKey=key,kind='mcq' if n==0 else 'error_spot'))
        pack['patterns'].append(row)
    validate(pack,src)
    return pack

def main():
    root,out=map(Path,sys.argv[1:]);counts={};issues=[]
    for file in sorted(root.glob('*/*.source.json')):
        src=read(file);slug=src['lesson']['slug'];book=src['book']['slug']
        if slug in ('a1-to-be','a1-to-be-questions','a2-which-whose'):continue
        wave={'a1':1,'a2':1,'b1':2,'b2':3,'c1':3}[book]
        dest=out/f'wave-{wave}'/book/(slug+'.pack.json')
        try: pack=build(src)
        except ValueError as ex:issues.append((slug,str(ex)));continue
        dest.parent.mkdir(parents=True,exist_ok=True)
        if dest.exists() and read(dest)!=pack:raise ValueError(f'Will not overwrite edits in {dest}')
        dest.write_text(json.dumps(pack,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
        c=counts.setdefault(wave,[0,0]);c[0]+=1;c[1]+=len(pack['patterns'])
    print(counts,issues)
    if issues:sys.exit(1)
if __name__=='__main__':main()
