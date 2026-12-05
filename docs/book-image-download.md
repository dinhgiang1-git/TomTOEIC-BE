# Tải ảnh và ánh xạ với database

Tool Python chỉ dùng thư viện chuẩn, đọc dữ liệu trực tiếp từ PostgreSQL qua `docker exec ... psql`. Không cần cài pip, không nhúng tài khoản/mật khẩu vào code. Cần Docker đang chạy và container PostgreSQL cho phép kết nối local bằng user đã chọn.

Chạy từ thư mục backend:

```powershell
python tools/download_book_images.py --book toeic-a1
```

Mặc định tải toàn bộ ảnh từ vựng, bìa sách và bìa chủ đề của TOEIC A1 vào `backend/storage/book-images/toeic-a1/`. Thư mục `storage` không được commit. Có thể đổi vị trí bằng `--output D:/TomTOEIC-assets`.

```powershell
# Chỉ xuất danh sách/ánh xạ, chưa tải ảnh
python tools/download_book_images.py --book toeic-a1 --plan
# Thử tải ba URL đầu tiên
python tools/download_book_images.py --book toeic-a1 --limit 3
# Chạy lại lệnh đầy đủ để tải tiếp
python tools/download_book_images.py --book toeic-a1
```

Các tùy chọn kết nối: `--container postgresql-postgres-1 --database TomTOEIC --user postgres`. Mặc định chờ 0,5 giây giữa các request, chạy tuần tự; timeout 30 giây, tối đa 15 MiB/ảnh, thử lại tối đa hai lần cho lỗi mạng/429/5xx. Không né chặn 403 hoặc tự gửi cookie trình duyệt.

## Ánh xạ

- `images/<SHA256-của-URL>.<đuôi>`: file ảnh. Nhiều từ cùng URL dùng chung file.
- `manifest.json`: `entities` giữ loại đối tượng (`word`, `unit`, `book`), ULID, tên, sách/chủ đề và URL gốc; `assets` ánh xạ URL sang đường dẫn file, SHA-256 nội dung, kích thước, trạng thái/lỗi.
- `mapping.csv`: bảng dễ mở bằng Excel, có trực tiếp `entity_id`, `label`, `unit_slug`, `source_url`, `local_path`, `sha256`, `status`.

Với dòng có `entity_type=word`, `entity_id` chính là `vocabulary.words.id`, không ghép theo tên từ hay vị trí mảng. Ví dụ tra bản ghi bằng `SELECT * FROM vocabulary.words WHERE id = '<entity_id>';`. ULID của chủ đề/sách tương ứng `vocabulary.units.id` và `vocabulary.books.id`.

Tool không đổi `words.image_url` hoặc các URL bìa. File local chưa tự trở thành URL truy cập được trên frontend. Sau này có thể upload thư mục ảnh lên storage, dùng ánh xạ ULID để gắn URL mới cho đúng bản ghi; vẫn giữ URL nguồn để đối chiếu. Không thay URL nguồn bằng đường dẫn ổ D của máy cá nhân.

Manifest được lưu sau mỗi ảnh bằng thay file nguyên tử. Chạy lại sẽ kiểm tra SHA-256 ảnh đã tải và bỏ qua file còn nguyên vẹn; ảnh thiếu/hỏng được tải lại. File HTML/trang lỗi không được nhận thành ảnh. Hỗ trợ PNG, JPEG, WebP, GIF, AVIF; SVG/định dạng khác được báo lỗi. Khi có ảnh lỗi, các ảnh còn lại vẫn được xử lý và tool trả exit code 1. CSV được xuất ở cuối mỗi lần chạy hoàn tất; nếu ngắt giữa chừng, manifest vẫn có kết quả đến ảnh gần nhất.

Mỗi sách chỉ chạy một tiến trình tải. Nếu máy bị tắt cưỡng bức để lại `.download.lock`, kiểm tra tiến trình cũ đã dừng trước khi xóa riêng file lock rồi chạy lại.

## Kiểm tra

`python -m unittest discover -s tools -p test_download_book_images.py -v` kiểm tra từ chối HTML/file quá lớn, phát hiện ảnh cache bị hỏng, chặn đường dẫn cache ra ngoài thư mục, dùng chung ảnh giữa hai ULID và tải tiếp không gọi mạng lại.

Đã chạy thử với DB thật: TOEIC A1 có 927 URL (910 từ, 16 chủ đề, một bìa sách); ba ảnh đầu tải thành công. Các ảnh còn lại được ghi trạng thái pending, chạy lệnh không có `--limit` để tải toàn bộ.
