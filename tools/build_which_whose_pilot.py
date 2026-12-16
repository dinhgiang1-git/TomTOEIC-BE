"""Author the reviewed pilot from its exported DB lesson; no AI or network access."""
import json,re
from pathlib import Path
source=json.loads(Path('target/grammar-studio/a2/a2-which-whose.source.json').read_text(encoding='utf-8'))
pack={'schemaVersion':1,'bookSlug':'a2','lessonSlug':'a2-which-whose','lessonId':source['lesson']['id'],'sourceSha256':source['sourceSha256'],'published':True,'verified':True,'editorialReview':{'kind':'agent_authored','notes':'Each item reviewed against the complete four-pattern lesson. No external AI call or claim of proven semantic uniqueness. Emphatic-do examples from the design are not used as wrong answers.'},'patterns':[],'bossQuiz':{'items':[]}}
allmcq=[
 [('Which room did you book, the single or the double?','did',['did','doing','done','been'],'TENSE_VOICE'),('Which train should I take?','take',['take','takes','taking','taken'],'TENSE_VOICE'),('Which colour do you prefer, black or grey?','do',['do','does','doing','done'],'SV_AGREEMENT'),('Which desk is yours?','is',['is','are','am','be'],'SV_AGREEMENT'),('Which floor is the meeting room on?','is',['is','are','am','be'],'SV_AGREEMENT'),('Which car does your boss drive?','drive',['drive','drives','driving','driven'],'TENSE_VOICE')],
 [("Whose laptop is this? - It's mine.",'mine',['mine','my','me','I'],'PRONOUN_CASE'),("Whose is that coat? - It's Mr Lee's.","Mr Lee's",["Mr Lee's",'Mr Lee','Mr Lee is','Mr Lee has'],'PRONOUN_CASE'),("Whose keys are these? - They're Hana's.",'are',['are','is','am','be'],'SV_AGREEMENT'),('Whose car did you borrow last weekend?','borrow',['borrow','borrows','borrowing','borrowed'],'TENSE_VOICE'),("Whose are those boxes? - They're ours.",'ours',['ours','our','us','we'],'PRONOUN_CASE'),("Whose pen is this? - It's Tom's.",'Whose',['Whose',"Who’s",'Who','Whom'],'DETERMINER')],
 [('Which train goes to the airport?','goes',['goes','go','going','gone'],'SV_AGREEMENT'),('Which company won the contract?','won',['won','win','winning','to win'],'TENSE_VOICE'),('Whose phone keeps ringing?','ringing',['ringing','ring','rings','rang'],'TENSE_VOICE'),('Which trains stop at this station?','stop',['stop','stops','stopping','to stop'],'SV_AGREEMENT'),('Which bus goes to the city centre?','goes',['goes','go','going','gone'],'SV_AGREEMENT'),('Which hotel has a swimming pool?','has',['has','have','having','to have'],'SV_AGREEMENT')],
 [('Whose jacket is this?','Whose',['Whose',"Who’s",'Who','Whom'],'DETERMINER'),("Who's that woman in the red dress?","Who's",["Who's",'Whose','Who','Whom'],'PRONOUN_CASE'),("Who's your new manager?","Who's",["Who's",'Whose','Who','Whom'],'PRONOUN_CASE'),('Whose turn is it?','Whose',['Whose',"Who's",'Who','Whom'],'DETERMINER'),("Who's that man at the reception desk?","Who's",["Who's",'Whose','Who','Whom'],'PRONOUN_CASE'),('Whose bicycle is this?','Whose',['Whose',"Who's",'Who','Whom'],'DETERMINER')]
]
allerrors=[
 [('Which colour do you prefer, black or grey?','do','does',['do','doing','done'],'SV_AGREEMENT'),('Which train should I take?','take','takes',['take','taking','taken'],'TENSE_VOICE'),('Which desk is yours?','is','are',['is','am','be'],'SV_AGREEMENT'),('Which floor is the meeting room on?','is','am',['is','are','be'],'SV_AGREEMENT')],
 [("Whose laptop is this? - It's mine.",'mine.','my.',['mine.','me.','I.'],'PRONOUN_CASE'),("Whose keys are these? - They're Hana's.",'are','is',['are','am','be'],'SV_AGREEMENT'),('Whose car did you borrow last weekend?','borrow','borrowed',['borrow','borrows','borrowing'],'TENSE_VOICE'),("Whose are those boxes? - They're ours.",'ours.','our.',['ours.','us.','we.'],'PRONOUN_CASE')],
 [('Which train goes to the airport?','goes','go',['goes','going','gone'],'SV_AGREEMENT'),('Whose phone keeps ringing?','ringing?','ring?',['ringing?','rings?','rang?'],'TENSE_VOICE'),('Which trains stop at this station?','stop','stops',['stop','stopping','to stop'],'SV_AGREEMENT'),('Which hotel has a swimming pool?','has','have',['has','having','to have'],'SV_AGREEMENT')],
 [('Whose jacket is this?','Whose',"Who's",['Whose','Who','Whom'],'DETERMINER'),("Who's that woman in the red dress?","Who's",'Whose',["Who's",'Who','Whom'],'PRONOUN_CASE'),('Whose turn is it?','Whose',"Who's",['Whose','Who','Whom'],'DETERMINER'),("Who's your doctor?","Who's",'Whose',["Who's",'Who','Whom'],'PRONOUN_CASE')]
]
rules=[['Which + danh từ chọn một thứ trong nhóm đã biết; danh từ đứng ngay sau Which.','Nếu có chủ ngữ riêng, đưa trợ động từ / be / động từ khuyết thiếu lên trước chủ ngữ.'],['Whose hỏi sở hữu; danh từ có thể đứng sau Whose hoặc sau this / that.','Mine / ours dùng độc lập; my / our phải đi với danh từ. Tên người sở hữu thêm dấu nháy.'],['Nếu Which / Whose + danh từ chính là chủ ngữ, câu hỏi thông thường không cần thêm do / does / did.','Chia động từ theo danh từ: số ít goes / has, số nhiều go / have. Sau keeps dùng V-ing.'],["Whose hỏi của ai, thường đứng trước danh từ; Who’s viết gọn cho Who is hoặc Who has.",'Thử đọc thành Who is: nếu thừa một động từ is trước danh từ sở hữu, dùng Whose.']]
quick=[['Which shirt do you like?','Which shirt does you like?','Which shirt you like?'],['Whose laptop is this?',"Who's laptop is this?",'Whom laptop is this?'],['Which train goes to the airport?','Which train go to the airport?','Which train going to the airport?'],["Who's your new manager?",'Whose your new manager?','Whom your new manager?']]
formula=[ [('Which','keyword'),('N','noun'),('do / does / did / be / can','aux'),('S','subject'),('V…?','verb')], [('Whose','keyword'),('N','noun'),('be','aux'),('this / that / these / those?','subject')], [('Which / Whose + N','subject'),('V…?','verb')], [('Whose + N…?','noun'),('↔','complement'),("Who’s = Who is / has…?",'keyword')]]
def explain_choice(sentence,correct,option,pi):
    o=option.replace('’',"'"); c=correct.replace('’',"'")
    if c=='Whose':
        if o==c:return 'Whose hỏi sở hữu và đứng trước danh từ chỉ vật: hỏi vật đó của ai.'
        return {"Who's":"Who's = Who is; thay vào sẽ thừa is hoặc sai cấu trúc sở hữu.",'Who':'Who hỏi một người, không làm từ hạn định sở hữu đứng trước danh từ ở đây.','Whom':'Whom là đại từ chỉ người ở vị trí tân ngữ, không phải từ hạn định sở hữu.'}.get(o,'Cần Whose để hỏi vật thuộc về ai.')
    if c=="Who's":
        if o==c:return "Who's = Who is: câu đang hỏi danh tính của một người."
        return {'Whose':'Whose hỏi sở hữu, không thay cho Who is trong câu hỏi danh tính này.','Who':'Who đứng một mình làm thiếu động từ is trong câu hỏi này.','Whom':'Whom không cung cấp động từ is và không phù hợp vị trí chủ ngữ ở đây.'}.get(o,"Cần Who's = Who is.")
    if c in ('mine','ours'):
        if o==c:return f'{c} là đại từ sở hữu, dùng độc lập sau be để nói vật là của ai.'
        return {'my':'My phải có danh từ theo sau; ở đây cần đại từ sở hữu mine.','our':'Our phải có danh từ theo sau; ở đây cần đại từ sở hữu ours.','me':'Me là tân ngữ, không diễn đạt sở hữu trong câu này.','us':'Us là tân ngữ, không diễn đạt sở hữu trong câu này.','I':'I là chủ ngữ, không dùng ở vị trí đại từ sở hữu.','we':'We là chủ ngữ, không dùng ở vị trí đại từ sở hữu.'}.get(o,'Dùng đại từ sở hữu độc lập.')
    if c=="Mr Lee's":return "Mr Lee's có 's để chỉ chiếc áo thuộc ông Lee." if o==c else f"{o} không diễn đạt đúng sở hữu ở vị trí sau It's; tên người sở hữu cần 's."
    if c in ('is','are','do'):
        subject='you' if c=='do' else 'keys (số nhiều)' if c=='are' else 'desk / the meeting room (số ít)'
        if o==c:return f'Chủ ngữ {subject} đi với {c} trong cấu trúc câu hỏi này.'
        return f'{o} không phải dạng hữu hạn phù hợp với chủ ngữ {subject}; cần {c}.'
    if c=='did':return 'Did đứng trước chủ ngữ you và đi với book ở nguyên mẫu.' if o==c else f'{o} là dạng không hữu hạn, không thay cho trợ động từ did trước you book.'
    if c in ('take','drive','borrow'):
        trigger='should' if c=='take' else 'does' if c=='drive' else 'did'
        return f'Sau {trigger} dùng động từ chính nguyên mẫu {c}.' if o==c else f'{o} không phải dạng nguyên mẫu cần dùng sau {trigger}; ở đây phải là {c}.'
    if c=='ringing':return 'Keep + V-ing: keeps ringing nghĩa là cứ đổ chuông.' if o==c else f'Keep cần V-ing; {o} không phải ringing ở dạng này.'
    if c in ('goes','stop','has'):
        subject='train / bus số ít' if c=='goes' else 'trains số nhiều' if c=='stop' else 'hotel số ít'
        return f'Cụm chủ ngữ {subject} chia động từ hữu hạn thành {c}.' if o==c else f'{o} không phải dạng hiện tại hữu hạn phù hợp chủ ngữ {subject}; cần {c}.'
    return 'Won là động từ quá khứ hữu hạn của win, phù hợp câu nguồn.' if o==c else f'{o} không phải dạng động từ hữu hạn phù hợp với company số ít ở câu này.'
