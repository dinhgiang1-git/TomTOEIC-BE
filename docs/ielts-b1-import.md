# IELTS B1 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng IELTS/B1.json. File chỉ được xử lý như dữ liệu. SHA-256 nguồn khớp snapshot DB: 6e1bfd8ee13cb19af2b83e84a03008196d30405921692f10bd6b338b9ce4b34e.

## Phân tích

18 response thành công gồm 1 header ielts-b1/B1 và 17 payload chủ đề. Tổng 979 từ, 1.026 nghĩa bổ sung, 979 URL ảnh, 3.916 URL audio và 3.916 waveform đều 80 mẫu. Mỗi từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề khớp header. Giữ URL nguồn, không tự tải/mirror media.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 69 |
| feelings-personality | Cảm xúc tâm trạng | 50 |
| body-health | Cơ thể sức khoẻ | 59 |
| food-drink | Ăn uống nấu nướng | 43 |
| home-life | Nhà cửa, đồ dùng, trang phục | 57 |
| education | Học tập, khoa học, công nghệ | 67 |
| work | Công việc tiền bạc | 95 |
| travel-transport | Du lịch giao thông | 59 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 76 |
| media | Giao tiếp truyền thông | 42 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 68 |
| society-law | Xã hội pháp luật | 64 |
| time-quantity | Thời gian, số lượng, hình dạng | 34 |
| common-actions | Hành động thường gặp | 46 |
| qualities-description | Tính chất mức độ | 74 |
| general-concepts | Khái niệm tư duy | 56 |
| grammar-words | Ngữ pháp, từ nối | 20 |

## Import DB và cách ly sách

Đã nhập vào PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC/transaction; không chạy Spring Boot, HTTP listener, Flyway hoặc worker. Trước import có metadata 17 chủ đề nhưng loaded wordCount=0. Sau import bookId 01M92S6K5KDZCBJ2BSYGA78D1Z có đủ 17 chủ đề/979 từ, collection=IELTS.

Lưu qua collections→books→units→unit_words→words; nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio; snapshot nguồn vocabulary-book-ielts-b1 ở import_sources. Không migration mới, không nhập lại catalog và không sửa auth/progress.

Reimport cùng file giữ nguyên word/membership/meaning/audio IDs: hash 754aa8b41a4efa257423a759b71485178a566ef13a1890580dd747b7af1ff03a. DTO/count các sách khác khớp trước import. Toàn bộ word IDs IELTS B1 không giao với TOEIC B1; API TOEIC B1 vẫn 909 từ và bookId riêng. Không sao chép bộ TOEIC B1 làm IELTS B1. Metadata premium/free_unit_slug giữ nguyên; không thay đổi billing.

## API / FE

~~~http
GET /api/vocabulary/books/ielts-b1
GET /api/vocabulary/books/ielts-b1/units
GET /api/vocabulary/books/ielts-b1/units/people-relationships/words?page=0&size=200
~~~

FE /tu-vung/ielts-b1/ dùng apiBookSlug(ielts-b1)=ielts-b1 và chủ đề qua ?unit=<actualSlug>. Khác TOEIC B1 tại /tu-vung/b1/. Luồng API chung hiện có không cần endpoint riêng, seed/hardcode số liệu hoặc rebuild để nạp nội dung mới.

## Xác minh lượt IELTS B1

- Compile và parser validate toàn bộ nguồn: đạt. Không sửa mã nghiệp vụ; dùng lại pipeline đã được kiểm thử trước đó.
- Đối chiếu 979 từ với nguồn: term/pos/meaning/reading/example/translation/image, 1.026 nghĩa phụ và 3.916 audio khớp; stored SHA và 3.916 waveform80 đúng.
- Import/reimport giữ ULID và số lượng; DTO/count sách khác không đổi, word IDs riêng với TOEIC B1.
- API do người dùng chạy sẵn tại localhost:2929 trả HTTP200. Đã đọc 17 chủ đề/979 từ, so toàn bộ hydrated fields, phân trang size1/page0–1 và tìm kiếm: đạt. Không tự khởi chạy/restart ứng dụng.
- FE đã chạy chính vocabulary-api.ts với DTO sau import: 17 unitHref tại /tu-vung/ielts-b1/?unit=<actualSlug>, tổng 979 từ/979 HTTPS images/3.916 audio/1.026 additionalMeanings giữ đầy đủ; catalog/book/unit/page counts và bookId nhất quán. Đã xác nhận collection IELTS và bookId khác TOEIC B1. Không sửa FE hoặc seed/hardcode số liệu. Chưa browser smoke test trong lượt này.

Bằng chứng JSON trong backend/target (ignored): vocabulary-book-ielts-b1-verification.json, ielts-b1-source-check.json, ielts-b1-live-api-check.json. Không đưa file nguồn 15MB vào repo.
