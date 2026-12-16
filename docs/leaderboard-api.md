# Leaderboard API contract

Base `/api/leaderboard`. Hai loại duy nhất: `points` (Tổng điểm) và `streak` (Chuỗi ngày học). Dữ liệu thật; không tạo người tham gia mẫu.

## Read

`GET /api/leaderboard?type=points` hoặc `?type=streak` (mặc định points), public. Nếu có JWT hợp lệ trả thêm vị trí bản thân trong cùng response:

```json
{
  "type":"points",
  "timezone":"Asia/Ho_Chi_Minh",
  "asOfDate":"2026-12-09",
  "totalParticipants":12,
  "top":[{"rank":1,"userId":"ULID","displayName":"Tên hiển thị","avatarUrl":"https://...","totalPoints":12,"currentStreak":3}],
  "me":{"rank":11,"userId":"ULID","displayName":"Tên tôi","avatarUrl":"https://...","totalPoints":1,"currentStreak":1}
}
```

Guest `me=null` (có thể bỏ field vì Jackson non_null). User chưa có kết quả hợp lệ: me có điểm/streak=0, rank=null. top tối đa 15; totalParticipants chỉ đếm user active có ít nhất một điểm. Không trả email, googleSubject hoặc thông tin phiên. Avatar có thể null/omitted. User deactivated bị loại khỏi top/rank. Ngày và asOfDate do server lấy theo Asia/Ho_Chi_Minh.

Rank là vị trí thứ tự ổn định (1,2,3...), không đồng hạng: points sắp totalPoints DESC, currentStreak DESC, userId ASC; streak sắp currentStreak DESC, totalPoints DESC, userId ASC. Self rank dùng toàn bộ người tham gia, không chỉ Top 15. Sai type =>400. Response no-store. Không có endpoint ghi số điểm.

## Điểm và streak

- Chỉ user JWT hợp lệ mới được ghi nhận. Guest vẫn học/chấm bình thường nhưng không cộng điểm; không nhập điểm localStorage cũ.
- Grammar: `POST /api/grammar/exercises/{exerciseId}/grade` kết quả verdict=correct do server chấm exact hoặc AI -> +1 **lần đầu** cho user + exerciseId.
- Listening: `POST /api/listening/lessons/{lessonId}/segments/{segmentId}/check` kết quả correct=true do server so khớp với nội dung hiện hành -> +1 **lần đầu** cho user + wordId (segmentId), dùng cùng nhóm VOCABULARY với các chế độ từ vựng; không nhân điểm khi chuyển màn học/mode hoặc segment có nhiều lesson.
- FE thêm Authorization Bearer khi đã đăng nhập, guest không gửi. Shape response của hai API chấm giữ nguyên.
- Chấm sai, partial, unavailable, reveal transcript, tự đánh dấu đã thuộc, PUT progress, replay audio, matching hoặc flashcard tự đánh dấu: KHÔNG cộng điểm/streak. Không tin score, completed hoặc timestamp do frontend gửi.
- Streak: có ít nhất một lần **trả lời đúng được server xác minh** trong ngày VN. Ôn lại câu đã đúng vẫn ghi nhận ngày học nhưng không thêm điểm. Gửi lặp cùng ngày không nhân ngày/điểm. Người dùng không được cung cấp ngày ghi nhận; không thể backdate.
- currentStreak là chuỗi ngày liên tiếp kết thúc hôm nay hoặc hôm qua. Nếu ngày gần nhất trước hôm qua thì streak=0. Học nhiều lần một ngày vẫn một ngày.
- Điểm là học tập tích lũy, không phải điểm thi chống gian lận: hiện nội dung và đáp án tham khảo được mở cho tự học. Server xác minh câu trả lời và chống cộng lặp, nhưng không thể chứng minh người dùng không xem đáp án trước.
- Chỉ ghi nhận kể từ khi triển khai; không suy diễn kết quả quá khứ từ progress tự báo.

## Implementation status

**READY — backend đang chạy trên 8080, migration V10 đã áp dụng.** 77 test backend chạy thành công, gồm 9 test leaderboard mới. Đã kiểm tra PostgreSQL thật qua HTTP: chấm sai không có điểm; bốn request đúng đồng thời chỉ một điểm; gõ từ/choice/dictation và Listening gộp cùng word; hai lần chấm ngữ pháp chỉ một điểm; top/self/guest và dữ liệu không có email đúng contract. Không sửa webapp.

**Browser QA đã hoàn tất; cleanup đang chờ xác nhận trực tiếp của người dùng:** đã tạo một tài khoản tên rõ `QA Leaderboard Temporary` để kiểm tra, hiện có 2 điểm/1 ngày (từ vựng + ngữ pháp). Login nằm duy nhất trong file local ignored `D:/WorkSpace/TomTOEIC/outputs/leaderboard-smoke-account.json`, không đưa password/JWT vào chat hoặc docs. FE đã logout sau kiểm tra. Lệnh xóa QA đã bị auto-review từ chối vì chưa có xác nhận xóa trực tiếp từ người dùng; lệnh chưa thực thi, tài khoản và file login vẫn còn. Chỉ thực hiện cleanup sau khi được người dùng chấp thuận. Không dùng tài khoản này làm dữ liệu mẫu hay giữ trên bảng thật.

## Từ vựng — cộng điểm ngay trong MVP

`POST /api/vocabulary/words/{wordId}/check`, **bắt buộc JWT**, body `{mode:"typing"|"choice"|"fill"|"dictation",answer:string}`.

