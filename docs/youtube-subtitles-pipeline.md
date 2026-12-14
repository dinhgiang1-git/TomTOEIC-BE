# YouTube subtitle pipeline — implementation and current pilot status

## Status (2026-12-14)

Software pipeline and backend/FE integration are ready for reviewed local caption files. **Four pilot videos are not imported with subtitles; full20 is not complete.** No application/Docker was started or restarted, no migration/import or learner writes were performed on the application database, no model/provider was called, and no media was downloaded/uploaded. Tests used isolated H2 and one disposable PostgreSQL database.

User decisions: US IPA throughout; replace the two no-caption workplace videos with official manual-caption videos; pilot4 before expansion. US IPA is the learning pronunciation target, not a claim that BBC speakers use US accents. No automatic UK-to-US relabeling or phoneme/morphology generation.

Source evidence and exact counts: [youtube-subtitles-source-audit.json](youtube-subtitles-source-audit.json). FE implementation: `docs/YOUTUBE_SHADOWING_SUBTITLES_FE_IMPLEMENTATION.md` at repository root.

## Actual source findings / remaining content blocker

Public watch metadata confirmed manual English tracks on all4 pilot IDs: m2UD0-IC7iY, bq6GBbh3uhU, YAsDeXcYyTg, TjPFZaMe2yw. TED also lists a manual Vietnamese track. Metadata proves track availability, not timing/content alignment or redistribution permission. The exact official track URLs returnedHTTP200 with **zero bytes** for all4; no alternate-client/cookie/attestation, 403 workaround or security bypass was used.

FE public-browser export obtained text for m2UD0-IC7iY:179 timestamped lines, integer-second STARTS only, no ends or fractional precision. That export is not VTT and is never converted to guessed intervals. No timed cue/timingVerified/reviewer was fabricated. FE's page-assets export did not support the caption resource kind. Approved local VTT/SRT/timedXML with actual starts/ends, full reviewedVI mappings and observed playback review remain needed. Existing embed licenses do not establish separate caption redistribution rights; source/translation approvals remain an operator responsibility. No complete copyrighted transcript is added to public resources by this work.

Two replacement sources were independently checked on official BBC Learning English channel UCHaHD477h-FeBbVh9Sh7syA:

- O6h8qq5rBi0 — Talking about the office,317seconds, en-GB manual track.
- TL61VKkme14 — Talking about meetings,351seconds, en-GB manual track.

The resource manifest now targets20 active videos. Four topic batch files contain22 rows:20 active plus KN2jyw6D1ak/QWBwCoecvkM retirement stubs. Actual captions are still empty/unverified. The remaining inventory's claimed16manual/2auto/2none was not re-certified en masse; do not claim20 verified timed lessons from this metadata. The two existing auto-caption videos still require source/quality review.

## Files / contracts

No new HTTP endpoint or response DTO is required. Default video detail remains text-free; only explicit transcript/reveal/check paths expose references. No evidence/raw captions enter detail/catalog. Dictation never needs prefetch of full transcript. FE narrow read-only review confirms its shared display state, optionalIPA strings and shadow-only transcript fetch match the existing contract; no API mismatch found. Request contentVersion/revision/reward/idempotence behavior remains as before.

