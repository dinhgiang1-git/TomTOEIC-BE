# TomTOEIC backend

Java 21, Spring Boot 3.5.13, Spring Security, JDBC, Flyway và PostgreSQL 16. ID nghiệp vụ được tạo bằng ULID, lưu `varchar(26)` với ràng buộc định dạng trong PostgreSQL; PostgreSQL không cần cài extension. Hai bảng ban đầu là `auth.users` và `auth.sessions`. Flyway dùng schema `auth`, không sửa schema `public`.

## Chạy local

1. Cần JDK 21. Đặt `JAVA_HOME` trỏ vào JDK 21 nếu máy đang có nhiều Java. Dự án có Maven Wrapper, lần chạy đầu tự tải Maven nên không cần cài Maven riêng.
2. Khởi động container PostgreSQL hiện có, cổng `localhost:5432`, database **`TomTOEIC`** (đúng chữ hoa/thường).
3. Tạo `.env.local` tại thư mục chứa `pom.xml` theo `.env.example`. Điền mật khẩu PostgreSQL local. `JWT_SECRET` cần giá trị ngẫu nhiên ít nhất 32 byte; có thể tạo bằng `[Convert]::ToBase64String([System.Security.Cryptography.RandomNumberGenerator]::GetBytes(48))` trong PowerShell 7. Không commit file này.
4. Từ thư mục chứa `pom.xml` chạy:

```powershell
./run.ps1
```

Hoặc chạy trực tiếp Maven Wrapper trên Windows PowerShell:

```powershell
./mvnw.cmd spring-boot:run
```

Trên Linux/macOS dùng `./mvnw spring-boot:run`. Ứng dụng đọc `.env.local` khi chạy từ thư mục chứa `pom.xml`; biến môi trường hệ thống có độ ưu tiên cao hơn file này.

## Mã nguồn Java

- `src/main/java/com/tomtoeic/BackendApplication.java`: điểm khởi động Spring Boot.
- `src/main/java/com/tomtoeic/auth/AuthController.java`: các API đăng ký, đăng nhập, refresh, đăng xuất và tài khoản.
- `src/main/java/com/tomtoeic/auth/AuthService.java`: xử lý tài khoản, phiên và cấp token.
- `src/main/java/com/tomtoeic/auth/SecurityConfig.java`: xác thực JWT và bảo vệ API.
- `src/main/java/com/tomtoeic/auth/GoogleIdentity.java`: xác minh Google ID token.
- `src/main/resources/db/migration/V1__authentication.sql`: tạo bảng PostgreSQL.

Backend chạy tại `http://localhost:8080`. Lần chạy đầu tự áp dụng migration. `GET /api/health` trả `{"status":"UP"}` khi truy vấn database thành công. Mật khẩu sai hoặc database không chạy sẽ làm ứng dụng khởi động thất bại.

Frontend được quản lý riêng. File môi trường của frontend dùng:

```dotenv
NEXT_PUBLIC_API_URL=http://localhost:8080
```

Mở `http://localhost:3000/tai-khoan/` để đăng ký, đăng nhập và đăng xuất. Dùng cùng hostname `localhost` cho cả frontend và backend khi chạy local.

## API xác thực

Tất cả POST bên dưới yêu cầu header `Origin` khớp `ALLOWED_ORIGINS` và JSON `Content-Type: application/json` khi có body. Frontend tự gửi Origin. Nếu gọi bằng Postman/curl, thêm `Origin: http://localhost:3000`. Các origin không được phép và request thiếu Origin bị từ chối để bảo vệ cookie khỏi CSRF.

