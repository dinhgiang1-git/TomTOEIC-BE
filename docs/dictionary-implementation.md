# TomDict backend delivery — 2026-12-14

Contract: [dictionary-api.md](dictionary-api.md). FE owns dock/selection/shared entry card/anti-cheat routes and UI report. Backend public lookup/optional owner flags, structured translator with explicit default-off provider, scoped private cache, server AI quotas, atomic idempotent notebook-save + real FSRS enqueue are implemented. No changes to FE in this work.

## Data and lookup

- Sources: public book vocabulary only (EXISTS unit membership), plus licensed dictionary.entries. Private notebook-only words never enter search. User known/saved flags use only authenticated subject; saved-origin recognition covers TomDict receipts still linked to notebooks, not untraceable legacy copies.
- English normalization gives candidate forms, never blindly declares a suffix result a verified lemma. Exact/candidate index tier first; only on miss does prefix run. If exact spelling exists, no alternate lemma is declared. Vietnamese reverse uses escaped LIKE, min2 chars, pg_trgm GIN indexes. Public prefix expression index added. SQL output bounded8; lookup read transaction timeout2s. Metadata fetched after LIMIT and badge level+collection come from one deterministic real membership row.
- No lookup calls AI. No claim that context-free lookup understands polysemy, that every English inflection is covered, or that all words have IPA/examples/synonyms.

## Save and review

POST /dictionary/save locks owner, validates notebook ownership/public source, creates private copy or external entry, and enqueues the resulting private word ID in review_cards in the same transaction. Same UUID/same payload returns receipt; different payload409. New UUID for the same source+notebook reuses a still-linked prior copy and review identity. After removal, old UUID404 and does not silently undo user deletion. No known state, XP, reward, analytics correctness or FSRS scheduling outcome is fabricated. Existing notebook add/copy/edit behavior is unchanged; TomDict uses the dedicated save endpoint. External fields beyond notebook limits are rejected400, not truncated. No review backfill/identity replacement.

## Translation, cost and privacy

Dictionary tier only translates exact terms/meanings without context; no concatenated sentence pseudo-translation. Cache hit then optional provider; failures return200 source unavailable with bounded dictionary keywords and explicit reason, never a false translation. Input500/context500. Keyword fallback examines at most16 distinct tokens with500ms elapsed budget (in-flight lookup bounded by transaction timeout), stops at4.

Provider: dictionary-ai.enabled defaults false; provider/model/key require explicit operator selection. No key or provider/model was chosen or enabled here. OpenAI Responses structured JSON and Gemini generateContent adapters use untrusted-data system instructions, timeout12s/connect4s, output token caps, validated plain JSON/keyword fields, max64KiB streaming body, no raw private text/key/provider-body logs. Provider-generated word IDs/IPA are never trusted: keyword IDs/IPA are resolved from exact public lookup. Model outputs still need real-provider quality/latency acceptance later.

AI-only quotas are DB row-locked and survive JVM restart: guest5/min20/day, user15/min80/day, active paid entitlement can increase daily cap (max800); global60/min1000/day, max2 active calls per JVM. Day Asia/Ho_Chi_Minh. Dictionary/cache hits spend no AI quota, failed attempted calls do spend quota. Global row lock serializes new identity creation/reservations; expired quota days cleaned, no unbounded per-IP memory map. Fixed64 lock stripes use tryLock100ms/busy, no indefinite provider wait or unbounded single-flight map. Same-request overlap gives busy then cache, never duplicate simultaneous provider call within JVM. Multiple app instances share quota counters; a distributed same-request lock is not implemented (concurrent instances can each spend quota for a miss).

Authenticated cache scope=HMAC user, guest scope=signed HttpOnly cookie; different guests behind one IP never share cache. Cache key includes scope+exact text+direction+context+implementation version. Only result JSON is stored, not raw source/context; outputs may themselves be personal, so cache remains private. TTL7days/max100 results per scope, expired cleanup. Guest quota identity uses container remote address with existing native trusted-loopback proxy policy; no application X-Forwarded-For parsing. Guests behind the same unresolved tunnel/NAT may share quota; keep trusted proxy config narrow. Cookie credentialed requests use existing CORS exact-origin policy. Cache DB failure degrades to unavailable or preserves an already validated provider result; it does not fabricate success.

## Corpus preparation and licensing

