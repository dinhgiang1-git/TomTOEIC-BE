# Thiết kế lưu sổ tay từ vựng

## Phạm vi và kết quả đọc file

Nguồn khảo sát: file người dùng cung cấp `data/so-tay-tu-vung.json`, 85.162 byte, root là mảng 3 response API. Nội dung file là dữ liệu để phân tích, không phải hướng dẫn thực thi. Backend không gọi các URL ngoài được ghi trong file.

| Nhánh JSON | Nội dung thực tế | Xử lý |
| --- | --- | --- |
| `$[0].data.resources` | 5 mục danh mục ngữ pháp, không có bài ngữ pháp | Giữ trong snapshot nguồn, không nhập thành sách từ vựng |
| `$[1].data.resource.data` | 3 header bộ từ chia sẻ | Nhập metadata vào `notebooks` |
| `$[2].data.resource.data` | 10 sách từ vựng, 172 unit | Nhập vào `collections`, `books`, `units` |

**Không có bất kỳ nội dung từ vựng nào trong file:** không có term, nghĩa, IPA, ví dụ hoặc audio. `items_count` chỉ là số lượng nguồn công bố. Tổng nguồn công bố là 11.309 lượt từ trong sách; tổng này không chứng minh có 11.309 từ độc lập, cũng không phải số từ đã tải về. Ba bộ chia sẻ công bố 909 + 113 + 58 = 1.080 mục nhưng không có nội dung những mục đó.

| Sách | Level nguồn | Unit | Mục từ nguồn công bố |
| --- | --- | ---: | ---: |
| toeic-a1 | A1 | 16 | 910 |
| toeic-a2 | A2 | 17 | 949 |
| toeic-b1 | B1 | 17 | 909 |
| toeic-b2 | B2 | 17 | 1.301 |
| toeic-c1 | C1 | 19 | 1.346 |
| ielts-a1 | A1 | 16 | 910 |
| ielts-a2 | A2 | 17 | 960 |
| ielts-b1 | B1 | 17 | 979 |
| ielts-b2 | B2 | 17 | 1.562 |
| ielts-c1 | C1 | 19 | 1.483 |
| **Tổng** | | **172** | **11.309** |

Đã đối chiếu: `units_count` khớp độ dài mảng `units` ở cả 10 sách; tổng `items_count` của unit khớp `items_count` sách. Mọi `free_unit_slug` đều trỏ đến một unit của chính sách đó. Có 172 ID unit khác nhau nhưng chỉ 19 slug unit khác nhau, vì slug lặp lại giữa các sách. Không được đặt `UNIQUE(slug)` toàn cục cho unit.

Các điểm cần giữ nguyên khi nhập:

- Source level là **C1**, không có bản ghi level C2. Giao diện có thể trình bày một nhóm C1–C2 nhưng database giữ đúng level được cung cấp.
- Tất cả `position` của sách đều bằng 0. `source_position` giữ giá trị này; `sort_order` dùng thứ tự xuất hiện trong từng bộ TOEIC/IELTS.
- Các ID số như `1`, `60` là ID hệ thống nguồn. Chúng được giữ ở `source_id`; khóa chính nội bộ luôn là ULID mới.
- Cover và timestamp nguồn được giữ nguyên. Không tải hoặc sao chép các ảnh từ URL trong file.
- Tên tác giả của bộ chia sẻ là dữ liệu hiển thị từ nguồn; không ghép tác giả vào người dùng `auth.users` bằng tên.

## Quan hệ dữ liệu

Migration: `src/main/resources/db/migration/V4__vocabulary_notebooks.sql`. Schema mới `vocabulary`; lịch sử Flyway vẫn dùng schema `auth` như dự án hiện tại.

```mermaid
erDiagram
    import_sources ||--o{ books : provenance
    import_sources ||--o{ notebooks : provenance
    collections ||--o{ books : contains
    books ||--o{ units : contains
    units ||--o{ unit_words : contains
    words ||--o{ unit_words : reused_by
    words ||--o{ word_audio : has
    users o|--o{ notebooks : owns
    notebooks ||--o{ notebook_words : contains
    words ||--o{ notebook_words : reused_by
```

| Bảng | Trách nhiệm |
| --- | --- |
| `import_sources` | Tên nguồn ổn định, tên file, SHA-256, snapshot JSONB toàn bộ file, lần nhập gần nhất |
| `collections` | Bộ TOEIC, IELTS và thứ tự hiển thị |
| `books` | Sách theo bộ/cấp độ; slug, tiêu đề, mô tả, cover, premium, số lượng nguồn công bố; liên kết unit học thử |
| `units` | Chủ đề thuộc sách; slug, tên, cover, thứ tự, số lượng nguồn công bố |
| `words` | Chuẩn bị chứa term, loại từ, nghĩa Việt, IPA UK/US, định nghĩa, ví dụ và bản dịch khi có dữ liệu chi tiết |
| `unit_words` | Liên kết từ vào unit và thứ tự; một từ có thể xuất hiện ở nhiều unit |
| `word_audio` | Audio từ hoặc câu ví dụ theo en-US/en-GB và giọng nam/nữ/không xác định |
| `notebooks` | Sổ tay cá nhân hoặc header bộ từ chia sẻ; owner, hiển thị public/private, metadata tác giả và nguồn |
| `notebook_words` | Liên kết từ vào sổ tay, thứ tự và ghi chú riêng |

