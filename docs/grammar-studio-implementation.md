# Grammar Mastery Studio — kết quả triển khai

## Phạm vi hoàn thành

Đọc lại bản kế hoạch cập nhật ngày13/12/2026: Phase2 hiện dùng CLI đọc DB và pack theo bài, không bắt buộc AI/provider. Đã phối hợp FE triển khai Phase1 và nền tảng Phase2–3, cùng pilot đầy đủ `a2-which-whose`. Xem [contract](grammar-studio-api.md) và [FE report](../../docs/GRAMMAR_STUDIO_FE_IMPLEMENTATION.md).

- Phase1 FE: Word Tiles từ dữ liệu VI→EN, dịch ngược với language=en, giữ EN→VI, highlight theo blueprint/fallback theo mẫu, che nghĩa, giọng/tốc độ, header/sidebar và các mode giữ draft.
- BE: blueprint public/admin/CAS, MCQ mở nguồn example hoặc exercise, safe cloze/error DTO và server check, Boss2 câu/mẫu với full coverage/version/check cả lượt, không tin client score. Chỉ trả đáp án sau submit ở các bài kiểm tra; quick check là warmup local không tính điểm.
- CLI `grammar-studio.ps1`: export/validate/import/status, whole-lesson source SHA, all-pack validation trước ghi, atomic transaction, stable sourceKey/ULID và no-op reimport. PostgreSQL advisory lock cho nhập pack, shared pattern locks; không sửa nội dung nguồn hoặc learner progress.
- Migration V28 additive đã được kiểm thử trên DB test rồi áp vào DB người dùng qua explicit `-ApplyMigration`, theo bước import pilot trong kế hoạch cập nhật. Không chạy lại ứng dụng/HTTP listener/Docker/tunnel; không gọi AI.

## Pilot đã nạp

Book a2, lesson `a2-which-whose`, ID `01M9EYZ034WTX8ZRW0NV3MA0TZ`.

-4 blueprint,24 MCQ (đồng thời24 cloze),16 error spots,1 Boss manifest8 câu (2/mẫu).
- File pack: [a2-which-whose.pack.json](../../data/grammar-studio/packs/a2/a2-which-whose.pack.json).
- File authoring: `backend/tools/build_which_whose_pilot.py`, chỉ đọc source đã export, không AI/network.
- Từng đáp án có giải thích riêng, blueprint neo example thật và spans UTF-16 đúng; MCQ/error dùng cả example/exercise thật. Không dùng ví dụ Which bus goes… làm đáp án sai chỉ vì khác mẫu: đó vẫn có thể là câu đúng.
- Kiểm tra chỉ đọc qua actual controllers/store:24 cloze +16 error +Boss8 đúng nhất quán; nhập lại cùng pack deepEqual IDs/revisions/DTO. Chỉnh blueprint chủ ngữ/động từ có thật được upsert có revision, không sinh câu trùng. Không cộng XP/events hoặc gửi grade vào tài khoản thật.

## Kiểm chứng

- H2:35 targeted cases PASS (Studio8 +Validator4 +GrammarAPI8 +Grading6 +Parser9). Kiểm tra JWT/admin/no-store, hide answers, source/revision stale, exact repair, coverage shortage, duplicate/client-score rejection, surrogate/word boundaries, normalized options, capitalization/a-an leaks, closed contractions và opaque tile IDs.
- PostgreSQL:4 targeted cases PASS trên DB tạm riêng: Studio/V28/7 guard groups/rollback/reimport; MCQ cũ; book-shelf metadata; migrate rỗng và nâng cấpV11. Chỉ xóa DB test do test tạo, không xóa QA/user DB.
- FE244 tests, TypeScript và static build201 trang PASS. Actual FE adapters29 mocked GETs +4 blueprint SSR khớp24 MCQ/24 cloze/16 error/Boss8 và highlight spans.
- Browser FE Phase1 trên dịch vụ đang chạy:360/1440 VI/Dark, chuyển mode giữ draft/tiles, che nghĩa/giọng hoạt động, không tràn ngang. BE đang chạy vẫn phiên bản cũ; không claim API Studio mới đã smoke live trước restart. Không đo <50ms/CLS hoặc đủ mọi theme/language; structural validators không chứng minh ngôn ngữ duy nhất98%.

## Độ phủ và phần tiếp theo

Đã export nguồn đủ5 sách/199 bài/1.061 mẫu/6.306 ví dụ/20.980 bài dịch vào target/grammar-studio theo bài. Các mode deterministic dùng dữ liệu sẵn, nhưng nội dung pack mới chỉ phủ4/1.061 mẫu trong1/199 bài pilot. Chưa tuyên bố phủ pack toàn bộ A1→C1–C2. Kế hoạch yêu cầu nghiệm thu bài mẫu trước khi nhân rộng các lô5–10 bài; cần kiểm duyệt ngôn ngữ từng bài, không nhân bản máy móc câu nhiễu để đạt số lượng.

Phase4 đồng bộ tài khoản/grammar FSRS là phần Mở rộng trong kế hoạch, chưa triển khai. Tiến độ browserV2 giữ tương thích và completedModes/quickCheck/crown không tự cấp mastery/XP. Không có crown server persisted hoặc account sync giả.

Người dùng tự restart BE bằng lệnh/profile đang dùng để nạp API mới và reload FE; agent không tự chạy. Sau đó có thể nghiệm thu pilot tại `/ngu-phap/a2/?book=a2&lesson=a2-which-whose`.
