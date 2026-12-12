# API từ vựng

Base path: `/api/vocabulary`. API dùng dữ liệu PostgreSQL thật. Luồng catalog/sách/chủ đề và học từ vựng FE đã gọi các endpoint tổng quát; nội dung sách mới được đọc từ DB.

## Đối chiếu với FE

| Thành phần FE | API |
| --- | --- |
| `vocabulary-shelf`, `study-book-grid` | `GET /collections` trả bộ TOEIC/IELTS và sách |
| Trang `/tu-vung/[level]`, `book-topic-grid` | `GET /books/{book}/units` |
| `topic-study`, `topic-flashcard`, `vocabulary-practice` | `GET /books/{book}/units/{unit}/words` |
| Chi tiết một từ | `GET /words/{wordId}` |
| Nút đã thuộc/chưa thuộc, ngôi sao ôn tập | API `/me/.../state` |
| `book-topic-progress` | `GET /me/books/{book}/progress` |
| `vocabulary-notebook`, thư mục và thẻ từ riêng | CRUD `/me/notebooks` và `/me/notebooks/{id}/words` |

`book` và `unit` trên API đọc catalog là slug, ví dụ `toeic-a1`, `people-relationships`. Không dùng slug demo `people` của FE để gọi chủ đề thật. ID sách, unit, từ và sổ tay là ULID. Cần giữ ID từ API, không nhận dạng từ bằng term vì từ trùng tên có thể thuộc nhiều sách/chủ đề.

## API đọc công khai

### TOEIC C1

Đã nhập 19 chủ đề/1.346 từ, 1.285 nghĩa bổ sung và 5.384audio. FE dùng route /tu-vung/c1-c2/ ánh xạ sang API slug toeic-c1, giữ đúng levelC1 của nguồn. Đã đối chiếu toàn bộ dữ liệu qua DB/API đang chạy sẵn. Chi tiết: [toeic-c1-import.md](toeic-c1-import.md).

### TOEIC B2

Đã nhập 17 chủ đề/1.301 từ, 1.380 nghĩa bổ sung và 5.204 audio. FE /tu-vung/b2/ dùng slug toeic-b2 cùng unit query thực. Đã so toàn bộ dữ liệu qua DB và API đang chạy sẵn, phân trang/tìm kiếm đạt. Chi tiết: [toeic-b2-import.md](toeic-b2-import.md).

### TOEIC B1

Đã nhập17 chủ đề/909 từ,1056 nghĩa bổ sung và3636audio. FE /tu-vung/b1/ dùng slug toeic-b1 và query unit thực. Đã đối chiếu909 từ qua DB/API đang chạy sẵn, phân trang và tìm kiếm. Chi tiết: [toeic-b1-import.md](toeic-b1-import.md).

### TOEIC A2

Đã nhập đủ17 chủ đề/949 từ,55 nghĩa bổ sung và3796audio. FE /tu-vung/a2/ dùng slug toeic-a2 và ?unit=<actualSlug>; không cần endpoint/seed FE riêng. Đã đối chiếu toàn bộ949 từ qua API đang chạy sẵn, phân trang/tìm kiếm và adapter FE. Chi tiết: [toeic-a2-import.md](toeic-a2-import.md).

### IELTS C1

Đã nhập 19 chủ đề/1.483 từ, 1.332 nghĩa bổ sung và 5.932 audio. FE /tu-vung/ielts-c1-c2/ ánh xạ sang API slug ielts-c1, giữ đúng dữ liệu C1 và riêng với TOEIC C1. Đã đối chiếu toàn bộ dữ liệu qua DB/API đang chạy sẵn. Chi tiết: [ielts-c1-import.md](ielts-c1-import.md).

### IELTS B2

Đã nhập 17 chủ đề/1.562 từ, 1.392 nghĩa bổ sung và 6.248 audio. FE /tu-vung/ielts-b2/ dùng API slug ielts-b2, giữ riêng với TOEIC B2. Đã đối chiếu toàn bộ dữ liệu qua DB/API đang chạy sẵn. Chi tiết: [ielts-b2-import.md](ielts-b2-import.md).

