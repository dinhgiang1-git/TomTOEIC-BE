# Tổng ôn ngữ pháp — bàn giao 14/12/2026

## Trạng thái DB

PostgreSQL TomTOEIC đã ở V31. Flyway đã áp dụng riêng V32. Bảng attempts dùng FK varchar(26) theo auth.users thực tế. Đã thêm 24 ví dụ song ngữ ở vị trí 2–3 cho 12 mẫu đầu A1 qua tools/mixed_a1_examples.sql. Không tạo audio giả. Không thay đổi dữ liệu học cũ.

Hai gói content/grammar-reviewed/a1 và ../data/grammar-studio/packs/a2/a2-which-whose.pack.json qua kiểm tra Python và Java trước khi nhập cùng transaction. Gói A1 do trợ lý biên soạn và rà từng cặp chủ ngữ–động từ, chưa có chứng nhận chuyên gia. Gói A2 đã có đúng hash trong DB khi xuất CLI. Serializer của ứng dụng bỏ null khác với CLI. GrammarStudioSources nay luôn giữ null trong snapshot và manifest mẫu thứ ba dùng hai nguồn riêng. Tổng ngân hàng đã nhập cho ba bài gồm 48 MCQ và 28 câu tìm lỗi, trong đó 24 MCQ và 16 câu tìm lỗi thuộc pilot A2 có sẵn.

GrammarMixedAudit chạy trực tiếp bộ tạo đề trên PostgreSQL trong transaction chỉ đọc với chính sách JSON non_null như ứng dụng. Đủ 199/199 bài, 1.061 mẫu, 2.122 câu mặc định, không thiếu mẫu. Gồm 16 MCQ, 16 tìm lỗi và 2.090 ghép câu. Kiểm tra payload trước nộp không chứa khóa đáp án, vị trí lỗi, lời giải hoặc câu chuẩn. Cloze dùng ở lượt có seed trên nguồn MCQ. Trạng thái thiếu nguồn, manifest cũ hay thay đổi phiên bản vẫn bị chặn.

## Hợp đồng

- GET /api/grammar/lessons/{lessonId}/boss-quiz?mode=full|quick&attemptSeed=UUID. Quick cho bài có ít nhất 10 mẫu. Hai câu mỗi mẫu khi full. Chế độ quick một câu mỗi mẫu.
- POST /api/grammar/lessons/{lessonId}/weak-drill nhận patternIds trong bài và attemptSeed. Chấm chung POST /api/grammar/lessons/{lessonId}/boss-quiz/check.
- POST /api/grammar/books/{slug}/review-quiz nhận mode mixed|weak|trap, count 10/15/20, trap và attemptSeed. Weak cần JWT. Giới hạn theo nguồn thực, có thể trả ít hơn số yêu cầu. Chấm bằng POST cùng đường dẫn thêm /check.
- Quiz trả questionMix, mode, coverage, reviewSessionId ký HMAC, version và items. Client giữ nguyên reviewSessionId, version, requestId UUID, durationMs tối đa 7200000, answers khi retry. Session weak ràng buộc tài khoản. Các phiên khác public. Không gửi correctIndex hoặc điểm từ trình duyệt.
- Kết quả gồm items, byLesson, byPattern, byTrap, correct, total, passed (>=80%), crownAwarded (chỉ full đạt), pointsAwarded (1 lần đầu đạt full/bài/tài khoản). Replay không cộng điểm, mastery hay telemetry lần nữa. Chỉ lưu tóm tắt từng câu và hash yêu cầu, không lưu câu trả lời tự do. Khi JWT hợp lệ, mỗi câu tạo sự kiện GRAMMAR_GRADE và thời lượng được phân bổ theo câu. Điểm yếu là phần trăm câu sai ở lượt gần nhất của từng mẫu, ưu tiên điểm cao rồi thời gian cũ hơn. Chưa phải lịch FSRS.
- GET /api/grammar/me/boss-status?book=slug dùng JWT. lessons chứa điểm tốt nhất các lượt full, phiên bản gần nhất và số mẫu yếu. weakPatternCount toàn sách gồm cả mẫu yếu phát hiện ngoài lượt full. traps lấy từ ngân hàng và SENTENCE_ORDER. Khách dùng tiến trình cục bộ.

## Biên tập còn lại

196 bài còn lại trong content/grammar-drafts, 1.045 mẫu, 2.090 MCQ và 1.045 câu tìm lỗi dạng ứng viên. Sóng 1 còn 78 bài/407 mẫu, sóng 2 có 56/307, sóng 3 có 62/331. Tất cả đã qua kiểm tra cấu trúc Python và Java đối chiếu nguồn DB. Chưa nhập. Các phương án chủ yếu dùng đảo vị trí cụm ba từ, nhãn bẫy dựa vào cấu trúc, cần biên tập để nhắm đúng điểm ngữ pháp, loại phương án vô lý và trường hợp có nhiều trật tự đúng, kiểm tra từng lời giải, sau đó duyệt độc lập. Không coi số lượng này là câu đạt chuẩn TOEIC. Không bật cờ duyệt hàng loạt.

Từ thư mục backend, xuất nguồn mới từng sách bằng ./grammar-studio.ps1 -Mode export -Book a1 -Output target/mixed-sources (tương tự a2,b1,b2,c1). Tạo lại ứng viên bằng python tools/draft_mixed_waves.py target/mixed-sources content/grammar-drafts. Không ghi đè biên tập khác nội dung. Dùng python tools/validate_grammar_studio_packs.py content/grammar-drafts target/mixed-sources và ./grammar-studio.ps1 -Mode validate -Pack content/grammar-drafts. Chỉ đưa bản đã rà thủ công vào thư mục riêng, ghi rõ editorialReview thực tế, verified và published trước khi nhập từng gói bằng ./grammar-studio.ps1 -Mode import -Pack <file>. Công cụ nhập không chạy Flyway mặc định.

## Kiểm thử

5 kiểm thử Python, 40 kiểm thử Grammar*Test và 1 kiểm thử PG độc lập grammarStudioPacksValidateAllGuardsAndImportAtomicallyWithoutDuplicates đạt. FE báo 333/333, TypeScript và build 201 trang đạt. Chưa có kiểm thử trực quan desktop/mobile Light/Dark hoặc phiên học tài khoản thật vì ứng dụng đang tắt. Người vận hành tự chạy lại backend và FE.
