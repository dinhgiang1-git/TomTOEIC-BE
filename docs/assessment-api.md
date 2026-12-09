# Diagnostic / Roadmap / Question CMS — Epic1.3

Engine/CMS trước, CHỜ BỘ ĐỀ theo quyếtđịnhuser2026-12-09; production khôngseedcâu/điểm/audio giả. TấtcảlearnerrouteJWT/auth.fetch trừGETavailability public. Cổng2929. Cache-Control:no-store. Objectnullable cóthểnull/omitted trừrootplanexplicitnull.

## Readiness
GET /api/assessment/diagnostic/availability -> {ready,activeQuestions,requiredQuestions:30,estimatedMinutes:10,byPart:[{part,questionCount}],reasons:string[],scoringNotice:string}
ready cần>=30activevalidquestions, đủquota20câu Part1:2,Part2–7:mỗi3 vàpoolphủ3mứcdifficulty(dễ<=-1,trung(-1,1),khó>=1). Part1cóaudio+ảnh;Part2–4audio;Part6/7passage; mediaReviewed=true khiListening, nguồn/quyềnsửdụngđượcadminxácnhận. KhôngfetchURL haytựxácminhquyền/timing chỉvìđủfield. Chưaready POSTstart503, FEchỉbáođangchuẩnbịkhôngtạoattempt/trìnhdiễnđiểm.

## Diagnostic attempt
POST /api/assessment/diagnostic/start {targetScore:300..990,targetDays:14..365,dailyMinutes:10..180,requestId:UUID} ->200 Attempt
GET /api/assessment/diagnostic/current ->{attempt:Attempt|null}; lượtIN_PROGRESScòn hạn mới nhất, khôngcóthìnull.
GET /api/assessment/diagnostic/{attemptId} ->Attempt; 404khôngthuộcmình.
Attempt={id,status:'IN_PROGRESS'|'EXPIRED'|'COMPLETED',targetScore,targetDays,dailyMinutes,revision,startedAt,expiresAt,serverNow,questions:SafeQuestion[],answers:SavedAnswer[],result?:DiagnosticResult}
SafeQuestion={id,part,skillTag,difficulty,prompt,passage?,audioUrl?,imageUrl?,options:[{key:'A'|'B'|'C'|'D',text:string}]}; KHÔNGcorrectKey/explanationtrướcsubmit. Snapshot20assignedquestionscốđịnh, chỉnhCMSkhôngđổilượtđanglàm. Questionspart1/2textoptioncóthểchỉlàkýhiệu vìlựachọnởaudio. 10phútdeadlineSERVER. FEđếmtheoexpiresAt-serverNow,khôngtinlocalclock.
SavedAnswer={questionId,selectedKey:string|null,durationMs?:integer}. selectedKeynullxóalựachọn.

PUT /api/assessment/diagnostic/{id}/answers {expectedRevision,requestId:UUID,answers:SavedAnswer[]} ->Attempt. Sparsemerge, tốiđa20IDsduynhất đãassigned, keysphùhợpoptions;duration0..3600000. latestrequest+payloadretrykhôngtăngrevision; reusekhácpayload/stalerev409. KhôngtrảisCorrecttrướcsubmit. AutosaveonlywhileIN_PROGRESS/cònhạn. KhônggửikeycorrecthayđiểmtừFE.

POST /api/assessment/diagnostic/{id}/submit {expectedRevision,requestId:UUID,answers:SavedAnswer[]} ->DiagnosticResult. Trướchạnmergeanswersrồigrade; sauhạnCHỈchấmdraft đãautosave trướcdeadline, bỏanswersmớitrễ vàtimedOut=true. Retrycùngpayloadreturnresultcũ; payloadkhác saucompleted409. Answerbỏtrốngtínhsai, khônglàmAI. FEautosavekhichọn/thayđổi vàflushtrướcsubmit; pending/retrygiữnguyênUUID/revision/payload,409tảilạixácnhậnkhôngtựghilại.
DiagnosticResult={attemptId,status:'COMPLETED',revision,estimatedListening,estimatedReading,estimatedTotal,scoreKind:'diagnostic_estimate_v1',officialScore:false,questionCount,answeredCount,correctCount,timedOut,parts:[{part,questionCount,correctCount,accuracyPercent}],weakSkills:[{part,skillTag,questionCount,correctCount,accuracyPercent}],planId?,planActivated:boolean,review:[{questionId,part,selectedKey?,correctKey,isCorrect,explanationVi}]}
Score làước lượngrulebasedtrọngsốdifficulty mỗiL/R rồiánhxạ5..495bước5,KHÔNGbảngđiểmETS haydựđoánđãhiệuchuẩn. ETSđổiđiểmtheotừngform, khôngcóbảngchungpublic:https://www.ets.org/pdfs/toeic/toeic-listening-reading-test-examinee-handbook.pdf . UIbắtbuộcgọi“ước lượng tham khảo”,khôngcamkếtđiểmthi. Top3skillaccuracythấp,khôngbịaweakskillkhichưalàm.

