# TOEIC B2 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/B2.json. File chỉ được xử lý như dữ liệu. SHA-256 nguồn khớp snapshot DB: 0023187896bb08c3ffe812b1ed73d8e1886b6a35740dcdff6907fcd791dff976.

## Phân tích

18 response thành công gồm 1 header toeic-b2/B2 và 17 payload chủ đề. Tổng 1.301 từ, 1.380 nghĩa bổ sung, 1.301 URL ảnh, 5.204 URL audio và 5.204 waveform đều 80 mẫu. Tất cả từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề khớp header. Không tải hay mirror ảnh/audio; giữ URL nguồn.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 64 |
| feelings-personality | Cảm xúc tâm trạng | 91 |
| body-health | Cơ thể sức khoẻ | 70 |
| food-drink | Ăn uống nấu nướng | 45 |
| home-life | Nhà cửa, đồ dùng, trang phục | 42 |
| education | Học tập, khoa học, công nghệ | 66 |
| work | Công việc tiền bạc | 108 |
| travel-transport | Du lịch giao thông | 57 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 33 |
| media | Giao tiếp truyền thông | 55 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 50 |
| society-law | Xã hội pháp luật | 131 |
| time-quantity | Thời gian, số lượng, hình dạng | 90 |
| common-actions | Hành động thường gặp | 108 |
| qualities-description | Tính chất mức độ | 166 |
| general-concepts | Khái niệm tư duy | 100 |
| grammar-words | Ngữ pháp, từ nối | 25 |

## Import DB

Đã nhập vào PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC/transaction, không chạy Spring Boot, HTTP listener, Flyway hoặc worker. Trước nhập đã có metadata 17 chủ đề nhưng chưa có từ; sau nhập bookId 01M92S6K277TC068Q8RMJW9V9M có đủ 17 chủ đề/1.301 từ.

Quan hệ lưu: collections→books→units→unit_words→words; nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio. Snapshot gốc ở import_sources nguồn vocabulary-book-toeic-b2. Không cần migration mới, không nhập lại catalog và không thay đổi auth/progress.

Đã reimport cùng file và đối chiếu toàn bộ ID word/membership/meaning/audio: hash ổn định 2edebcee66a294f7bd9fd8e099ca9656770c388d121e14c524c67b0727cdfaf6. DTO/count của các sách khác khớp trước import, không gộp từ B2 với A1/A2/B1/IELTS. Metadata premium/free_unit_slug giữ nguyên; không thay đổi billing.

## API / FE

~~~http
GET /api/vocabulary/books/toeic-b2
GET /api/vocabulary/books/toeic-b2/units
GET /api/vocabulary/books/toeic-b2/units/people-relationships/words?page=0&size=200
~~~

FE /tu-vung/b2/ dùng apiBookSlug(b2)=toeic-b2, chủ đề chọn qua ?unit=<actualSlug>. Dùng API tổng quát hiện có nên không cần seed/hardcode count, endpoint riêng hoặc rebuild để nạp dữ liệu mới.

## Xác minh lượt B2

- Compile và parser validate toàn bộ file: đạt; dùng lại pipeline đã được kiểm thử ở các lượt trước, không sửa mã nghiệp vụ trong lượt này.
- Đối chiếu đủ 1.301 từ với nguồn: term/pos/meaning/reading/example/translation/image, toàn bộ 1.380 nghĩa bổ sung và 5.204 audio khớp; source SHA và 5.204 waveform80 đều đúng.
- Import/reimport giữ nguyên ULID và số lượng; DTO/count các sách khác không đổi.
- API do người dùng chạy sẵn ở localhost:2929 trả HTTP200. Đã đọc cả17 chủ đề/1.301 từ và so toàn bộ hydrated fields, kiểm tra phân trang size1/page0–1 và tìm kiếm: đạt. Không tự khởi chạy/restart ứng dụng.
- FE đã đối chiếu bằng chính vocabulary-api.ts với DTO sau import: /tu-vung/b2/→toeic-b2, đủ17 unitHref theo slug thực, bookId/page.total/unit/count catalog khớp1.301 từ; toWord giữ1.301 HTTPS images,5.204 audio và1.380 additionalMeanings. Không cần sửa FE hoặc seed/hardcode số liệu. Chưa browser smoke test trong lượt này.

Bằng chứng JSON trong backend/target (ignored): vocabulary-book-toeic-b2-verification.json, toeic-b2-source-check.json, toeic-b2-live-api-check.json. Không đưa file nguồn20MB vào repo.