- `tools/build_video_subtitles.py`: local VTT/SRT/timedXML parser, entities/tags/standalone sound-marker sanitation, optional explicit speaker labels, merge by punctuation/gap/bounds. Only real fragment boundaries can be used for splits; long indivisible fragments are reported, not interpolated. Minor overlaps≤200ms require explicit clamp flag and retain adjustment evidence; larger overlap fails. Never deduplicates repeated speech by guessing. Stable hashed keys bind resulting source anchors/text/timing. Raw sourceSHA256 and cueDigest bind review/translation mappings.
- Candidate output defaults timingVerified=false, no fake reviewer. VI mapping must cover every exact cue key and be hash-bound to source/cues with explicit reviewer/date; temporal VI-caption overlap yields review suggestions only. --review-manifest separately opts into real recorded timing approval. Candidate without approval intentionally fails Java import. No translation provider or context-free machine translation is called.
- `tools/build_listening_lexicon.py`: accent-specific three-tier merge, optional official IPA-dictTSV and MIT license. Generic coalesced IPA is not borrowed as US. Default ambiguous-policy omit; explicit variants policy displays ALL attested same-tier US alternatives using ` · ` (bounded100chars), not a selected heard pronunciation. Knownheteronyms read/live/lead/record/present remain suppressed pending context. Source/license/checksum and completeMITnotice retained. Unknown inflections/contractions stay unknown unless attested.
- `tools/enrich_listening_ipa.py`: exact lookup, source token parity, enclosing punctuation lookup normalization without changing words.text, no invented word timing. Changed token inventory drops all old word timestamps. Per-video coverage/unknown/ambiguity/VI counts; empty video coverage=null. Existing regional export now includes ipaUs/ipaUk separately (legacygeneric retained for older tooling).
- `tools/validate_video_subtitles.py`: release-readiness audit for cues, reviewed timing assertion, bounded duration, exact words, fullVI and minimumIPA95 by default. A structural pass is not actual editorial/rights/timing review; canonical Java validation is still mandatory.
- `VideoBundleFiles`, `VideoImportTool`, `video-import.ps1`: standalone default validate; explicit import reads1..100 bounded JSON arrays (≤10MB/file,≤50MB/batch,≤500videos), rejects aliases/duplicates/malformed/empty inputs, validates all before mutation. One transaction for the whole batch. Never starts Spring/Flyway, never replaces/deletes catalog. Existing ApplicationRunner accepts same bounded file/directory reader for compatibility, but was not run.

## Safe replacement / migration

V31__listening_catalog_retirement.sql adds catalog_active(defaulttrue) and an index. **Prepared only, not applied to userDB.** Existing data stays visible until explicitly retired. catalogActive=false on an EXISTING video changes only shelf visibility: preserves actual metadata/cues/source snapshots/contentVersion, flags/rewards and checkpoints even if the supplied retirement stub has empty stale cues. Existing direct lesson/progress access remains valid. Thus merely hiding a card does not fake contentChanged. New YouTube IDs receive new entities; never swap another video under an old ID. Real cue/word content updates still change contentVersion while stable cue keys preserve cue/reward identity.

Use the topic bundles directory, not just the20-entry active metadata manifest, when applying replacement to a DB that already contains the old2 entries; retirement stubs are needed to hide them. Unrelated existing videos are retained, so a DB with other legacy entries may have more than20 visible videos until separately curated. Never use replaceCatalog=true to achieve retirement because it deletes history. New standalone tool hardcodes false.

## Real IPA preparation evidence

Read-only export:11,309public vocabulary rows,11,309audio examples/172eligible lesson groups. Current regional fields are null on these imported vocabulary rows, so zeroUS entries were invented from genericIPA. Prepared Kaikki corpus110,314entries contributes only3 explicitly taggedUS IPA rows; its much larger word count is not IPA coverage.

Additional public source: open-dict-data/ipa-dict General American en_US.txt, MIT license,3,180,267bytes, SHA2562af6f154a5c363275f052d1f85acedef38ed185ca9745aa4314be77f6b70de67. MITnotice SHA2562c6a7e4c71f834a8fc0114fa4f65ca85e80bc4b4dc7ed08746963a09a7b0d177. Upstream describes manual and semi-automatic compilation; it is attested dictionary data, not a guarantee of exact speaker pronunciation.

Strict omit build:116,656entries;8,343ambiguous terms+5knownheteronyms suppressed. Explicit variants build:124,999entries =116,656single +8,343with all attested alternatives, still suppress5knownheteronyms. No UK aliases, suffix generation or guessed function-word defaults.

On m2 public UI TEXT ONLY:1,732/1,740tokens have US lexicon IPA =**99.540%** after quote normalization; transcript179lines. Includes source-attested weak/strong alternatives. Not timing/audio-context verification;0usable timed cues, other3pilot coverage not measured. Initial strict omit result55.575% is retained in target reports for comparison. Do not report99.54% as four-video timed-corpus coverage or assume other videos meet95–97%.

Large reproducible artifacts reside under target/video-subtitles and will be removed by Maven clean. Source/notice/count summary here and source-audit.json persist; no51MBlexicon committed to resources/userDB.

