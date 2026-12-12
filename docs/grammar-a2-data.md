# Ngữ pháp A2 — phân tích, import, API và FE

Ngày 10/12/2026. Nguồn chính: D:/WorkSpace/pirate-data/NhaiTOEIC/ngu phap a2/A2.json.
SHA-256: b6f91f1b1ef1277a2e56daa5ef2a254031cc9ffa48e86ad6431c434115f4de28.

## Nội dung thật

File có286 response thành công:48 bài và238 response chi tiết mẫu. Tổng238 mẫu; tất cả đều có detail, không trùng hoặc orphan. Có1.428 ví dụ (6/mẫu),2.856 URL audio ví dụ (mặc định/nữ),4.760 bài tập dịch gồm2.380 en_to_vi và2.380 vi_to_en (10/mẫu/hướng). Không tạo thêm ví dụ, bản dịch hoặc bài tập.

File không có header sách. Metadata sách được lấy từ resource a2 trong catalog nguồn thực D:/WorkSpace/pirate-data/NhaiTOEIC/so-tay-tu-vung.json: title Ngữ pháp A2, levelA2, position2, ảnh bìa và premium theo nguồn, lessonCount48. SHA catalog:8b0233ea238cfc1f66899940493bc67231e4a962bb182acb84c871b4a401a993.

Parser tạo derived-book-catalog.json chỉ để nối metadata catalog với summary/structures vốn có trong48 lesson headers. Không giả nội dung giảng dạy. Snapshot A2 gốc, catalog gốc và header dẫn xuất cùng checksum đều được giữ trong grammar.source_files; file nguồn ngoài repo không bị sửa.

## DB

Book slug a2, ID 01M9EYYZYZCJZBTVE890ZCS17S. Quan hệ grammar.books→lessons→patterns→examples/exercises. Tất cả PK vẫnULID; source numeric IDs chỉ là khóa đối chiếu trong đúng parent, không thay cho ULID.

Đã nhập PostgreSQL TomTOEIC trong transaction và reimport cùng nguồn. Book/lesson/pattern/example/exercise IDs giữ nguyên: hash 2ce9a81673b1fb8bb72ae84c690e52fc470a3c48f61951f8d8b0015e2270a0ea. Đối chiếu từng trường của toàn bộ48 bài/238 mẫu/1.428 ví dụ/4.760 bài tập đạt; firstExample trỏ đúng ví dụ thuộc mẫu. A1 giữ nguyên DTO/count/ID; không gộp source IDs trùng giữa hai sách. Không ghi progress, leaderboard hoặc điểm học giả.

## API đọc và ghép FE

API tổng quát hiện có hỗ trợ A2, không cần endpoint riêng cho cấp độ:

~~~http
GET /api/grammar/books/a2
GET /api/grammar/books/a2/lessons
GET /api/grammar/books/a2/lessons/a2-possessive-pronouns/patterns
GET /api/grammar/books/a2/lessons/a2-possessive-pronouns/patterns/mine-yours-his-hers-ours-theirs/examples
GET /api/grammar/books/a2/lessons/a2-possessive-pronouns/patterns/mine-yours-his-hers-ours-theirs/exercises?direction=en_to_vi&page=0&size=10
~~~

FE /ngu-phap/a2/?book=a2 có sẵn; lesson/pattern chọn qua query hiện có. Tất cả238 mẫu detailsLoaded=true nên không dùng fallback ví dụ. FE đã chạy chính toGrammarPattern và loadGrammarLearning với snapshot DB thật (714 yêu cầu đọc snapshot): đủ48 bài/238 apiPath/1.428 examples/2.856 audio/4.760 exercises. apiId, apiPath, parent IDs, structure/shortMeaning/definition/scope/note, exerciseId/direction/hint và câu dịch giữ đúng. Progress namespace a2 tách a1. Không cần seed hoặc hardcode dữ liệu FE; không sửa các việc UI khác trong lượt này.

