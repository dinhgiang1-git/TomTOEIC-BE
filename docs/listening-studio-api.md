# Listening Studio API contract

New fields are additive. All routes no-store. No service restart, migration of user DB, learner-data write, media download or paid AI call is performed by this implementation task. V29 must be applied by the operator before new storage endpoints are usable. Existing check/reveal/grading/rewards/CAS resume routes remain unchanged except additive words.

## Word

`{text:string,lemma?:string,ipa?:string,startMs?:number,endMs?:number}`. Words preserve sentence whitespace tokens in exact order (join with spaces reproduces normalized source). IPA/lemma are optional when unknown. Word timestamps are optional, paired, integer, ordered, nonoverlapping within the actual cue interval; absent means no measured word alignment. No synthetic stored timings, inflection guessing or continuous timeline for audio sentences. IPA is display data, never a reference answer before reveal/check.

## Explicit transcript reads (Shadowing)

- GET `/api/listening/videos/{videoId}/transcript?contentVersion=<sha>` => `{id,contentVersion,media:{kind:"youtube"},durationMs?:number,capabilities:{timedTranscript,dictation,shadowing,recordingUpload},cues:[{id,position,startMs,endMs,textEn,textVi?,words:Word[]}]}`. Only reviewed timingVerified video content may return transcript. Untimed video returns422; do not manufacture cues. Wrong version409. Omitting contentVersion is allowed for initial read; responses include actual version.
- GET `/api/listening/lessons/{lessonId}/transcript?contentVersion=<sha>` => same envelope with `media.kind:"audio_sentence"`, duration omitted and cues `{id,position,textEn,textVi?,words,audio:[...]}` WITHOUT start/end. Each segment has a separate real audio file. `timedTranscript:false` does not mean no transcript/audio dictation.

Detail/catalog remain answer-free: cue IDs/times and segment audio only, no words/IPA/text/lemma. Transcript is an explicit opt-in read for Shadowing. Dictation FE must NOT prefetch it or use its cached data for hidden cues. These self-study endpoints are not an exam secrecy boundary; explicit transcript request is allowed.

Existing POST check/reveal response adds `words:Word[]`. Check continues returning reference text + tokens only after submit; reveal after explicit action. No client score or XP input, existing first-correct deduplication/reward scope stays intact. Words/IPA edits participate in contentVersion, so old checks/resume get409 as appropriate.

## Account flags, both media

GET `/api/listening/me/videos/{videoId}/flags` and `/api/listening/me/lessons/{lessonId}/flags` => `{id,contentVersion,cueIds:string[]}` (audio uses segment IDs as cue IDs).
PUT same path body `{contentVersion,cueId}` idempotently flags that current cue; DELETE same path with same JSON body removes it idempotently. Return the current envelope. JWT required; user comes only from JWT, membership checked server-side, wrong version409, foreign/inactive cue404. Flags do NOT award points, progress or activity. Retired flags are excluded from reads. Guest flags remain local at FE. Concurrent flag/unflag is last committed state; version guards content changes, not user-edit CAS.

## Lookup / notebooks

GET `/api/vocabulary/lookup?term=<word>` => `Word[]` max10 exact normalized English term matches from public book membership only (not substring/private notebooks). Includes actual IPA/meaning/audio/media already held in vocabulary. Unknown =>[]; input max120. Public no-store, no fake translation. Word chips can call this. Use existing authenticated `/api/vocabulary/me/notebooks` GET/POST and `POST /api/vocabulary/me/notebooks/{id}/words/{wordId}/copy` for a matched public word. Unknown word can use existing notebook WordInput manual entry, requiring a real meaning, not invented by BE. No new external dictionary/provider.

## Offline preparation

`tools/enrich_listening_ipa.py` consumes local lesson/video bundle JSON and local IPA lexicon (export from vocabulary.words), emits words with per-entry provenance and a coverage report. Exact normalized term lookup only; ambiguous pronunciations are omitted and unknown preserved without IPA. An optional external IPA lexicon derived legally from CMU can use the same entries format and must include its own source/license manifest. No CMU corpus or ARPAbet converter is bundled, and no suitable local CMU data was found. There is no download or morphology guessing. Enricher does not create timed cues, timingVerified, reviewer or translation. `tools/...` docs state source and license accurately. Video importer validates words/duration and saves JSON only when the editor bundle already passes timing provenance. Audio prepared word data is stored in listening.audio_segment_words with source-text fingerprint; stale prepared words are ignored.

## Content availability

