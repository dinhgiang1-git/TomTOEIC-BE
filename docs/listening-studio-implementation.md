# Listening Studio — backend delivery

## Implemented

Contract: [listening-studio-api.md](listening-studio-api.md). New public transcript reads for reviewed videos and real audio sentence segments; nullable IPA/lemma/timing; additive words after check/reveal; one-token prefix hint; authenticated private flags for video/audio; exact public-only vocabulary lookup and existing notebook copy/create APIs.

Detail/catalog never include reference text, words/IPA or translations by default. Explicit Shadowing transcript is opt-in. Dictation FE must not prefetch/reuse hidden transcript data. Check/reveal reveal full words only after action; hint returns one normalized token only. Existing server grading, reward identity/deduplication, analytics and resume CAS stay intact. Flags/hints give no rewards/activity.

Migration file V29 adds words_json/duration, source-bound audio preparation and flags with real composite membership FKs. It was tested in disposable PostgreSQL databases, NOT applied to user DB. No application/Docker/tunnel restart or learner DB writes occurred. Existing services will require operator migration before deploying code that reads new columns/tables.

VideoImporter validates exact text inventory, optional paired integer word times ordered within verified cue, duration/cue bounds, and continues requiring real caption provenance/reviewer/date/evidence. Whole-word timing is optional; none is synthesized. Re-import keeps cue IDs and reward history; words/provenance participate in the source checksum/version. Audio has separate files and no invented continuous timestamps/duration; prepared IPA with stale source_text is ignored. Audio prepared words participate in contentVersion. Content/read/check operations use repeatable-read for stable snapshots.

## Offline tools, executed evidence

- `listening-studio.ps1` + ListeningStudioTool: plain JDBC export/validate-audio/import-audio, no service or migration start. Bounded inputs, whole-file validation before atomic upsert, no-op unchanged JSON. No source media downloads.
- `tools/enrich_listening_ipa.py`: exact local lexicon lookup, preserves punctuation, records provenance/checksum/coverage, omits unknown/ambiguous IPA, no morphological/phonetic inventions. No CMU corpus was available locally; no external source is fetched. Optional user-supplied IPA lexicons need source/license manifest.
- Ran actual export/enrich/validate with configured DB in read-only mode:172 eligible audio lessons,11,309 lexicon entries and11,309 unique audio sentences;129,991 word occurrences,100,156 IPA (77.05%).29,835 unknown occurrences/4,612 unique spellings;0 ambiguous in current corpus (ambiguity omission covered by fixture). Local artifacts in backend/target/listening-studio. Enriched IPA has NOT been imported into user DB.
- Source file/report overwrite guards and all-or-none preservation of existing token timing are regression-tested. Source/license provenance states inherited local imported data, not verified new redistribution rights.

## Verification

34 automated cases passed:32 H2/Java (Words4 +AudioAPI9 +VideoAPI9 +VocabularyAPI10) and2 disposable PostgreSQL, zero failures/errors/skips.3 Python enrichment tests also passed.

H2 tests cover words/timing/partial-pair errors, explicit transcript anti-leak and additive reveal, flags auth/user isolation/idempotence/foreign membership/retired cues, source+IPA contentVersion changes, hint single-token/complete/stale membership, public-only exact lookup and existing scoring/resume regressions. PostgreSQL tests cover V29 on empty/upgrade schema, JSON words importer stable IDs/version, composite flag FK and cascade, prepared audio version+IPA. Python tests cover exact unknown/ambiguous lookup, no inflection guessing, changed-token timing drop and byte-preserving overwrite rejection.

No live-new-endpoint smoke is claimed before operator migration/restart. Isolated fixtures use clearly synthetic timing only in test databases, never in user video content. No quantitative player auto-pause latency, full IPA coverage, word acoustic alignment or UI layout claim is made by BE.

## Remaining content / operation dependencies

Read-only local survey found no reviewed VTT/SRT pilot bundle or CMU lexicon in pirate-data. Existing4 VOA videos remain untimed; no timingVerified/reviewer/caption/translation was invented. Thus2–4 timed-video pilot and15–30 expansion remain content dependencies. Real audio corpus can use the new Studio with independent sentence audio; prepared IPA must still be deliberately imported after V29.

Operator sequence: apply V29 using normal deployment migration, optionally run import-audio on validated bundle, restart BE manually, reload FE and test account flags/lookup/notebook in browser. No secret/token needs to be pasted into chat. FE/PM own the shared UI report, backend contract above is authoritative for payloads.

## Catalog checkpoint batch follow-up

Added JWT-only GET `/api/listening/me/videos/progress?ids=...` for up to 50 requested video IDs in one joined SQL read. Returns only actual owner checkpoints; missing checkpoints are omitted. Response is no-store and preserves requested ID order. Changed video content is marked `contentChanged=true`; stored completion is historical until the learner resumes current content. No schema or content/learner writes are required. Video API suite passed 9/9 including auth, isolation, empty input, stale version, invalid IDs and the 50-ID boundary. No live-service smoke or restart was performed.
