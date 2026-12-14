# TOEIC mock content implementation — pilot Full Test1

## Delivered / readiness

Original source choice was confirmed by the user. Durable pilot: `backend/content/exams/toeic-full-test-01/exam.draft.json`, not target/ (Maven clean preserves it). Actual authored200Q,103groups: Part1–7 counts6/25/39/30/30/16/54. Listening54groups with fulltranscripts; Part7 ten singles, two doubles, three triples; explanationsVI for everyQ. KeysA52/B53/C52/D43. Title Office Operations & Everyday Business,120minutes, isPremium=false, published=false, mediaReviewed=false. No production import. Canonical Java CLI and Python engine mirror both accept draft. Publication/release is deliberately blocked without real media/source/review.

Authoring manifest has54 planned scripts,116 character identities,10 image briefs(6photos+2Part3graphics+2Part4graphics). The plan's approximate totals93–94groups and8–9images do not match every detailed row; actual groups are103 and this pilot keeps4graphic contexts/10plannedimages explicitly. Zero MP3/images were produced or uploaded. Pauses/locales are planned, not measured45min Listening or certified accents. All answer-bearing JSON remains outside public web directories. Not an ETS product or official score conversion.

FE independently read all200 text questions and source passages/transcripts. Fixed Q133 (unless and until both valid: replaced unless distractor with following), Q46 (ask proposed inspection time, not when request is sent). Seeded option permutation Parts3–7 preserves answer text while avoiding cyclic keys. Spoken labels Parts1–2 remain unchanged. This is agent editorial review, not human approval, psychometric calibration or actual audio/photo alignment review. Media/difficulty/rights review remain required.

## Backend changes

- Extracted pure `ExamBundleValidator` from existing ExamStore.normalize; CMS and standalone CLI share the same authority. Existing incomplete-draft semantics retained.
- `ExamImportRunner` + `exam.ps1`: default validate without DB/web/Flyway, explicit atomic import with existing CAS/idempotent unchanged detection, explicit AllowPublish gate. No CLI import was executed on userDB.
- Additive JWT/no-store catalog `attemptCount` / optional `latestAttempt`, owner-only, latest snapshot version/time/status; expiry derived without writes. Bounded SQL query count, no N+1. Existing score/reward/autosave/entitlement behavior preserved.
- Python tools: strict JSON/UTF16 limits, numbering/options/group/media checks, release profile, opt-in public HTTPS allow-host media probes; contained local paths/checksums/immutable content-hash keys; explicit R2 upload adapter; audio compose/TTS gate; completed voice-choice conversion; no-overwrite output policy.
- No new DB migration/schema/API grading change.

## Media audit

Local backend/webapp .env.local/.env.example and current process: no R2/S3/bucket/CDN/TTS credential configuration found (values never logged). ffmpeg, ffprobe, edge-tts and boto3 not installed in checked environment. FE separately inspected current Cloudflare R2 account UI: /r2/overview led to plans/Get started with R2/Add R2 subscription, so R2 not activated; did not subscribe or create keys. A Tunnel/domain is not a media bucket. Existing account may support another approved hosting option, but none was configured here.

No network TTS, paid AI, upload, activation/subscription, application/Docker startup/restart, user migration/import/learner write or commit/push performed. MockMvc creates no listening web server. PostgreSQL test migrated only its own generated disposable database and dropped that exact database afterwards.

## Verification

- Java ExamIntegrationTest10/10 + ExamContentToolsTest3/3 PASS: source draft actual200 import only isolatedH2, stable repeat, invalid rollback, unpublishability; synthetic200 published fixture full submit/990estimate; safe snapshots/CAS/retry/rewards; catalog auth/privacy/owner/version/expiry and zero read writes.
- Opt-in Phase0PostgresIntegrationTest#examJsonbVersionedContentConcurrentSubmitRewardsAndHistoryWorkOnPostgres1/1 PASS, real JSONB/current-version metadata, concurrent submission/reward replay; temporary DB only.
- Python test_exam_content_tools18/18 PASS: invalid JSON/options/caps, default no-network/dryrun, path/overwrite, source hash mutation before uploads, mockS3 receipt, explicit voice gate/conversion, mock local compose duration/hash, HTTPS host/private rejection and HEAD→bounded Range fallback.
- Standalone `exam.ps1 -Mode validate` on actual draft exits0,200questions,publishedfalse; no DB configuration needed.
- FE reports318/318 tests, TypeScript and final staticbuild201pages PASS. FE report: `docs/TOEIC_MOCK_EXAMS_FE_IMPLEMENTATION.md`. No live browser complete200Q/media playback/network latency claim; no content import/restart to expose new APIs.

