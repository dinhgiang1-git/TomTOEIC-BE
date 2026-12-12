# Ngữ pháp B1 — nhập và tích hợp

Nguồn: `D:/WorkSpace/pirate-data/NhaiTOEIC/Ngữ Pháp/B1.json` (4.903.434 bytes). Metadata sách lấy từ catalog nguồn `so-tay-tu-vung.json`, không tự đặt title/count/cover. Slug `b1`, title `Ngữ pháp B1`, level B1; ID `01M9M3J3VSBZRJFBKSCC35G201`.

| Nội dung | Số lượng |
|---|---:|
| Bài học | 56 |
| Mẫu đầy đủ chi tiết | 307 |
| Ví dụ | 1.842 |
| URL audio ví dụ | 3.684 |
| Dịch Anh → Việt | 3.070 |
| Dịch Việt → Anh | 3.070 |

File chứa 56 lesson headers và 307 pattern details; không duplicate detail. Mỗi mẫu có 6 ví dụ và 20 bài dịch. Giữ structure/definition/shortMeaning/scope/note, câu nguồn/câu dịch, hint, nguồn ID và audio nam/nữ như file. URL audio là tham chiếu nguồn, không tải media hoặc kiểm chứng quyền sử dụng.

## Nhập DB và kiểm chứng

Dùng GrammarBookTool/GrammarFolderImporter CLI JDBC transaction, không Spring Boot/Flyway/HTTP/AI. Book trước nhập chưa có. Import và reimport cùng nguồn thành công; toàn bộ ID/DTO/catalog không đổi sau nhập lại. Catalog A1/A2 giữ nguyên. Không backfill hoặc sửa learner progress, awards hay tài khoản QA.

Source SHA256: `f573402b77df53ce1f28173b03ca2c47aaa9e2c642c92063cd3c1b4d8fd67ad1`. Catalog SHA256: `8b0233ea238cfc1f66899940493bc67231e4a962bb182acb84c871b4a401a993`. Derived metadata SHA256: `8144bdb56a16f671840dd01899a7a51aabf6bb6719bbeb6f427b240747a3479d`. ID identity SHA256: `4788eaeebed5da2ae1f00cdadb2d49711c14a96eeaf647b1d36db41e9d23c1b2`. Source snapshots được lưu grammar.source_files theo import source grammar-book-b1. Các export JSON trong backend/target là local ignored.

Đối chiếu source → DB DTO toàn bộ bài/mẫu/ví dụ/bài dịch đều đúng, gồm 3.684 audio và 6.140 exercise IDs. Reimport deepEqual toàn lessonDtos/allBooks và identity SHA. 20 regression đã đạt: GrammarFolderParserTest7 + GrammarApiIntegrationTest7 + GrammarGradingApiIntegrationTest6, không lỗi/bỏ qua. Các grading tests dùng mock provider, không gọi AI thật.

## API và FE

Dùng API chung đã có, không tạo endpoint hoặc schema riêng B1:

- GET `/api/grammar/books/b1`
- GET `/api/grammar/books/b1/lessons`
- GET `/api/grammar/books/b1/lessons/{lesson}/patterns`
- GET `/api/grammar/books/b1/lessons/{lesson}/patterns/{pattern}`
- GET `.../{pattern}/examples`
- GET `.../{pattern}/exercises?page=0&size=200&direction=en_to_vi` (hoặc vi_to_en).

Read-only HTTP tới BE người dùng đã chạy tại2929: 979 GET (book/lessons/56 pattern lists/307 detail+examples+exercises) HTTP200 và khớp exportDB. Không agent nào start/restart ứng dụng, không gửi bài chấm vào tài khoản thật.

FE actual toGrammarPattern/loadGrammarLearning và progress engine đối chiếu đủ 56/307/1842/6140/3684 qua921 lượt DTO transport offline: PASS. Giữ apiId/apiPath/source example IDs/count metadata/audio/exercise direction/hint. Tuyến static `/ngu-phap/b1/?book=b1` đã có; namespace `b1:<lessonId>` tách A1/A2. Chưa cần sửa mã FE hoặc rebuild cho nhập nội dung. Chưa live browser smoke, không gọi AI.

## Các bài học

