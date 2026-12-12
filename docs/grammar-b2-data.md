# Ngữ pháp B2 — dữ liệu, API và tích hợp FE

Nguồn: `D:/WorkSpace/pirate-data/NhaiTOEIC/Ngữ Pháp/B2.json` (4.423.932 bytes). Metadata lấy từ catalog nguồn `so-tay-tu-vung.json`; không sửa các file nguồn.

Book slug `b2`, title `Ngữ pháp B2`, level B2, ID `01M9N7YE08DBKKZQXR52C6DARD`.

| Nội dung | Số lượng |
|---|---:|
| Bài học | 42 |
| Mẫu đầy đủ chi tiết | 227 |
| Ví dụ | 1.362 |
| URL audio ví dụ | 2.724 |
| Bài dịch Anh → Việt | 2.270 |
| Bài dịch Việt → Anh | 2.270 |

## Phân tích nguồn và nhập DB

320 response envelopes thành công gồm 50 lesson headers (42 riêng biệt, 8 bản lặp giống hệt) và 270 pattern details (227 riêng biệt, 43 bản lặp giống hệt). Mỗi mẫu có 6 ví dụ và 20 bài dịch. Parser gộp header giống hệt, vẫn từ chối header xung đột trong cả standalone và folder. Hai regression mới kiểm tra gộp bản giống nhau, giữ raw source và từ chối xung đột. Các kiểm tra parent/count/firstExample/direction/media vẫn giữ nguyên.

Import bằng GrammarBookTool/GrammarFolderImporter CLI JDBC trong transaction, không Spring Boot, HTTP listener, Flyway hay AI. Book B2 chưa có trước nhập. Đã nhập và nhập lại: toàn bộ 6.172 ID book/lesson/pattern/example/exercise và DTO/catalog không đổi. Metadata các sách khác giữ nguyên. Không sửa learner progress, awards hay tài khoản QA.

Giữ nguyên structure/definition/shortMeaning/scope/note, câu Anh/Việt, hint và audio nam/nữ. Source ID được importer dùng để ánh xạ/upsert; public API dùng ULID. URL audio chỉ là tham chiếu nguồn, không tải media. Raw B2.json, catalog và derived catalog được lưu ở grammar.source_files; chỉ dữ liệu chuẩn hóa loại bỏ bản lặp.

- B2.json SHA256: `628b07b466ca2d057a079bfc466fd0b2ef2ab80b94ad888aa144a26c45ac6ffa`
- catalog-so-tay-tu-vung.json SHA256: `8b0233ea238cfc1f66899940493bc67231e4a962bb182acb84c871b4a401a993`
- derived-book-catalog.json SHA256: `b547363fb14afb0fdf62288c26f5f2105005ee14b5b3240e2b30187593d770ed`

Identity SHA256 sau nhập và nhập lại: `588b70423202643fbaf52233bdd618222d7e9af22838bf9fe66353fb3699d6b2`.

## API và FE

Dùng API chung, không tạo schema/endpoint riêng cho B2:

- GET `/api/grammar/books/b2`
- GET `/api/grammar/books/b2/lessons`
- GET `/api/grammar/books/b2/lessons/{lesson}/patterns`
- GET `/api/grammar/books/b2/lessons/{lesson}/patterns/{pattern}`
- GET `.../{pattern}/examples`
- GET `.../{pattern}/exercises?page=0&size=200`
- GET `.../{pattern}/exercises?direction=en_to_vi&page=0&size=10` (hoặc `vi_to_en`).

Đã đối chiếu source → DB DTO đủ 42/227/1362/4540/2724, gồm parent IDs và các trường nội dung. 22 backend regression PASS (Parser9 + API7 + Grading6), không lỗi/bỏ qua; grading dùng mock provider, không gọi AI thật.

Read-only HTTP tới backend người dùng đang chạy tại2929: 1.179 GET đều200 và khớp DTO DB (book/lessons/pattern lists/detail/examples/exercises và hai hướng dịch). API bỏ thuộc tính object có giá trị null theo cấu hình hiện có; đối chiếu đầy đủ các trường có giá trị và toàn bộ phần tử mảng. Không start/restart dịch vụ hoặc gửi grade vào tài khoản thật.

FE actual toGrammarPattern/loadGrammarLearning đã đối chiếu offline 681 DTO requests trên đủ 42 bài/227 mẫu/1362 ví dụ/4540 bài tập/2724 audio, giữ toàn bộ nội dung/counts/details/IDs/hint/gender/URL. Actual progress chỉ đếm bài tập en→vi; namespace `b2:<lessonId>` cách ly A1/A2/B1. Tuyến `/ngu-phap/b2/?book=b2` có sẵn trong static params và export; links giữ book=b2. Không cần sửa mã FE/seed/rebuild cho dữ liệu mới. Chưa live browser smoke.

Local ignored artifacts trong backend/target: grammar-b2-before.json, grammar-b2-first-import.json, grammar-b2-reimport.json, grammar-b2-source-verification.json, grammar-b2-http-verification.json.

## Danh sách bài học