## Roadmap
GET /api/roadmap/current ->{plan:StudyPlan|null,tasks:DailyTask[],weeklyProgress:{fromDate,toDate,total,completed},contentReady:boolean,missingTaskTypes:string[]}
StudyPlan={id,diagnosticAttemptId,currentScore,targetScore,targetDays,dailyMinutes,weakSkills:[],createdAt}
DailyTask={id,taskDate,position,taskType,title,targetRef,estimatedMinutes,completedAt?}. ChỉsinhhômnaytheoAsia/Ho_Chi_Minh, khôngcopy task/ngày giả. Mục tiêu3–4tasktheongân sáchvàcontentcóthật:VOCAB_FSRS,/on-tap/;VOCAB_UNIT,/tu-vung/<bookRoute>/?unit=<unitSlug>;GRAMMAR_LESSON,/ngu-phap/<levelRoute>/?book=<bookSlug>&lesson=<lessonSlug>;LISTENING_VIDEO,/luyen-nghe/?video=<ULID>. MINI_TEST từ Epic1.4: /thi-thu/?test=<slug>, chỉ khi có mini-test đã publish/free và có câu thật; không tự start bằng GET. NếucontentthiếuthìíttaskhoặcrỗngvàmissingTaskTypes,khôngtạođủ3taskbằnglinkhỏng. Chọnlevelgầnước lượngvàưu tiênnhómweakskills;chưacóhiệuchuẩnadaptiveML.
POST /api/roadmap/tasks/{taskId}/complete ->DailyTask. Owneronly404, idempotent, timestampphíaserver. Đây làtựđánhgiáchecklist,khôngcộngđiểm/streak. weeklyProgressđếmnhiệmvụđãsinhcủaplanđangactive từThứ2đếnnay,khôngbịplanmớighiđèlịchcũ. Submitdiagnosticcũkhicólượtmới hơnkhôngghiđèplanmới (planActivated=false).

## Admin question CMS
All /api/admin/assessment/questions require DBroleADMIN (learner403/guest401).
GET ?page=0&size=20&part=1&q= ->{items:AdminQuestion[],page,size,total}; size1..100,partoptional1..7.
GET /{id} ->AdminQuestion
POST / ->201 AdminQuestion
PUT /{id} bodyDraft+{expectedVersion} ->AdminQuestion (stale409)
DELETE /{id} ->204 softarchive,giữsnapshots/historykhôngharddelete.
POST /import {questions:QuestionDraft[]} ->{inserted,updated,unchanged,total}. Tốiđa500,atomicvalidatealltrướcwrite. sourceKeyunique;reimportsamecanonicalcontentkhôngtạobảnsaocũngkhôngtăngversion; contentkhác phảiexpectedVersionhiệntạichoentryđãcó,stalecảbatchrollback409. Validation400ghiindexcâu(luôn0based), khôngpartialimport.
QuestionDraft={sourceKey:string1..120 [a-zA-Z0-9_-],part:1..7,skillTag:[a-z0-9_]1..64,difficulty:-3..3,prompt:string1..5000,passage?:<=20000,audioUrl?:https<=500,imageUrl?:https<=500,options:[{key,text}],correctKey,explanationVi:string1..10000,active:boolean,sourceUrl?:https<=1000,rightsNote?:<=2000,mediaReviewed:boolean,expectedVersion?:number}
options:ABC choPart2,ABCDcácPartcòn lại,text<=2000 (Part1/2cóthểrỗng,phầnkhácbắtbuộc). Draftactivefalsecóthểchưacómedia/source; active=truebắtbuộctấtcảmedia/passagerequirements+sourceUrl+rightsNote; correctionlogicđượckiểmtratrongsnapshotcũbấtbiến. AdminQuestion=Draft+{id,version,createdAt,updatedAt}; expectedVersionkhônglưu. KhôngSVG/rawHTMLrenderer, textlàplain;URLkhôngđượcdùngđểBEdownload/SSRF.

V14 vàH2schemađồngbộ; questionbankproductionempty chođếnkhiadminnhậpvàbậtactiveđủđiềukiện. Chưakhởichạydịchvụ/applyuserDB, testsdùngfixture tổnghợp riêng.

## Final verification — 2026-12-09

BE full suite:130 tests passed,0 failures/errors/skips, including5 PostgreSQL opt-in scenarios using disposable test databases. FE:44 Node tests passed, TypeScript passed, root build197 pages/staging passed. Snapshot/CAS/retry/deadline/ownership/CMS and publication validation covered. No application service started, no migration applied to TomTOEIC, no production question seed, QA retained. Live browser acceptance with real licensed content remains pending. Payments deferred.