API hiện tại do người dùng chạy sẵn tại localhost:2929 đã trả đúng toàn bộ DTO; đã kiểm tra title tiếng Việt UTF8, từng mẫu/examples/exercises, phân trang và direction filter hai chiều. Parent sai sách trả404. Hai lần chấm guest bằng đáp án chuẩn (mỗi hướng một câu) trả correct/source exact, không gọi AI hoặc ghi điểm người dùng. Chưa thực hiện browser smoke test trong lượt này; kiểm tra adapter không được coi là browser test.

## CLI không chạy ứng dụng

Script import-grammar.ps1 trước đây chạy Spring Boot cổng tạm và Flyway target8. Nay dùng GrammarBookTool thuần JDBC/TransactionTemplate, không tạo Boot context, HTTP listener, Flyway, worker, AI hoặc tải media. Giữ mode Folder tương thích dữ liệu A1; thêm mode File+Catalog+Book cho standalone. inspect không kết nối DB; verify chỉ đọc; import ghi transaction rồi xuất DTO/checksum vào target (ignored).

~~~powershell
.\import-grammar.ps1 -File 'D:/WorkSpace/pirate-data/NhaiTOEIC/ngu phap a2/A2.json' -Catalog 'D:/WorkSpace/pirate-data/NhaiTOEIC/so-tay-tu-vung.json' -Book a2 -Mode inspect
.\import-grammar.ps1 -File 'D:/WorkSpace/pirate-data/NhaiTOEIC/ngu phap a2/A2.json' -Catalog 'D:/WorkSpace/pirate-data/NhaiTOEIC/so-tay-tu-vung.json' -Book a2 -Mode verify
.\import-grammar.ps1 -File 'D:/WorkSpace/pirate-data/NhaiTOEIC/ngu phap a2/A2.json' -Catalog 'D:/WorkSpace/pirate-data/NhaiTOEIC/so-tay-tu-vung.json' -Book a2 -Mode import
~~~

## Kiểm thử

20 targeted Java tests đạt,0 lỗi/bỏ qua:7 parser,6 grammar API integration,6 grading API integration và1 PostgreSQL import integration. Test PG dùng DB tạm riêng; phủ cách ly A1/A2 dù source IDs giống nhau, ví dụ/audio/firstExample, hai hướng dịch/phân trang, nhập đồng thời và idempotency. Hai parser tests mới phủ metadata/provenance từ catalog, catalog thiếu hoặc sai count và lesson sai sách. Các lỗi input được phát hiện trước khi import.

DB TomTOEIC không áp dụng migration mới. Không start/restart ứng dụng hoặc Docker. Bằng chứng ignored: target/grammar-a2-source-check.json, grammar-a2-live-api-check.json, grammar-a2-first-import.json, grammar-book-a2-verification.json. Giữ nguyên URL audio nguồn, không tải hoặc mirror.

## Danh sách bài