Existing4 VOA videos are untimed; no verified local VTT/SRT bundle has been established yet. Software supports reviewed pilot bundles but this task must not fabricate2–4 timed videos or claim15–30 video expansion. Real source audio corpus works in Studio with sentence-local playback; no promise of full IPA coverage or word-level acoustic alignment. Tests use isolated synthetic content only, never import fake timestamps into user DB.

## One-word hint (additive, public, no rewards)

POST `/api/listening/videos/{videoId}/cues/{cueId}/hint` or `/api/listening/lessons/{lessonId}/segments/{segmentId}/hint`, body `{contentVersion,answer}` (same limits as check), returns `{contentVersion,position:number,nextWord?:string}`. position is the zero-based first token after the longest correct prefix, using the exact NFKC/case/apostrophe/punctuation tokenization of DictationDiff. nextWord is a SINGLE normalized token; if all expected tokens already match the prefix, nextWord is omitted and position equals expected token count (including when excess trailing input remains to remove). Never returns referenceText/translation/words/IPA/diff. Wrong version409; foreign/inactive cue404; no points/activity/progress writes. Repeated hints intentionally allow progressive self-study reveal, not a secure exam.

## Operator commands / actual offline evidence

From backend, with PostgreSQL already running (the CLI never starts it):

```powershell
.\listening-studio.ps1 -Mode export -Path target/listening-studio
python tools/enrich_listening_ipa.py --input target/listening-studio/audio.source.json --lexicon target/listening-studio/lexicon.json --output target/listening-studio/audio.enriched.json --report target/listening-studio/coverage.json
.\listening-studio.ps1 -Mode validate-audio -Path target/listening-studio/audio.enriched.json
# Only after operator applies V29 and chooses to persist prepared content:
.\listening-studio.ps1 -Mode import-audio -Path target/listening-studio/audio.enriched.json
```

The export/import Java main is plain JDBC with bounded files and repeatable-read transaction, no SpringBoot/HTTP/AI/migration. validate-audio checks every ID/current sentence, exact token reproduction, absence of fabricated timing and provenance/license statement before any write. import-audio validates the whole file before atomic upsert; unchanged JSON is a no-op, learner tables are untouched. Video words are supplied via the existing reviewed bundle importer (wordsProvenance retained in raw snapshot/contentVersion); changing pronunciation does not change cue ID/reward identity. Dictionary provenance describes existing local imported vocabulary, not a new assertion of upstream ownership/license clearance.

Actual preparation was run read-only:172 eligible audio lessons,11,309 unique public source sentences and11,309 lexicon entries;129,991 word occurrences,100,156 with exact IPA (77.05%),29,835 unknown occurrences across4,612 normalized spellings,0 ambiguous occurrences in this export. An isolated fixture separately verifies ambiguous pronunciations are omitted. Coverage report and enriched bundle are local ignored under backend/target/listening-studio. Nothing was imported into the user DB; app needs operator migration/import/restart to serve prepared IPA. Generic fallback words contain text only.

Enricher refuses output or report paths equal to either input or each other, and drops ALL old timing if any token in the inventory changes. Existing measured timing is retained only for an unchanged entire token list. Tests verify source files remain byte-identical on refused paths. No CMU/external data or timed video pilot was silently added.

## Catalog checkpoint batch (JWT)

GET `/api/listening/me/videos/progress?ids=<comma-separated ULIDs>` => `{items:VideoProgress[]}` using the same fields as the existing single-video checkpoint (`videoId,contentVersion,revision,positionMs,cueId?,mode,completed,contentChanged,updatedAt`). One joined SQL read; scoped exclusively to JWT subject, no-store. Max50 IDs (duplicates also count toward the raw limit), strict ULID syntax, bounded query length. Missing/blank ids =>empty items. Invalid IDs or>50 =>400; no JWT401. Valid IDs with no checkpoint or not in current catalog are omitted, not fabricated zero progress. Current version differs from stored version =>contentChanged=true; position/completed remain stored historical values, FE must not show them as current completion. No writes/rewards/migration. Input order is preserved for matching checkpoint items.


## Subtitle pipeline / catalog retirement (2026-12-14)
No HTTP DTO/path change. Source details, readiness, US IPA alternatives and manual batch workflow: [youtube-subtitles-pipeline.md](youtube-subtitles-pipeline.md). VideoImporter accepts optional boolean catalogActive(defaulttrue). V31 adds catalog_active; userDB not migrated here. Existing-video retirement only hides its catalog card and preserves contentVersion/cues/checkpoints/flags/reward identity; new YouTube video gets a separate ID. Real content/IPA edits retain prior contentChanged rules. Four-pilot timed-caption/translation source remains unavailable; do not infer verified subtitles from track metadata.
