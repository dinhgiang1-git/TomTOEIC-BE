# Truy cập TomTOEIC qua mạng nội bộ

Ngày10/12/2026, địa chỉ máy chủ người dùng cung cấp:192.168.1.31. Đây là cấu hình phát triển nội bộ, không thay mô hình deploy static hiện tại.

## Nguyên nhân đã xác nhận

FE đã mở được http://192.168.1.31:3000 nhưng webapp/.env.local cố định NEXT_PUBLIC_API_URL=http://localhost:2929; auth.ts cũng fallback localhost. Khi chạy ở máy khác, localhost là chính máy đó.

Backend .env.local ban đầu chỉ có ALLOWED_ORIGINS=http://localhost:3000. Đã đọc API thật với hai Origin: localhost3000 trả200/Access-Control-Allow-Origin hợp lệ, origin192.168.1.31:3000 trả403, không có CORS header.

Đã kiểm tra listener bằng netstat:2929 và3000 bind0.0.0.0; GET http://192.168.1.31:2929/api/health trả200. Vì vậy không cần sửa bind để xử lý lỗi đã thấy. Không tự restart dịch vụ.

## Cấu hình BE đã sửa

backend/.env.local (ignored) hiện giữ origin loopback và thêm đúng origin LAN:

~~~properties
ALLOWED_ORIGINS=http://localhost:3000,http://127.0.0.1:3000,http://192.168.1.31:3000
COOKIE_SECURE=false
COOKIE_SAME_SITE=Lax
~~~