| Thứ tự | Slug | Bài | Số mẫu |
|---:|---|---|---:|
| 1 | a2-possessive-pronouns | Cái của tôi, của bạn: mine, yours, hers | 3 |
| 2 | a2-which-whose | Hỏi cái nào, của ai: which, whose | 4 |
| 3 | a2-subject-object-questions | Hỏi ai làm, làm với ai: Who called? Who did you call? | 4 |
| 4 | a2-adverbs-manner | Trạng từ tả cách làm: slowly, fast, good hay well | 6 |
| 5 | a2-word-classes | Nhận ra từ loại trong câu: success, successful, successfully | 4 |
| 6 | a2-comparatives-more-most | So sánh hơn, nhất với từ dài: more expensive, the most beautiful | 5 |
| 7 | a2-as-as | So sánh bằng: as… as, not as… as | 5 |
| 8 | a2-much-many-a-lot-of | Nhiều, ít: much, many, a lot of, a few | 4 |
| 9 | a2-all-every-each | Tất cả, mỗi, hầu hết: all, every, each, most | 4 |
| 10 | a2-zero-article | Khi nào không dùng mạo từ: I like music, go to school | 5 |
| 11 | a2-prepositions-movement | Giới từ chỉ chuyển động: to, into, across | 5 |
| 12 | a2-past-continuous | Quá khứ tiếp diễn và quá khứ đơn: was doing, did, when, while | 7 |
| 13 | a2-when-before-after | Khi, trước khi, sau khi: when, before, after | 4 |
| 14 | a2-could-past-ability | Ngày trước biết làm, làm được: could, couldn't | 4 |
| 15 | a2-used-to | Thói quen ngày xưa: used to | 5 |
| 16 | a2-will | Tương lai đơn: will, won't, I think it'll rain, I'll help | 9 |
| 17 | a2-future-forms | Các cách nói tương lai: I'm meeting, the train leaves, will, going to | 9 |
| 18 | a2-may-might | Có thể, có lẽ: may, might | 4 |
| 19 | a2-polite-requests-could-may-would | Xin phép và nhờ lịch sự: Could I…? May I…? Would you…? | 4 |
| 20 | a2-offers-suggestions | Đề nghị giúp và rủ rê: Shall I…? Why don't we…? | 4 |
| 21 | a2-should | Lời khuyên: should, shouldn't | 5 |
| 22 | a2-have-to-need-to | Phải làm, cần làm: have to, need to | 5 |
| 23 | a2-must-mustnt-be-allowed-to | Phải, cấm, được phép: must, mustn't, be allowed to, don't have to | 9 |
| 24 | a2-exclamation | Câu cảm thán: What a…! How…! | 4 |
| 25 | a2-someone-anything-nobody | Ai đó, cái gì đó, không ai: someone, anything, nobody | 5 |
| 26 | a2-one-ones | Dùng one, ones để khỏi lặp danh từ: the red one | 5 |
| 27 | a2-another-other | Cái khác, cái còn lại: another, other, the other | 4 |
| 28 | a2-reflexive-pronouns | Tự mình, chính mình: myself, yourself, each other | 5 |
| 29 | a2-compound-nouns | Danh từ ghép: bus stop, a ten-minute walk | 5 |
| 30 | a2-look-feel-make-adjective | Trông, cảm thấy, làm cho: look happy, make me happy | 5 |
| 31 | a2-two-objects | Động từ có hai tân ngữ: give me a book, give it to me | 3 |
| 32 | a2-to-infinitive | Động từ, tính từ đi với to V: want to go, happy to help | 5 |
| 33 | a2-verbs-ving | Động từ đi với V-ing, phân biệt với to V: enjoy going, want to go | 7 |
| 34 | a2-to-infinitive-purpose | Nói mục đích với to V: I came here to learn | 4 |
| 35 | a2-it-is-easy-to-it-takes | Câu mở đầu bằng it: It is easy to…, It takes… | 5 |
| 36 | a2-too-enough | Quá và đủ: too, enough | 5 |
| 37 | a2-make-let | Bắt và cho phép ai làm gì: make, let | 5 |
| 38 | a2-adjectives-ing-ed | Tính từ đuôi -ing và -ed: boring, bored | 4 |
| 39 | a2-phrasal-verbs | Cụm động từ: get up, turn it off, look after | 4 |
| 40 | a2-dependent-prepositions | Từ đi với giới từ: good at, wait for, reason for | 5 |
| 41 | a2-zero-conditional | Câu điều kiện loại 0: If you heat ice, it melts | 4 |
| 42 | a2-first-conditional | Câu điều kiện loại 1: If it rains, I will stay home | 4 |
| 43 | a2-present-perfect-form | Hiện tại hoàn thành: have, has + V3 | 5 |
| 44 | a2-present-perfect-experience | Hiện tại hoàn thành nói việc đã từng làm: ever, never | 5 |
| 45 | a2-present-perfect-result | Hiện tại hoàn thành nói việc vừa xảy ra: just, already, yet | 6 |
| 46 | a2-present-perfect-for-since | Hiện tại hoàn thành nói việc kéo dài đến nay: for, since | 6 |
| 47 | a2-that-clauses | Nói rằng, nghĩ rằng: I think that…, I hope that… | 4 |
| 48 | a2-relative-who-which-that | Mệnh đề quan hệ: the man who…, the book that… | 6 |
