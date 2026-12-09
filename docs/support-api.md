# Support API — Phase 0

Backend port mặc định 2929, JWT bắt buộc. Dùng auth.fetch ở FE, userId/sender lấy từ server, không nhận từ body.

GET /api/support/messages?limit=30&before=<ULID> -> {items:[{id,sender:'learner'|'support',body,image?,createdAt}],hasMore,nextBefore?}. items theo thời gian tăng dần trong trang (đọc thuận chiều). Mặc định lấy 30 tin mới nhất, limit1..30; nextBefore là ID tin cũ nhất của trang khi còn trang trước. before phải thuộc chính user; ID người khác/không có trả404. Mỗi lần polling không before sẽ lấy trang mới nhất. Cache-Control:no-store.

POST /api/support/messages body {body:string,image?:string|null,requestId?:UUID} ->201 {id,sender,body,image?,createdAt}. body tối đa2000 ký tự, ít nhất body có chữ hoặc image. image chỉ data:image/png|jpeg|webp;base64,..., tối đa1MiB bytes giải mã, kiểm tra magic bytes tương ứng định dạng khai báo; không chấp nhận URL/HTML/SVG. requestId tùy chọn để chống gửi lặp: cùng user/key/payload trả lại tin cũ; khác payload trả409. Gửi userId/sender không đổi chủ sở hữu/vai trò. Guest401, dữ liệu sai400.

Admin (role ADMIN được tra DB ở SecurityConfig): GET /api/admin/support/messages?userId=<ULID>&limit=30&before=... ; POST /api/admin/support/messages?userId=<ULID> body như trên để phản hồi sender=support. Chỉ tài khoản active; không có admin UI mới trong Phase0. Learner gọi admin route403. Không có public inbox chung.

Migration V11_1__support_messages.sql (version11.1) sau V11, trước V12 analytics để giữ số V12..V16 theo roadmap. Schema test được đồng bộ. Không tự chạy ứng dụng hay apply migration vào DB của người dùng trong lượt này; lần người dùng chạy BE sẽ do Flyway áp dụng. Nếu có cấu hình flyway.target=11 cũ cần bỏ target hoặc nâng target để nhận11.1.

API dùng Postgres JWT của TomTOEIC, không chuyển dữ liệu Supabase UUID cũ tự động vì không có ánh xạ ULID đáng tin. Không gọi mạng Supabase.

Validation: 6 integration cases support qua; full backend94tests (gồm2Postgres opt-in) 0fail/error/skip. FE đã ghép contract và typecheck/build/clienttests qua. Chưa apply migration vào userDB hay chạy liveUI smoke; người dùng tự khởi chạy. Xem docs/PHASE0_IMPLEMENTATION_REPORT.md ở root.
