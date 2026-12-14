# Grammar Mastery Studio API (implementation contract)

Public reads/checks are no-store. Anonymous learning remains allowed; administrative writes require an active ADMIN JWT. New storage uses V28. Following the updated plan’s explicit CLI pilot/import step, V28 was applied offline and the a2-which-whose pilot pack imported; no application/service was started or restarted. Missing new tables yield503 (unavailable), never an empty bank that implies no exercises. Existing translation and reviewed MCQ routes remain compatible.

## Blueprint

GET `/api/grammar/patterns/{patternId}/studio` returns `{patternId,availability:"absent"|"stale"|"ready",revision,blueprint?}`. Only a published, reviewed document whose source fingerprint is current is ready. No document means absent only when storage exists. Blueprint follows the plan: `formulaTokens:[{text,role,hintVi?,hintEn?}]`, `anchorExampleId`, `anchorSpans:[{start,end,role}]`, `bulletRules:string[]`, `mistakes:[{wrong,right,reasonVi}]`, optional `quickCheck:{promptVi,options:string[],correctIndex,explanationVi}`, `exampleHighlights:{[exampleId]:Span[]}`. Roles: keyword,noun,aux,subject,verb,complement. UTF-16 offsets [start,end), bounded, nonoverlapping and not splitting surrogate pairs. Sources must belong to the selected pattern. Quick check answer is intentionally present for local zero-stakes rule recall, with no server points/mastery certification.

## Smart Cloze

GET `/api/grammar/patterns/{patternId}/cloze` returns `[{id,patternId,revision,before,after,trap}]` from the same published/current reviewed MCQ bank, WITHOUT options, correctIndex, sourceSentence or answer hints that reveal the answer.

POST `/api/grammar/mcq/{id}/check-cloze` body `{revision:number,answer:string}` => `{correct:boolean,referenceAnswer:string,explanationVi:string}`. Canonical answer resolved server-side from the stored question. NFKC/case/whitespace/apostrophe normalization plus a documented closed set of unambiguous negative contractions; no arbitrary semantic acceptance/AI.400 invalid input,404 unpublished/missing,409 changed revision/source. Returns reference only after submit.

## Error spotting

GET `/api/grammar/patterns/{patternId}/error-spots` => `[{id,patternId,revision,tokens:string[],correctionOptions:[{index,text}],trap}]`. No error boundaries, correctIndex, source/corrected sentence or explanations before submit. Token indices are zero-based with exclusive end.

POST `/api/grammar/error-spots/{id}/check` body `{revision,errorTokenStart,errorTokenEnd,selectedIndex}` => `{correct,correctTokenStart,correctTokenEnd,correctIndex,correctedSentence,explanationVi}`. Must locate the exact edited span AND choose the correct repair. Current source/revision checked server-side.404 unpublished/missing,409 stale.

## Lesson Boss (server checks all items, no trusted client score)

GET `/api/grammar/lessons/{lessonId}/boss-quiz` => `{lessonId,available,version,coverage:{patternCount,coveredPatternCount,itemsPerPattern:2,missingPatternIds:string[]},items:BossItem[]}`. Full coverage means2 items per current pattern; no arbitrary12-item cap (a10-pattern lesson needs20). Empty lessons/any shortage =>available=false; FE must not award a crown from partial coverage. Current bank uses published MCQ/error items plus deterministic tiles drawn from vi_to_en; no fake content.

BossItem `{id:string,kind:"mcq"|"error_spot"|"tiles",question:SafeQuestion}`. IDs prefixed `mcq:`, `error:`, `tiles:`; MCQ/error question shapes are the existing safe DTOs; tiles question `{id,revision:0,promptVi,tokens:[{id,text}]}` with a stable shuffled token inventory, no canonical answer/order. UI hides pattern names while answering. `version` fingerprints question revisions/sources/coverage; content change =>409.

POST `/api/grammar/lessons/{lessonId}/boss-quiz/check` body `{version,answers:[{id,selectedIndex?,errorTokenStart?,errorTokenEnd?,answer?}]}`. Tiles submit assembled English in answer; MCQ uses selectedIndex; error uses bounds+selectedIndex. Require every issued item exactly once, no duplicate/extra/missing IDs. Response `{lessonId,version,complete:true,passed,correct,total,byPattern:[{patternId,correct,total}]}`. passed iff complete full coverage and >=80%; no client correct/score fields accepted. Per-pattern breakdown only after submit. No leaderboard points or persisted certified mastery from this public endpoint.

## Editor / source provenance

