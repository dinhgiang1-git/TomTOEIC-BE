# TOEIC A2 — phân tích, import và tích hợp API

Nguồn: D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/A2.json. File chỉ là dữ liệu; không thực thi nội dung file. SHA-256: 1b6b2c02e755c3e43960bc4b86e2d109b687f8e1d8b09afebd7a688ecdc0f3a4.

## Dữ liệu thực tế

18 response thành công:1 header sách toeic-a2/A2 và17 payload chủ đề. Tổng949 từ khớp header và từng chủ đề,55 nghĩa bổ sung,949 URL ảnh,3796 URL audio (4/từ),3796 waveform đều80 mẫu. Tất cả từ có nghĩa, phiên âm, ví dụ và bản dịch ví dụ. Ảnh/audio vẫn là URL nguồn, không tự tải hoặc mirror media.

| Chủ đề | Số từ |
|---|---:|
| people-relationships |42|
| feelings-personality |34|
| body-health |43|
| food-drink |47|
| home-life |61|
| education |64|
| work |64|
| travel-transport |56|
| nature-environment |59|
| media |45|
| culture-arts |75|
| society-law |34|
| time-quantity |62|
| common-actions |92|
| qualities-description |79|
| general-concepts |49|
| grammar-words |43|

## Lưu DB

Đã import vào PostgreSQL TomTOEIC, đúng sách toeic-a2 (bookId01M92S6K08W0K5RH7HK6ZDBYKJ). Quan hệ: collections→books→units→unit_words→words; thêm word_additional_meanings và word_audio. Snapshot gốc + SHA lưu import_sources nguồn vocabulary-book-toeic-a2. Không có migration mới và không thay đổi auth/QA/progress.

Parser/importer tổng quát đã hỗ trợ A2 nên không cần tạo endpoint riêng cho mỗi cấp độ. Khóa nguồn từ unit.sourceId và hash(term+pos), được phân biệt theo nguồn sách; cùng tên từ trong A1/A2 không bị gộp. Import khóa hàng book trong transaction để tuần tự hóa các lần nhập cùng sách, giữ nguyên ULID qua upsert.

Nhập lại file thực đã xác nhận hash toàn bộ word/membership/meaning/audio IDs giữ nguyên:7b767edcfc1971439371e0fa5741236c07f6b39c293ef686a03e978eca2a13ff. DTO/count của các sách khác không đổi. Không tự nhập lại catalog hoặc dùng nguồn A2 thay IELTS/A1. Metadata premium/free_unit_slug giữ như catalog, không tự bật hệ thống thanh toán.

## API và FE

GET /api/vocabulary/books/toeic-a2
GET /api/vocabulary/books/toeic-a2/units
GET /api/vocabulary/books/toeic-a2/units/people-relationships/words?page=0&size=200
GET /api/vocabulary/books/toeic-a2/units/people-relationships/words?q=partner&page=0&size=50

FE /tu-vung/a2/ đã gọi API tổng quát, unit chọn qua ?unit=<slug>. Shelf lấy topicCount/wordCount thực từ API, không hardcode949. apiBookSlug(a2)=toeic-a2, bookRoute=a2; toWord giữ IPA/example/translation/image/audio/additionalMeanings. Người phụ trách FE đã chạy chính adapter với DTO DB thật:17 routes/counts,949 images,3796audio và55 extra meanings đều đúng. Không cần sửa FE hoặc rebuild chỉ để nhập thêm chủ đề/từ.

## Công cụ import không khởi chạy ứng dụng

Script import-vocabulary-book.ps1 trước đây khởi chạy Spring Boot cổng tạm và Flyway target6. Nay chuyển sang VocabularyBookTool thuần JDBC/TransactionTemplate: không Spring Boot context, HTTP listener, Flyway, worker hay tải URL media. DB credentials lấy từ biến môi trường hoặc backend/.env.local, không in mật khẩu. Input tối đa64MiB, phải có catalog khớp trước khi ghi. Kết quả kiểm tra DTO xuất target/vocabulary-book-toeic-a2-verification.json (ignored, không commit).

Chạy trong backend, cần PostgreSQL đã chạy sẵn:

~~~powershell
.\import-vocabulary-book.ps1 -File 'D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/A2.json' -Mode inspect
.\import-vocabulary-book.ps1 -File 'D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/A2.json' -Mode verify
.\import-vocabulary-book.ps1 -File 'D:/WorkSpace/pirate-data/NhaiTOEIC/Từ vựng TOEIC/A2.json' -Mode import
~~~

inspect chỉ đọc/validate file. verify chỉ đọc DB, không nhập. import upsert dữ liệu trong một transaction rồi đối soát DTO. Không đóng gói file nguồn14MB vào source code.

## Xác minh

-17 targeted Java tests đạt0 lỗi/bỏ qua:6 book parser,4 catalog parser,6 API integration và1 PostgreSQL test riêng cho A1/A2/import concurrent. DB test riêng tự tạo/xóa, không dùng DB TomTOEIC làm test fixture.
-Đối chiếu đủ949 từ trong DB với file:term/pos/meaning/reading/example/translation/image,55 nghĩa phụ và tất cả3796audio đều khớp; stored source SHA khớp file; waveform80 đủ3796.
-API có sẵn do người dùng chạy ở localhost:2929:HTTP200,17units/949words, đối chiếu toàn bộ hydrated fields, phân trang và tìm kiếm đều đạt. Không khởi chạy/restart ứng dụng để thử; không cần deploy code mới để API hiện tại đọc được A2.
-FE adapter đã xác nhận DB DTO/route/count/media. Chưa thao tác trực tiếp giao diện trình duyệt trong lượt này; không coi kiểm tra adapter là browser smoke test.