Downloaded official public [raw Kaikki viwiktionary](https://kaikki.org/viwiktionary/rawdata.html), not commercial website media. [Official license notice](https://kaikki.org/viwiktionary/) states Wiktionary CC-BY-SA/GFDL. See [manifest](dictionary-source-manifest.json) for source URL, dates, attribution, checksum and adaptation policy. Keep source links/license notices for adapted corpus redistribution; each entry has a Wiktionary source page. Code licensing and dictionary data licensing are separate.

Raw gzip34,422,366 bytes, SHA256 `1f0abd21982660b5fc2eff5eb3fbacbed2d9fe8f476af794dbed0d927ffb8187`. Prepared110,314 entries/101,137 distinct headwords,540 with explicit US/UK IPA. Raw133,548 English records filtered from425,353 records; excluded19,432 no eligible complete Vietnamese gloss,596 headword/POS bounds,3,206 duplicate headword/POS. Complete gloss<=250, ASCII English headword<=120, genuine source text only. No invented/truncated meanings, phonetic guessing, examples, synonyms or downloaded audio. Gloss-language filter is conservative (source VI edition plus non-ASCII gloss), not human editorial review. First eligible sense per headword/POS means this is not an exhaustive sense inventory.

Prepared bundle19,978,661 bytes SHA256 `9b22160048bd98451005f8759d116f16057133b764c901703fbe12e762dd1192`. Actual CLI validation passed. Whole-bundle validation before atomic import; source/license/attribution/URL/checksum/caps/duplicates required; ULID identities survive re-import. H2 and PostgreSQL paths tested, PG batches500. Bundle imported ONLY into disposable test DB and removed with that DB. App DB has NOT received V30 or corpus. target artifacts are ignored and will be deleted by mvn clean; reproducible commands below plus versioned manifest are the durable handoff.

## Verification

20 TomDict Java cases (13 MockMvc/H2 +5 unit/provider +2 disposable PostgreSQL), plus15 vocabulary/notebook/FSRS regressions;2 Python converter cases. Final surefire reports/logs are in backend/target. Fixtures/mocks only, no live provider call. Tests cover public/private search, lemma/reverse escaping, owner flags, caps, quota guest/user minute/day, cache identity/context isolation and cookie signing, provider disabled/failure/refusal/malformed/oversize streaming, bounded keyword work, atomic/repeated save/private review identity/no known state, removed receipt, shared badge pair, V30 fresh/upgrade/trigram indexes, whole-bundle import rollback/stable IDs and real110k import. PG concurrency:20 guest reservations=>5 allowed;4 identical saves=>1 copy/card; blocked provider overlap=>busy within bound and later cache.

Latest raw benchmark and EXPLAIN: [dictionary-postgres-benchmark.json](dictionary-postgres-benchmark.json). Isolated PostgreSQL16,110314 prepared entries, single reused JDBC connection,10 samples per query; service method only, no HTTP/browser/network/hydration of the full live11k public corpus, no concurrency/load/owner-flag benchmark. The initial UNION OR query measured around85–107ms even with connection reuse; splitting exact/candidate from prefix and pushing indexed predicates into each source removed that bottleneck. Current results (ms):

| Query | Median | p90 (max of10) |
|---|---:|---:|
| postpone | 1.6935 | 7.0169 |
| postponed | 1.664 | 2.013 |
| companies | 1.8007 | 2.636 |
| hoãn | 3.8134 | 5.5945 |
| zzzxxyyunlikely | 1.7246 | 2.7897 |

Actual English exact/prefix EXPLAIN ANALYZE and reverse GIN evidence are in the benchmark artifact. These measured cases meet50ms in this isolated scope; not a promise of every request<20ms or public end-to-end latency.

## Operator steps (not executed on application DB)

1. Apply V30 through normal Flyway deployment when ready; pg_trgm creation requires appropriate DB permission and extension availability. Prior V29 is also pending if Studio has not been deployed. No schema-changing command was run on application DB in this task.
2. Reproduce source if target was cleaned (verify checksum; upstream URL is mutable, review new source manifest if it changes):

```powershell
cd D:\WorkSpace\TomTOEIC\backend
New-Item -ItemType Directory -Force target/dictionary-source
Invoke-WebRequest https://kaikki.org/viwiktionary/raw-wiktextract-data.jsonl.gz -OutFile target/dictionary-source/raw-wiktextract-data.jsonl.gz
Get-FileHash target/dictionary-source/raw-wiktextract-data.jsonl.gz -Algorithm SHA256
python tools/prepare_dictionary_corpus.py --input target/dictionary-source/raw-wiktextract-data.jsonl.gz --output target/dictionary-source/dictionary.prepared.json --report target/dictionary-source/prepare-report.json
.\dictionary.ps1 -Mode validate -Path target/dictionary-source/dictionary.prepared.json
# Explicit content import ONLY after operator applies V30:
.\dictionary.ps1 -Mode import -Path target/dictionary-source/dictionary.prepared.json
```

Converter refuses overwrite of input/output/report and duplicate paths. Import command writes content only when explicitly invoked; validate performs no DB connection. CLI never starts Spring Boot/migration/AI.

3. User manually restarts backend when ready using `.\mvnw.cmd spring-boot:run`, reloads FE and tests actual lookup/save/review with a chosen account. No app/Docker/tunnel start/restart, learner-data writes, commit/push, paid/live AI or userDB corpus import occurred here. Backend API is ready after migration; AI remains disabled pending operator selection, and real mobile/provider/HTTP acceptance belongs to later deployment smoke.

Provider API reference checked by PM: [OpenAI structured outputs](https://developers.openai.com/api/docs/guides/structured-outputs), [Gemini generateContent](https://aistudio.google.com/api-reference/generate-content).