GET `/api/admin/grammar/studio/patterns/{patternId}` => `{blueprint:StoredDocument?,errorSpots:StoredDocument[]}` (admin only, may include answers).
POST `/api/admin/grammar/studio/patterns/{patternId}/blueprint/validate` and POST `/api/admin/grammar/studio/patterns/{patternId}/error-spots/validate`: SaveInput below, return `{valid:true,semanticUniqueness:"requires_review"}` or400 with explanation.
POST same paths WITHOUT `/validate` persists with CAS and source fingerprint. SaveInput `{id?:string,revision:number,document:object,published:boolean,reviewed:boolean,origin:"manual"|"pack",difficulty?:1|2|3}`. New revision0, updates exact expected revision, conflicting409. Blueprint document as above. Error document `{exampleId,tokens:string[],errorTokenStart,errorTokenEnd,correctionOptions:string[3],correctIndex:0|1|2,trap:string,explanationVi}`; exactly one bounded token region repaired to reconstruct the real source. StoredDocument `{id,patternId,revision,document,published,origin,difficulty,sourceSha256}`. Publish requires explicit reviewed=true by admin; structural validation never claims unique linguistic truth. No AI provider is used by this CLI workflow. Published packs carry an explicit verified assertion from the pack author; structural checks do not replace editorial linguistic review. The pilot is agent-authored, not human-reviewed or AI-critic-certified.

## Source-grounded lesson packs / CLI

Use `backend/grammar-studio.ps1` and plain-JDBC `GrammarStudioTool` (no Spring Boot startup, HTTP listener or external model calls):

```powershell
.\grammar-studio.ps1 -Mode export -Book a2 -Lesson a2-which-whose
.\grammar-studio.ps1 -Mode validate -Pack ..\data\grammar-studio\packs\a2\a2-which-whose.pack.json
.\grammar-studio.ps1 -Mode import -Pack ..\data\grammar-studio\packs\a2\a2-which-whose.pack.json
.\grammar-studio.ps1 -Mode status -Book a2 -Lesson a2-which-whose
```

Omit Lesson to export every lesson of a book. Pack accepts a file or folder (alias Folder), validates all packs before any write and imports the whole invocation atomically. Limits:300 packs/100MB aggregate,5MB per pack. PostgreSQL advisory lock serializes CLI imports; source parent locks prevent reconciliation mid-import. Output defaults to `backend/target/grammar-studio`, or `-Output` explicitly. No CLI mode auto-starts services or calls AI.

`-ApplyMigration` is an explicit opt-in switch, only accepting existing schema27 or28 and targeting28. It was used once for the requested pilot after H2/disposable-PostgreSQL tests passed; it is not required for later imports. The CLI does not silently migrate during export/validate/status/import.

Pack envelope:

```json
{"schemaVersion":1,"bookSlug":"a2","lessonSlug":"a2-which-whose","lessonId":"actual-ULID","sourceSha256":"exported-SHA256","published":true,"verified":true,"patterns":[{"patternId":"actual-ULID","blueprint":{},"mcq":[],"errorSpots":[]}],"bossQuiz":{"items":[{"patternId":"actual-ULID","kind":"mcq","sourceKey":"lesson:p1:mcq:01"}]}}
```

This is a shape example, not valid content: a real pack must cover every current lesson pattern, provide valid blueprint contents, and a Boss manifest (if present) must refer to2 distinct questions per pattern. MCQ/error items need stable sourceKey (ASCII letters/digits/colon/dot/underscore/hyphen, max120), exactly one actual exampleId OR exerciseId belonging to that pattern, question fields above, optional difficulty1..3. MCQ blank offsets reconstruct the exact source substring; its4 explanations and4 normalized-distinct choices are required. Error repairs reconstruct the full source English sentence via one contiguous token span. Blueprint anchors/highlights always use examples; MCQ/error can also use exercise sources.

Seven hard-guard groups: parent/FK membership; exact UTF-16 source reconstruction including surrogate/word boundaries; four normalized-distinct clean options with capitalization/article surface-leak checks; four nonempty explanations + supported trap; bounded error region and exact repair; blueprint/highlight IDs/spans/roles; unique stable sourceKeys and duplicate-content rejection. Surface checks are conservative heuristics, not an English parser or proof of unique semantics. Source SHA rejects stale packs. Entire lesson context is exported so authors can compare neighboring patterns. Pack origin and difficulty are stored separately; existing manual MCQ remains reviewer-gated.

Import preserves source book/lesson/pattern/example/exercise rows and learner state. Unique sourceKey indexes and no-op comparison preserve IDs/revisions on re-import; changed content increments revisions. The same MCQ backs safe MCQ and cloze. Boss uses a current authored manifest when present, otherwise selects from actual available reviewed MCQ/error and source VI→EN tiles; never synthesizes a missing exercise. All patterns must be covered twice, with no arbitrary12-question cap. Fallback tile IDs are opaque hashes without exposed canonical ordinals; this self-study API is not a secure exam, since reference source sentences are publicly available elsewhere.

`status -Book ... -Lesson ...` additionally exports actual safe DTOs and read-only grading consistency checks, without HTTP startup or user account submission. Pilot snapshot: `backend/target/grammar-studio-fe-verification.json`;4 blueprints,24 MCQ,16 errors,8 Boss items. The pilot’s re-import snapshot was deep-equal, including IDs/revisions, and24 cloze +16 errors +8 Boss answers checked consistently. No XP/learning events were awarded by these checks.

## Phase4 boundary

Account progress sync and grammar FSRS are an explicit expansion in the plan. Phase1–3 must retain existing browser V2, preserve mastered records and distinguish unavailable grading. No self-reported tile/quick-check result can mint objective points. Additional account sync/review contract will be added separately if implemented; current endpoint does not claim server-persisted crowns.