Cùng danh sách này áp dụng cho CORS và TrustedOriginFilter của các POST /api/auth/*. Không dùng wildcard, không bỏ kiểm tra Origin. Không thay JWT/DB/Google key hay credential. Cookie host-only/HttpOnly; khi FE và BE đều dùng cùng IP + HTTP, khác port, refresh cookie có thể dùng với credentials include và explicit CORS. Phiên localhost và phiên IP là hai cookie host khác nhau.

.env.example đã thêm hướng dẫn LAN nhưng không hardcode IP LAN vào cấu hình mặc định dùng chung. Nếu IP máy chủ đổi, cập nhật ALLOWED_ORIGINS cho đúng origin và restart BE. Nếu shell đang có ALLOWED_ORIGINS cũ, run.ps1 sẽ đọc lại .env.local và cập nhật process env trước khi chạy Maven.

## FE phối hợp

FE đã thêm resolver dev trong webapp/lib/api-origin.ts, auth.ts dùng resolver và đặt NEXT_PUBLIC_API_URL= trống trong .env.local để dùng hostname/protocol của trang + port2929; explicit NEXT_PUBLIC_API_URL vẫn được ưu tiên. Production cần cấu hình API URL thật, không áp dụng suy đoán LAN của development. Không đổi static export hay giới hạn truy cập production.

## Người dùng tự áp dụng

1. Dừng tiến trình BE cũ trong terminal của bạn, khởi chạy lại từ backend bằng .\run.ps1 để đọc ALLOWED_ORIGINS mới.
2. Dừng tiến trình FE cũ, từ root chạy npm --prefix webapp run dev -- --hostname 0.0.0.0 --port 3000. Cổng FE3000, BE2929.
3. Truy cập http://192.168.1.31:3000 và tải lại trang. Request dữ liệu phải tới http://192.168.1.31:2929, không tới localhost của thiết bị khách.
4. Nếu thiết bị khác không mở được http://192.168.1.31:2929/api/health, kiểm tra mạng khách/AP isolation và inbound TCP2929 trên cấu hình firewall phù hợp. FE đã mở được không có nghĩa portBE cũng được phép trên mọi thiết bị. Không cần tắt toàn bộ tường lửa để sửa CORS; các rule mạng chỉ cần phạm vi nội bộ/port cần dùng.

Không agent nào tự stop/start/restart ứng dụng hoặc thay cấu hình firewall/router. Tiến trình đang chạy vẫn có thể trả403 OriginLAN cho tới khi người dùng restart BE; thay file env không hot-reload AuthProperties.

## Kiểm tra

15 targeted Java tests đạt0 lỗi/bỏ qua:3 AuthLanCorsIntegrationTest,8 AuthIntegrationTest,2 cross-site cookie tests,2 cookie config tests. Phủ GET từ LAN/loopback, OPTIONS JSON và bearer headers, cookie register/refresh với OriginLAN, từ chối origin/port khác và POST thiếu Origin. Dùng H2/MockMvc, không mở server hoặc sửa DB TomTOEIC.

FE đã đạt75/75 tests (gồm6 LAN regressions), TypeScript và root build201 trang/stage exit0. Đã đối chiếu resolver/auth.ts/.env.local sau sửa: development dùng hostname khi URL trống, explicit URL ưu tiên, production không tự đoán LAN.

Đã xác nhận listener và API health của tiến trình user có sẵn. Đã nghiệm thu bằng trình duyệt sau khi người dùng tự khởi chạy, xem kết quả bên dưới.

Tham khảo: [Next.js CLI hostname](https://nextjs.org/docs/app/api-reference/cli/next), [Spring CORS](https://docs.spring.io/spring-framework/reference/web/webmvc-cors.html), [Spring Boot server.address](https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html).

## Kiểm tra lại sau khi người dùng khởi chạy (10/12/2026)

Ảnh báo Next.js chặn request dev /_next/hmr từ hostname LAN. Đã thêm allowedDevOrigins: ['192.168.1.31'] vào webapp/next.config.ts. Danh sách này là hostname, không phải origin CORS có scheme/port. Không dùng wildcard. FE TypeScript và root build 201 trang/stage đã đạt.

Đọc tiến trình BE có sẵn với Origin http://192.168.1.31:3000: health, vocabulary collections và grammar books đều trả HTTP 200, Access-Control-Allow-Origin đúng origin và Allow-Credentials true. Không cần khởi chạy lại BE cho phép kiểm tra này.

Đã kiểm tra trang http://192.168.1.31:3000/ trong trình duyệt Helium đang mở của người dùng: ban đầu còn hiển thị loading; sau tải lại bằng Ctrl+R, Network ghi nhận collections và books tới đúng IP LAN cổng 2929, HTTP 200. Trang hiện đủ 10 sách từ vựng, Ngữ pháp A1 (33 bài) và A2 (48 bài). Console có [HMR] connected; không có lỗi JavaScript chặn catalog trong lần tải lại. Refresh auth trả 401 khi chưa đăng nhập là trạng thái guest, không chặn catalog công khai. Không thay crypto/AbortSignal hoặc luồng auth dựa trên phỏng đoán.

Đã đóng DevTools và giữ trang chủ hiển thị dữ liệu. Không start/stop/restart ứng dụng; chỉ đọc HTTP và tải lại tab của tiến trình người dùng đã mở. Thiết bị LAN khác chưa được trực tiếp kiểm thử. Nếu tab khác còn giữ giao diện loading cũ, dùng Ctrl+F5 tại địa chỉ LAN để tải lại bundle; nếu sửa IP cấu hình trong tương lai, người dùng tự restart FE.

Tham khảo cấu hình: [Next.js allowedDevOrigins](https://nextjs.org/docs/app/api-reference/config/next-config-js/allowedDevOrigins).

## IP change to 192.168.1.27

Added exact http://192.168.1.27:3000 to ignored backend/.env.local ALLOWED_ORIGINS, retaining localhost/127.0.0.1/192.168.1.31. No wildcard, auth/cookie/key/DB changes. LAN CORS regression now exercises .27 auth/preflight and both .27/.31 reads. The running BE must be restarted by the user with .\run.ps1 to load the new origin; editing env does not hot-reload AuthProperties. No application restart performed by agent.

## LAN subnet shorthand authorized by user

ALLOWED_ORIGINS now accepts the specific shorthand http://192.168.1.*:3000, expanded by AuthProperties to exact hosts .1 through .254. Both CORS and TrustedOriginFilter use that same immutable expanded list; credentials reflect the requesting exact origin, not *. Local config retains localhost/127.0.0.1. Other subnets, protocols, ports, malformed IPs and suffix lookalikes remain rejected. Production example still defaults to localhost; opt into this only for the intended LAN. Restart BE manually with .\run.ps1 to load env/code. Agent did not restart.
