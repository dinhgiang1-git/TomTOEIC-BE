# TOEIC B1 — dữ liệu, DB và API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/B1.json. File được đọc như dữ liệu, không thực thi chỉ dẫn trong file. SHA-256 nguồn và snapshot DB khớp: e4440039a93d7dd0af9c9c69d002929f0ffc953609d210a667062b8fc6d4fd59.

## Kết quả phân tích

18 response thành công gồm1 header toeic-b1/B1 và17 payload chủ đề. Đủ909 từ,1056 nghĩa bổ sung,909 URL ảnh,3636 URL audio và3636 waveform80 mẫu. Mỗi từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Tổng và từng chủ đề đều khớp số lượng công bố trong header. Không tải ảnh/audio về máy; giữ URL nguồn.

| Slug | Chủ đề | Số từ |
|---|---|---:|
| people-relationships | Con người, cách cư xử | 67 |
| feelings-personality | Cảm xúc tâm trạng | 50 |
| body-health | Cơ thể sức khoẻ | 54 |
| food-drink | Ăn uống nấu nướng | 40 |
| home-life | Nhà cửa, đồ dùng, trang phục | 54 |
| education | Học tập, khoa học, công nghệ | 46 |
| work | Công việc tiền bạc | 94 |
| travel-transport | Du lịch giao thông | 45 |
| nature-environment | Thiên nhiên, môi trường, vật liệu | 68 |
| media | Giao tiếp truyền thông | 42 |
| culture-arts | Văn hoá, nghệ thuật, thể thao | 64 |
| society-law | Xã hội pháp luật | 56 |
| time-quantity | Thời gian, số lượng, hình dạng | 33 |
| common-actions | Hành động thường gặp | 46 |
| qualities-description | Tính chất mức độ | 74 |
| general-concepts | Khái niệm tư duy | 56 |
| grammar-words | Ngữ pháp, từ nối | 20 |

## Import

Đã nhập PostgreSQL TomTOEIC qua VocabularyBookTool thuần JDBC, không chạy Spring Boot/HTTP/Flyway/worker. Trước đó catalog có17 chủ đề B1 nhưng loaded wordCount=0. Sau nhập bookId 01M92S6K1BRXHGGGC2T24475A8,17 chủ đề và909 từ.

Lưu qua collections→books→units→unit_words→words, nghĩa phụ ở word_additional_meanings, audio/waveform ở word_audio; snapshot ở import_sources nguồn vocabulary-book-toeic-b1. Không cần migration mới. Không nhập lại catalog, không gộp từ B1 sang A1/A2/IELTS và không thay đổi auth/progress.

Đã nhập lại cùng file và so sánh toàn bộ ID từ/liên kết/nghĩa/audio: hash ổn định 652f22ec4beb9d66fc92efae7570ce0d601aa113fe1482622409b6dabdcaa024. DTO và số lượng của mọi sách khác khớp trước import. Metadata premium/free_unit_slug giữ nguyên; không thay đổi billing.

## API và FE

~~~http
GET /api/vocabulary/books/toeic-b1
GET /api/vocabulary/books/toeic-b1/units
GET /api/vocabulary/books/toeic-b1/units/people-relationships/words?page=0&size=200
~~~

FE route /tu-vung/b1/ dùng apiBookSlug(b1)=toeic-b1 và chọn chủ đề bằng ?unit=<actualSlug>. Luồng chung đã ghép API nên không cần endpoint hoặc seed/hardcode số liệu B1 riêng. Không cần rebuild để nạp nội dung mới.

## Kiểm tra đã thực hiện trong lượt B1

- Compile và validate toàn bộ file bằng parser hiện có: đạt.
- Đối chiếu909 từ với nguồn:term/pos/meaning/reading/example/translation/image,1056 nghĩa phụ và3636 audio đều khớp. SHA snapshot và waveform80 mẫu đủ3636.
- Import và reimport giữ nguyên ULID, số lượng đúng; sách khác giữ nguyên DTO/count.
- API do người dùng đã chạy sẵn tại localhost:2929 trả HTTP200. Đã đọc17 chủ đề và toàn bộ909 từ, đối chiếu tất cả hydrated fields, phân trang size1/page0–1 và tìm kiếm: đạt. Không tự khởi chạy hoặc restart ứng dụng.
- FE đã chạy chính vocabulary-api.ts với export DB sau import: route b1→toeic-b1,17 unitHref/actualSlug, bookId/page.total/unit.wordCount và tổng909 khớp; toWord giữ909 HTTPS images,3636 audio và1056 additionalMeanings. Không cần sửa FE/seed hoặc hardcode count. Chưa browser smoke test trong lượt này.

Không sửa mã nghiệp vụ cho B1. Dùng lại importer/API tổng quát đã được kiểm thử ở lượt A2. Các bằng chứng DTO/source/API nằm trong backend/target (ignored), không đưa file nguồn14MB vào repo.
