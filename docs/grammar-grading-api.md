# API chấm bản dịch ngữ pháp (contract cho FE)

## Cấu hình đang hoạt động — đã khắc phục 503

Local hiện dùng `GRAMMAR_AI_PROVIDER=gemini`, `GRAMMAR_AI_MODEL=gemini-2.5-flash-lite`, AI enabled. Gemini 3.1 Flash-Lite đã được Google trả rõ HTTP 503/UNAVAILABLE: model đang có nhu cầu sử dụng cao. Key không sai; API chấm public không phụ thuộc các request `/api/auth/refresh` 401.

Đã chuyển local sang 2.5 Flash-Lite sau khi kiểm tra key hiện tại có quyền generate. Adapter bỏ thinkingLevel của 3.x khi dùng 2.x để tránh tham số không tương thích. Không có retry tự động hoặc gọi hai model cho một lần chấm.

Đã chạy 68 test backend thành công. Kiểm tra provider thật trực tiếp: paraphrase đúng, phủ định sai và gibberish được phân loại đúng. Sau khi restart BE, đã kiểm tra HTTP thật trên 8080 với bài tập trong ảnh `01M94NSJW2373KPT10EGAFMW4B` (The watches in this shop are expensive.):

- Những chiếc đồng hồ trong cửa hàng này có giá cao. => correct/source ai.
- Đồng hồ ở cửa hàng này rẻ. => incorrect/source ai.
- Bài water `01M94NSM6BZVZRVB7WWND2NC64`: Có một ít nước trong chai. => correct/source ai.

Ba lần HTTP thử mất khoảng 0,8–1,5 giây, là quan sát mẫu nhỏ, không phải cam kết latency/chất lượng mọi câu. Key chỉ trong `.env.local` được Git ignore. Backend đang chạy cổng 8080; FE không cần đổi hợp đồng hay endpoint. Các phần 3.1 lỗi/AI tắt bên dưới là lịch sử kiểm tra trước khi chuyển cấu hình.

