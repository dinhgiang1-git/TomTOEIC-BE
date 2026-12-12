# Book shelf progress API

## Vocabulary: authenticated aggregate

`GET /api/vocabulary/me/books/progress` requires JWT and returns `Cache-Control: no-store`. No query or body user ID; scope comes exclusively from the JWT subject. Missing/invalid JWT returns401. Response is a JSON array containing every current catalog book, including books with no units/words/state, ordered by collection code, book sort_order and ID.

```json
[{"bookId":"01EXAMPLE","bookSlug":"toeic-a1","wordCount":910,"knownCount":128,"flaggedCount":5,"topicCount":16,"completedTopicCount":2}]
```

All count fields are nonnegative integer counts. This example describes the shape, not seeded user data.

- `wordCount`: count current `(unit_id, word_id)` memberships in the book, matching `/collections` loaded wordCount and the sum of existing `/me/books/{slug}/progress` wordCount. It is not COUNT(DISTINCT word_id). A word present in two topics counts twice and has separate learning state in each topic.
- `knownCount` / `flaggedCount`: current memberships whose state for this user has that flag. Other users, personal notebook words, obsolete/nonmember states and source-declared-but-unloaded words do not contribute.
- `topicCount`: actual units, including empty units, matching catalog topicCount.
- `completedTopicCount`: only units with wordCount>0 and knownCount=wordCount. Empty units never count as completed.
- A new user receives knownCount=flaggedCount=completedTopicCount=0, not a fabricated completion. An empty book returns zero words and no completed topics.

One grouped SQL statement aggregates all books using a unit-progress CTE and a user-filtered LEFT JOIN. No per-book calls or new index/migration. Existing UNIQUE(user_id,unit_id,word_id) supports state lookup. Endpoint is read-only and awards no points.

FE signed-in shelf calls this aggregate once alongside public collections; guest MVP hides vocabulary rings. A failed request is unknown, not zero progress. Invalidate on confirmed vocabulary state/check events, pageshow, visible/focus; isolate requests/data by user and abort obsolete responses. Round sub-1% as `<1%`, cap unfinished labels at99%, and show complete only knownCount>=wordCount>0.

## Grammar: public current denominator metadata

Both `GET /api/grammar/books` and `GET /api/grammar/books/{slug}` now add:

```json
{"progressLessons":[{"id":"actual-lesson-ULID","patternCount":8}]}
```

The real response retains all existing Book fields. `progressLessons` is always an array in the new server, empty for an empty book. It includes every current lesson (also lessons with0 patterns), ordered by lesson position/ID. `patternCount` counts loaded patterns, not source_pattern_count. IDs match `/books/{slug}/lessons`. All lessons are loaded by one batch SQL statement across returned books; catalogue list uses2 SQL statements total (book query + metadata batch), not N+1.

Metadata contains no learner state. Grammar progress remains browser V2 for guests and signed-in users; no account synchronization or DB progress writes were added. FE passes this actual whitelist into computeBookProgress and its bounded per-lesson helper. Prefix-only summation is unsafe: it can include deleted lessons, wrong-book records and out-of-range pattern indices. If old server lacks metadata, hide progress rather than claiming0 or100.

## Verification and deployment

Backend H2 integration tests cover JWT/no-store, user isolation, zero books, source-vs-loaded counts, shared words scoped by unit/book, flags, empty-unit completion and consistency with per-unit progress. Grammar tests cover actual metadata IDs/counts/order, zero-pattern lessons, empty books and pattern removal. A disposable PostgreSQL test verifies the same membership behavior and uses JdbcClient SQL-call assertions (1 aggregate vocabulary statement;2 grammar list statements). It migrates only its newly created test DB and removes only that DB.

Verification completed: 38 backend cases PASS (VocabularyApi9 + GrammarApi8 + GrammarFolderParser9 + VocabularyCheckProgress11 + disposable PostgreSQL1), zero failures/errors/skips. The PostgreSQL test confirmed statement budgets using JdbcClient spies; no performance-in-milliseconds claim is made.

Read-only verification against the configured DB also passed: all4 grammar books have179 current lessons and957 patterns; each progressLessons length matches lessonCount and its summed patternCount matches the book denominator. B2 IDs/counts match all42 lesson DTOs. Export for FE offline verification: target/book-shelf-grammar-verification.json.

No application/service start or restart and no migration of the user database. User must restart the backend to expose the newly compiled endpoints/metadata; no live-new-endpoint smoke is claimed before that. FE verification is recorded in the implementation report.
