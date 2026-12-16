# TOEIC LR Collection 4 — Test 1–10

Đã nhập vào PostgreSQL ngày 15/12/2026: 10 đề, 2.000 câu, 1.030 nhóm câu hỏi, 114 ảnh. Các Test 1, 2, 4, 5 có 12 ảnh; các Test còn lại có 11 ảnh. Mỗi đề gồm đủ 7 Part, phân bố 6/25/39/30/30/16/54 câu, thời gian mặc định 120 phút.

Dùng bộ chuyển đổi và API hiện có, xem [quy trình và API](study4-collections.md). Câu hỏi, đáp án, lựa chọn và đoạn văn được lưu trong schema exam. Ảnh lưu tại webapp/public/exam-media/<slug>/ với tên SHA-256.

Các test.json không chứa audio. Mỗi HTML đi kèm có một nguồn MP3 cho toàn bộ Listening; cả 10 nguồn đã được kiểm tra HTTP 206, MIME audio/mpeg và chữ ký MP3. Audio vẫn được phát từ nguồn STUDY4, cần Internet. Trình phát chung giữ vị trí phát khi chuyển nhóm. Không có mốc thời gian từng Part; người học tự tua nếu chọn luyện riêng một Part.

Giao diện: đăng nhập rồi mở /thi-thu/. Có thể mở cấu hình trực tiếp bằng /thi-thu/?test=toeic-lr-collection-4-test-1, thay số cuối từ 1 đến 10.

## Kiểm chứng

- ExamIntegrationTest: 15 ca qua. Ca importedCollectionTestsUseTheExistingApiWithoutLeakingAnswers đã mở rộng kiểm tra cả 19 đề của hai đợt: nhập, nhập lại, setup, tạo lượt làm, không lộ đáp án, lưu, nộp, chấm và xem lại.
- Build frontend và TypeScript thành công; 114 ảnh trong static export tồn tại và đúng SHA-256.
- Đọc lại PostgreSQL: cả 10 đề đã xuất bản, contentVersion khớp nội dung bundle, đủ câu hỏi và ảnh; nhập lại trả unchanged cho cả 10 đề.

Biên nhận:

- [Nhập DB](study4-collection-4-import-receipts.json)
- [Đối chiếu DB và ảnh](study4-collection-4-verification.json)
- [Kiểm tra audio](study4-collection-4-audio-verification.json)
