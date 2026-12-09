# Listening YouTube API contract

Base `/api/listening/videos`, tách khỏi `/api/listening/lessons` (audio_sentence giữ nguyên). Backend chỉ lưu metadata/cues được curate; player nhúng video YouTube gốc. Không tải tách media, không scrape phụ đề YouTube và không tự tạo timecode.

## Read

- `GET /api/listening/videos?page=0&size=20&channel=voa-learning-english&level=A1&q=` -> `{items,page,size,total}`.
- `GET /api/listening/videos/{videoId}` -> một video + `cues`.
- videoId là ULID nội bộ; `media.youtubeId` là ID YouTube 11 ký tự.

Video DTO:

```json
{
  "id":"ULID",
  "slug":"voa-lle1-lesson-1-welcome",
  "title":"Let's Learn English — Lesson 1: Welcome!",
  "description":"Beginner English lesson from VOA Learning English.",
  "channel":{"code":"voa-learning-english","title":"VOA Learning English","url":"https://www.youtube.com/voalearningenglish"},
  "level":"A1",
  "levelSource":"curated_beginner_mapping",
  "media":{"kind":"youtube","youtubeId":"WR9_nsLyaEY","watchUrl":"https://www.youtube.com/watch?v=WR9_nsLyaEY","embedUrl":"https://www.youtube-nocookie.com/embed/WR9_nsLyaEY"},
  "thumbnailUrl":"https://i.ytimg.com/vi/WR9_nsLyaEY/hqdefault.jpg",
  "sourceUrl":"https://learningenglish.voanews.com/a/lets-learn-english-lesson-one/3111026.html",
  "verificationUrl":"https://www.youtube.com/watch?v=WR9_nsLyaEY",
  "attribution":"VOA Learning English — learningenglish.voanews.com",
  "license":{"label":"VOA own material: publisher public-domain statement","sourceUrl":"https://learningenglish.voanews.com/p/6861.html"},
  "captions":{"status":"not_available","sourceUrl":null,"provenance":null,"timingVerified":false},
  "cueCount":0,
  "capabilities":{"timedTranscript":false,"dictation":false,"shadowing":true,"recordingUpload":false},
  "contentVersion":"SHA256"
}
```

Detail có thêm `cues:[{id,position,startMs,endMs}]`; chỉ có khi timestamp thật đã được kiểm chứng với đúng bản video. Text không trả mặc định để không mở đáp án dictation. Null có thể omitted. Không có duration nếu chưa xác minh. level A1 là tag biên tập cho beginner, không nói VOA đã cấp CEFR. sourceUrl là bài học tham khảo, không bảo đảm bản player VOA/YouTube có timeline giống nhau.

FE dùng `media.youtubeId` với YouTube IFrame API và origin hiện tại, không autoplay audio hidden hoặc nhúng player bị che; xử lý video bị xóa/cấm embed bằng lỗi player và link watch/source. Backend không bảo đảm video vẫn xem được ở mọi quốc gia.

## Timed cues (khi có nguồn hợp lệ)

- `POST /{videoId}/cues/{cueId}/reveal` body `{contentVersion}` -> `{contentVersion,referenceText,translation?}`.
- `POST /{videoId}/cues/{cueId}/check` body `{contentVersion,answer}` -> `{contentVersion,correct,referenceText,translation?,tokens:[{operation,expected?,actual?}]}`. Public check/reveal; JWT optional. Nếu đúng và có JWT, +1 lần đầu cho user/video-cue, streak theo ngày VN. Không đổi counter bằng số điểm FE gửi.
- Chưa có cues => route cue không tồn tại trả 404; FE phải tôn trọng capabilities.dictation=false, không hiện bài nghe-chép giả.
- `GET /api/listening/me/videos/{videoId}/progress` JWT -> `{videoId,contentVersion,revision,positionMs,cueId?,mode,completed,contentChanged,updatedAt?}`.
- `PUT /api/listening/me/videos/{videoId}/progress` JWT body `{contentVersion,expectedRevision,requestId,positionMs,cueId?,mode,completed}`. mode listen|dictation|shadow. requestId UUID, retry latest same payload idempotent, stale revision/content 409. positionMs integer 0..86400000; không ghi nhận điểm hoặc ngày học từ checkpoint/video playback. Không có timeline thật thì cueId phải null/absent; dictation bị từ chối. Guest dùng local.

## Ingestion/provenance