### IELTS B1

Đã nhập 17 chủ đề/979 từ, 1.026 nghĩa bổ sung và 3.916 audio. FE /tu-vung/ielts-b1/ dùng API slug ielts-b1, giữ riêng với TOEIC B1. Đã đối chiếu toàn bộ dữ liệu qua DB/API đang chạy sẵn. Chi tiết: [ielts-b1-import.md](ielts-b1-import.md).

### IELTS A2

Đã nhập17 chủ đề/960 từ,1.126 nghĩa bổ sung và3.840audio. FE /tu-vung/ielts-a2/ dùng API slug ielts-a2; giữ riêng với TOEIC A2. Đã đối chiếu toàn bộ dữ liệu qua DB/API đang chạy sẵn. Chi tiết: [ielts-a2-import.md](ielts-a2-import.md).

### IELTS A1

IELTS A1 đã nhập từ `D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng IELTS/A1.json`: 16 chủ đề, 910 từ, 1.139 nghĩa bổ sung, 3.640 audio. SHA-256 file nguồn khớp snapshot trong DB: `2afa9ddbff90e2e6fbcf0c863301a5e9a77fa93edc5be3cab654c17a7af7a789`.

```http
GET /api/vocabulary/books/ielts-a1
GET /api/vocabulary/books/ielts-a1/units
GET /api/vocabulary/books/ielts-a1/units/people-relationships
GET /api/vocabulary/books/ielts-a1/units/people-relationships/words?page=0&size=200
```

Đã gọi API trên PostgreSQL thật cho toàn bộ 16 chủ đề và đối chiếu đủ 910 từ: term, nghĩa, từ loại, phiên âm, ví dụ, bản dịch, URL ảnh, các nghĩa phụ và bốn URL audio/từ đều khớp file nguồn. Các endpoint đọc này không yêu cầu JWT; endpoint tiến độ cá nhân dùng JWT như phần dưới. Luồng FE dùng cùng API tổng quát.

### Các endpoint dùng chung

| Method | Path | Kết quả |
| --- | --- | --- |
| GET | `/collections` | Mảng `{id,code,title,books: Book[]}` |
| GET | `/books/{book}` | Một Book |
| GET | `/books/{book}/units` | Mảng Unit theo thứ tự nguồn |
| GET | `/books/{book}/units/{unit}` | Một Unit thuộc đúng sách |
| GET | `/books/{book}/units/{unit}/words?page=0&size=50&q=` | Trang từ; tìm theo term/nghĩa |
| GET | `/words/{wordId}` | Một Word thuộc sách; không đọc được từ chỉ có trong sổ tay riêng |

Book: `{id,slug,title,level,collection,coverUrl,premium,topicCount,wordCount,sourceTopicCount,sourceWordCount}`. `topicCount`, `wordCount` là số hàng thực tế. Số đếm `source*` là metadata nguồn công bố; ví dụ sách A2 có sourceWordCount nhưng wordCount bằng 0 khi chưa nhập từ. `premium` là thông tin catalog, chưa có cơ chế thanh toán hoặc giới hạn truy cập nội dung theo gói.

Unit: `{id,bookId,slug,title,coverUrl,position,wordCount,sourceWordCount}`. Unit chưa có nội dung trả danh sách từ rỗng, không trả từ mẫu của sách khác.

Các response phân trang dùng `{items,page,size,total}`. Page bắt đầu từ 0; size mặc định 50, tối đa 200; q tối đa 120 ký tự. Ký tự `%` và `_` trong q được tìm như chữ thông thường. Để lấy đủ một unit cho sáu chế độ học, có thể gọi `size=200` (unit A1 lớn nhất 131 từ), hoặc lặp trang đến khi đủ total. Không có endpoint riêng cho từng chế độ; FE hiện có thuật toán luyện tập cục bộ.

