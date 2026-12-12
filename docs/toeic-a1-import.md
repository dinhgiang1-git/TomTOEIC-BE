# Dữ liệu chi tiết TOEIC A1

File `data/Từ vựng TOEIC/A1.json` gồm 17 response: một header sách `toeic-a1` và 16 response chủ đề. Có 910 từ, 1.118 nghĩa bổ sung, 910 URL ảnh và 3.640 URL audio kèm waveform. Đây là nội dung riêng của TOEIC A1; không tự gán sang IELTS A1 hoặc sách khác.

## Quan hệ và mapping

`collections (TOEIC) → books (toeic-a1) → units → unit_words → words`.

| Trường nguồn | Nơi lưu |
| --- | --- |
| `word`, `pos`, `meaning` | `words.term`, `part_of_speech`, `meaning_vi` |
| `reading`, `image` | `words.reading`, `image_url` |
| `example`, `example_meaning` | `words.example_en`, `example_vi` |
| `extra_meanings[]` | `word_additional_meanings`, giữ thứ tự và loại từ |
| `audio`, `audio_female` | `word_audio`, loại WORD |
| `audio_example`, `audio_example_female` | `word_audio`, loại EXAMPLE |
| Bốn trường waveform tương ứng | `word_audio.waveform` (JSONB) |
| Vị trí từ trong mảng items | `unit_words.sort_order` |

Nguồn không ghi rõ Anh/Mỹ nên locale audio là `und`, phiên âm giữ tại `reading`, không điền `ipa_us` hay `ipa_uk`. Audio có hậu tố `_female` lưu FEMALE; audio mặc định lưu UNKNOWN vì nguồn không xác nhận giới tính. Chỉ lưu URL, không tải ảnh/audio về máy. Snapshot JSON gốc được giữ trong `import_sources`.

## Nhập và nhập lại

Từ thư mục backend:

```powershell
./import-vocabulary-book.ps1 -File '../data/Từ vựng TOEIC/A1.json'
```

Cần nhập catalog trước bằng `import-vocabulary.ps1`. Import chi tiết yêu cầu sách và đủ các unit đã tồn tại, khớp ID nguồn, cấp độ và số từ. Input tối đa 64 MiB. Toàn bộ dữ liệu được kiểm tra trước khi ghi, và ghi trong một transaction.

Script hiện compile và xây runtime classpath, chạy VocabularyBookTool thuần JDBC; không khởi chạy Spring Boot/web server hoặc Flyway. Hỗ trợ -Mode inspect/verify/import, mặc định import. Chi tiết công cụ và đối soát mới tại toeic-a2-import.md. Đường dẫn tiếng Việt truyền qua biến môi trường để tránh mất ký tự trên Windows Java 21. File dữ liệu không được nhúng vào backend.

Không có ID cho từng từ trong nguồn. Khóa nguồn được tạo từ ID chủ đề và SHA-256 của từ + loại từ (chuẩn hóa NFKC, chữ thường), thuộc nguồn `vocabulary-book-toeic-a1`. Sửa nghĩa/ví dụ hoặc đổi thứ tự không làm đổi ULID. Hai mục trùng từ + loại từ trong cùng chủ đề bị từ chối để tránh gộp nhầm. Sửa chính tả từ hoặc loại từ tạo bản ghi mới.

Nhập lại upsert từ, nghĩa bổ sung, audio và liên kết. Chỉ đối soát/xóa liên kết của chính nguồn import; không xóa bản ghi từ có thể đang được sổ tay tham chiếu. Khi một từ bị bỏ khỏi file, bản ghi từ cũ vẫn được giữ, nhưng không còn thuộc chủ đề thông qua nguồn này.

## Tra cứu từ của một quyển

```sql
SELECT u.slug AS unit_slug, u.title, w.term, w.part_of_speech,
       w.reading, w.meaning_vi, w.example_en, w.example_vi
FROM vocabulary.books b
JOIN vocabulary.units u ON u.book_id = b.id
JOIN vocabulary.unit_words uw ON uw.unit_id = u.id
JOIN vocabulary.words w ON w.id = uw.word_id
WHERE b.slug = 'toeic-a1'
ORDER BY u.sort_order, uw.sort_order;
```

Thay slug bằng `toeic-a2` để tra sách A2 sau khi có file chi tiết A2. Metadata A2 đã có, nhưng file A1 không cung cấp nội dung từ A2. Chưa thêm API hay giao diện ở bước này.

## Kết quả kiểm tra

Đã áp dụng V6 và nhập vào PostgreSQL `TomTOEIC`: TOEIC A1 có đủ 16 chủ đề, 910 từ và 910 liên kết chủ đề–từ; 1.118 nghĩa bổ sung; 3.640 audio, mỗi waveform có 80 mẫu. Từng chủ đề khớp số từ công bố. Chín sách còn lại chưa có từ chi tiết.

Nhập lại cùng file giữ nguyên toàn bộ ULID của sách, chủ đề, từ, liên kết, nghĩa bổ sung và audio; số bản ghi không tăng. Đã so sánh hash của toàn bộ các ID trước và sau. Bộ 26 test backend chạy thành công, gồm 6 test parser file sách và 4 test parser catalog.
