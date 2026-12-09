# Analytics API — Epic 1.1

GET /api/analytics/me/summary?days=30 (JWT; auth.fetch). days nguyên1..365, mặc định30. Cache-Control:no-store. Guest401; không nhận userId để đọc người khác.

DTO:
{
 "days":30,"timezone":"Asia/Ho_Chi_Minh","fromDate":"2026-11-10","toDate":"2026-12-09","asOf":"2026-12-09T02:00:00Z",
 "eventCount":10,"gradedCount":8,"correctCount":6,"accuracyPercent":75.0,
 "trackedDurationMs":240000,"timedEventCount":7,"studyMinutes":4.0,"durationCoveragePercent":70.0,
 "domains":[{"domain":"VOCABULARY","eventCount":5,"gradedCount":4,"correctCount":3,"accuracyPercent":75.0,"trackedDurationMs":120000,"timedEventCount":4}],
 "minimumSkillAttempts":3,
 "weakSkills":[{"domain":"VOCABULARY","skillTag":"vocab_typing","gradedCount":4,"correctCount":3,"accuracyPercent":75.0}]
}

Ví dụ minh họa, không seed số liệu. domains luôn đủ5domain VOCABULARY/GRAMMAR/LISTENING/DIAGNOSTIC/EXAM, giá trị0 nếu chưa có dữ liệu; accuracyPercent=null/omitted khi gradedCount=0. Root accuracy cũngnull/omitted khi chưa chấm. fromDate inclusive là ngàyVN hômnay-(days-1), cutoff asOf là giờserver, không lấy future events. WeakSkills chỉ có sample>=3 và accuracy<100%, tối đa5, sortaccuracy tăng/gradedCount giảm/tag tăng; lúc chưa đủ data trả[]. Tên tag giai đoạn đầu là chế độ học: vocab_typing|vocab_choice|vocab_fill|vocab_dictation, grammar_translation_vi|grammar_translation_en, listening_dictation|video_dictation. Chưa map giả sangPartTOEIC.

Bốn check/grade endpoints hiện có thêm optional durationMs (integer0..3600000): vocabword/check, grammarexercise/grade, listeningsegment/check, videocue/check. DTOcũ không gửi duration vẫn tương thích. Dùng timer active-tab, reset khi đổi câu, chốt trướcrequest để không tính latency AI/network. Trường này tự khai phía client, chỉ dùng thống kê ước lượng, KHÔNG dùng tính điểm/streak hay entitlement. Thiếu duration giữnull, không biến lượt thành phút; coverage = sốevent códuration/eventCount. UI nên ghi “Thời gian được ghi nhận”, không gọi “tổng thời gian học chính xác”.

Server tự ghi kết quả với userJWT: mỗi chấm hợp lệ1event kể cả sai/lặp; invalid400/404 và guest không ghi. Grammar unavailable: isCorrect/score null, không tính sai hoặc vào gradedCount; partial false/score50; correct100 và incorrect0. Các unit known/flagged updates ghi VOCAB_REVIEW mode=self_report,isCorrectnull (không giả đúng); chỉ sau transaction commit. reveal/progress/video playback không ghi gradingevent. Không có public POST telemetry nhận score/correct từ FE. Payload chỉmode/source/verdict/contextID cần thiết; không lưu answer/reference/email/token/key.

Recording dùng transaction nhẹ khi độc lập, hoặc savepoint NESTED khi đã có transaction chính. Event chỉ persist khi transaction chính commit; rollback sẽ bỏ event. Lỗi insert được rollback về savepoint trước khi bắt/log mã lỗi nên không làm PostgreSQL transaction chính bị aborted. Dùng một connection mỗi lượt, không giữ connection chính rồi xin thêm connection REQUIRES_NEW trong afterCommit. Strictmode chỉ dành test qua app.analytics.strict=true (mặc địnhfalse). Nếu storage/summary lỗi, summary có thể503; UI giữ riêng lỗi thống kê, không ảnh hưởng đăng nhập/học. Không dùng fallback số0 để che sự cố DB.

Migration V12__learning_events.sql. Không tự chạy dịch vụ/apply userDB; tests H2 và PostgreSQL DBtạm. Phase0 migration11.1 vẫngiữ; không đổi V13..V16 dự kiến.