Response `{correct:boolean,referenceAnswer:string,pointsAwarded:0|1}`. Guest tiếp tục luyện local, không có điểm. Chỉ nhận từ thuộc sách công khai; không thể dùng ID từ riêng của người khác. answer bắt buộc <=2000 ký tự. Sai mode/không có ví dụ phù hợp cho fill/dictation =>400. Sai word =>404.

- typing: so với term DB, chuẩn hóa NFKC/lowercase/apostrophe/whitespace, không bỏ dấu tiếng Việt.
- choice: so với meaning_vi DB, cùng chuẩn hóa trên. Client gửi nội dung option đã chọn, không gửi chỉ số hoặc correct flag.
- fill: so với term, yêu cầu ví dụ DB có chứa nguyên term theo boundary như FE. Không cho bật fill tùy ý cho từ không có chỗ trống hợp lệ.
- dictation: so với example_en; chuẩn hóa như FE nghe-chép (bỏ Unicode punctuation, normalize NFKC, lowercase, whitespace). Yêu cầu có câu ví dụ. Đây là dictation câu ví dụ, không phải gõ riêng term.

Điểm +1 **tối đa một lần cho cùng wordId/user, gộp mọi mode và cả Listening audio_sentence**. Chuyển từ choice sang typing/dictation hoặc nghe lại qua /api/listening không nhân điểm của cùng từ. Grammar dùng nhóm điểm riêng +1/exerciseId. Correct lặp ở ngày khác được coi là ôn tập cho streak, vẫn 0 điểm mới.

Vocabulary check có thể dùng answer tham khảo để đối chiếu khi sai; endpoint này là tự học, không giấu đáp án cho kỳ thi.

## Cách ghi nhận và giới hạn thực tế

V10 tạo schema `leaderboard`, bảng `awards` (unique user/kind/content) và `activity_days` (unique user/day), ID nội bộ ULID. Ghi điểm/ngày trong một transaction, khóa hàng auth.user trước khi kiểm tra/insert để serialize các request của cùng user; unique constraints là lớp bảo vệ thêm. Tổng điểm tính từ số award, không có biến đếm frontend có thể ghi. Kết quả leaderboard đọc cùng snapshot REPEATABLE_READ để top/self/count nhất quán.

Timestamp lấy từ clock server; ngày chuyển bằng ZoneId Asia/Ho_Chi_Minh. SQL nhóm các ngày liên tiếp, vẫn giữ chuỗi qua buổi sáng nếu hôm qua đã học. Chuỗi bị đứt khi cả hôm nay và hôm qua không có kết quả đúng. User bị deactivated không được ghi nhận mới và không xuất hiện trên bảng; không xóa lịch sử điểm khi chỉ deactivated.

Không đặt giới hạn điểm mỗi ngày hoặc thêm loại bảng nào khác. Điểm chỉ phát sinh từ các câu được server chấm đúng kể từ V10, không backfill dữ liệu cũ. Không có endpoint client báo score/correct/ngày học. Không có leaderboard thử thách/đấu trí, AI scoring không bảo đảm chống gian lận kỳ thi, không đo thời gian nghe hoặc shadow recording để cấp điểm.

Test tích hợp kiểm tra mốc 16:59:59Z → 17:00:01Z (23:59:59 → 00:00:01 VN), ôn lại qua ngày, ngày hôm qua vẫn giữ streak, bỏ ngày làm streak về 0, Top 15/self ngoài Top 15, thứ tự hai bảng khác nhau, tie ổn định, user inactive, từ private không được dùng, mode sai và concurrent inserts. Test database H2 riêng; SQL tính streak và ghi nhận giao dịch cũng đã được kiểm tra qua PostgreSQL thật.

## Kết quả browser QA và cleanup

FE báo đã kiểm tra đăng nhập bằng tài khoản QA: khởi đầu 2 điểm/1 ngày; câu ngữ pháp mới lên 3; Viết lại/Check vẫn 3; gõ từ afraid lên 4; hai bảng và self rank đúng. FE đã logout. Backend không thay đổi webapp. Kết quả server độc lập gồm 77 tests và HTTP thật trên PostgreSQL đã qua như phía trên.

**Cleanup chưa thực hiện:** auto-review đã từ chối xóa account QA `01M9BA1YXEFQEPQAM946ACJRRM` + awards/activity/progress/sessions và file `outputs/leaderboard-smoke-account.json` vì chưa có human authorization trực tiếp cho thao tác xóa không khôi phục. Không đổi cách xóa hoặc ẩn tài khoản để lách từ chối. Đang xin xác nhận người dùng. Giữ nguyên dữ liệu người dùng thật (bao gồm TOEIC Tom).

## Quyết định người dùng

Người dùng đã yêu cầu trực tiếp: **không xóa tài khoản QA**. Giữ nguyên tài khoản QA, điểm/ngày học/tiến độ/phiên và file login local ignored. Không xin lại hay thực hiện cleanup tự động. Các ghi chú chờ cleanup phía trên là lịch sử trước quyết định này.

## Bổ sung tiến độ từ vựng (10/12/2026)

Word check nhận thêm unitId optional và trả state/progress theo [vocabulary-api.md](vocabulary-api.md). Câu đúng lưu known=true đúng unit; điểm vẫn tối đa một lần/user/word gộp mọi mode, không cộng thêm vì cập nhật known. Không backfill hoặc tăng điểm khi chỉ kết thúc lượt.
