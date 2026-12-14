# API ngữ pháp

Base path: `/api/grammar/books`. Các endpoint đọc công khai không cần JWT; FE đã ghép sách/bài/mẫu/ví dụ/bài tập qua API tổng quát. Không sửa file nguồn hoặc tự sinh nội dung dạy học.

## Ngữ pháp A2

Đã nhập đủ48 bài/238 mẫu có detail/1.428 ví dụ/4.760 bài tập (2.380 mỗi hướng). Mở /ngu-phap/a2/?book=a2. Đã đối chiếu toàn bộ dữ liệu qua DB/API đang chạy sẵn và actual FE adapter. Metadata sách lấy từ catalog nguồn thực do file A2 thiếu header. Chi tiết: [grammar-a2-data.md](grammar-a2-data.md).

## Endpoint

| Method | Path (sau base path) | Kết quả |
| --- | --- | --- |
| GET | (rỗng) | Danh sách Book, sắp theo position/id |
| GET | `/{book}` | Một Book |
| GET | `/{book}/lessons` | Danh sách Lesson theo thứ tự |
| GET | `/{book}/lessons/{lesson}` | Một Lesson |
| GET | `/{book}/lessons/{lesson}/patterns` | Danh sách Pattern, gồm ví dụ đầu tiên |
| GET | `/{book}/lessons/{lesson}/patterns/{pattern}` | Một Pattern với định nghĩa/scope/note |
| GET | `/{book}/lessons/{lesson}/patterns/{pattern}/examples` | Danh sách Example theo thứ tự |
| GET | `/{book}/lessons/{lesson}/patterns/{pattern}/exercises` | Trang Exercise, có thể lọc direction |

`book`, `lesson`, `pattern` trên URL là **slug**. ID trong response là **ULID**. Ví dụ sách `a1`, bài `a1-plural-nouns`, mẫu `add-s-es-ies-spelling`.

Phải dùng đủ chuỗi parent sách → bài → mẫu: slug mẫu có thể lặp giữa các bài. Không tự tìm mẫu ở một bài/sách khác khi cặp slug không khớp.

## Response

Book:

```json
{
  "id": "ULID_SACH",
  "slug": "a1",
  "title": "Ngữ pháp A1",
  "level": "A1",
  "position": 1,
  "coverUrl": "https://example.com/grammar-a1.webp",
  "premium": false,
  "freeLessonSlug": "a1-to-be",
  "sourceLessonCount": 33,
  "lessonCount": 33,
  "patternCount": 185,
  "detailedPatternCount": 173
}
```

Book còn có các trường nullable `subtitle`, `description`. `sourceLessonCount` từ header nguồn; các count còn lại tính từ DB. `premium` và `freeLessonSlug` là metadata, chưa có logic gói học/thanh toán hoặc khóa nội dung.

Lesson: `{id,bookId,slug,titleVi,titleEn,topicVi,available,position,sourcePatternCount,patternCount,detailedPatternCount}`. Không có dữ liệu dịch thì không tự tạo bản dịch. `available` là thông tin nguồn, không tự suy diễn thành quyền truy cập.

Pattern:

```json
{
  "id": "ULID_MAU",
  "lessonId": "ULID_BAI",
  "slug": "add-s-es-ies-spelling",
  "position": 1,
  "structure": "N + -s · N + -es",
  "shortMeaning": "cách viết danh từ số nhiều",
  "definition": "Nội dung định nghĩa từ DB",
  "scope": "Phạm vi sử dụng từ DB",
  "note": "Lưu ý từ DB",
  "detailsLoaded": true,
  "exampleCount": 6,
  "exerciseCount": 20,
  "firstExample": {
    "id": "ULID_VI_DU",
    "patternId": "ULID_MAU",
    "position": 1,
    "exampleEn": "The boxes are very heavy.",
    "exampleVi": "Mấy cái hộp rất nặng.",
    "audioUrl": "https://example.com/default.mp3",
    "audioUrlFemale": "https://example.com/female.mp3"
  }
}
```

Endpoint examples trả mảng cùng dạng `firstExample`; không nhân bản ví dụ đầu thành bản ghi khác. Danh sách patterns lấy các firstExample theo một truy vấn theo lô, không chạy riêng một truy vấn cho mỗi mẫu.

Trường null có thể được bỏ khỏi JSON theo cấu hình backend. Với 12 mẫu chưa có response chi tiết, API vẫn trả cấu trúc, định nghĩa và ví dụ đầu tiên; `detailsLoaded=false`, `exampleCount=1`, `exerciseCount=0`. Examples trả đúng một ví dụ, exercises trả `{items:[],page:0,size:50,total:0}`. Đây là thiếu dữ liệu nguồn, không phải lỗi 404. FE dùng cờ này để phân biệt với bài đã có nội dung đầy đủ, không suy diễn mọi mẫu đều có bài tập.

