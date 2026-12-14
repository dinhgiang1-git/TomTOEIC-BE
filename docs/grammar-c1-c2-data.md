# Ngữ pháp C1–C2 — dữ liệu, API và tích hợp FE

Nguồn: `D:/WorkSpace/pirate-data/NhaiTOEIC/Ngữ Pháp/C1-C2.json` (1.755.787 bytes). Metadata lấy từ catalog nguồn `so-tay-tu-vung.json`; không sửa file nguồn.

Book API slug `c1`, title `Ngữ pháp C1–C2`, level `C1`, ID `01M9QYAKNJVGW12H13CQAHY3GG`. Catalog gộp tên C1–C2 nhưng mã nguồn là C1; không tạo thêm sách C2 hoặc đổi slug thành c1-c2.

| Nội dung | Số lượng |
|---|---:|
| Bài học | 20 |
| Mẫu đầy đủ chi tiết | 104 |
| Ví dụ | 624 |
| URL audio ví dụ | 1.248 |
| Dịch Anh → Việt | 1.040 |
| Dịch Việt → Anh | 1.040 |

## Phân tích và nhập DB

124 response envelopes thành công, gồm20 lesson headers và104 pattern details, không bản lặp hay xung đột. Mỗi mẫu có6 ví dụ và20 bài dịch. Parser đã xác nhận parent/count/firstExample/direction/media hợp lệ. Giữ nguyên structure/definition/shortMeaning/scope/note, câu Anh/Việt, hint và audio nam/nữ. URL chỉ được lưu tham chiếu, không tải media.

DB ban đầu chưa có book c1. Sau khi người dùng bật PostgreSQL, nhập bằng GrammarBookTool/GrammarFolderImporter CLI JDBC transaction. Không khởi chạy Spring Boot/HTTP listener/Flyway/AI. Nhập lại không tạo trùng: toàn bộ2.829 IDs và lesson/book DTO/catalog ổn định; metadata các sách khác không đổi. Không sửa learner progress, awards hay tài khoản QA. Raw nguồn/catalog/derived catalog được lưu grammar.source_files.

- C1-C2.json SHA256: `85000b4b7d67e4dcfdae45d2b56f9ac24182207f1da37114630c258a0a59df6b`
- catalog-so-tay-tu-vung.json SHA256: `8b0233ea238cfc1f66899940493bc67231e4a962bb182acb84c871b4a401a993`
- derived-book-catalog.json SHA256: `80278fd6bab0bdf652776d0628649a19020c8fd023de6911a2e77426e83144cd`

Identity SHA256: `17d6ff6deeb871d1f676907ecc8a31dd23553cf364c4740f4ac0ad54a3ff9416`.

## API và kiểm chứng

Dùng API tổng quát hiện có, không schema/endpoint riêng cho C1–C2:

- GET `/api/grammar/books/c1`
- GET `/api/grammar/books/c1/lessons`
- GET `/api/grammar/books/c1/lessons/{lesson}/patterns`
- GET `/api/grammar/books/c1/lessons/{lesson}/patterns/{pattern}`
- GET `.../{pattern}/examples`
- GET `.../{pattern}/exercises?page=0&size=200`
- GET `.../{pattern}/exercises?direction=en_to_vi&page=0&size=10` hoặc `vi_to_en`.

`progressLessons` có20 lesson IDs hiện tại, tổng104 mẫu; IDs/counts khớp lesson DTO. Book/sourceLessonCount/patternCount/detailsLoaded lấy dữ liệu thực, không dùng nguồn thiếu chi tiết hoặc nội dung giả.

Đã đối chiếu source→DB DTO trên toàn bộ20/104/624/2080/1248, gồm2.080 exercise IDs và toàn bộ parent IDs, câu, hint, URL. 542 GET read-only tới BE người dùng đang chạy tại2929 đều200 và khớp DTO DB, gồm hai hướng bài tập; so sánh JSON theo quy tắc hiện có bỏ thuộc tính object null. Không gửi grade vào tài khoản thật.

