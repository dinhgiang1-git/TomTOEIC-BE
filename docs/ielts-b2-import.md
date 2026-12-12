# IELTS B2 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng IELTS/B2.json. File chỉ được xử lý như dữ liệu. SHA-256 nguồn khớp snapshot DB: 6e83e65f036d860c560c99190772beb701044f91ccc7e4bbf7a66c30242a604c.

## Phân tích

18 response thành công gồm 1 header ielts-b2/B2 và 17 payload chủ đề. Tổng 1.562 từ, 1.392 nghĩa bổ sung, 1.562 URL ảnh, 6.248 URL audio và 6.248 waveform đều 80 mẫu. Mỗi từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề khớp header. Giữ URL nguồn, không tự tải/mirror media.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 69 |
| feelings-personality | Cảm xúc tâm trạng | 94 |
| body-health | Cơ thể sức khoẻ | 93 |
| food-drink | Ăn uống nấu nướng | 52 |
| home-life | Nhà cửa, đồ dùng, trang phục | 47 |
| education | Học tập, khoa học, công nghệ | 112 |
| work | Công việc tiền bạc | 154 |
| travel-transport | Du lịch giao thông | 91 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 56 |
| media | Giao tiếp truyền thông | 67 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 62 |
| society-law | Xã hội pháp luật | 167 |
| time-quantity | Thời gian, số lượng, hình dạng | 90 |
| common-actions | Hành động thường gặp | 109 |
| qualities-description | Tính chất mức độ | 166 |
| general-concepts | Khái niệm tư duy | 108 |
| grammar-words | Ngữ pháp, từ nối | 25 |

## Import DB và cách ly sách

Đã nhập vào PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC/transaction, không chạy Spring Boot, HTTP listener, Flyway hoặc worker. Trước import có metadata 17 chủ đề nhưng loaded wordCount=0. Sau import bookId 01M92S6K6D4WK3TBJVADN7Q2DF có đủ 17 chủ đề/1.562 từ, collection=IELTS.

Quan hệ collections→books→units→unit_words→words; nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio; snapshot nguồn vocabulary-book-ielts-b2 ở import_sources. Không migration mới, không nhập lại catalog và không sửa auth/progress.

Reimport cùng file giữ nguyên word/membership/meaning/audio IDs: hash 3ce12816db5b88ff2bca0aed847e4b89394f68f846f98118b5f25181ed6fe1a8. DTO/count các sách khác khớp trước import. Toàn bộ word IDs IELTS B2 không giao với TOEIC B2; API TOEIC B2 vẫn 1.301 từ và bookId riêng. Không sao chép dữ liệu TOEIC B2 làm IELTS B2. Metadata premium/free_unit_slug giữ nguyên; không thay đổi billing.

## API / FE

~~~http
GET /api/vocabulary/books/ielts-b2
GET /api/vocabulary/books/ielts-b2/units
GET /api/vocabulary/books/ielts-b2/units/people-relationships/words?page=0&size=200
~~~

FE /tu-vung/ielts-b2/ dùng apiBookSlug(ielts-b2)=ielts-b2 và chủ đề qua ?unit=<actualSlug>. Khác TOEIC B2 tại /tu-vung/b2/. Luồng API chung hiện có không cần endpoint riêng, seed/hardcode số liệu hoặc rebuild để nạp nội dung mới.

## Xác minh lượt IELTS B2

- Compile và parser validate toàn bộ nguồn: đạt. Không sửa mã nghiệp vụ; dùng lại pipeline đã được kiểm thử trước đó.
- Đối chiếu 1.562 từ với nguồn: term/pos/meaning/reading/example/translation/image, 1.392 nghĩa phụ và 6.248 audio khớp; stored SHA và 6.248 waveform80 đúng.
- Import/reimport giữ ULID và số lượng; DTO/count sách khác không đổi, word IDs riêng với TOEIC B2.
- API do người dùng chạy sẵn tại localhost:2929 trả HTTP200. Đã đọc 17 chủ đề/1.562 từ, so toàn bộ hydrated fields, phân trang size1/page0–1 và tìm kiếm: đạt. Không tự khởi chạy/restart ứng dụng.
- FE đã chạy chính vocabulary-api.ts với DTO sau import: static route /tu-vung/ielts-b2/ và 17 unitHref theo actualSlug đúng; 1.562 từ/1.562 HTTPS images/6.248 audio/1.392 additionalMeanings giữ đầy đủ; catalog/book/unit/page counts nhất quán. Đã xác nhận collection IELTS và bookId riêng với TOEIC B2. Không sửa FE hoặc seed/hardcode số liệu. Chưa browser smoke test trong lượt này.

Bằng chứng JSON trong backend/target (ignored): vocabulary-book-ielts-b2-verification.json, ielts-b2-source-check.json, ielts-b2-live-api-check.json. Không đưa file nguồn 24MB vào repo.