Word:

```json
{
  "id": "ULID_CUA_TU",
  "term": "friend",
  "part": "n.",
  "ipa": "/frend/",
  "meaning": "bạn bè",
  "example": "She is my friend.",
  "translation": "Cô ấy là bạn của tôi.",
  "imageUrl": "https://example.com/friend.webp",
  "additionalMeanings": [{"id":"ULID_NGHIA","part":"n.","meaning":"người bạn"}],
  "audio": [{"id":"ULID_AUDIO","kind":"WORD","locale":"und","gender":"FEMALE","url":"https://example.com/friend.mp3"}]
}
```

Các trường null có thể được bỏ khỏi JSON theo cấu hình Jackson. Các mảng audio/additionalMeanings luôn có, có thể rỗng. Audio kind `WORD`/`EXAMPLE`; gender `UNKNOWN`/`MALE`/`FEMALE`; locale `und` khi nguồn không xác định Anh/Mỹ. Không đoán `UNKNOWN` thành giọng nam. API không trả waveform trong danh sách để tránh payload lớn. Lấy nghĩa/audio bằng hai truy vấn theo lô cho cả trang, không truy vấn từng từ riêng lẻ.

Ảnh và audio hiện lấy URL trong DB, chưa tự phục vụ các file tool đã tải trong `backend/storage`. Không thay URL nguồn bằng đường dẫn ổ đĩa trong API này.

## API trạng thái học — bắt buộc JWT

Gửi `Authorization: Bearer <accessToken>`. User luôn lấy từ subject JWT, không nhận userId từ client.

| Method | Path | Kết quả |
| --- | --- | --- |
| GET | `/me/books/{book}/progress` | Mảng `{unitId,wordCount,knownCount,flaggedCount}` |
| GET | `/me/units/{unitId}/states` | Mảng `{unitId,wordId,known,flagged,updatedAt}` của user hiện tại |
| PUT | `/me/units/{unitId}/words/{wordId}/state` | Lưu và trả một trạng thái |

Payload PUT phải có cả hai boolean:

```json
{"known":true,"flagged":false}
```

Không có trạng thái nghĩa là known=false, flagged=false. Trạng thái tách theo user + unit + word. Không thể lưu word vào unit không chứa từ đó. Gửi lặp cùng giá trị không tạo thêm hàng; updatedAt do server đặt. PUT thay cả hai giá trị, FE cần giữ giá trị còn lại khi chỉ đổi nút đã thuộc hoặc ngôi sao. Tỷ lệ tiến độ có thể tính `knownCount / wordCount`, bảo vệ trường hợp wordCount=0. Có thể lấy states rồi lọc flagged để ôn theo unit.

Migration V7 tạo `vocabulary.word_learning_state`. Không đồng bộ điểm quiz, vị trí thẻ hay tự chuyển localStorage cũ thành trạng thái server trong bước này. Điểm luyện tập trên FE không phải điểm thi đã được server xác minh.

## Sổ tay cá nhân — bắt buộc JWT

Một thư mục trên FE tương ứng một notebook PRIVATE. Chỉ chủ sở hữu truy cập; ID sổ tay người khác trả 404.

| Method | Path | Payload / kết quả |
| --- | --- | --- |
| GET | `/me/notebooks` | Mảng `{id,title,description,wordCount}` |
| POST | `/me/notebooks` | `{title,description?}` → 201 Notebook |
| GET | `/me/notebooks/{id}` | Notebook |
| PUT | `/me/notebooks/{id}` | `{title,description?}` → Notebook |
| DELETE | `/me/notebooks/{id}` | 204 |
| GET | `/me/notebooks/{id}/words?page=0&size=50&q=` | Page<Word> |
| POST | `/me/notebooks/{id}/words` | WordInput → 201 Word |
| POST | `/me/notebooks/{id}/words/{publicWordId}/copy` | Sao chép từ sách sang thẻ riêng, giữ nghĩa phụ/URL media → 201 Word |
| PUT | `/me/notebooks/{id}/words/{wordId}` | WordInput → Word |
| DELETE | `/me/notebooks/{id}/words/{wordId}` | 204 |

