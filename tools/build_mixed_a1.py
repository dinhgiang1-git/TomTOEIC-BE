"""Build two manually specified introductory packs against fresh Studio exports."""
from pathlib import Path
import json, random
ROOT=Path('target/mixed-sources/a1')
OUTPUT=Path('content/grammar-reviewed/a1')
# Each tuple identifies one exact source surface and its subject in that sentence.
lessons={
'a1-to-be':[
[('am','I'),('is','She'),('are','We')],
[('is','Mr Lee'),('are','The printers'),('is','The invoice')],
[('is','My brother'),('are','The keys'),('is','My sister')],
[("I'm",'I'),("They're",'They'),("She's",'She')],
[('am','I'),('are','We'),('is','The shop')],
[("isn't",'My father'),('are','These seats'),('are','My keys')],
[("isn't",'Anna'),("aren't",'The orders'),("isn't",'The lift')],
[("I'm",'I'),("He's",'He'),("They're",'They')]],
'a1-to-be-questions':[
[('Am','I'),('Are','we'),('Is','she')],
[('am','I'),('is','it'),('are','they')],
[("I'm",'I'),("isn't",'he'),("aren't",'they')],
[('Is','Mr Tan'),('Are','the doors'),('Is','Anna')]]}
def variants(correct,sub):
    lower=correct.lower()
    if correct in ("I'm","He's","She's","They're"):
        tail=correct[correct.index("'"):]
        return [sub+s for s in ["'m","'s","'re"," be"]],f"Viết gọn sau {sub} bằng {tail} để giữ đúng dạng của be."
    if lower.endswith("n't"):
        return ["isn't","aren't","amn't","be not"],f"Với {sub}, dùng {lower} để phủ định ở hiện tại."
    forms=['am','is','are','be']
    return ([f.title() for f in forms] if correct.istitle() else forms),f"Ở thì hiện tại, chủ ngữ {sub} đi với {lower}."
def reason(v,sub):
    if v.endswith("'m"):return "Dạng ’m chỉ đi với I."
    if v.endswith("'s"):return "Dạng ’s của is dùng với ngôi thứ ba số ít."
    if v.endswith("'re"):return "Dạng ’re của are dùng với you, we, they hoặc chủ ngữ số nhiều."
    return {'is':'Is dùng với ngôi thứ ba số ít.', 'are':'Are dùng với you, we, they hoặc chủ ngữ số nhiều.', 'am':'Am chỉ đi với I.',
      "isn't":"Isn’t là dạng phủ định của is, dùng cho ngôi thứ ba số ít.","aren't":"Aren’t là dạng phủ định của are, không dùng với chủ ngữ này.",
      "amn't":"Trong tiếng Anh chuẩn, dùng am not với I."}.get(v.lower(),"Be nguyên thể chưa chia theo chủ ngữ trong câu này.")
def build(slug,rows):
    src=json.loads((ROOT/(slug+'.source.json')).read_text(encoding='utf8'))
    pack=dict(schemaVersion=1,bookSlug='a1',lessonSlug=slug,lessonId=src['lesson']['id'],sourceSha256=src['sourceSha256'],published=True,verified=True,
              editorialReview={'kind':'agent_authored','notes':'Reviewed against 36 exact subject and be pairs, standard present tense. No human signoff claimed.'},patterns=[],bossQuiz={'items':[]})
    for i,(r,pairs) in enumerate(zip(src['patterns'],rows,strict=True)):
        p=r['pattern']; pid=p['id']; anchor=r['examples'][0]['id']; highlights={}
        row=dict(patternId=pid,mcq=[],errorSpots=[])
        for n,(ex,(correct,sub)) in enumerate(zip(r['examples'],pairs,strict=True)):
            s=ex['exampleEn']; tokens=s.split()
            k=max(j for j,w in enumerate(tokens) if w.rstrip('?.')==correct)
            start=sum(len(w)+1 for w in tokens[:k]);end=start+len(correct)
            assert s[start:end]==correct and sub in s
            highlights[ex['id']]=[dict(start=start,end=end,role='aux')]
            choices,rule=variants(correct,sub)
            rng=random.Random(ex['id']);rng.shuffle(choices)
            key=f'{slug}-{i}-{n}'
            common=dict(sourceKey=key,exampleId=ex['id'],trap='SV_AGREEMENT')
            if n<2:
                row['mcq'].append(dict(**common,blankStart=start,blankEnd=end,options=choices,correctIndex=choices.index(correct),
                    explanations=[rule if v==correct else f"«{v}» không khớp với {sub}. "+reason(v,sub) for v in choices]))
            else:
                suffix=tokens[k][len(correct):]
                wrong=next(v for v in choices if v!=correct and ' ' not in v and v not in ("amn't","Be","be"))
                tokens[k]=wrong+suffix; choices.remove(wrong);choices=[v+suffix for v in choices]
                row['errorSpots'].append(dict(**common,tokens=tokens,correctionOptions=choices,correctIndex=choices.index(correct+suffix),
                    errorTokenStart=k,errorTokenEnd=k+1,explanationVi=f"Thay {wrong} bằng {correct}. "+rule))
            if n!=1:pack['bossQuiz']['items'].append(dict(patternId=pid,sourceKey=key,kind='mcq' if n==0 else 'error_spot'))
        row['blueprint']=dict(formulaTokens=[dict(text=p['structure'],role='aux')],anchorExampleId=anchor,anchorSpans=highlights[anchor],
            bulletRules=[p['definition'],rule],mistakes=[dict(wrong=' '.join(tokens),right=s,reasonVi=rule)],exampleHighlights=highlights)
        pack['patterns'].append(row)
    OUTPUT.mkdir(parents=True,exist_ok=True)
    (OUTPUT/(slug+'.pack.json')).write_text(json.dumps(pack,ensure_ascii=False,indent=2)+'\n',encoding='utf8')
if __name__=='__main__':
    for slug,rows in lessons.items():build(slug,rows)
