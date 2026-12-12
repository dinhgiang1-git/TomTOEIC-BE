# IELTS C1 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng IELTS/C1.json. File chỉ được xử lý như dữ liệu. SHA-256 nguồn khớp snapshot DB: ae79c0d856ed88ecbedce5354145427ff12268f360d358543703d90e64180010.

## Phân tích

20 response thành công gồm 1 header ielts-c1/C1 và 19 payload chủ đề. Tổng 1.483 từ, 1.332 nghĩa bổ sung, 1.483 URL ảnh, 5.932 URL audio và 5.932 waveform đều 80 mẫu. Mỗi từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề khớp header. Giữ URL nguồn, không tự tải/mirror media.

Có thêm hai chủ đề so với B2: law-justice (69 từ) và war-conflict (47 từ). Đây là dữ liệu C1; không gán thành bộ C2 riêng dù route FE có tên ielts-c1-c2.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 75 |
| feelings-personality | Cảm xúc tâm trạng | 96 |
| body-health | Cơ thể sức khoẻ | 48 |
| food-drink | Ăn uống nấu nướng | 59 |
| home-life | Nhà cửa, đồ dùng, trang phục | 45 |
| education | Học tập, khoa học, công nghệ | 94 |
| work | Công việc tiền bạc | 125 |
| travel-transport | Du lịch giao thông | 46 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 59 |
| media | Giao tiếp truyền thông | 63 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 78 |
| society-law | Xã hội, chính trị | 152 |
| law-justice | Pháp luật, toà án | 69 |
| war-conflict | Chiến tranh, xung đột | 47 |
| time-quantity | Thời gian, số lượng, hình dạng | 56 |
| common-actions | Hành động thường gặp | 130 |
| qualities-description | Tính chất mức độ | 111 |
| general-concepts | Khái niệm tư duy | 106 |
| grammar-words | Ngữ pháp, từ nối | 24 |

## Import DB và cách ly sách

Đã nhập vào PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC/transaction; không chạy Spring Boot, HTTP listener, Flyway hoặc worker. Trước import có metadata 19 chủ đề nhưng loaded wordCount=0. Sau import bookId 01M92S6K75RH2NNY719TZJE885 có đủ 19 chủ đề/1.483 từ, collection=IELTS.

Quan hệ collections→books→units→unit_words→words; nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio; snapshot nguồn vocabulary-book-ielts-c1 ở import_sources. Không migration mới, không nhập lại catalog và không sửa auth/progress.

Reimport cùng file giữ nguyên word/membership/meaning/audio IDs: hash d11282f5c6fb3c832cb56af4d26507f332dc8e69c23cd80f34f8319dfd3d9cdf. DTO/count các sách khác khớp trước import. Toàn bộ word IDs IELTS C1 không giao với TOEIC C1; API TOEIC C1 vẫn 1.346 từ và bookId riêng. Không sao chép bộ TOEIC C1 làm IELTS C1. Metadata premium/free_unit_slug giữ nguyên, không thay đổi billing.

## API / FE

~~~http
GET /api/vocabulary/books/ielts-c1
GET /api/vocabulary/books/ielts-c1/units
GET /api/vocabulary/books/ielts-c1/units/law-justice/words?page=0&size=200
GET /api/vocabulary/books/ielts-c1/units/war-conflict/words?page=0&size=200
~~~

FE /tu-vung/ielts-c1-c2/ dùng apiBookSlug(ielts-c1-c2)=ielts-c1, bookRoute(ielts-c1)=ielts-c1-c2 và chủ đề qua ?unit=<actualSlug>. Khác TOEIC C1 tại /tu-vung/c1-c2/. Hai chủ đề mới dùng cùng query route nên không cần staticparams riêng. Luồng API chung không cần endpoint riêng, seed/hardcode số liệu hoặc rebuild để nạp nội dung mới.

## Xác minh lượt IELTS C1

- Compile và parser validate toàn bộ nguồn: đạt. Không sửa mã nghiệp vụ; dùng lại pipeline đã được kiểm thử trước đó.
- Đối chiếu 1.483 từ với nguồn: term/pos/meaning/reading/example/translation/image, 1.332 nghĩa phụ và 5.932 audio khớp; stored SHA và 5.932 waveform80 đúng.
- Import/reimport giữ ULID và số lượng; DTO/count sách khác không đổi, word IDs riêng với TOEIC C1.
- API do người dùng chạy sẵn tại localhost:2929 trả HTTP200. Đã đọc 19 chủ đề/1.483 từ, so toàn bộ hydrated fields, phân trang size1/page0–1 và tìm kiếm: đạt. Không tự khởi chạy/restart ứng dụng.
- FE đã chạy chính vocabulary-api.ts với DTO sau import: API ielts-c1→/tu-vung/ielts-c1-c2/, đủ19 unitHref theo actualSlug, 1.483 từ/1.483 HTTPS images/5.932 audio/1.332 additionalMeanings giữ đầy đủ. Catalog/book/unit/page counts nhất quán; collection IELTS/bookId riêng với TOEIC C1. Law-justice69 và war-conflict47 có query href hợp lệ. Không sửa FE, không seed/hardcode số liệu hoặc claim bộ C2 riêng. Chưa browser smoke test trong lượt này.

Bằng chứng JSON trong backend/target (ignored): vocabulary-book-ielts-c1-verification.json, ielts-c1-source-check.json, ielts-c1-live-api-check.json. Không đưa file nguồn 23MB vào repo.
