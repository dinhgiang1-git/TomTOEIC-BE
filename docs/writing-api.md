# Writing Coach — Phase 2, milestone 1

Roadmap chỉ mô tả Phase2 ở mức định hướng, chưa có đặc tả chi tiết. Mốc này: CMS đề viết, phòng viết có autosave/resume/deadline, nộp bài vào durable job lưu DB. Chưa chọn AI provider/model: KHÔNG gọi provider, KHÔNG bịa điểm/feedback, KHÔNG chạy worker giả. Job ở WAITING_PROVIDER, score/result null. Đây là nền tảng trước khi tích hợp adapter + worker/lease/retry; chưa gọi là AI Coach hoàn chỉnh. Không đổi SSR/deploy/billing hoặc khởi chạy dịch vụ.

All /api/writing routes JWT; /api/admin/writing/prompts require ADMIN. Cache-Control no-store, port2929. ULID ids. Migration V16__writing_coach_foundation.sql; V16 billing trong spec mới là bản đề xuất chưa tồn tại, billing triển khai sau phải dùng version mới tiếp theo, không thêm migration thấp hơn đã chạy.

GET /api/writing -> {items:PromptSummary[],gradingAvailable:false}
PromptSummary={id,slug,title,taskType:'PHOTO_SENTENCE'|'EMAIL_REPLY'|'OPINION',timeLimitSeconds,minWords,maxWords,version}
GET /api/writing/current?slug= ->{attempt:WritingAttempt|null} latest own active before deadline
GET /api/writing/history ->{items:WritingAttempt[]} latest30 own (contains own text, never other user)
POST /api/writing/{slug}/attempts {requestId:UUID} ->200 WritingAttempt; same UUID same slug returns old; same UUID other slug409; another active same prompt409.
GET /api/writing/attempts/{id} ->WritingAttempt owner only404
WritingAttempt={id,status:'DRAFT'|'EXPIRED'|'SUBMITTED',revision,startedAt,expiresAt,serverNow,prompt:PromptSnapshot,text:string,job:WritingJob|null}
PromptSnapshot={id,slug,title,taskType,instructions,imageUrl?,minWords,maxWords,timeLimitSeconds,rubric:[{key,label,weight,description}],version}. Display plain text, no raw HTML. Own submitted attempt still readable after prompt edited/unpublished/archived.
PUT /api/writing/attempts/{id} {expectedRevision,requestId:UUID,text:string<=10000} ->WritingAttempt. Full text replacement, last UUID+payload retry idempotent, stale409; draft before server deadline only. Does not log text in analytics/provider logs. UI keep immutable pending UUID/revision/payload on network retry;409 requires explicit reload choice.
POST /api/writing/attempts/{id}/submit {expectedRevision,requestId:UUID,text:string<=10000,locale:'vi'|'en'} ->202 WritingAttempt. Before deadline save submitted text; after deadline ignore newly supplied text, submit only saved draft. Text must have >=1 nonwhitespace character, length<=10000; min/maxWords are guidance, not claim of quality or automatic grade. Same submit payload returns exact stored receipt; changed payload after submission409. One job/attempt created atomically. No leaderboard points/streak/accuracy based on self-submit.
WritingJob={id,status:'WAITING_PROVIDER',locale,createdAt,result:null,reason:'PROVIDER_NOT_CONFIGURED'}
GET /api/writing/jobs/{id} ->WritingJob owner only404. No forever spinner: tell user saved, AI unavailable, do not poll rapidly. No regrade/worker endpoint in this milestone. Provider integration must later include real lease ownership, timeout/retry/idempotency/cost limits, schema validation and prompt-injection handling before exposing QUEUED/RUNNING/SUCCEEDED. No API keys on FE or in chat.

## Admin CMS
GET /api/admin/writing/prompts ->{items:AdminPrompt[]} latest100 nonarchived
GET /api/admin/writing/prompts/{id} ->AdminPrompt
POST /api/admin/writing/prompts ->201 AdminPrompt
PUT /api/admin/writing/prompts/{id} PromptDraft+{expectedVersion} ->AdminPrompt, stale409
DELETE /api/admin/writing/prompts/{id} ->204 softarchive, keep snapshots/history
POST /api/admin/writing/prompts/import PromptDraft+optional expectedVersion ->{outcome:'inserted'|'updated'|'unchanged',prompt:AdminPrompt}; atomic single aggregate, slug identity, canonical unchanged no bump, changed requires expectedVersion.
PromptDraft={slug:[a-z0-9-]1..120,title:string1..200,taskType,instructions:string1..10000,imageUrl?:https<=500,minWords:int0..1000,maxWords:int1..1000 >=minWords,timeLimitSeconds:int30..3600,rubric:[{key:[a-z0-9_]1..64,label:string1..100,weight:int1..100,description:string1..2000}],published:boolean,sourceUrl?:https<=1000,rightsNote?:string<=2000}
Rubric1..8 criteria unique keys, weights sum100. Published requires sourceUrl+rightsNote, PHOTO_SENTENCE requires imageUrl. Draft may lack media/source. AdminPrompt=PromptDraft+{id,version,contentVersion,createdAt,updatedAt}. No content is seeded. No server-side URL fetching. No actual grader exists/enabled yet, even if old grammar AI config has a key.
