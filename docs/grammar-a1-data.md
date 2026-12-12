# Dữ liệu ngữ pháp A1

Tài liệu này ghi nhận bước nhập dữ liệu. Sau đó đã bổ sung [API đọc ngữ pháp](grammar-api.md); phần ghép FE vẫn chưa thực hiện.

Nguồn: folder `D:/WorkSpace/pirate-data/NhaiTOEIC/ngu phap a1`, gồm 43 file JSON. Mục tiêu bước này chỉ là phân tích, thiết kế bảng và nhập PostgreSQL `TomTOEIC`; không thêm endpoint hoặc ghép FE.

## Cấu trúc và số lượng nguồn

File có thể chứa một response hoặc mảng nhiều response. Tất cả response phải thành công (`success=true`, `code=200`). Phân loại theo resource, không đoán loại từ tên file:

- `lesson-list.json`: sách `a1`, tên Ngữ pháp A1, cấp độ A1, ảnh bìa, premium, bài học thử và 33 tóm tắt bài học. Nguồn không tách thành ngữ pháp TOEIC/IELTS nên lưu một sách ngữ pháp chung.
- 33 resource bài học: slug, thứ tự, tiêu đề Việt/Anh, nhóm chủ đề, available, patternCount và danh sách mẫu ngữ pháp.
- 174 response mẫu chi tiết, có 173 mẫu duy nhất. Mẫu source ID `182` trong `33.json` lặp hai lần với nội dung giống hệt; chỉ nhập một lần. Nếu bản lặp khác nội dung, importer từ chối toàn bộ lần nhập.
- Có 185 mẫu trong các bài học, nhưng chỉ 173 mẫu có chi tiết. 12 mẫu thuộc `a1-to-be` (8) và `a1-to-be-questions` (4) mới có cấu trúc, định nghĩa, nghĩa ngắn và ví dụ đầu tiên; chưa có scope/note/danh sách ví dụ đầy đủ/bài tập trong folder.

| Loại dữ liệu | Đã nhập |
| --- | ---: |
| Sách | 1 |
| Bài học | 33 |
| Mẫu ngữ pháp | 185 |
| Mẫu đủ response chi tiết | 173 |
| Mẫu chỉ có tóm tắt | 12 |
| Ví dụ | 1.050 |
| URL audio ví dụ | 2.100 |
| Bài tập Anh → Việt | 1.730 |
| Bài tập Việt → Anh | 1.730 |
| Snapshot file nguồn | 43 |

1.050 ví dụ = 173 × 6 ví dụ đầy đủ + 12 ví dụ đầu tiên của các mẫu chưa có chi tiết. `firstExample` đã có trong `examples` thì dùng cùng bản ghi, không tạo thêm bản sao. Không tự tạo bài tập cho 12 mẫu còn thiếu.

## Các bảng trong schema grammar

Tất cả khóa chính nội bộ là domain `grammar.ulid`, nền varchar(26) kiểm tra định dạng ULID. ID số của nguồn giữ tại `source_id`, không dùng làm khóa chính.

| Bảng | Vai trò |
| --- | --- |
| `grammar.import_sources` | Nguồn `grammar-book-a1`, thời điểm nhập |
| `grammar.source_files` | Tên từng file, SHA-256 và nguyên payload JSONB để đối chiếu |
| `grammar.books` | Header sách, level, ảnh bìa, premium, số bài nguồn, slug bài học thử |
| `grammar.lessons` | Sách sở hữu, slug, tiêu đề Việt/Anh, topicVi, available, thứ tự, số mẫu nguồn |
| `grammar.patterns` | Bài học sở hữu, ID nguồn, slug, cấu trúc, nghĩa ngắn, định nghĩa, scope, note, `details_loaded`, ID ví dụ đầu |
| `grammar.examples` | Mẫu sở hữu, ID nguồn, thứ tự, câu Anh/Việt, hai URL audio |
| `grammar.exercises` | Mẫu sở hữu, ID nguồn, direction, thứ tự, câu Anh/Việt, hint |
| `grammar.book_catalog` (view) | Đối chiếu số bài nguồn và số bài/mẫu/chi tiết đã nhập |

Các slug mẫu không duy nhất toàn bộ sách: nguồn có `pronouncing-s-es-endings` và `short-answers-yes-i-am-no-im-not` xuất hiện ở các bài khác nhau. Unique được đặt theo `(lesson_id,slug)` và `(lesson_id,source_id)`. Ví dụ/bài tập có unique theo mẫu + source ID. Bài tập có direction `en_to_vi` hoặc `vi_to_en`, thứ tự tách riêng cho mỗi direction.

