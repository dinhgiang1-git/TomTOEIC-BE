# Nhập TOEIC LR Collection từ STUDY4

Đã nhập 9 đề người dùng cung cấp: Collection 1 Test 2–3 và Collection 3 Test 4–10. Tổng cộng 1.800 câu, 927 nhóm, 99 ảnh; mỗi đề gồm đủ 7 Part, thời gian mặc định 120 phút. Dữ liệu câu hỏi, lựa chọn, đáp án và đoạn văn được lưu qua ExamStore vào schema exam của PostgreSQL; ảnh giải mã từ JSON nằm trong webapp/public/exam-media/<slug>/ và được đặt tên bằng SHA-256.

## Audio của các đề này

Các test.json không chứa audio, dù missingMedia rỗng. Mỗi HTML gốc đi kèm có một audio Listening đầy đủ. Bộ chuyển đổi lấy đúng nguồn audio trong thẻ audio/source của HTML tương ứng; chỉ chấp nhận HTTPS trên subdomain study4.com và đường dẫn MP3. Thiếu nguồn hoặc nguồn không rõ ràng sẽ dừng chuyển đổi. Cả 9 URL đã được kiểm tra HTTP 206, MIME audio/mpeg và chữ ký MP3 ngày 15/12/2026.

Audio vẫn được phát từ máy chủ nguồn, cần Internet. Không có mốc thời gian từng Part trong dữ liệu. Trình phát chung không khởi động lại khi đổi nhóm; khi luyện riêng một Part, người học tua tới hướng dẫn của Part đó. Các đề có audio từng nhóm tiếp tục dùng trình phát từng nhóm hiện có. Dữ liệu nguồn chỉ có đáp án đúng, không có transcript hay lời giải chi tiết; không tạo thêm nội dung lời giải.

## Nhập lại

Chạy từ backend, thay SOURCE bằng đường dẫn test.json thực tế và SLUG bằng slug đề:

```powershell
python tools/import_study4_exam.py 'SOURCE/test.json' --output 'content/exams/SLUG/exam.json' --media-dir '../webapp/public/exam-media'
./exam.ps1 -Mode validate -Path 'content/exams/SLUG/exam.json'
./exam.ps1 -Mode import -Path 'content/exams/SLUG/exam.json' -AllowPublish
```

Nhập cùng nội dung trả về unchanged; không tạo đề trùng. Nội dung thay đổi vẫn tuân theo cơ chế expectedVersion của ExamStore.

## API và giao diện

Dùng API hiện có để giữ thống nhất lịch sử, lưu đáp án và chấm điểm trên máy chủ. Các endpoint cần JWT:

- GET /api/exams: danh sách đề đã xuất bản, không trả đáp án.
- GET /api/exams/{slug}/setup: cấu hình Part, số câu, thời gian và lượt làm đang tiếp tục.
- POST /api/exams/{slug}/attempts: tạo lượt làm; body gồm requestId UUID, parts tùy chọn và durationMinutes tùy chọn.
- GET /api/exams/attempts/{id}: lấy nội dung lượt làm, không lộ đáp án.
- PUT /api/exams/attempts/{id}/answers: lưu đáp án có expectedRevision.
- POST /api/exams/attempts/{id}/submit: chấm điểm.
- GET /api/exams/attempts/{id}/review: xem đáp án sau khi nộp.

Giao diện: /thi-thu/; mở trực tiếp cấu hình một đề bằng /thi-thu/?test=toeic-lr-collection-3-test-10. Đăng nhập để xem các đề đã nhập.

## Kiểm tra

- ExamIntegrationTest: 15 ca qua, trong đó một ca kiểm tra cả 9 bundle thực qua nhập, nhập lại, setup, tạo lượt làm, giữ kín đáp án, lưu, nộp, chấm và xem lại.
- Frontend exams/exam-room: 25 ca qua, gồm nhận diện audio chung và chặn phát khi hết giờ.
- test_study4_import.py: 3 ca qua, kiểm tra trích xuất audio, gắn vào Listening và từ chối nguồn thiếu/không tin cậy.
- TypeScript: qua.
- PostgreSQL: đọc lại đầy đủ 9 đề; contentVersion khớp bundle; 99 ảnh tồn tại và đúng SHA-256; nhập lại trả unchanged cho cả 9 đề.

Biên nhận nhập và kiểm chứng DB: docs/study4-collections-import-receipts.json và docs/study4-collections-verification.json.
