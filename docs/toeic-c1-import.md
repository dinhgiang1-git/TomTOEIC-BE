# TOEIC C1 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/C1.json. File chỉ được xử lý như dữ liệu. SHA-256 nguồn khớp snapshot DB: 293905ae3f1c0a89e2851a94c266f41a9bda20cc762fa3efc715212cd03fbd67.

## Phân tích

20 response thành công: 1 header toeic-c1/C1 và 19 payload chủ đề. Có 1.346 từ, 1.285 nghĩa bổ sung, 1.346 URL ảnh, 5.384 URL audio và 5.384 waveform đều 80 mẫu. Tất cả từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề khớp header. Giữ URL nguồn, không tự tải/mirror media.

Hai chủ đề thêm so với B2: law-justice (59 từ) và war-conflict (47 từ). Đây là dữ liệu C1, không tự gán thành bộ C2 riêng dù route FE hiện tại có tên c1-c2.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 74 |
| feelings-personality | Cảm xúc tâm trạng | 96 |
| body-health | Cơ thể sức khoẻ | 41 |
| food-drink | Ăn uống nấu nướng | 55 |
| home-life | Nhà cửa, đồ dùng, trang phục | 45 |
| education | Học tập, khoa học, công nghệ | 71 |
| work | Công việc tiền bạc | 109 |
| travel-transport | Du lịch giao thông | 28 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 35 |
| media | Giao tiếp truyền thông | 57 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 74 |
| society-law | Xã hội, chính trị | 131 |
| law-justice | Pháp luật, toà án | 59 |
| war-conflict | Chiến tranh, xung đột | 47 |
| time-quantity | Thời gian, số lượng, hình dạng | 56 |
| common-actions | Hành động thường gặp | 128 |
| qualities-description | Tính chất mức độ | 111 |
| general-concepts | Khái niệm tư duy | 105 |
| grammar-words | Ngữ pháp, từ nối | 24 |

## Import DB

Đã nhập PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC/transaction, không chạy Spring Boot, HTTP listener, Flyway hoặc worker. Trước import có metadata19 chủ đề nhưng loaded wordCount=0; sau import bookId 01M92S6K30TQ384ARYM84HE9F0 có đủ19 chủ đề/1.346 từ.

Lưu qua collections→books→units→unit_words→words; nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio, snapshot ở import_sources nguồn vocabulary-book-toeic-c1. Không migration mới, không nhập lại catalog và không sửa auth/progress.

Reimport cùng file đã xác nhận word/membership/meaning/audio IDs ổn định: hash 913710165840b672edf952c323e4e08d242836eaadf9336fad3586b693f0afd3. DTO/count các sách khác khớp trước import; không gộp từ C1 sang A1/A2/B1/B2/IELTS. Metadata premium/free_unit_slug giữ nguyên, không thay đổi billing.

## API / FE

~~~http
GET /api/vocabulary/books/toeic-c1
GET /api/vocabulary/books/toeic-c1/units
GET /api/vocabulary/books/toeic-c1/units/law-justice/words?page=0&size=200
GET /api/vocabulary/books/toeic-c1/units/war-conflict/words?page=0&size=200
~~~

FE dùng /tu-vung/c1-c2/, apiBookSlug(c1-c2)=toeic-c1 và bookRoute(toeic-c1)=c1-c2. Chủ đề chọn qua ?unit=<actualSlug>, kể cả hai chủ đề mới; không cần generate thêm static route cho unit. Luồng tổng quát hiện có đọc dữ liệu thật, không thêm seed/hardcode số liệu hoặc endpoint riêng.

## Xác minh lượt C1

- Compile và parser validate toàn bộ nguồn: đạt. Không sửa mã nghiệp vụ; dùng lại pipeline đã kiểm thử ở các lượt trước.
- Đối chiếu1.346 từ với nguồn: term/pos/meaning/reading/example/translation/image,1.285 nghĩa phụ và5.384audio khớp. Stored SHA và toàn bộ5.384 waveform80 đúng.
- Reimport giữ ULID và số lượng; DTO/count các sách khác không đổi.
- API do người dùng chạy sẵn tại localhost:2929 trả HTTP200. Đã đọc19 chủ đề/1.346 từ, so toàn bộ hydrated fields; phân trang size1/page0–1 và tìm kiếm đều đạt. Không khởi chạy/restart ứng dụng.
- FE đã chạy chính vocabulary-api.ts với DTO sau import: mapping c1-c2→toeic-c1,19 unitHref thực, tổng1.346 từ/1.346 HTTPS images/5.384 audio/1.285 additionalMeanings giữ đầy đủ; catalog/book/unit/page count nhất quán. Hai chủ đề mới law-justice59 và war-conflict47 đều có đúng query href; không cần rebuild hoặc thêm staticparams. Chưa browser smoke test trong lượt này.

Bằng chứng trong backend/target (ignored): vocabulary-book-toeic-c1-verification.json, toeic-c1-source-check.json, toeic-c1-live-api-check.json. Không đưa file nguồn20MB vào repo.