| # | Slug | Tên | Mẫu |
|---|---|---|---:|
| 1 | b1-articles-names | Mạo từ với tên riêng, địa danh: Vietnam, the USA, the Mekong | 4 |
| 2 | b1-adjective-order | Thứ tự tính từ trước danh từ: a nice big red bag | 4 |
| 3 | b1-participle-adjectives | V3 và V-ing làm tính từ: a broken window, falling leaves | 5 |
| 4 | b1-never-nobody-nothing | Mỗi câu chỉ một từ phủ định: never, nobody, nothing | 4 |
| 5 | b1-few-little | Phân biệt rất ít và một ít: few, a few, little, a little | 6 |
| 6 | b1-both-either-neither | Cả hai, một trong hai, không cái nào: both, either, neither, none | 5 |
| 7 | b1-so-neither | Tôi cũng vậy, tôi cũng không: so do I, neither do I | 5 |
| 8 | b1-until-by-in-time | Đến khi, chậm nhất là, kịp lúc: until, by, in time | 4 |
| 9 | b1-during-while-for | Phân biệt trong lúc và bao lâu: during, while, for | 6 |
| 10 | b1-by-with-like-as | Bằng cách nào, bằng gì, như ai: by, with, like, as | 5 |
| 11 | b1-past-simple-vs-present-perfect | Phân biệt hiện tại hoàn thành và quá khứ đơn: have seen, saw | 5 |
| 12 | b1-present-perfect-continuous | Hiện tại hoàn thành tiếp diễn: have been + V-ing | 5 |
| 13 | b1-present-perfect-simple-vs-continuous | Phân biệt hai thì hoàn thành: have done, have been doing | 5 |
| 14 | b1-past-perfect | Quá khứ hoàn thành và quá khứ đơn: had done, did | 10 |
| 15 | b1-be-about-to | Sắp sửa làm gì: be about to | 4 |
| 16 | b1-future-continuous | Tương lai tiếp diễn: will be + V-ing | 5 |
| 17 | b1-as-soon-as-until-once | Ngay khi, cho đến khi: as soon as, until, once | 5 |
| 18 | b1-be-able-to | Làm được, xoay xở được: be able to, managed to | 5 |
| 19 | b1-ought-to-had-better | Nên, tốt hơn hết là: ought to, had better | 5 |
| 20 | b1-be-supposed-to | Lẽ ra phải, theo quy định: be supposed to | 4 |
| 21 | b1-would-rather-prefer | Thích hơn, muốn hơn: would rather, prefer | 5 |
| 22 | b1-deduction-present | Suy đoán ở hiện tại: must, can't, might | 5 |
| 23 | b1-there-will-be-there-must-be | Sẽ có, chắc có, từng có: there will be, there must be, there used to be | 6 |
| 24 | b1-ving-subject-after-prepositions | V-ing làm chủ ngữ và sau giới từ: Swimming is fun, without saying | 5 |
| 25 | b1-ing-after-expressions | V-ing sau cụm cố định: worth, spend, look forward to | 6 |
| 26 | b1-remember-forget-stop-try | Đổi nghĩa theo to V hay V-ing: remember, stop, try | 5 |
| 27 | b1-perception-verbs | Thấy, nghe ai làm gì: see, hear + O + V-ing hay V | 4 |
| 28 | b1-be-used-to | Đã quen, dần quen: be used to, get used to + V-ing, khác used to + V | 7 |
| 29 | b1-as-since-because-of-due-to | Nêu lý do: as, since, because of, due to | 5 |
| 30 | b1-although-despite | Mặc dù: although, even though, despite, in spite of | 8 |
| 31 | b1-so-that-in-order-to | Để, để mà: so that, in order to, so as to | 5 |
| 32 | b1-in-case | Phòng khi có chuyện: in case, in case hay if | 4 |
| 33 | b1-correlative-conjunctions | Cặp từ nối: both… and, either… or, neither… nor, not only… but also | 6 |
| 34 | b1-linking-words-however-therefore | Từ nối giữa hai câu: however, therefore, moreover | 6 |
| 35 | b1-quite-rather-fairly-pretty | Khá, hơi, tương đối: quite, rather, fairly, pretty | 5 |
| 36 | b1-so-such-that | Đến mức, đến nỗi: so… that, such… that | 5 |
| 37 | b1-much-bigger-bigger-and-bigger | Hơn nhiều, càng ngày càng: much bigger, bigger and bigger | 5 |
| 38 | b1-less-least-fewer | Ít hơn, kém hơn: less, the least, fewer | 5 |
| 39 | b1-adverb-position | Trạng từ đứng ở đâu trong câu: always, still, also, probably | 5 |
| 40 | b1-comment-adverbs | Trạng từ nêu nhận xét: fortunately, honestly, clearly | 5 |
| 41 | b1-passive-present-past | Câu bị động ở hiện tại đơn và quá khứ đơn: is made, was built | 6 |
| 42 | b1-passive-continuous-perfect | Câu bị động đang diễn ra và đã xong: is being done, has been done | 10 |
| 43 | b1-passive-will-modals | Câu bị động với will, can, must, should: will be done, can be done | 5 |
| 44 | b1-causative-have-get | Nhờ, thuê người khác làm: have, get something done | 5 |
| 45 | b1-relative-whose-where-when-why | Mệnh đề quan hệ: whose, where, when, why | 6 |
| 46 | b1-relative-non-defining | Mệnh đề quan hệ có dấu phẩy: who, which, where | 5 |
| 47 | b1-second-conditional | Câu điều kiện loại 2, so với loại 1: If I had time, I would go | 9 |
| 48 | b1-unless-as-long-as | Trừ khi, miễn là, kể cả khi: unless, as long as, even if | 5 |
| 49 | b1-wish-present | Ước điều trái với hiện tại: I wish I had…, I wish I could… | 4 |
| 50 | b1-reported-statements | Câu tường thuật, say hay tell: He said that…, She told me that… | 8 |
| 51 | b1-reported-questions-commands | Tường thuật câu hỏi và lời bảo: asked if, asked where, told me to | 9 |
| 52 | b1-indirect-questions | Hỏi lịch sự, gián tiếp: Do you know where…? I wonder if… | 5 |
| 53 | b1-negative-questions | Câu hỏi phủ định: Isn't it…? Don't you…? | 5 |
| 54 | b1-tag-questions | Câu hỏi đuôi: isn't it?, don't you?, shall we? | 6 |
| 55 | b1-ellipsis | Bỏ bớt từ để khỏi lặp: my sister can, I'd love to | 6 |
| 56 | b1-emphasis-do | Nhấn mạnh với do, does, did: I do like it | 5 |