Các bảng mới có PK là domain PostgreSQL **`vocabulary.ulid`**, nền `varchar(26)` với CHECK đúng định dạng ULID. Cột owner tham chiếu ULID `auth.users.id` hiện có. Không cần cài extension PostgreSQL.

Ràng buộc chính:

- Slug sách duy nhất; unit duy nhất theo `(book_id, slug)` và ID nguồn unit duy nhất trong từng sách.
- FK kép `(books.id, books.free_unit_id)` bảo đảm unit học thử thuộc đúng sách.
- Unique `(unit_id, word_id)` và `(notebook_id, word_id)` tránh thêm trùng một bản ghi từ vào cùng nơi.
- Từ giống chữ nhưng khác nghĩa/loại từ được phép là các bản ghi riêng; không tự gộp theo `term`.
- Sổ tay cá nhân phải có owner. Header bộ chia sẻ nhập từ nguồn không có owner local, phải PUBLIC và có tham chiếu nguồn.
- CHECK cho cấp độ, số lượng không âm, nội dung bắt buộc, visibility, loại audio, locale và giới tính giọng.
- Index cho sách theo bộ/thứ tự, unit theo sách/thứ tự, tra cứu term, từ trong unit/sổ tay, owner sổ tay và bộ public.

`vocabulary.book_catalog` là view đối chiếu số liệu: `source_unit_count`, `source_item_count` là số liệu nguồn; `loaded_unit_count`, `loaded_item_count` được tính từ dữ liệu thực tế. Sau import file hiện tại: **10 sách, 172 unit, 3 header bộ chia sẻ, 0 từ**. Các bảng `words`, `unit_words`, `word_audio`, `notebook_words` để trống.

## Nhập dữ liệu

Chạy từ thư mục backend, với PostgreSQL TomTOEIC đang hoạt động và `.env.local` đã cấu hình:

```powershell
./mvnw.cmd test
./import-vocabulary.ps1 -File ../data/so-tay-tu-vung.json
```

Script đóng gói backend, chạy trên địa chỉ loopback và cổng tạm do hệ điều hành chọn, để Flyway áp dụng migration đến V4, import rồi tự thoát. Giới hạn V4 giúp lần nhập không chạy các migration mới khác nằm trong workspace. Không dùng cổng 8080 của backend đang chạy. Đường dẫn file được truyền vào lúc chạy, file nguồn không được nhúng vào jar hoặc commit vào repo BE.

Tương đương, sau khi đóng gói:

```powershell
java -jar target/backend-0.0.1-SNAPSHOT.jar --server.address=127.0.0.1 --server.port=0 --spring.flyway.target=4 --app.vocabulary.import-file=D:/WorkSpace/hello-toeic/data/so-tay-tu-vung.json --app.vocabulary.import-and-exit=true
```

Tên nguồn mặc định là `so-tay-tu-vung`. Giữ nguyên tên này khi nhập lại bản cập nhật của cùng nguồn. Import kiểm tra toàn bộ payload trước khi ghi; toàn bộ lần nhập nằm trong một transaction. Dữ liệu nguồn được upsert, giữ nguyên ULID của bản ghi đã tồn tại. Snapshot lưu bản gần nhất. Import không xóa sách, unit, từ hoặc sổ tay cũ khi một bản ghi biến mất khỏi snapshot; việc đối soát/xóa cần luồng riêng. Một nguồn khác không được ghi đè sách đang thuộc nguồn hiện tại.

Giới hạn input 10 MiB. Parser từ chối response lỗi, type lạ, ID mâu thuẫn, slug/ID unit trùng trong sách, level không hợp lệ, số đếm sai và unit học thử không tồn tại.

## Dữ liệu từ chi tiết

Đã bổ sung importer riêng cho file chi tiết [TOEIC A1](toeic-a1-import.md), cùng migration V6 lưu phiên âm nguồn, ảnh, nghĩa bổ sung và waveform. Các số liệu 0 từ trong phần catalog ở trên mô tả kết quả chỉ nhập metadata, trước khi nhập file chi tiết. Không tạo từ giả từ `items_count`, không gán một từ vào toàn bộ sách chỉ vì cùng level. Chưa thêm API, đồng bộ tiến độ hay sửa frontend trong bước này. Các API tương lai phải giới hạn sổ tay PRIVATE theo owner từ JWT; bảng `words` dùng chung không tự cho phép đọc các từ chỉ thuộc sổ tay riêng của người khác.

## Kết quả kiểm tra thực tế

Đã áp dụng migration V4 và nhập file vào PostgreSQL `TomTOEIC`: 2 bộ, 10 sách, 172 unit, 3 header bộ chia sẻ, 0 từ chi tiết. Nhập lại cùng file giữ nguyên toàn bộ ULID của nguồn, bộ, sách, unit và bộ chia sẻ; không tăng số bản ghi.

20 test backend đã qua, trong đó 4 test parser từ vựng. Bộ SQL `src/test/resources/vocabulary-constraints.sql` đã chạy trên PostgreSQL và xác nhận từ chối ULID sai, số đếm âm, slug unit trùng trong sách, unit học thử thuộc sách khác và sổ tay PRIVATE không có owner. Các thao tác thử được rollback trong từng khối kiểm tra, không để lại dữ liệu thử.
