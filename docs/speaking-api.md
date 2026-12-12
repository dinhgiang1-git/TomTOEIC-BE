# AI TOEIC Speaking Coach API (Phase 2)

Backend endpoints for official TOEIC Speaking practice (`READ_ALOUD`, `DESCRIBE_PICTURE`, `RESPOND_QUESTIONS`, `EXPRESS_OPINION`) with Vietnamese L1-aware coaching feedback, OpenAI/Gemini AI grading (using `app.grammar-ai.*` config + `GrammarAiBudget`), and deterministic heuristic fallback when AI is disabled or unavailable.

All responses set `Cache-Control: no-store`. IDs are ULIDs. Migration: `V18__speaking_coach.sql`.

## Auth Rules

- Public (`permitAll`):
  - `GET /api/speaking/prompts`
  - `GET /api/speaking/prompts/{slug}`
- Authenticated (JWT required, `401` if guest):
  - `POST /api/speaking/prompts/{slug}/attempts`
  - `GET /api/speaking/attempts/me`

## Endpoints

### 1. List Published Prompts

`GET /api/speaking/prompts`  
Optional query param: `taskType` (`READ_ALOUD` | `DESCRIBE_PICTURE` | `RESPOND_QUESTIONS` | `EXPRESS_OPINION`). Returns `400` on unknown `taskType`.

Response `200 OK`:
```json
{
  "aiAvailable": false,
  "items": [
    {
      "id": "01JSPC00000000000000000001",
      "slug": "read-aloud-flight-boarding",
      "taskType": "READ_ALOUD",
      "title": "Airport Gate Boarding Announcement",
      "titleVi": "Thông báo lên máy bay tại cổng khởi hành",
      "promptText": "Good afternoon, passengers on Flight 408 to Singapore...",
      "promptTextVi": "Đọc to đoạn thông báo tại sân bay...",
      "prepSeconds": 45,
      "speakSeconds": 45,
      "difficulty": "BEGINNER",
      "keyVocabulary": ["passengers", "boarding", "inspection", "priority", "cabin", "overhead", "aisles"],
      "tipVi": "Chú ý bật rõ âm cuối -s/-z..."
    }
  ]
}
```
Note: `imageUrl` is omitted when `null` (Jackson `non_null`), present as HTTPS string on `DESCRIBE_PICTURE` prompts.

### 2. Get Prompt Detail

`GET /api/speaking/prompts/{slug}`

Response `200 OK` (or `404 Not Found` if slug does not exist):
```json
{
  "id": "01JSPC00000000000000000003",
  "slug": "describe-picture-team-meeting",
  "taskType": "DESCRIBE_PICTURE",
  "title": "Office Team Strategy Meeting",
  "titleVi": "Mô tả bức ảnh cuộc họp nhóm văn phòng",
  "promptText": "Describe the picture in as much detail as you can...",
  "promptTextVi": "Mô tả chi tiết bức ảnh cuộc họp nhóm tại văn phòng...",
  "sampleAnswer": "This photograph shows a small business team...",
  "keyVocabulary": ["foreground", "colleagues", "conference", "pointing", "attentively", "background", "collaborative", "atmosphere"],
  "prepSeconds": 45,
  "speakSeconds": 30,
  "tipVi": "Dùng cấu trúc 4 bước chuẩn TOEIC...",
  "imageUrl": "https://images.unsplash.com/photo-1552664730-d307ca884978?auto=format&fit=crop&w=1200&q=80",
  "difficulty": "INTERMEDIATE",
  "aiAvailable": false
}
```

### 3. Submit Speaking Attempt

`POST /api/speaking/prompts/{slug}/attempts` (JWT required)

Request body:
```json
{
  "transcript": "Good afternoon, passengers on Flight 408 to Singapore...",
  "durationSeconds": 36
}
```
Validation:
- `transcript`: required, non-blank, 1–6000 chars, at least 1 word token (`400` otherwise).
- `durationSeconds`: required integer `1..300` (`400` otherwise).
- Unknown `slug`: `404`.

Response `201 Created`:
```json
{
  "id": "01JSPC...",
  "promptId": "01JSPC00000000000000000001",
  "promptSlug": "read-aloud-flight-boarding",
  "promptTitle": "Airport Gate Boarding Announcement",
  "promptTitleVi": "Thông báo lên máy bay tại cổng khởi hành",
  "taskType": "READ_ALOUD",
  "transcript": "Good afternoon, passengers on Flight 408 to Singapore...",
  "durationSeconds": 36,
  "wordsPerMinute": 115,
  "pronunciationScore": 91,
  "grammarScore": 95,
  "vocabularyScore": 96,
  "coherenceScore": 94,
  "overallScore": 185,
  "cefrLevel": "C1",
  "feedbackVi": "Bài nói đạt mức khá tốt (185/200 TOEIC Speaking, tương đương C1)...",
  "strengthsVi": ["..."],
  "improvementsVi": ["..."],
  "improvedSample": "Good afternoon, passengers on Flight 408 to Singapore...",
  "gradingMode": "heuristic",
  "createdAt": "2026-12-09T11:30:00Z"
}
```

Scoring & CEFR scale:
- Sub-scores: `0..100` (`pronunciationScore`, `grammarScore`, `vocabularyScore`, `coherenceScore`).
- `overallScore`: `0..200` TOEIC Speaking scale.
- `cefrLevel`: `C1` (`>=180`), `B2` (`160–179`), `B1` (`120–159`), `A2` (`90–119`), `A1` (`<90`).
- `gradingMode`: `"ai"` when OpenAI/Gemini is enabled, within `GrammarAiBudget`, and returns valid schema; otherwise `"heuristic"`.

### 4. My Attempt History

`GET /api/speaking/attempts/me` (JWT required)  
Optional query params:
- `slug`: filter attempts by prompt slug
- `limit`: integer `1..50` (default `20`)

Response `200 OK`:
```json
{
  "items": [ /* AttemptResponse[] ordered newest first */ ],
  "summary": {
    "totalAttempts": 4,
    "averageOverallScore": 155,
    "bestOverallScore": 185
  }
}
```