## Verification

- H2/MockMvc30tests PASS: ListeningApiIntegrationTest9, VideoApiIntegrationTest11, VideoBundleFilesTest4, ListeningWordsTest4, DictationDiffTest2. Includes anti-leak transcript/reveal/version/flags/auth/rewards and retirement stub preserving active cue identity/checkpoint/version; actual4-file batch22rows/20active validated offline; duplicate identities and unreviewed candidate cues rejected.
- PostgreSQL1/1 PASS on disposable generated DB only: migrationV31, constraints, no content identity/version change on retirement, JSON/word flags/audio preparation. UserDB not migrated.
- Python53/53 PASS: subtitle parser23, US lexicon20, enricher5, readiness5. XMLentity/overlap/speaker/fragment/sentence/quote/translation/hash/timing/no-overwrite/license/alternative/heteronym bounds covered; no provider/network in tests.
- Standalone batch validate exits0:22rows/20active, replacedCatalog=false. No import executed. FE reports323/323frontend tests, TypeScript and final staticbuild201pages PASS. Browser/live timing/content smoke remains pending; backend process was not restarted.

## Operator workflow (backend working directory)

Reproduce IPA inputs manually if target is cleaned; raw source URLs and checksums are in the audit. Export is READONLY, import flags are not used:

```powershell
.\listening-studio.ps1 -Mode export -Path target/video-subtitles/fresh-export
# Download public en_US.txt and LICENSE from open-dict-data/ipa-dict; verify SHA256 above
python tools/build_listening_lexicon.py --vocabulary target/video-subtitles/fresh-export/lexicon.json --dictionary target/dictionary-source/dictionary.prepared.json --ipa-dict target/video-subtitles/ipa-dict/en_US.txt --ipa-dict-license target/video-subtitles/ipa-dict/LICENSE --ipa-dict-source-url https://raw.githubusercontent.com/open-dict-data/ipa-dict/master/data/en_US.txt --accent us --ambiguous-policy variants --output work/lexicon-us.json --report work/lexicon-us-report.json
```

Default omit is available when variants are undesirable; compare coverage honestly. New paths required, never overwrite source files. No model/TTS needed for IPA. For supplied approved timed caption files:

```powershell
python tools/build_video_subtitles.py --bundle src/main/resources/listening/curated-videos.json --youtube-id m2UD0-IC7iY --captions work/source.vtt --source-url https://publisher.example/approved-captions --output work/candidate.json --report work/candidate-report.json
# Editorial work: exact-key VI map + timing review manifest bind sourceSha256/cueDigest from report.
# Re-run to NEW paths with --vi-map work/vi-reviewed.json --review-manifest work/timing-reviewed.json
python tools/enrich_listening_ipa.py --input work/reviewed.json --lexicon work/lexicon-us.json --output work/enriched.json --report work/ipa-report.json
python tools/validate_video_subtitles.py work/enriched.json --min-ipa 95 --report work/readiness.json
.\video-import.ps1 -Mode validate -Path work/enriched.json
```

VI/timing review schemas are in build_video_subtitles.py docstring. Do not mark AI/selfreview as human approval. No fraction/end inference from UI text. MissingVI/lowIPA must be resolved/reviewed before acceptance. Partial candidate packs are kept outside import directory.

Only AFTER real source/review, migration scheduling and user decision to apply content, replace corresponding topic metadata rows with reviewed packs and run explicit batch import:

```powershell
# Explicit DB content write; NOT executed in this task. V31/schema must already exist.
.\video-import.ps1 -Mode import -Path work/reviewed-topic-bundles
```

The tool never applies migrations or restarts app. Existing row locks/CAS/version semantics remain. User-controlled backend restart/migration and actual browser seek/autopause/Dictation/IPA/VI review are still needed for deployment. No full20 completion is claimed.

Source references: https://github.com/open-dict-data/ipa-dict ; https://raw.githubusercontent.com/open-dict-data/ipa-dict/master/LICENSE ; official watch URLs in source-audit.json; TED policy https://www.ted.com/about/our-organization/our-policies-terms/ted-talks-usage-policy .