FK kép đảm bảo `first_example_id` thuộc đúng mẫu; bài học thử thuộc đúng sách. FK này deferred để có thể nhập parent và child trong cùng transaction. Index theo parent và thứ tự hỗ trợ tra cứu sau này.

Audio lưu dưới đúng tên `audio_url` và `audio_url_female`, không gán audio mặc định thành giọng nam vì nguồn không xác nhận. Không có thông tin Anh/Mỹ để suy diễn dialect. Chỉ giữ URL, chưa tải audio/ảnh về, chưa phục vụ media hoặc xây API.

## Nhập dữ liệu

Chạy từ thư mục backend, PostgreSQL và `.env.local` đã cấu hình:

```powershell
./import-grammar.ps1 -Folder 'D:/WorkSpace/pirate-data/NhaiTOEIC/ngu phap a1'
```

Script compile vào target/classes và tạo runtime classpath, không thay jar backend đang chạy. Chạy tiến trình tạm trên loopback/cổng tự chọn, áp dụng Flyway đến V8 rồi import và thoát. Đường dẫn được truyền qua biến môi trường để giữ tiếng Việt trên Windows Java 21. Không đóng gói file nguồn vào jar.

Parser kiểm tra toàn bộ folder trước khi ghi dữ liệu: tối đa 500 file JSON trực tiếp trong folder, 10 MiB/file, tổng 64 MiB, file thường (không nhận symlink); không duyệt folder con. Kiểm tra số bài/mẫu, ID, slug và vị trí trùng, tóm tắt khớp chi tiết, cấu trúc sách khớp cấu trúc trong bài, URL media, ví dụ đầu, direction bài tập và mẫu chi tiết không có parent. Lỗi khiến toàn bộ transaction nội dung rollback. Migration Flyway là bước riêng nên có thể đã tạo bảng dù dữ liệu bị từ chối.

Nhập lại upsert bằng nguồn + slug sách, sách + slug bài, bài + ID nguồn mẫu, mẫu + ID nguồn ví dụ/bài tập. Giữ nguyên ULID. Không xóa các hàng vắng khỏi lần nhập sau; đối soát xóa là bước riêng. Response tóm tắt không ghi đè scope/note hoặc chuyển details_loaded từ true về false nếu DB đã có chi tiết trước đó. Bản ghi nguồn file cùng tên được cập nhật payload/checksum; file cũ vắng trong folder lần sau vẫn được giữ. Không sửa schema/từ vựng hay dữ liệu auth khi nhập.

## Xem trong DataGrip

```sql
SELECT * FROM grammar.book_catalog;

SELECT l.position, l.title_vi, p.id, p.source_id, p.slug,
       p.structure, p.definition, p.details_loaded
FROM grammar.lessons l
JOIN grammar.patterns p ON p.lesson_id=l.id
JOIN grammar.books b ON b.id=l.book_id
WHERE b.slug='a1'
ORDER BY l.position,p.position;

-- Các mẫu còn thiếu response chi tiết
SELECT l.slug AS lesson,p.source_id,p.slug
FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id
WHERE NOT p.details_loaded ORDER BY l.position,p.position;

-- Ví dụ và bài tập của một mẫu
SELECT * FROM grammar.examples WHERE pattern_id='<ULID_MAU>' ORDER BY position;
SELECT * FROM grammar.exercises WHERE pattern_id='<ULID_MAU>' ORDER BY direction,position;
```

## Kiểm tra

37 test backend chạy thành công, gồm 5 test parser ngữ pháp: loại trùng, giữ phần dữ liệu thiếu, phát hiện response xung đột, thiếu bài, sai direction, sai tóm tắt, URL không hợp lệ và ví dụ đầu không thuộc mẫu.

Đã áp dụng V8 qua Flyway và nhập PostgreSQL thật. Đối chiếu từng trường của 33 bài, 185 mẫu, 1.050 ví dụ và 3.460 bài tập với nguồn; kiểm tra cả 43 snapshot/checksum. Chưa có API ngữ pháp hay thay đổi FE.

Đã nhập lại cùng folder: toàn bộ ULID của nguồn, file, sách, bài, mẫu, ví dụ và bài tập giữ nguyên; số lượng không tăng. Checksum các ULID từ vựng hiện có không đổi. PostgreSQL đã kiểm tra từ chối ULID sai, ví dụ đầu thuộc mẫu khác, ví dụ trùng và direction không hợp lệ; các thao tác thử được rollback trong khối kiểm tra.

Cập nhật công cụ ở lượt A2 (10/12/2026): import-grammar.ps1 hiện chạy CLI thuần JDBC, không mở Spring Boot/cổng tạm/Flyway nữa. Folder A1 vẫn được hỗ trợ. [Hướng dẫn hiện tại](grammar-a2-data.md).