WordInput:

```json
{"term":"friend","meaning":"bạn bè","ipa":"/frend/","part":"n.","example":"My friend is here.","translation":"Bạn tôi ở đây."}
```

Giới hạn khớp form FE: term bắt buộc tối đa 120, meaning bắt buộc tối đa 250, ipa 100, part 70, example/translation 500 ký tự. Title thư mục bắt buộc tối đa 250, description 5000. Các PUT thay toàn bộ các trường của form, trường tùy chọn không gửi sẽ thành null.

Sửa thẻ dùng copy-on-write: trả Word với ID mới, liên kết notebook chuyển sang thẻ mới và giữ vị trí. FE phải dùng ID từ response mới. Điều này bảo vệ từ gốc và các nơi có thể tham chiếu bản ghi cũ; audio/ảnh của nội dung cũ không được giữ khi tự sửa thành nội dung khác. Xóa notebook hoặc thẻ chỉ xóa liên kết trong sổ tay đó, không xóa từ gốc trong sách. Bản ghi từ không còn liên kết được giữ lại, chưa có job dọn bản ghi không còn dùng.

Chưa có API chia sẻ notebook công khai, import TSV theo lô hoặc đồng bộ localStorage. Luồng chia sẻ bằng hash hiện có trên FE chưa thay đổi. API cho phép nhiều thẻ cùng term trong một notebook; FE có thể giữ kiểm tra trùng tên hiện tại.

## Lỗi và kiểm tra

- 400: JSON/validation/phân trang/tìm kiếm sai.
- 401: thiếu JWT hoặc phiên hết hiệu lực khi gọi `/me`.
- 404: sách/chủ đề/từ không tồn tại, sai cặp sách–unit hoặc sổ tay không thuộc tài khoản.
- POST tạo mới trả 201; DELETE trả 204. API đặt `Cache-Control: no-store`; CORS cho phép GET/POST/PUT/DELETE từ origin đã cấu hình.

Đã chạy 32 test backend, gồm 6 test API tích hợp kiểm tra phân trang, ký tự tìm kiếm, quyền riêng tư, JWT, trạng thái học, CRUD và bảo vệ từ sách khi sửa bản sao. Đã chạy backend loopback với PostgreSQL thật, áp dụng V7 qua Flyway và đối chiếu TOEIC A1: 16 unit/910 từ, unit đầu 26 từ, bốn audio/từ; TOEIC A2 trả 0 từ. Các API ghi cũng đã được gọi trên PostgreSQL thật bằng tài khoản thử: trạng thái học, tiến độ, tạo sổ tay, sao chép kèm media, sửa và xóa. Tài khoản và các bản ghi thử đã được dọn, server kiểm thử đã dừng. FE không thay đổi. Khởi động lại backend đang dùng để nạp code API mới; Flyway nhận V7 đã áp dụng.

## Lưu tiến độ từ câu trả lời được server chấm (10/12/2026)

POST /api/vocabulary/words/{wordId}/check vẫn bắt buộc JWT. Body giữ mode, answer, durationMs optional; thêm unitId optional là ULID chủ đề đang học. FE nên luôn gửi unitId lấy từ API, không gửi slug hoặc userId. Nếu thiếu unitId, BE chỉ suy ra khi word thuộc đúng một unit; thuộc nhiều unit trả 400 để tránh ghi nhầm hoặc đánh dấu hàng loạt. unitId sai định dạng =>400; unitId không chứa word =>404, không ghi điểm/trạng thái/lượt học.

Response giữ correct, referenceAnswer, pointsAwarded; thêm:

~~~json
{
  "correct": true,
  "referenceAnswer": "friend",
  "pointsAwarded": 1,
  "state": {"unitId":"ULID_UNIT","wordId":"ULID_WORD","known":true,"flagged":false,"updatedAt":"2026-12-10T01:00:00Z"},
  "progress": {"unitId":"ULID_UNIT","wordCount":50,"knownCount":1,"flaggedCount":0}
}
~~~

- typing/choice/fill/dictation đều dùng kết quả server. Đúng => known=true cho user + unit + word hiện tại. Giữ flagged đã có; row mới flagged=false.
- Sai không xóa known cũ và không tạo row known=false chỉ vì trả lời sai. state có thể null/omitted nếu trước đó chưa có; progress vẫn trả số lượng hiện tại. Lỗi request không tạo kết quả thành công giả.
- Chấm đúng lặp không nhân knownCount, không đổi ID/updatedAt của state đã known=true, không cộng thêm điểm của word đã nhận thưởng. Điểm vẫn gộp mọi mode theo user + word, khác phạm vi state theo từng unit.
- GET /me/books/{book}/progress vẫn tính knownCount từ rows known=true, không tính lượt mở/chơi/kết thúc. Kết thúc sớm, bỏ qua và chơi matching không tự đánh dấu cả chủ đề.
- Khóa cùng user rồi khóa membership trước khi ghi, cùng thứ tự với PUT state. State, thưởng điểm và review queue commit trong transaction của check; telemetry giữ cơ chế savepoint/best-effort hiện có. Không phát thêm self-report event từ auto-known, tránh nhân đôi analytics.
- FE đợi server response để merge state/refresh progress. Quay lại danh sách cần reload hoặc invalidate cache; không ép 100% theo số câu đã xem. Guest vẫn luyện local, không gọi endpoint JWT.

Không backfill lượt học cũ, không migration/seed, không tự start/restart ứng dụng. Trạng thái tự báo qua PUT state vẫn được phép đổi known=false theo chủ ý người học.

### Kết quả kiểm tra phần lưu tiến độ

BE: 10 regression mới trong VocabularyCheckProgressIntegrationTest đã đạt, gồm bốn mode, GET trạng thái/tiến độ sau chấm, chủ đề hai từ (1/2 rồi 2/2, sai sau đó vẫn 2/2), giữ flagged, hai người dùng, word thuộc hai unit, thiếu JWT/sai membership/validation và rollback. 27 test hồi quy catalog/leaderboard/analytics/FSRS cũng đã đạt (tổng 37 trường hợp H2/MockMvc riêng biệt).

PostgreSQL: thêm và chạy một test opt-in vocabularyCheckPersistsScopedKnownWithConcurrentRetriesAndRollback, tạo DB tạm riêng và dọn DB đó sau test. 8 check đúng đồng thời chỉ có một state/điểm, khóa FOR SHARE không chặn các learner, không lan known sang unit/user khác, rollback loại bỏ state/award/card/event. Telemetry failureCount=0 trong test PostgreSQL. Tổng phạm vi xác minh BE: 38 trường hợp riêng biệt, không lỗi/bỏ qua.

Không chạy HTTP với bản API mới vì không tự start/restart ứng dụng. Người dùng cần tự khởi chạy lại BE bằng .\run.ps1 từ backend để tiến trình nhận mã mới; không cần migration. Không sửa/backfill tiến độ hoặc điểm TomTOEIC thật, không thay tài khoản QA. FE tự kiểm thử client/completion và cache invalidation theo contract này; kết quả live end-to-end sau restart chưa được xác nhận trong lượt BE.

## Tổng hợp tiến độ kệ sách

JWT GET `/api/vocabulary/me/books/progress` trả toàn bộ BookProgress[] trong một request, no-store, scoped user. Xem [contract tiến độ kệ sách](book-shelf-progress-api.md) để biết cách đếm unit-word memberships, chủ đề hoàn thành và sách rỗng. Không migration; người dùng tự restart BE để nạp endpoint mới.