Logs/testXML are under backend/target/ and may disappear on Maven clean; authored content and this report persist. No performance/official-score/media-license guarantees are inferred from structural tests.

## Operator commands (run manually from backend)

Validate now; these do not start an app or access DB:

```powershell
.\exam.ps1 -Mode validate -Path content/exams/toeic-full-test-01/exam.draft.json
python tools/validate_exam_bundle.py content/exams/toeic-full-test-01/exam.draft.json
python -m unittest discover -s tools -p test_exam_content_tools.py -v
```

For audio, copy authoring-manifest.json and voices.required.json into a working directory. Supply a real project-sourceURL/rights assertion and explicit voice names for all required identities (locale must match; same chosen voice may serve multiple identities). No sample voice is a recommendation/selection. Install ffmpeg/ffprobe and optional edge-tts yourself if choosing this provider, verify its terms/voice availability, or use licensed local clips. No dependencies are installed automatically.

```powershell
python tools/prepare_exam_audio_script.py work/authoring.json --voices work/voices.selected.json --media-root work --output work/audio-script.json
python tools/generate_exam_audio.py work/audio-script.json --media-root work
# Only after voice/provider approval: explicit synthesis and measured report; not executed here
python tools/generate_exam_audio.py work/audio-script.json --media-root work --render --synthesize --allow-network --provider edge --output-root work/media --report work/audio-generated.json
```

The audio asset report still needs actual source/reviewer/rights and publicBaseUrl in the upload manifest. Create/select the10images; include only approved media assets with actualSHA256 in an upload-manifest.json (contract in exam-content-tools.md). File signatures are not a substitute for listening/viewing all media. R2 activation/credentials/public HTTPS CDN and optional boto3 must be supplied by operator. R2 settings: R2_ENDPOINT,R2_ACCESS_KEY_ID,R2_SECRET_ACCESS_KEY,R2_BUCKET (server environment only, never commit keys).

```powershell
# Dryrun only: computes immutable URLs, no network
python tools/upload_exam_media.py work/upload-manifest.json --media-root work/media --output work/media-map.dryrun.json
# Actual upload only when user approves provider/bucket and assets
python tools/upload_exam_media.py work/upload-manifest.json --media-root work/media --output work/media-map.uploaded.json --upload
python tools/build_toeic_exam.py --input content/exams/toeic-full-test-01/exam.draft.json --media-map work/media-map.uploaded.json --output work/exam.with-media.json
```

Binding/upload never changes mediaReviewed/published. After independent content/media review, set actual source/rights metadata, mediaReviewed=true and published=true in a new reviewed working copy; release validation checks structurally but does not publish. Probe only an explicit public CDN hostname (no redirects/private network), no broad arbitrary URLs. Review CORS/playback on intended browsers separately.

```powershell
python tools/validate_exam_bundle.py work/exam.reviewed.json --profile release --check-media --allow-host cdn.example.com --report work/release-validation.json
.\exam.ps1 -Mode validate -Path work/exam.reviewed.json
# Explicit DB write only after operator chooses to import; do not run automatically
.\exam.ps1 -Mode import -Path work/exam.reviewed.json -AllowPublish
```

Updating existing content needs expectedVersion from admin metadata; unchanged identical content stays unchanged. Old attempts retain immutable question snapshots and content-hashed media URLs. Import does not migrate schema or start services. New backend catalog fields require user-managed backend restart; frontend uses the existing user-run dev/build workflow. FullTest2–3, two MiniTests and seven PartDrills remain future content batches after pilot/media review, not completed by this milestone.

References checked for adapter command/API shape only, no provider calls: https://github.com/rany2/edge-tts ; https://developers.cloudflare.com/r2/examples/aws/boto3/ ; https://ffmpeg.org/ffmpeg-protocols.html#concat .
