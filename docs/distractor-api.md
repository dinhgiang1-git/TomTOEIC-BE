# Smart Distractor contract

GET /api/vocabulary/books/{book}/units/{unit}/distractor-pool is public. book/unit are catalog slugs; mismatched or missing parents return404. Returns an array, maximum120 objects {id,term,part,ipa,meaning,additionalMeanings:[{id,part,meaning}]}. No audio/images/private notebook data. Target-unit words are excluded even if also in another unit. Canonical POS buckets are sampled round-robin; same-book candidates precede adjacent CEFR within the same collection. Unknown POS stays OTHER. No promise of three safe candidates for every target: FE must keep hard constraints and offer another mode if necessary. No LLM runtime.

Read-only catalog query plus one batched additional-meaning lookup; current implementation reads relevant same/adjacent-book metadata before selecting120, with no N+1. Stable pool per unit, session randomness/exposure/anti-streak belongs to FE. Response no-store. No app restart or DB changes performed by agent.

## Personal confusion history
GET /api/vocabulary/me/units/{unitId}/confusions requires JWT; unitId is ULID (unlike public pool unit slug). Returns [{wordId,confusedWordId,count}], max240 pairs from latest2000 wrong vocabulary events for this user and words in the unit. Empty means no recorded history, not invented data. No community counts or user identity leakage. No migration needed: aggregation uses existing analytics events. POST /words/{wordId}/check accepts optional selectedOptionId ULID. Only wrong choice/fill whose submitted answer matches that public candidate meaning/term records the ID. Invalid/private/mismatching candidate is ignored; malformed ULID400. No raw answer text is persisted. Retries count as observed attempts (not unique confusion claims); these counts do not award points or determine mastery. FE prefetches once per unit; runtime question generation makes no HTTP call.

## Implementation scope and verification

Vocabulary pool and personal-confusion telemetry are implemented; no raw answers stored. Public community aggregation is intentionally absent; personal counts describe observed attempts and can include retries. Target/options correctness remains server-graded; confusion data is not proof a candidate was shown by an issued challenge.

Grammar phase3 has a reviewed bank/API/CMS contract at [grammar-mcq-api.md](grammar-mcq-api.md), migration V27 using grammar.ulid, explicit editor review, optimistic revision and source-change protection. Rule suggestions currently cover conservative present-be SV_AGREEMENT only, as drafts. Eight taxonomy kinds can be authored/reviewed manually. Offline AI pre-generation and critic remain disabled until provider/model is chosen; no automatic linguistic uniqueness guarantee.

46 H2/MockMvc cases passed: vocabulary API7, word checks11, grammar API7, analytics7, leaderboard9, FSRS5. PostgreSQL tests use isolated disposable databases; fresh/upgrade migrations and concurrent checks passed, plus real SQL pool/additionalMeanings and draft/publish/check MCQ smoke. No migration/seed to TomTOEIC, no service start/restart or live UI smoke performed by BE. Frontend implementation and measured quality gates are tracked separately; 25% blind guessing and <2ms runtime are targets, not promises about unmeasured real content.

Operationally, user starts BE to apply pending Flyway migrations including V27, then reloads FE. An empty reviewed bank is valid and must not become fabricated grammar questions. Runtime HTTP before that restart is not evidence new endpoints are deployed. Existing QA account and all learner data remain untouched.