Audio dùng đúng URL nguồn trong DB, chưa phục vụ các file local và không tải về khi gọi API. `audioUrl` không được gán nhãn giọng nam hoặc Anh/Mỹ khi nguồn chưa xác nhận. Chấm câu dịch dùng endpoint riêng theo [grammar-grading-api.md](grammar-grading-api.md); không giả kết quả AI khi provider unavailable.

## Bài tập dịch và phân trang

```http
GET /api/grammar/books/a1/lessons/a1-plural-nouns/patterns/add-s-es-ies-spelling/exercises?direction=en_to_vi&page=0&size=10
```

Response:

```json
{
  "items": [{
    "id": "ULID_BAI_TAP",
    "patternId": "ULID_MAU",
    "direction": "en_to_vi",
    "position": 1,
    "sentenceEn": "The boxes are heavy.",
    "sentenceVi": "Mấy cái hộp nặng.",
    "hint": "Gợi ý nếu nguồn có"
  }],
  "page": 0,
  "size": 10,
  "total": 10
}
```

- `direction` không gửi: lấy cả hai chiều; chỉ chấp nhận `en_to_vi` hoặc `vi_to_en` nếu gửi.
- Page bắt đầu 0, size mặc định 50, trong khoảng 1..200. Trang ngoài phạm vi trả items rỗng và total không đổi.
- Sắp xếp direction, position, id; khi lọc một chiều thì theo position/id.
- Giữ cả hai câu nguồn/đích cho luồng **tự học và tự đối chiếu**; response này có đáp án mẫu, không dùng làm API thi có giấu đáp án hoặc chứng nhận điểm server.

## Lỗi và quyền truy cập

- 400: page/size không hợp lệ, sai kiểu số, direction không hỗ trợ.
- 404: không tìm thấy sách/bài/mẫu hoặc chuỗi parent không khớp.
- Chỉ GET các route đọc trên được mở công khai; không thêm API ghi. Các route auth/admin/cá nhân giữ nguyên yêu cầu xác thực.
- CORS dùng danh sách origin cấu hình hiện tại; response thành công có `Cache-Control: no-store`.
- Không trả snapshot file nguồn, đường dẫn máy local, checksum nội bộ hay ID số của nguồn.

Khởi động lại backend đang dùng để nạp code API mới. Request mẫu: [grammar-api.http](grammar-api.http).

## Kiểm thử

43 test backend đã qua, gồm 6 test tích hợp API ngữ pháp: số liệu thực so với số nguồn, thứ tự, mẫu trùng slug khác bài, nội dung chưa đủ chi tiết, audio, direction, phân trang, tham số sai, chuỗi parent không hợp lệ, GET công khai và CORS. Test dùng H2 riêng; không sửa DB TomTOEIC.

Đã chạy backend tạm trên loopback với PostgreSQL thật, gọi API đọc đủ 33 bài, 185 mẫu, 1.050 ví dụ và 3.460 bài tập. Tất cả trường nội dung, nghĩa, phạm vi, ghi chú, URL audio và hướng dịch đã đối chiếu khớp file nguồn; 12 mẫu chưa có chi tiết trả đúng một ví dụ và không có bài tập. Đã dừng backend kiểm thử sau khi hoàn tất.

## Ngữ pháp B1

Đã nhập56 bài/307 mẫu đầy đủ/1.842 ví dụ/6.140 bài dịch; xem [báo cáo B1](grammar-b1-data.md). API slug b1 dùng cùng contract, FE /ngu-phap/b1/?book=b1. Không schema/endpoint riêng, không hardcode counts tại FE.

## Ngữ pháp B2

Đã nhập 42 bài/227 mẫu đầy đủ/1.362 ví dụ/4.540 bài dịch; xem [báo cáo B2](grammar-b2-data.md). Slug API b2, FE `/ngu-phap/b2/?book=b2`, dùng cùng contract và counts thực. Bộ nhập gộp tiêu đề lặp giống hệt và chặn bản xung đột; raw source được giữ nguyên.

## Metadata tiến độ kệ sách

Book DTO của GET `/api/grammar/books` và `/books/{slug}` thêm `progressLessons: {id,patternCount}[]`, batch các lesson hiện tại để FE whitelist tiến độ browser V2 mà không N+1 HTTP/SQL. Xem [contract](book-shelf-progress-api.md). Không trả tiến độ tài khoản hoặc thay đổi lưu trữ local.

## Ngữ pháp C1–C2

Đã nhập20 bài/104 mẫu đầy đủ/624 ví dụ/2.080 bài dịch. API slug `c1`, FE `/ngu-phap/c1-c2/?book=c1`; không tạo sách C2 riêng. Xem [báo cáo C1–C2](grammar-c1-c2-data.md).

## Grammar Mastery Studio

Source-grounded blueprint, Smart Cloze, Error Spotting và full-coverage Boss Quiz: [contract](grammar-studio-api.md), [kết quả pilot](grammar-studio-implementation.md). Nguồn ví dụ/bài dịch giữ nguyên. CLI export/validate/import/status không khởi chạy ứng dụng hoặc gọi AI.
