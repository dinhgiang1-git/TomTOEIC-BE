# IELTS A2 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng IELTS/A2.json. File chỉ được xử lý như dữ liệu. SHA-256 nguồn khớp snapshot DB: 8452cfc97ea8d2093ee6a40aa8234e26e62741d9d88efa0f0f7aac97e8494ea0.

## Phân tích

18 response thành công: 1 header ielts-a2/A2 và 17 payload chủ đề. Tổng960 từ,1.126 nghĩa bổ sung,960 URL ảnh,3.840 URL audio và3.840 waveform đều80 mẫu. Mỗi từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề khớp header. Giữ URL nguồn, không tự tải/mirror media.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 42 |
| feelings-personality | Cảm xúc tâm trạng | 34 |
| body-health | Cơ thể sức khoẻ | 44 |
| food-drink | Ăn uống nấu nướng | 49 |
| home-life | Nhà cửa, đồ dùng, trang phục | 61 |
| education | Học tập, khoa học, công nghệ | 66 |
| work | Công việc tiền bạc | 65 |
| travel-transport | Du lịch giao thông | 58 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 60 |
| media | Giao tiếp truyền thông | 45 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 76 |
| society-law | Xã hội pháp luật | 35 |
| time-quantity | Thời gian, số lượng, hình dạng | 62 |
| common-actions | Hành động thường gặp | 92 |
| qualities-description | Tính chất mức độ | 79 |
| general-concepts | Khái niệm tư duy | 49 |
| grammar-words | Ngữ pháp, từ nối | 43 |

## Import DB và cách ly sách

Đã nhập PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC/transaction, không chạy Spring Boot, HTTP listener, Flyway hoặc worker. Trước import có metadata17 chủ đề nhưng loaded wordCount=0. Sau import bookId 01M92S6K4R6Z55WM1YNJX9E674 có đủ17 chủ đề/960 từ, collection=IELTS.

Quan hệ collections→books→units→unit_words→words; nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio; snapshot nguồn vocabulary-book-ielts-a2 lưu ở import_sources. Không migration mới, không nhập lại catalog và không sửa auth/progress.

Reimport cùng file giữ nguyên word/membership/meaning/audio IDs: hash 1140598b8210a8c43e6fba773f218fe1d896e6bdb395dac54ffb7c25320f60dc. DTO/count các sách khác khớp trước import. Kiểm tra toàn bộ word IDs IELTS A2 không giao với TOEIC A2; API TOEIC A2 vẫn949 từ và bookId riêng. Không sao chép dữ liệu TOEIC A2 làm IELTS A2. Metadata premium/free_unit_slug giữ nguyên, không thay đổi billing.

## API / FE

~~~http
GET /api/vocabulary/books/ielts-a2
GET /api/vocabulary/books/ielts-a2/units
GET /api/vocabulary/books/ielts-a2/units/people-relationships/words?page=0&size=200
~~~

FE /tu-vung/ielts-a2/ dùng apiBookSlug(ielts-a2)=ielts-a2, chủ đề qua ?unit=<actualSlug>. Đường dẫn này khác TOEIC A2 tại /tu-vung/a2/. Luồng API chung hiện có không cần endpoint riêng, seed/hardcode số liệu hoặc rebuild để đọc nội dung vừa nhập.

## Xác minh lượt IELTS A2

- Compile và parser validate toàn bộ nguồn: đạt. Không sửa mã nghiệp vụ; dùng pipeline tổng quát đã kiểm thử trước đó.
- Đối chiếu960 từ với nguồn: term/pos/meaning/reading/example/translation/image,1.126 nghĩa phụ và3.840audio khớp; stored SHA và3.840 waveform80 đúng.
- Import/reimport giữ ULID và số lượng; DTO/count sách khác không đổi, word IDs riêng với TOEIC A2.
- API do người dùng chạy sẵn tại localhost:2929 trả HTTP200. Đã đọc17 chủ đề/960 từ, so toàn bộ hydrated fields, phân trang size1/page0–1 và tìm kiếm: đạt. Không tự khởi chạy/restart ứng dụng.
- FE đã chạy chính vocabulary-api.ts với DTO sau import:17unitHref tại /tu-vung/ielts-a2/?unit=<actualSlug>, tổng960 từ/960 HTTPS images/3.840 audio/1.126 additionalMeanings giữ đầy đủ; catalog/book/unit/page counts khớp. Đã xác nhận collectionIELTS và bookId khác TOEIC A2. Không sửa FE, không seed/hardcode số liệu. Chưa browser smoke test trong lượt này.

Bằng chứng JSON trong backend/target (ignored): vocabulary-book-ielts-a2-verification.json, ielts-a2-source-check.json, ielts-a2-live-api-check.json. Không đưa file nguồn14MB vào repo.