| Method | Endpoint | Body / kết quả |
| --- | --- | --- |
| POST | `/api/auth/register` | `{ "email": "you@example.com", "password": "your-password", "displayName": "Tên của bạn" }`; HTTP 201 |
| POST | `/api/auth/login` | `{ "email": "you@example.com", "password": "your-password" }` |
| POST | `/api/auth/google` | `{ "idToken": "Google credential từ GIS" }` |
| POST | `/api/auth/refresh` | Không body; gửi refresh cookie |
| POST | `/api/auth/logout` | Không body; gửi refresh cookie; HTTP 204 |
| GET | `/api/auth/me` | `Authorization: Bearer <accessToken>` |
| POST | `/api/auth/password` | Bearer token; `{ password, currentPassword }`; mật khẩu mới 8–72 ký tự, tối đa 72 byte UTF-8. Cần mật khẩu hiện tại nếu tài khoản đã đặt mật khẩu; HTTP 204 |
| POST | `/api/auth/deactivate` | Bearer token; vô hiệu hoá tài khoản, thu hồi mọi phiên và xoá refresh cookie; HTTP 204. Đăng nhập thành công sẽ khôi phục tài khoản |
| GET | `/api/auth/providers` | Công khai: `{ googleEnabled, googleClientId }`; FE dùng để hiển thị Google Sign-In |

Register/login/google/refresh trả `{ accessToken, tokenType: "Bearer", expiresIn: 900, user: { id, email, displayName } }` và đặt cookie `tomtoeic_refresh` HttpOnly, SameSite=Lax, Path=/api/auth. Không trả refresh token trong JSON. Frontend giữ access token trong bộ nhớ, tải lại trang sẽ gọi refresh để khôi phục phiên. Refresh token là 32 byte ngẫu nhiên; database chỉ lưu SHA-256 và token được đổi mỗi lần refresh. Phiên có hạn tuyệt đối 30 ngày. JWT ký HS256, có issuer, subject (ULID người dùng), jti, sid, iat và exp.

API kiểm tra chữ ký, issuer, thời hạn JWT và trạng thái phiên trong database. Logout thu hồi phiên nên JWT của phiên đó bị từ chối ngay; phiên ở thiết bị khác vẫn hoạt động. Refresh cũ sau khi đổi bị từ chối. Mật khẩu băm BCrypt cost 12, yêu cầu 8–72 ký tự và tối đa 72 byte UTF-8. Email được chuẩn hóa chữ thường; email trùng trả 409, sai thông tin đăng nhập trả 401, dữ liệu sai trả 400. Không có API quên mật khẩu/xác minh email trong giai đoạn này.

## Đăng nhập Google

1. Trong Google Cloud tạo OAuth Client ID loại **Web application**, cấu hình consent screen và test users nếu ứng dụng đang ở chế độ Testing.
2. Thêm `http://localhost` và `http://localhost:3000` vào **Authorized JavaScript origins**. Luồng Google Identity Services popup này không dùng redirect URI backend và không cần client secret.
3. Điền Client ID vào `GOOGLE_CLIENT_ID` trong `.env.local` của backend rồi khởi động lại backend. FE lấy Client ID từ `GET /api/auth/providers` khi mở modal, không cần đặt Client ID trong biến môi trường frontend. API này chỉ trả Client ID công khai và trạng thái bật/tắt, không trả secret.
4. Backend xác minh chữ ký RS256 bằng khóa Google, issuer, audience, azp, hạn token và `email_verified`. Nhận dạng tài khoản Google bằng `sub`. Không tự gộp tài khoản mật khẩu có email trùng; trường hợp này trả 409 và yêu cầu dùng mật khẩu.