Curated source file có metadata nguồn, xác minh video ID từ kênh chính thức, policy URL, và optional captions object/cues. Timed data chỉ được nhận nếu có captions source URL, provenance, reviewer/date và timingVerified=true cho đúng YouTube version; cue startMs/endMs lấy từ VTT/SRT hợp lệ hoặc editor căn tay và kiểm tra trực tiếp đúng bản YouTube, không chia đều theo câu. Giữ source snapshot/checksum, giữ ULID khi import lại. Không tự lấy captions qua YouTube endpoint không được cấp quyền.

Đang xác minh VOA lesson1/2. Hiện có transcript untimed trên bài VOA, chưa tìm được VTT/SRT công bố khớp đúng YouTube version. Khi có source timed thật sẽ nhập bằng pipeline này, không cần đổi API hay dựng timecode. Contract triển khai trước để FE làm UI có/không cues theo capabilities.

## Import metadata / editor timeline

Đã xác minh 4 ID qua YouTube oEmbed (author VOA Learning English, @voalearningenglish), ngày 2026-12-09. Bundle: `src/main/resources/listening/voa-videos.json`. Cả 4 hiện không có timed captions đã review. Không có dữ liệu thời lượng bịa.

Importer offline, không có public write API: chạy Java main với `--server.port=0 --app.listening.video-import-file=src/main/resources/listening/voa-videos.json --app.listening.import-and-exit=true` (classpath hoặc jar đã build, cwd backend). Chạy lại giữ ULID video và cue theo `youtubeId` / `cues[].key`. Các cue bị bỏ khỏi bundle được đánh inactive, không xóa lịch sử điểm. Giữ nguyên key khi sửa timing/chính tả; không đổi key để tạo thêm điểm. Bundle tối đa 10 MB, 500 videos, 2000 cues/video; snapshot checksum và nội dung gốc giữ trong listening.video_sources.

Muốn bổ sung timeline, editor phải nghe và căn chính xác bản `youtubeId`, không dùng timeline bản khác/chia đều. `captions` gồm `youtubeId`, `timingVerified:true`, `sourceUrl` HTTPS, `provenance:publisher_timed|editor_manual`, `reviewer`, `reviewedOn` YYYY-MM-DD, `evidence` (VTT hoặc ghi chú kiểm tra đầy đủ). `cues` mỗi dòng có `key` ổn định, `startMs`, `endMs`, `textEn`, optional `textVi`. Timing nguyên ms tăng dần, không chồng nhau, trong 24 giờ. Nguồn editor_manual được chấp nhận, provenance công khai phân biệt rõ publisher. Evidence chỉ giữ nội bộ, không trả catalog. Importer xác thực cấu trúc; editor chịu trách nhiệm nguồn/quyền sử dụng/khớp âm thanh, không tự chứng minh điều này bằng machine.

Pipeline không tự tải caption/media. Có thể thêm VTT tự biên tập vào bundle; lần import sau capabilities đổi và FE có sẵn cues/reveal/check. Với 4 bài hiện tại: nghe, shadowing, ghi âm local và A–B loop do FE chọn vị trí thực; chưa có tự chấm dictation video. Các bài audio_sentence vẫn tự chấm bình thường.

Tool chuẩn bị VTT offline: `python tools/prepare_video_captions.py --bundle src/main/resources/listening/voa-videos.json --youtube-id WR9_nsLyaEY --vtt reviewed.vtt --source-url https://www.youtube.com/watch?v=WR9_nsLyaEY --reviewer EDITOR --reviewed-on 2026-12-09 --provenance editor_manual --output reviewed-bundle.json`. Mỗi cue trong VTT cần ID tường minh ổn định. Tool không gọi mạng/DB, không tự căn giờ, không ghi đè nguồn. Reviewer phải kiểm tra trước khi chạy importer. Caption do editor tạo cần dùng câu thực nghe thấy, không suy đoán từ frame hoặc transcript bản khác.

## Implementation status — READY / LIVE

Backend 8080 đã restart với Flyway V11; GET /api/health OK, GET catalog trả 4 videos thật từ DB, detail cues=[] và dictation=false đúng dữ liệu. 82 Java tests qua (0 failures/errors), thêm 2 Python tests cho converter VTT qua. Năm integration scenarios mới bao gồm nhập lại giữ ID/snapshot, ẩn đáp án/evidence, auth/private resume, retry idempotent/xung đột revision và content version, đúng/sai/guest/repeat scoring, từ chối cue thiếu review/sai video/timing và retire cue mà giữ lịch sử điểm. Kiểm thử chấm cue dùng fixture tổng hợp CHỈ trong H2, không đưa timestamp giả vào PostgreSQL.

