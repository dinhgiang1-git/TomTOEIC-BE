# TOEIC exams engine — Epic 1.4

Engine/CMS trước, chờ bộ đề có quyền dùng. Không seed đề/media/điểm giả. Tất cả /api/exams routes JWT; /api/admin/exams DB role ADMIN. Cache-Control no-store, port2929. Không khởi chạy dịch vụ hay apply user DB trong lượt này. Billing đang hoãn: đề isPremium=true luôn locked, learner start403; không giả entitlement.

## Catalog and history
GET /api/exams -> {items:ExamSummary[]}
ExamSummary={id,slug,title,testType:'MINI_TEST'|'FULL_TEST'|'PART_DRILL',durationMinutes,isPremium,locked,contentVersion,questionCount,parts:number[],bestEstimatedTotal:number|null}
GET /api/exams/history -> {items:[{id,testSlug,testTitle,status,startedAt,submittedAt?,estimatedTotal?,scoreKind:'practice_estimate_v1'}]} (latest30 own attempts)
GET /api/exams/current?slug=<slug> -> {attempt:ExamAttempt|null} newest own unexpired IN_PROGRESS for slug. GET /api/exams/attempts/{id} -> ExamAttempt (also after expiry/submission). GET by id owner only404. Unpublish/update does not alter existing attempt.
POST /api/exams/{slug}/attempts {requestId:UUID} ->200 ExamAttempt. Same request retry returns same attempt; another active attempt for same test409. Only published, validated content; absent/unpublished404; premium403.
ExamAttempt={id,testSlug,testTitle,testType,contentVersion,status:'IN_PROGRESS'|'EXPIRED'|'SUBMITTED',revision,startedAt,expiresAt,serverNow,groups:SafeGroup[],answers:SavedAnswer[],result?:ExamResult}
SafeGroup={id,part,position,instructions?,passage?,audioUrl?,imageUrl?,questions:[{id,questionNumber,skillTag,prompt,options:[{key,text}]}]}. Plain text only, no passageHtml. No transcript/correctKey/explanation before submission. Group/questions immutable snapshot taken at start; CMS updates do not mutate it. Server deadline durationMinutes; FULL_TEST120min overall practice clock (not official proctoring/section lock).
SavedAnswer={questionId,selectedKey:string|null,flagged?:boolean,durationMs?:0..3600000 integer}. selectedKey null clears choice, omitted flagged preserves old value.
PUT /api/exams/attempts/{id}/answers {expectedRevision,requestId:UUID,answers:SavedAnswer[]} ->ExamAttempt. Sparse merge at most200 distinct assigned IDs, valid option keys only. Latest same request+body retry does not increment revision; reuse changed payload/stale409. Autosave before server deadline only.
POST /api/exams/attempts/{id}/submit same body ->ExamResult. Before deadline merge; after deadline ignore new answers and grade only already saved draft, timedOut true. Identical retry returns exact stored receipt; different body after submit409. Serialize saves before submit; preserve UUID/revision/payload on network retry;409 reload requires learner choice, never silently overwrite another tab.
GET /api/exams/attempts/{id}/review?incorrectOnly=false ->ExamResult; before submit409. incorrectOnly filters nested group questions/review answers, leaves original totals.
ExamResult={attemptId,status:'SUBMITTED',revision,testSlug,testTitle,questionCount,answeredCount,correctCount,listeningCorrect,readingCorrect,listeningQuestionCount,readingQuestionCount,estimatedListening:number|null,estimatedReading:number|null,estimatedTotal:number|null,scoreKind:'practice_estimate_v1',officialScore:false,timedOut,pointsAwarded,parts:[{part,questionCount,correctCount,accuracyPercent}],skills:[{skillTag,questionCount,correctCount,accuracyPercent}],groups:ReviewGroup[],review:[{questionId,selectedKey?,flagged,isCorrect,correctKey,explanationVi}]}
ReviewGroup=SafeGroup+{transcript?}, each nested question additionally correctKey/explanationVi. Untouched items wrong. Internal percentage->5..495 nearest5 per present section; absent section null and total null unless both present. This is NOT ETS conversion, not calibrated prediction. Official forms have their own conversion; UI label “ước lượng tham khảo”. Raw counts are authoritative. Server awards +1 EXAM once per test/user only if at least1 correct, no points for 0correct or repeated attempt; retry no duplicate telemetry/rewards. Activity/streak from verified correct only.

