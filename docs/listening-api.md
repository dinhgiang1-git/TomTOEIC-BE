# Listening MVP API contract

Base: `/api/listening`. Public read/check; `/me/**` requires existing JWT. Content is self-study, no exam scoring or AI pronunciation assessment.

## Catalog
- `GET /channels`: array `{id,code,title,lessonCount}`. Channels are existing vocabulary collections TOEIC/IELTS, not invented video channels.
- `GET /lessons?channel=TOEIC&level=A1&page=0&size=20&q=`: `{items,page,size,total}`. Items `{id,slug,title,channel,level,bookSlug,segmentCount,media:{kind:"audio_sentence"},capabilities:{timedTranscript:false,dictation:true,shadowing:true,recordingUpload:false},contentVersion}`. `id` = unit ULID. Slug scoped by book; route by id. Size 1..100. Only units with actual example audio/text appear. No claimed duration.
- `GET /lessons/{lessonId}`: same lesson fields plus `segments`, each `{id,position,audio:[{id,url,gender,locale}]}`. Segment id = word ULID; position zero-based. No textEn/textVi in this response. No startMs/endMs: each segment is an independent complete audio sentence.
- `POST /lessons/{lessonId}/segments/{segmentId}/check`: `{contentVersion,answer}` → `{contentVersion,correct,referenceText,translation,tokens:[{operation:"equal|replace|insert|delete",expected?,actual?}]}`. Stateless/idempotent (no attempts or scores persisted). answer max 2000; normalization NFKC/lowercase, punctuation ignored, apostrophes standardized; contractions remain distinct. Token diff is edit distance against reference, not pronunciation assessment.
- `POST /lessons/{lessonId}/segments/{segmentId}/reveal`: `{contentVersion}` → `{contentVersion,referenceText,translation}`. FE uses explicit reveal or shadow mode to load transcript; dictation must not call reveal before user chooses it. Audio URLs are public, not an anti-cheat boundary.

## Resume (JWT)
- `GET /me/lessons/{lessonId}/progress`: `{lessonId,contentVersion,revision,segmentId,mode,completed,contentChanged,updatedAt?}`. Defaults revision=0, first segment, mode=listen, completed=false. If stored content differs, contentChanged=true and returned contentVersion is old; client must explicitly reset using current lesson version.
- `PUT /me/lessons/{lessonId}/progress`: `{contentVersion,expectedRevision,requestId,segmentId,mode,completed}` → progress above. mode `listen|dictation|shadow`, requestId UUID. Retry same last requestId+same payload returns same result; reused id with changed payload=409; stale revision=409. Revision increments on each accepted new update. Current contentVersion must match or 409; changing content version explicitly resets checkpoint via new payload with latest version and expectedRevision from GET. No userId parameter, ownership from JWT. Progress is self-reported resume, not verified completion or exam result. Guest progress stays local to FE.

Content version is SHA-256 over ordered segment IDs, reference sentences/translations and playable audio fields. Updates cannot silently overwrite state for a changed content version. Response Cache-Control no-store. 400 validation; 404 invalid lesson/segment membership; 409 stale content/revision. No video endpoints, fake timecodes, uploads, external media downloading or AI grading in this MVP.

## Delivery
Implementation ready on backend port **8080**. Migration V9 applied to TomTOEIC. This change touches backend only.

Actual corpus: 2 channels (TOEIC/IELTS), 32 lessons, 1,820 audio sentences. Both A1 books contribute 16 lessons/910 sentences. Corpus is queried from existing unit/word/example-audio tables; no duplicate lesson/audio import and no fake durations/timecodes. Audio URLs remain the existing source URLs; the API does not download or proxy them.

51 backend tests pass, including token normalization/diff, hidden default transcript, eligible content filtering, check/reveal, JWT privacy, optimistic revision, idempotent retries, content-change reset and CORS. Verified all 32 lesson details/1,820 segment shapes against real PostgreSQL; checked real dictation response and progress create/retry/conflict/update through HTTP. Temporary test account/data removed afterward.

## Example response and error semantics

Detail segments return all playable EXAMPLE audio variants in `audio`; default source voice is `UNKNOWN`, female source variant is `FEMALE`, locale normally `und`. Word-only pronunciation audio is excluded. Choose the available variant in FE; do not infer UNKNOWN means male. `position` is zero-based display order after excluding words without a complete playable example. Segment IDs can be shared between lessons only if source word membership is shared; always send the lesson ID as well.

Catalog `contentVersion` and detail `contentVersion` are the same for unchanged content. Version is opaque; do not calculate it in FE. Content-changed GET progress returns the old saved version and old checkpoint plus `contentChanged=true`; detail supplies the current version to use for explicit reset. A removed checkpoint may no longer be playable, so use a segment from the new detail after confirmation.

Token operations are relative to the expected reference: `delete` means a missing word (expected present, actual absent); `insert` means an extra typed word (actual present, expected absent); `replace` contains both. Tokens are normalized, not original-case display substrings. Null fields may be omitted from JSON by Jackson. Empty answer is accepted for a full missing-word diff. Hyphens/punctuation split words; apostrophes within contractions are kept, so `I am` and `I'm` are distinct in this MVP. `correct` requires all normalized tokens to match, not semantic translation or phonetic similarity.

Invalid or stale version/revision returns ProblemDetail HTTP 409. Invalid lesson/segment membership returns 404. Missing JWT on `/me` returns 401. Check/reveal are stateless public POSTs with JSON bodies and do not set cookies; no Origin header required beyond normal browser CORS. Auth endpoints still retain their original Origin protections.

No persisted attempt history, cumulative scores, recording uploads or automatic guest-progress import. `completed` is user-reported for the whole lesson; FE decides when to set it. `requestId` is a UUID for each logical save and must be retained unchanged for retries; protection covers the latest accepted write. A retry of an older write after a later update receives a stale-revision conflict. Check/reveal needs no requestId because it has no database side effect.

Recording remains client-side (microphone permission, local playback); capabilities.recordingUpload=false. Future Youtube/audio with actual timed transcript will need a separate content ingestion workflow and real source metadata, not timestamps inferred from sentence order.

Request samples: [listening-api.http](listening-api.http).