| # | Slug | Tên | Mẫu |
|---|---|---|---:|
| 1 | b2-articles-generic | Mạo từ khi nói chung về một loài, một loại: dogs, a dog, the tiger | 4 |
| 2 | b2-gradable-adjectives | Tính từ thường và cực mạnh: very cold, absolutely freezing | 5 |
| 3 | b2-adjective-position | Tính từ ở vị trí đặc biệt: asleep, the people involved | 5 |
| 4 | b2-a-large-number-of-a-great-deal-of | Nhiều, ít trong văn trang trọng: a large number of, a great deal of | 4 |
| 5 | b2-subject-verb-agreement | Chia động từ theo chủ ngữ: one of, as well as, news, the team | 10 |
| 6 | b2-the-more-the-better | Càng… càng: the more…, the more… | 5 |
| 7 | b2-hardly-scarcely-barely | Hầu như không: hardly, scarcely, barely, rarely | 5 |
| 8 | b2-whereas-while-yet | Nối ý trái ngược: whereas, while, yet | 5 |
| 9 | b2-whatever-no-matter | Bất cứ, dù cho: whatever, whoever, no matter what | 5 |
| 10 | b2-would-past-habits | Thói quen cũ, không chịu làm: would, wouldn't | 5 |
| 11 | b2-past-perfect-continuous | Quá khứ hoàn thành tiếp diễn, thì kể chuyện: had been doing, had done | 9 |
| 12 | b2-future-in-the-past | Tương lai nhìn từ quá khứ: was going to, would | 5 |
| 13 | b2-future-perfect | Tương lai hoàn thành: will have done | 6 |
| 14 | b2-future-perfect-continuous | Tương lai hoàn thành tiếp diễn: will have been + V-ing | 5 |
| 15 | b2-should-have-could-have | Tiếc và trách việc đã qua: should have, could have | 5 |
| 16 | b2-deduction-past | Suy đoán về quá khứ: must have, might have, can't have | 6 |
| 17 | b2-must-be-doing-must-have-been-doing | Suy đoán việc đang diễn ra: must be doing, must have been doing | 5 |
| 18 | b2-neednt-have | Không cần làm: needn't, needn't have, didn't need to | 4 |
| 19 | b2-might-as-well | Thôi thì cứ làm: might as well, may as well | 5 |
| 20 | b2-dare | Dám làm gì: dare, daren't, How dare you…? | 5 |
| 21 | b2-third-conditional | Câu điều kiện loại 3 và loại 2: If I had known, I would have come | 9 |
| 22 | b2-mixed-conditionals | Câu điều kiện hỗn hợp: If I had studied, I would be a doctor now | 4 |
| 23 | b2-wish-past-would | Ước việc đã qua, mong ai thay đổi: I wish I had…, I wish you would… | 5 |
| 24 | b2-would-rather-past | Muốn người khác làm gì: I'd rather you didn't | 5 |
| 25 | b2-as-if | Như thể, trông như là: as if, as though | 5 |
| 26 | b2-its-time | Đã đến lúc: it's time to V, it's time we left | 4 |
| 27 | b2-reporting-verbs | Kể lại lời khuyên, lời hứa, lời nhận lỗi: advise, promise, admit | 5 |
| 28 | b2-causative-person | Nhờ người khác làm: have someone do, get someone to do | 5 |
| 29 | b2-ving-advanced | V-ing nâng cao: not doing, my doing, having done | 5 |
| 30 | b2-infinitive-passive-perfect | Được làm, đã làm với to V: to be done, to have done | 4 |
| 31 | b2-passive-past-and-modal-perfect | Bị động khi kể chuyện, suy đoán: had been done, must have been done | 9 |
| 32 | b2-get-passive | Bị động với get: get paid, get hurt | 4 |
| 33 | b2-passive-two-objects-make-let | Bị động với động từ đặc biệt: I was given, be looked after, be made to | 9 |
| 34 | b2-passive-reporting | Người ta nói rằng: it is said that, he is said to | 5 |
| 35 | b2-it-is-clear-that-it-seems-that | Câu mở đầu bằng it với that: It is clear that…, It seems that… | 4 |
| 36 | b2-noun-clauses | Mệnh đề làm chủ ngữ, tân ngữ: what, whether, the fact that | 5 |
| 37 | b2-relative-which-prep | Giới từ trong mệnh đề quan hệ: in which, with whom | 5 |
| 38 | b2-relative-which-some-of-whom | Mệnh đề quan hệ về cả việc, một phần nhóm: which, some of whom | 6 |
| 39 | b2-relative-reduced | Rút gọn mệnh đề quan hệ: the man standing there, the car made in Japan | 5 |
| 40 | b2-participle-clauses | Rút gọn mệnh đề bằng V-ing, V3: Walking home, …, Built in 1990, … | 5 |
| 41 | b2-cleft-it | Nhấn mạnh bằng câu chẻ: It was Lan who called | 5 |
| 42 | b2-cleft-what | Nhấn mạnh với what, all: What I need is…, All I want is… | 6 |