## Admin full aggregate CMS
GET /api/admin/exams -> {items:AdminExam[]} includes draft/published, latest30 (editor can retrieve specific slug via ID from list)
GET /api/admin/exams/{id} ->AdminExam
POST /api/admin/exams ->201 AdminExam from ExamDraft
PUT /api/admin/exams/{id} ExamDraft+{expectedVersion} ->AdminExam (CAS409)
DELETE /api/admin/exams/{id} ->204 softarchive/unpublish, attempts/history retained
POST /api/admin/exams/import ExamDraft+optional expectedVersion -> {outcome:'inserted'|'updated'|'unchanged',exam:AdminExam}. Single whole-test atomic import, unchanged canonical content no new version. Changed existing slug requires expectedVersion; archived slug cannot resurrect. GET list filters archived.
ExamDraft={slug:[a-z0-9-]1..120,title:1..200,testType,durationMinutes:5..150,isPremium:boolean,published:boolean,sourceUrl?:https<=1000,rightsNote?:<=2000,mediaReviewed:boolean,groups:GroupDraft[]}
GroupDraft={sourceKey:[a-zA-Z0-9_-]1..120,part:1..7,position:0..199,instructions?:<=5000,passage?:<=30000,audioUrl?:https<=500,imageUrl?:https<=500,transcript?:<=30000,questions:QuestionDraft[]}
QuestionDraft={questionNumber:1..200,skillTag:[a-z0-9_]1..64,prompt:1..5000,options:[{key,text<=2000}],correctKey,explanationVi:1..10000}. Options ABC Part2, ABCD otherwise, unique keys; text can empty for Part1/2 only. Max200groups and200questions/test. sourceKey unique/test; position unique within part; number unique whole test. No raw HTML renderer or media fetching. IDs in read DTO are server ULIDs and ignored on import, sourceKey is editor identity.
Draft may be empty or missing media, but malformed existing question/options invalid. Published requires>=1 question numbered continuously from1, sourceUrl+rightsNote, Parts1–4 audio+mediaReviewed, Part1 image, Part6/7 passage. PART_DRILL exactly1part. FULL_TEST exactly200, count perPart [6,25,39,30,30,16,54], duration120; question numbers must follow groups ordered by Part/position from1..200 (questions within group sorted by number); Parts1/2/5 group1question, Parts3/4 group3, Part6 group4. Publishing metadata is editor assertion of reviewed source/rights, not automatic legal/audio validation. MINI_TEST can subset parts.
Every changed aggregate creates a new contentVersion and immutable rows for groups/questions; old attempts retain previous content and scoring. User bank stays empty until admin imports. No payment/API keys involved.

## Final verification — 2026-12-09

BE full suite:130 tests passed,0 failures/errors/skips, including5 PostgreSQL opt-in scenarios using disposable test databases. FE:44 Node tests passed, TypeScript passed, root build197 pages/staging passed. Snapshot/CAS/retry/deadline/ownership/CMS and publication validation covered. No application service started, no migration applied to TomTOEIC, no production question seed, QA retained. Live browser acceptance with real licensed content remains pending. Payments deferred.


## Full-test content pipeline / additive catalog metadata (2026-12-14)
GET /api/exams additionally returns owner-only `attemptCount` and optional `latestAttempt: {id,status,contentVersion,contentChanged,startedAt,expiresAt}`. Deadline expiry is computed without a catalog write. `contentChanged` compares the immutable attempt snapshot against current published content; old attempts remain resumable using their own snapshots. Unsubmitted drafts do not appear in learner catalog. No answer key/transcript/explanation is included. Existing autosave/revision/requestId/entitlement APIs remain unchanged. See [exam-content-tools.md](exam-content-tools.md) and [exam-content-implementation.md](exam-content-implementation.md) for CLI and readiness.