23 backend regression PASS, zero errors/failures/skips: GrammarFolderParserTest9 + GrammarApiIntegrationTest8 + GrammarGradingApiIntegrationTest6. Các grading test dùng mock provider, không AI thật. Test invocation tắt app.grammar.import-folder=false để cấu hình importer từ môi trường không khởi chạy trong test; không đổi cấu hình người dùng.

## FE

Tuyến giao diện `/ngu-phap/c1-c2/?book=c1`; API slug vẫn c1. FE đã sửa mặc định mở trực tiếp `/ngu-phap/c1-c2/` cũng chọn c1, giữ nguyên explicit book override. Progress namespace dùng `c1:<actual lessonId>`, không dùng c1-c2 làm book ID.

Actual toGrammarPattern/loadGrammarLearning đối chiếu offline đủ20 bài/104 mẫu/624 ví dụ/2.080 bài tập/1.248 audio qua312 DTO requests giả lập transport. Giữ formula/definition/scope/note/shortMeaning, example IDs/EN/VI/gender/audio URLs, exercise IDs/direction/hint. Actual progress từ empty0 đến full100%/104 mastered, namespace c1-c2 không được cộng nhầm. 226/226 FE tests, TypeScript và production build/static export201 trang đều PASS; file out/ngu-phap/c1-c2/index.html có thật. Xem thêm [FE verification](../../docs/GRAMMAR_C1_FE_VERIFICATION.md). Chưa live browser smoke; không tạo seed FE hoặc ghi tiến độ tài khoản thật.

Artifacts local ignored: backend/target/grammar-c1-inspect.json, grammar-c1-before.json, grammar-c1-first-import.json, grammar-c1-reimport.json, grammar-c1-source-verification.json, grammar-c1-http-verification.json.

## Danh sách bài học

| # | Slug | Tên | Mẫu |
|---|---|---|---:|
| 1 | c1-past-perfect-advanced | Quá khứ hoàn thành trong văn kể: had always, had never, had hoped | 5 |
| 2 | c1-be-to-be-due-to | Tương lai trang trọng: be to, be due to, be set to | 5 |
| 3 | c1-may-well-could-well | Rất có thể, có lẽ… nhưng: may well, could well, might… but | 5 |
| 4 | c1-deduction-certainty | Chắc chắn đến đâu: has to be, be bound to, should be | 5 |
| 5 | c1-negation-advanced | Không hẳn, hoàn toàn không: not all, not necessarily, by no means | 5 |
| 6 | c1-comparison-advanced | Nhấn mức so sánh: the best possible, no better, couldn't agree more | 6 |
| 7 | c1-that-of-one-many-much | Thay danh từ trong văn trang trọng: that of, one, many, much | 5 |
| 8 | c1-adverbs-stance | Trạng từ nêu thái độ người nói: allegedly, admittedly, strangely enough | 5 |
| 9 | c1-noun-phrases-nominalisation | Cụm danh từ dài, biến động từ thành danh từ: the rapid growth of | 6 |
| 10 | c1-subjunctive | Đề nghị, đòi hỏi ai làm gì: suggest that he go, it is vital that | 5 |
| 11 | c1-but-for-otherwise | Nếu không có, nếu không thì: but for, without, otherwise | 5 |
| 12 | c1-conditionals-formal | Điều kiện trong văn trang trọng: in the event that, if I were to | 5 |
| 13 | c1-passive-being-having-been | Được, bị làm gì ở dạng V-ing: being done, having been done | 5 |
| 14 | c1-reduced-adverbial-clauses | Rút gọn câu với when, although, if: although feeling, once opened | 5 |
| 15 | c1-inversion-negative | Đảo ngữ sau từ phủ định: never, little, not only, nor | 6 |
| 16 | c1-inversion-time | Đảo ngữ vừa mới, mãi mới: hardly, no sooner, not until, only | 5 |
| 17 | c1-inversion-so-such | Đảo ngữ với so và such: So strong was the wind that… | 4 |
| 18 | c1-conditional-inversion | Đảo ngữ thay if: should you, were I, had I | 6 |
| 19 | c1-absolute-clauses | Cụm độc lập có chủ ngữ riêng: it being late, with prices rising | 6 |
| 20 | c1-fronting | Đảo lên đầu câu để nhấn mạnh: Here comes the bus, strange as it seems | 5 |
