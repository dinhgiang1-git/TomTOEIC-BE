# Writing Coach — Full AI / Heuristic Grader API

All `/api/writing/**` routes require JWT auth; `/api/admin/writing/prompts/**` require `ADMIN`. `Cache-Control: no-store`. ULID IDs.
Migrations: `V16__writing_coach_foundation.sql`, `V24__writing_ai_grader_and_telemetry.sql` (adds `writing.jobs` result columns, expands `analytics.learning_events` and `leaderboard.awards` for `SPEAKING`/`WRITING`, and seeds 6 realistic TOEIC Writing prompts).

## Learner Endpoints

- `GET /api/writing` -> `{ items: PromptSummary[], gradingAvailable: true, aiAvailable: boolean }`
  - `PromptSummary = { id, slug, title, taskType: 'PHOTO_SENTENCE'|'EMAIL_REPLY'|'OPINION', timeLimitSeconds, minWords, maxWords, version }`
- `GET /api/writing/current?slug=` -> `{ attempt: WritingAttempt | null }` (latest own active `DRAFT` before deadline, single joined query)
- `GET /api/writing/history` -> `{ items: WritingAttempt[] }` (latest 30 own attempts with joined `job`, single SQL query — no N+1)
- `POST /api/writing/{slug}/attempts` `{ requestId: UUID }` -> `200 WritingAttempt` (idempotent on same UUID+slug; 409 on same UUID+other slug or another active draft on same prompt)
- `GET /api/writing/attempts/{id}` -> `WritingAttempt` (owner only, 404 otherwise)
- `PUT /api/writing/attempts/{id}` `{ expectedRevision, requestId: UUID, text: string <= 10000 }` -> `WritingAttempt` (full replacement, idempotent retry on last UUID+payload, 409 on stale revision or expired/submitted attempt)
- `POST /api/writing/attempts/{id}/submit` `{ expectedRevision, requestId: UUID, text: string <= 10000, locale: 'vi'|'en' }` -> `202 WritingAttempt`
  - Before deadline saves submitted text; after deadline ignores late text and grades previously saved draft.
  - Text must have `>= 1` non-whitespace character and length `<= 10000`.
  - Runs `WritingAiGrader` strictly **outside** DB transactions (respecting `GrammarAiBudget` when `app.grammar-ai.enabled=true`, falling back deterministically to the Vietnamese L1 heuristic rubric when AI is disabled, over budget, or unavailable).
  - Atomically persists `SUBMITTED` attempt, `COMPLETED` job with `overall_score`, `cefr_level`, `grading_mode`, `result_json`, `completed_at`, records `WRITING_SUBMIT` telemetry in `analytics.learning_events`, and awards `LearningRewards` (`WRITING`) when `overallScore >= 100`.
  - Exact retry returns stored `submit_receipt` idempotently; changed payload after submission returns `409 Conflict`.
- `GET /api/writing/jobs/{id}` -> `WritingJob` (owner only, 404 otherwise)

### Response Shapes

```ts
type WritingAttempt = {
  id: string;
  status: 'DRAFT' | 'EXPIRED' | 'SUBMITTED';
  revision: number;
  startedAt: string;
  expiresAt: string;
  serverNow: string;
  prompt: PromptSnapshot;
  text: string;
  job: WritingJob | null;
};

type PromptSnapshot = {
  id: string;
  slug: string;
  title: string;
  taskType: 'PHOTO_SENTENCE' | 'EMAIL_REPLY' | 'OPINION';
  instructions: string;
  imageUrl?: string | null;
  minWords: number;
  maxWords: number;
  timeLimitSeconds: number;
  rubric: { key: string; label: string; weight: number; description: string }[];
  version: number;
};

type WritingJob = {
  id: string;
  status: 'WAITING_PROVIDER' | 'PENDING' | 'GRADING' | 'COMPLETED' | 'FAILED';
  locale: 'vi' | 'en';
  gradingMode: 'ai' | 'heuristic' | null;
  overallScore: number | null;
  cefrLevel: 'A1' | 'A2' | 'B1' | 'B2' | 'C1' | null;
  createdAt: string;
  completedAt: string | null;
  result: WritingGradingResult | null;
  reason: string | null; // 'PROVIDER_NOT_CONFIGURED' for legacy WAITING_PROVIDER rows, null otherwise
};

type WritingGradingResult = {
  taskScore: number;         // 0..100
  grammarScore: number;      // 0..100
  vocabularyScore: number;   // 0..100
  organizationScore: number; // 0..100
  overallScore: number;      // 0..200 TOEIC Writing scale
  cefrLevel: 'A1' | 'A2' | 'B1' | 'B2' | 'C1';
  wordCount: number;
  wordCountStatus: 'UNDER' | 'IN_RANGE' | 'OVER';
  feedbackVi: string;
  strengthsVi: string[];
  improvementsVi: string[];
  improvedSample: string;
  gradingMode: 'ai' | 'heuristic';
  pointsAwarded: number;
};
```

## Admin CMS

- `GET /api/admin/writing/prompts?page=0&size=20` -> `{ items: AdminPrompt[], page: number, size: number, total: number }` (single query, `size` clamped to `1..100`, default `20`)
- `GET /api/admin/writing/prompts/{id}` -> `AdminPrompt`
- `POST /api/admin/writing/prompts` -> `201 AdminPrompt` (`409 Conflict` if `slug` already exists)
- `PUT /api/admin/writing/prompts/{id}` (`PromptDraft + expectedVersion`) -> `AdminPrompt` (`409` on stale version)
- `DELETE /api/admin/writing/prompts/{id}` -> `204` soft archive (preserves learner snapshots/history)
- `POST /api/admin/writing/prompts/import` (`PromptDraft + optional expectedVersion`) -> `{ outcome: 'inserted'|'updated'|'unchanged', prompt: AdminPrompt }`
- `PromptDraft` supports optional `sampleAnswer` (up to 5000 chars; kept out of learner `PromptSnapshot` before submit and used as reference model answer during grading).