for pi,row in enumerate(source['patterns']):
    pid=row['pattern']['id']; lookup={e['exampleEn']:('exampleId',e['id']) for e in row['examples']};lookup.update({e['sentenceEn']:('exerciseId',e['id']) for e in row['exercises']})
    def source_ref(sentence):
        # Prefer examples for repeated English; both are real source IDs.
        for e in row['examples']:
            if e['exampleEn']==sentence:return {'exampleId':e['id']}
        kind,sid=lookup[sentence];return {kind:sid}
    highlights={}
    for e in row['examples']:
        s=e['exampleEn']; parts=s.split(); spans=[]
        if pi==2:
            boundary=s.index(parts[2]);spans.append({'start':0,'end':boundary-1,'role':'subject'});end=boundary+len(parts[2]);
            if parts[2]=='is' and len(parts)>3:end=s.index(parts[3])+len(parts[3])
            spans.append({'start':boundary,'end':end,'role':'verb'})
        else:
            first=parts[0];spans.append({'start':0,'end':len(first),'role':'keyword'});m=re.search(r"\b(do|does|did|is|are|can|should)\b",s)
            if m:
                if m.start()>len(first)+1:spans.append({'start':len(first)+1,'end':m.start()-1,'role':'noun'})
                spans.append({'start':m.start(),'end':m.end(),'role':'aux'})
                # Add only source-grounded subjects, never guess arbitrary POS tags.
                subject=re.search(r"\b(you|we|I|he|she|they|the meeting room|your boss|this|that|these|those)\b",s[m.end():])
                if subject:
                    a=m.end()+subject.start();z=m.end()+subject.end();spans.append({'start':a,'end':z,'role':'subject'})
                if pi==0:
                    verb=re.search(r"\b(book|take|prefer|want|drive)\b",s[m.end():])
                    if verb:spans.append({'start':m.end()+verb.start(),'end':m.end()+verb.end(),'role':'verb'})
                spans.sort(key=lambda item:item['start'])
        highlights[e['id']]=spans
    sentence,correct,wrong,opts,trap=allerrors[pi][0]; tokens=sentence.split(); at=tokens.index(correct); tokens[at]=wrong;wrong_sentence=' '.join(tokens)
    bp={'formulaTokens':[{'text':t,'role':r,'hintVi':{'keyword':'Từ khóa','noun':'Danh từ / sở hữu','aux':'Trợ động từ / be','subject':'Chủ ngữ','verb':'Động từ','complement':'Đối chiếu'}[r]} for t,r in formula[pi]],'anchorExampleId':row['examples'][0]['id'],'anchorSpans':highlights[row['examples'][0]['id']],'bulletRules':rules[pi],'mistakes':[{'wrong':wrong_sentence,'right':sentence,'reasonVi':rules[pi][1]}],'quickCheck':{'promptVi':'Chọn câu đúng trong cách dùng thông thường ở mẫu này.','options':quick[pi],'correctIndex':0,'explanationVi':rules[pi][0]},'exampleHighlights':highlights}
    out={'patternId':pid,'blueprint':bp,'mcq':[],'errorSpots':[]}
    for qi,(s,c,opts,trap) in enumerate(allmcq[pi]):
        start=s.index(c);ordered=opts[qi%4:]+opts[:qi%4];ci=ordered.index(c);explanations=[]
        for option in ordered:
            explanations.append(explain_choice(s,c,option,pi))
        out['mcq'].append({'sourceKey':f'a2-which-whose:p{pi+1}:mcq:{qi+1:02}',**source_ref(s),'blankStart':start,'blankEnd':start+len(c),'options':ordered,'correctIndex':ci,'explanations':explanations,'trap':trap,'difficulty':2})
    for qi,(s,c,w,opts,trap) in enumerate(allerrors[pi]):
        tokens=s.split();at=next(i for i,t in enumerate(tokens) if t==c or t.rstrip('?.!,')==c);suffix=tokens[at][len(c):];c=c+suffix;w=w+suffix;opts=[x+suffix for x in opts];tokens[at]=w;ordered=opts[qi%3:]+opts[:qi%3]
        out['errorSpots'].append({'sourceKey':f'a2-which-whose:p{pi+1}:error:{qi+1:02}',**source_ref(s),'tokens':tokens,'errorTokenStart':at,'errorTokenEnd':at+1,'correctionOptions':ordered,'correctIndex':ordered.index(c),'trap':trap,'explanationVi':f"Thay {w} bằng {c}. {rules[pi][1]}",'difficulty':2})
    pack['patterns'].append(out)
    pack['bossQuiz']['items'] += [{'patternId':pid,'kind':'mcq','sourceKey':out['mcq'][-1]['sourceKey']},{'patternId':pid,'kind':'error_spot','sourceKey':out['errorSpots'][-2 if pi==2 else -1]['sourceKey']}]
path=Path('../data/grammar-studio/packs/a2/a2-which-whose.pack.json');path.parent.mkdir(parents=True,exist_ok=True);path.write_text(json.dumps(pack,ensure_ascii=False,indent=2)+'\n',encoding='utf-8');print(f'Wrote {path}: 4 blueprints,24 MCQ,16 errors,8 Boss items; agent-authored pilot, no AI.')