API sẵn cho FE kiểm tra thực catalog/IFrame/manual A–B/shadowing/resume. Các video VOA chưa có reviewed timed cues nên chưa tự chấm dictation video; API audio_sentence cũ vẫn dùng được. Chưa kiểm thử live YouTube captions hay chấm cue thật vì không có nguồn căn giờ phù hợp. Không sửa FE; tài khoản QA và dữ liệu điểm được giữ theo yêu cầu người dùng.

Live HTTP/JWT/PostgreSQL smoke: guest resume 401; retry cùng payload giữ revision; 4 cập nhật đồng thời cùng expectedRevision cho kết quả 1×200 + 3×409; dictation không cues trả400; checkpoint không cộng điểm (QA vẫn4). Tài khoản QA giữ nguyên, chỉ kết thúc phiên smoke mới tạo. Metadata/cues đọc chung một MVCC snapshot để không trộn version trong lúc import.

Final build đã restart lại 8080 sau sửa đọc snapshot; HTTP health UP, catalog4, audio_sentence32 còn hoạt động. Không thay đổi DTO đã thống nhất với FE.

## FE browser validation (reported by FE chat)

Catalog4/filter C2 empty, audio_sentence32 vẫn tải; WR9 nhúng nocookie phát thật khoảng3:51. A0/B9 loop2x sau8.76giây thực còn playing và time6.98 (<9), speed API2x. Guest pause/save7sec/reload hiển thị Continue0:07; notes hoạt động. Mobile390: body/root375, player343x200, không overflow. Recorder reuse UI đã kiểm tra, chưa kiểm tra microphone vật lý. FE báo typecheck/build pass. Đây là kiểm tra xem/nghe/loop/resume, không xác nhận đã hoàn thành tự chấm dictation cho4video untimed.

## Tiếp tục nghiên cứu phụ đề — 2026-12-09

Đã khởi động lại Docker Desktop đúng đường dẫn cài theo user và PostgreSQL container postgresql-postgres-1; backend8080 hiện healthUP, catalog4 giữ nguyên (PID26468 ở lần kiểm tra này). Không thay schema/code FE hay dữ liệu QA.

Nguồn khảo sát mới:
- A Clean Slate: YouTube iVk7Ft6gl5w / VOA https://learningenglish.voanews.com/a/7907558.html. Native UI báo CC unavailable; HTML publisher không thấy VTT/SRT/textTracks. Không nhập thêm.
- To Poison the Well: https://www.youtube.com/watch?v=TEfLTDq9Td8 ; publisher https://learningenglish.voanews.com/a/7244784.html. Official verified VOA channel. Qua YouTube search filter Subtitles/CC, Settings có track English (không gắn nhãn auto-generated); browser export báo authored or unspecified. Không vì label English mà khẳng định người của VOA đã viết/căn giờ.
- Export qua chức năng trình duyệt hợp lệ thành công: 7 block bắt đầu0:00/0:12/0:20/0:28/0:35/0:43/0:51; chỉ có start ở độ chính xác giây, không có end time gốc. Nhiều block cắt giữa câu. Text mô tả khác transcript ở new restaurant / so I'm sure và bỏ một câu cuối.
- Quan trọng: click block0:20 trên transcript đưa player tới0:20 nhưng frame thực vẫn đang kết thúc câu hỏi giới thiệu (chữ burned-in “to poison the well mean?”), trong khi block0:20 đã bắt đầu “my old roommate opened...”. Như vậy nguồn này chưa chứng minh timing khớp, không thể lấy nguyên mốc rồi gắn timingVerified=true.
- Burned Out tY_aZGzpb0Y: native player báo CC unavailable. Không lấy audio/video rời, không dùng endpoint scrape hoặc tự suy diễn end time bằng start của block sau.

Kết luận: tìm được ứng viên có soft transcript thật (TEfLTDq9Td8), nhưng CHƯA có timeline đủ kiểm chứng để đưa vào DB tự chấm. Giữ catalog4 và capabilities.dictation=false. Bước content còn lại là editor nghe và căn lại start/end trên đúng bản YouTube, hoặc nguồn caption khác có end time và đã đối chiếu. API/importer/FE generic cue path đã sẵn, không cần đổi schema khi có bundle reviewed. Không coi phụ thuộc nội dung này là đã hoàn thành.