Google hiện giới hạn 2.5 cho tài khoản đã dùng; key dự án này đã được kiểm tra generate thành công, không bảo đảm key dự án mới cũng được phép. [Thông tin model](https://ai.google.dev/gemini-api/docs/models/gemini-2.5-flash-lite).


**Cập nhật:** Đã thêm Gemini đúng/sai và lưu key local; xem phần Gemini cuối tài liệu. Các mục OpenAI disabled bên dưới ghi nhận lần triển khai trước.

`POST /api/grammar/exercises/{exerciseId}/grade` — JSON `{answer:string, language:"vi"|"en"}`.

- exerciseId là ULID bài tập từ API ngữ pháp. Server lấy câu gốc, direction và đáp án tham khảo từ DB; không nhận source/reference do client cung cấp.
- language là ngôn ngữ **đích**: en_to_vi => vi; vi_to_en => en. Sai cặp trả 400. answer bắt buộc, không chỉ khoảng trắng, tối đa 2000 ký tự.
- HTTP 200 trả `{verdict:"correct"|"partial"|"incorrect"|"unavailable",feedback:string,referenceTranslation:string,source:"exact"|"ai"|"unavailable"}`.
- `correct`: đủ ý, có thể đảo vị trí hoặc dùng từ đồng nghĩa tự nhiên; không ép trùng từng chữ. `partial`: có ý đúng nhưng thiếu chi tiết/nhầm nhỏ. `incorrect`: sai nghĩa quan trọng, đảo phủ định/chủ thể/số lượng, không đúng ngôn ngữ đích hoặc câu vô nghĩa.
- feedback tiếng Việt ngắn, nhẹ nhàng; referenceTranslation là câu tham khảo gốc trong DB, không lấy từ AI.
- Khớp chính xác sau chuẩn hóa Unicode/chữ hoa/dấu câu/whitespace trả correct/source=exact không gọi AI. Các câu không khớp cần AI, không dùng string similarity để giả lập hiểu nghĩa.
- Chưa cấu hình key/model, provider lỗi/timeout/refusal/JSON sai, hết hạn mức hoặc đang bận => HTTP 200 verdict=unavailable, source=unavailable. FE hiển thị fallback tự đối chiếu, KHÔNG tính là trả lời sai. Schema/refusal được kiểm tra server.
- JSON/validation sai: 400; exercise không tồn tại: 404. CORS dùng origin hiện tại. Cache-Control no-store. Guest được dùng; key chỉ server. Endpoint tự học, không lưu điểm/chứng nhận kết quả.

## Cấu hình và trạng thái

Hiện chưa có key AI trong cấu hình local hay biến môi trường được kiểm tra. Adapter OpenAI Responses với structured JSON output đã triển khai; chưa thể kiểm thử paraphrase với provider thật. Không cần đưa key cho FE/chat.

Đặt trong backend/.env.local (ignored), rồi restart BE:

```properties
GRAMMAR_AI_ENABLED=true
GRAMMAR_AI_API_KEY=your-server-only-api-key
GRAMMAR_AI_MODEL=your-structured-output-capable-model
```

Có thể dùng OPENAI_API_KEY thay GRAMMAR_AI_API_KEY. Model phải được chọn và cấu hình rõ ràng, không tự chọn model tính phí khi chưa có cấu hình. Mặc định AI disabled.

Giới hạn hiện tại: timeout 12s, hai request AI đồng thời, guest 5/IP/phút, user 15/tài khoản/phút, toàn server 60/phút và 200/ngày UTC. Exact match không tốn quota AI. Không tự retry provider để tránh phát sinh phí ngoài dự kiến. IP dùng remote address, không tin X-Forwarded-For do client gửi. Hạn mức in-memory phù hợp một instance MVP, cần shared rate limiter khi scale nhiều instance.

Không có migration hoặc thay đổi dữ liệu bài tập. FE giữ exerciseId/direction khi chuyển DTO sang câu luyện; không dùng index hoặc nội dung câu để ghép exerciseId.

## Bàn giao và kiểm thử

Backend đã chạy code mới tại `http://localhost:8080`; `GET /api/health` trả UP. AI vẫn disabled, không cấu hình model/key và chưa phát sinh request provider thật.

Exercise thử từ DB (en_to_vi):

- exerciseId: `01M94NSM6BZVZRVB7WWND2NC64`
- Bài: `a1-some-any-no`, mẫu `some-in-positive-sentences`.
- Câu gốc: `There's some water in the bottle.`
- Tham khảo DB: `Trong chai có một ít nước.`
- Gửi answer tham khảo trên, language=vi: HTTP 200, verdict=correct, source=exact.
- Gửi `Có một ít nước trong chai.`, language=vi: HTTP 200, verdict=unavailable, source=unavailable vì AI chưa bật. Đây là cách diễn đạt hợp lý, backend KHÔNG kết luận sai khi chưa có AI.
- Gửi language=en cho exercise này: HTTP 400.

```http
POST http://localhost:8080/api/grammar/exercises/01M94NSM6BZVZRVB7WWND2NC64/grade
Content-Type: application/json

{"answer":"Có một ít nước trong chai.","language":"vi"}
```

63 test backend đã qua, trong đó 12 test mới cho API chấm dịch, adapter provider HTTP cục bộ và hạn mức. Đã kiểm tra timeout, HTTP 401/429/500, refusal, response incomplete/JSON/schema/verdict sai, feedback quá dài, key/model thiếu; các trường hợp này không thành verdict=incorrect. Test adapter dùng HTTP server giả lập cục bộ để kiểm tra request/parse/error handling, không phải bằng chứng model thật đã chấm đúng paraphrase. Test API dùng provider stub để kiểm tra truyền verdict và lấy đúng reference từ DB.

Prompt đặt rubric ở instructions riêng, learner answer trong JSON dữ liệu; không ghép learner answer vào system instructions. Structured schema yêu cầu đúng hai trường verdict/feedback, không cho additional properties; server tiếp tục kiểm tra verdict và giới hạn feedback trước khi trả. Đây là biện pháp hạn chế prompt injection, không bảo đảm mô hình không bao giờ bị ảnh hưởng. Chưa đo chất lượng chấm nghĩa với provider thật; cần chạy tập đánh giá sau khi người dùng chọn model/key (đảo trật tự, đồng nghĩa, thiếu ý, sai phủ định, sai chủ thể, gibberish, prompt injection).

Thông tin gửi provider khi bật: câu gốc, bản dịch tham khảo, cấu trúc ngữ pháp và câu trả lời; không gửi email/ULID user, session/JWT hay khóa DB. Request `store=false`, timeout 12 giây, max_output_tokens=500, không retry tự động, hai call AI đồng thời. Không log prompt, answer, key hoặc response provider. Hạn mức 200/ngày là số lần gọi, không phải bảo đảm chi phí tiền tệ; giới hạn in-memory sẽ reset nếu restart và không chia sẻ giữa nhiều instance. Cần đặt ngân sách phía tài khoản provider trước khi triển khai công khai.

Tài liệu triển khai chính thức: [OpenAI quickstart](https://developers.openai.com/api/docs/quickstart), [Structured Outputs, refusals và incomplete](https://developers.openai.com/api/docs/guides/structured-outputs). Không tự chọn model; người dùng sẽ cấu hình sau.

## Gemini đúng/sai — cấu hình local hiện tại

Đã bổ sung adapter Gemini bên cạnh OpenAI. Chọn bằng `GRAMMAR_AI_PROVIDER=gemini`; cấu hình local đang dùng `GRAMMAR_AI_MODEL=gemini-3.1-flash-lite`, `GRAMMAR_AI_ENABLED=true`. Key chỉ nằm trong `.env.local` dưới `GEMINI_API_KEY`, không có trong FE, source hoặc tài liệu. Cấu hình mặc định trong repo vẫn không bật AI; test profile luôn tắt gọi provider thật.

Gemini chỉ được yêu cầu trả JSON `{"correct":true}` hoặc `{"correct":false}`. Backend chuyển thành response FE hiện tại: verdict correct/incorrect, source ai, feedback tĩnh ngắn (Đúng rồi / Chưa đúng). Không yêu cầu model viết giải thích; không thay đổi endpoint hoặc bắt FE parse provider response. Khi Gemini lỗi/timeout/blocked/incomplete/schema sai vẫn trả unavailable; không dùng false làm fallback. Partial vẫn là giá trị hợp lệ trong contract chung cho provider khác nhưng adapter Gemini nhị phân không trả partial.

Cấu hình ví dụ (không chứa key):

```properties
GRAMMAR_AI_PROVIDER=gemini
GRAMMAR_AI_ENABLED=true
GRAMMAR_AI_MODEL=gemini-3.1-flash-lite
GEMINI_API_KEY=fill-only-in-local-environment
```

Backend đã bật lại PostgreSQL container hiện có và chạy trên cổng 8080. 67 test backend đã qua; 4 test mới kiểm tra Gemini request boolean schema, dữ liệu câu trả lời tách khỏi system instruction, true/false, HTTP lỗi, JSON sai, safety block, kết quả bị cắt, timeout và cấu hình thiếu. Tests dùng server HTTP cục bộ; không dùng key thật.

**Kết quả kiểm tra thực tế:** Google model metadata trả HTTP 200 với key local và xác nhận hỗ trợ generateContent. Hai lượt chấm paraphrase qua backend gặp HTTP 503 từ Gemini; lượt kiểm tra trực tiếp khác timeout. Vì vậy chưa xác nhận được chất lượng chấm nghĩa với model thật. API fallback unavailable đúng thiết kế, đáp án chuẩn vẫn trả correct/source exact. Không tự đổi model hoặc retry provider tự động. Khi provider ổn định cần thử lại các trường hợp paraphrase/sai phủ định/thiếu ý/gibberish trước khi đánh giá chất lượng.

Tài liệu adapter: [generateContent REST](https://ai.google.dev/api/generate-content), [JSON schema](https://ai.google.dev/gemini-api/docs/structured-output), [model Flash-Lite](https://ai.google.dev/gemini-api/docs/models/gemini-3.1-flash-lite).