Chưa thể kiểm thử đăng nhập với tài khoản Google thật khi chưa có OAuth Client ID. Tài liệu chính thức: [xác minh Google ID token](https://developers.google.com/identity/gsi/web/guides/verify-google-id-token), [Spring Security JWT](https://docs.spring.io/spring-security/reference/servlet/oauth2/resource-server/jwt.html).

## Kiểm thử và đóng gói

### Dashboard quản trị

Migration `V5__admin_role.sql` cấp quyền `ADMIN` cho tài khoản `tomtoeic.work@gmail.com` hiện có nếu đã liên kết Google. Trên cơ sở dữ liệu mới, lần đăng nhập Google đầu tiên đã xác minh email này sẽ tạo tài khoản admin. Đăng ký bằng mật khẩu vẫn mang quyền `USER`. Menu tài khoản mở Dashboard tại `/admin/` và `GET /api/admin/overview` kiểm tra vai trò trong database trên mỗi yêu cầu.

### Lệnh kiểm thử

```powershell
./mvnw.cmd test
./mvnw.cmd package
```

Test tích hợp chạy H2 riêng, không đụng dữ liệu TomTOEIC; kiểm tra đăng ký, email trùng, mật khẩu sai, ULID, cookie, refresh rotation, đăng xuất thu hồi JWT, origin, phiên hết hạn và token giả. PostgreSQL/Flyway cần kiểm tra bằng chạy ứng dụng thật, vì H2 dùng schema test riêng.

Từ thư mục chứa `pom.xml`, đóng gói với cấu hình local có thể dùng `./run.ps1 -Package`; chạy jar bằng `java -jar target/backend-0.0.1-SNAPSHOT.jar`. Ứng dụng đọc `.env.local` tại thư mục làm việc hiện tại hoặc nhận cấu hình qua biến môi trường.

Khi triển khai, dùng HTTPS, `COOKIE_SECURE=true`, secret riêng và `ALLOWED_ORIGINS` trỏ chính xác frontend. Cookie SameSite=Lax yêu cầu frontend và API cùng site (ví dụ app.example.com và api.example.com). Cần cấu hình giới hạn request đăng nhập ở reverse proxy và sao lưu database trước khi dùng công khai.

## Phạm vi hiện tại

[API chấm bản dịch ngữ pháp](docs/grammar-grading-api.md): exact match hoạt động ngay; chấm theo ý nghĩa có adapter OpenAI/Gemini server-only, mặc định tắt trong repo; local có thể chọn provider/model/key riêng. Khi dịch vụ chưa sẵn sàng trả unavailable để tự đối chiếu, không đánh dấu sai.

Shadowing & Dictation MVP: [hợp đồng Listening API](docs/listening-api.md), [request mẫu](docs/listening-api.http). Dùng audio câu ví dụ thật, check dictation theo token và lưu resume JWT với optimistic revision; migration V9. Chưa có nguồn video/timed transcript hay AI pronunciation scoring.

Dữ liệu [ngữ pháp A1](docs/grammar-a1-data.md) nằm trong schema `grammar`, migration V8 và script `import-grammar.ps1`. Đã có [API đọc ngữ pháp](docs/grammar-api.md) và [request mẫu](docs/grammar-api.http); chưa ghép FE.

API đọc catalog/từ vựng, trạng thái đã thuộc/ôn tập và CRUD sổ tay cá nhân: [hợp đồng API từ vựng](docs/vocabulary-api.md), [request mẫu cho IDE](docs/vocabulary-api.http). Migration V7 lưu trạng thái học theo tài khoản; chưa ghép vào frontend.

Đã có [thiết kế database sổ tay từ vựng](docs/vocabulary-schema.md), migration V4 và script `import-vocabulary.ps1` để nhập metadata từ file JSON được cung cấp. Tài liệu phân biệt số từ nguồn công bố với số từ thực sự đã nhập; chưa thêm giao diện hoặc API từ vựng.

File chi tiết từng quyển được nhập bằng `./import-vocabulary-book.ps1 -File '../data/Từ vựng TOEIC/A1.json'`. Xem [mapping và cách nhập TOEIC A1](docs/toeic-a1-import.md); migration V6 bổ sung nghĩa phụ, phiên âm nguồn, ảnh và waveform audio.

[Tool Python tải ảnh sách](docs/book-image-download.md): `python tools/download_book_images.py --book toeic-a1`. Xuất ảnh và manifest/CSV ánh xạ trực tiếp ULID trong DB, hỗ trợ tải tiếp và kiểm tra file đã tải.

Backend này cung cấp API xác thực. Frontend, đồng bộ tiến độ và chat không thuộc repository này. Các migration Supabase cũ không được đưa vào repository backend và không áp dụng vào TomTOEIC.
