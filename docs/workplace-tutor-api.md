# Phase 2.5 Exam AI Error Tutor & Phase 4 TomWork Workplace Roleplay API

Migration: `V22__tomwork_workplace_and_tutor.sql` (`workplace` schema).  
All responses set `Cache-Control: no-store`. IDs are ULIDs. Jackson omits `null` fields (`non_null`).

## Auth Rules

- Public (`permitAll`):
  - `GET /api/workplace/scenarios`
- Authenticated (JWT required, `401` for guests):
  - `POST /api/exams/attempts/{attemptId}/questions/{questionId}/explain`
  - `POST /api/workplace/sessions`
  - `POST /api/workplace/sessions/{sessionId}/respond`
  - `GET /api/workplace/sessions/me`
  - `GET /api/workplace/sessions/{sessionId}`

---

## 1. Exam AI Error Tutor

### `POST /api/exams/attempts/{attemptId}/questions/{questionId}/explain`

Explains a specific question from a caller's **submitted** mock exam attempt with Vietnamese L1 trap analysis, correct answer reasoning, grammar tip, and memory hook.

- Ownership & status guards:
  - `404` if `attemptId` or `questionId` not found in attempt.
  - `403` if attempt belongs to another user.
  - `400` if attempt status is not `SUBMITTED`.
- Caching:
  - First call generates explanation via OpenAI/Gemini (enforcing `GrammarAiBudget` outside DB tx) or deterministic Vietnamese L1 fallback (`mode: "heuristic"`), then caches in `workplace.exam_explanations`.
  - Repeat calls return cached row immediately with `cached: true` without consuming AI budget.

Response `200 OK`:
```json
{
  "id": "01...",
  "attemptId": "01...",
  "questionId": "01...",
  "questionNumber": 101,
  "part": 5,
  "skillTag": "word_form",
  "selectedKey": "B",
  "correctKey": "A",
  "isCorrect": false,
  "trapAnalysisVi": "Bạn chọn B (\"efficiently\"), nhưng đây là phương án nhiễu...",
  "correctReasonVi": "Đáp án đúng là A (\"efficient\")...",
  "grammarTipVi": "Mẹo Word Form (Part 5)...",
  "memoryHookVi": "Công thức 5 giây...",
  "mode": "heuristic",
  "cached": false,
  "createdAt": "2026-12-09T12:00:00Z"
}
```
Note: `selectedKey` is omitted when the question was left unanswered.

---

## 2. TomWork Workplace Roleplay

### `GET /api/workplace/scenarios` (public)
Optional query param: `industry` (`IT` | `FINANCE` | `MARKETING` | `LOGISTICS` | `INTERVIEW` | `MEETING`). Returns `400` on invalid value.

Response `200 OK`:
```json
{
  "aiAvailable": false,
  "items": [
    {
      "id": "01JWRK00000000000000000001",
      "slug": "it-production-outage-update",
      "industry": "IT",
      "difficulty": "B2",
      "title": "Production Latency Spike & Rollback Briefing",
      "titleVi": "Báo cáo sự cố chậm hệ thống và phương án rollback",
      "roleUser": "Senior Backend Engineer",
      "rolePartner": "VP of Engineering",
      "situationVi": "...",
      "openingMessageEn": "Hi, I just saw the alert on our checkout API latency spiking above two seconds...",
      "keyPhrases": ["root cause", "rollback", "mitigation", "estimated recovery", "impacted users", "post-mortem"],
      "goalVi": "..."
    }
  ]
}
```

### `POST /api/workplace/sessions` (JWT)
Request body: `{ "scenarioSlug": "it-production-outage-update" }`  
Response `201 Created`: `SessionDetailResponse` (with `status: "ACTIVE"`, `turnCount: 0`, `maxTurns: 4`, `avgScore: 0`, and `turns: [openingPartnerTurn]`).

### `POST /api/workplace/sessions/{sessionId}/respond` (JWT, owner-only)
Request body:
```json
{
  "message": "Roughly 15% of requests are impacted. I recommend an immediate rollback within 10 minutes.",
  "finish": false
}
```
- `message`: required, non-blank, 1..2500 chars (`400` otherwise).
- `finish`: optional boolean; when `true`, wraps up and marks session `COMPLETED` on this turn. Sessions also auto-complete after 4 user turns (`maxTurns = 4`).
- Returns `403` if session belongs to another user, `404` if missing, `409` if already `COMPLETED`.

Response `200 OK`:
```json
{
  "session": {
    "id": "01...",
    "scenario": { /* ScenarioView */ },
    "status": "ACTIVE",
    "turnCount": 1,
    "maxTurns": 4,
    "avgScore": 84,
    "turns": [ /* ordered TurnView[] */ ],
    "createdAt": "2026-12-09T12:00:00Z",
    "updatedAt": "2026-12-09T12:00:10Z"
  },
  "userTurn": {
    "id": "01...",
    "turnIndex": 1,
    "speaker": "USER",
    "messageEn": "...",
    "clarityScore": 85,
    "toneScore": 86,
    "vocabScore": 80,
    "overallScore": 84,
    "feedbackVi": "...",
    "betterVersionEn": "...",
    "gradingMode": "heuristic",
    "createdAt": "2026-12-09T12:00:09Z"
  },
  "partnerTurn": {
    "id": "01...",
    "turnIndex": 2,
    "speaker": "PARTNER",
    "messageEn": "...",
    "createdAt": "2026-12-09T12:00:10Z"
  }
}
```

### `GET /api/workplace/sessions/me` (JWT)
Optional query param: `limit` (`1..50`, default `20`).  
Response `200 OK`: `{ "items": [ SessionSummaryView ] }`

### `GET /api/workplace/sessions/{sessionId}` (JWT, owner-only)
Response `200 OK`: `SessionDetailResponse` (`403` for other users, `404` if missing).
