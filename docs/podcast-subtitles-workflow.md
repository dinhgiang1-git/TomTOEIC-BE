# Quy trình nạp phụ đề ASR cho 3 kệ Podcast mới (Shadowing & Dictation)

## 1. Cấu trúc thư viện mới (23 video hoạt động + 16 video đã ẩn an toàn)

| File bundle | Kệ hiển thị | Số video | Trình độ | Trạng thái phụ đề |
| :--- | :--- | :---: | :---: | :--- |
| `03-elia-english-podcast.json` | Elia English · Hội thoại nền tảng (`@EliaEnglishChannel`) | 5 | A2–B1 | Chờ file ASR cục bộ (`cues: []`) |
| `04-thirty-minute-everyday.json` | 30-Minute Everyday · Giao tiếp thực tế (`@30-minuteeveryday`) | 5 | A2–B1 | Chờ file ASR cục bộ (`cues: []`) |
| `05-twenty-five-minute-everyday.json` | 25-Minute Everyday · Hội thoại nâng cao (`@25-minute-everyday`) | 5 | B2–C1 | Chờ file ASR cục bộ (`cues: []`) |
| `01-workplace-office.json` | Tiếng Anh công sở (`@bbclearningenglish`) | 5 | A2–B2 | **Đã đủ cues + IPA + Dịch VI** |
| `02-everyday-conversations.json` | Giao tiếp hằng ngày A1 (`@bbclearningenglish`) | 3 | A1 | **Đã đủ cues + IPA + Dịch VI** |
| `99-retired-videos.json` | Video đã loại bỏ (`catalogActive: false`) | 16 | — | Ẩn khỏi kệ, giữ nguyên lịch sử DB |

> **Video đã loại bỏ (`catalogActive: false`):** 5 video TED-Ed, 5 video BBC 6 Minute English, 2 video Bob the Canadian (171–209 WPM + dính cue SFX), 2 video Easy English auto-caption cũ, và 2 video BBC English at Work không có phụ đề.

---

## 2. Danh sách 15 video podcast mới & tên file phụ đề cần đặt vào `raw-captions/`

Đặt các file phụ đề tiếng Anh (`.en.vtt`, `.en.srt` hoặc `.en.xml`) vào thư mục:
`backend/target/video-subtitles/raw-captions/`

### Elia English Channel (`@EliaEnglishChannel`)
- `FypCodgy9As.en.vtt` — Stop Translating! How to Think in English (17:41, A2)
- `o9V8y9e6JhU.en.vtt` — Do It Today, Not Tomorrow | Stop Procrastinating (19:58, A2)
- `nEhax9go4yY.en.vtt` — How to Build a Daily Routine That Actually Works (22:30, A2)
- `E2dJaONWfDo.en.vtt` — Learn to Say No Without Feeling Guilty! (21:39, B1)
- `h_8MlkmaW-w.en.vtt` — Nervous During Job Interviews? Try These 5 Tips! (25:27, B1)

### 30-Minute Everyday (`@30-minuteeveryday`)
- `2_alZ8eCQz4.en.vtt` — Stop Saying Yes to Everyone! (23:22, A2)
- `8XQ7Nx8rXek.en.vtt` — Small Steps Every Day Lead to Big Results! (26:14, A2)
- `QsOfJDlfi4M.en.vtt` — Follow Your Dream Job! (25:52, B1)
- `Nh6kyBYwOYU.en.vtt` — Everyday English You Need at Work! (27:50, B1)
- `uxy7DrWlFtI.en.vtt` — Speak English Without Fear! (30:06, B1)

### 25-Minute Everyday (`@25-minute-everyday`)
- `2xn6jQ4qXuw.en.vtt` — Small Choices Can Change Your Whole Day! (21:51, B2)
- `cDfC80tAscs.en.vtt` — You Are Not Lazy, You Just Need a Better Routine! (21:56, B2)
- `FkZo43H39OY.en.vtt` — Nothing Feels Better Than Going Home After Work! (23:06, B2)
- `e78JQVzsXWw.en.vtt` — Learn English With AI: Practice Speaking Anytime (31:24, B2)
- `50YVFACxbls.en.vtt` — How to Stop Freezing When You Speak English (36:01, C1)

---

## 3. Lệnh chạy pipeline xử lý ASR → Cues → Dịch VI → US IPA → Import DB

Chạy từ thư mục `backend/`:

```powershell
# Bước 1: Chuẩn hóa toàn bộ file ASR trong raw-captions/, gom câu Shadowing,
# xuất template dịch VI (*.to-translate.json) và chạy gắn US IPA thử nghiệm:
python -B tools/prepare_asr_captions.py --batch `
  --bundles-dir src/main/resources/listening/bundles `
  --raw-dir target/video-subtitles/raw-captions `
  --work-dir target/video-subtitles/podcast-work `
  --lexicon target/video-subtitles/lexicon-us-v3.json

# Bước 2: Sau khi hoàn thiện bản dịch tiếng Việt vào target/video-subtitles/vi-maps/<youtubeId>.vi.json
# và file xác nhận timing vào target/video-subtitles/reviews/<youtubeId>.review.json,
# chạy lại lệnh Bước 1 để sinh bản *.enriched.json đã xác thực, sau đó kiểm tra readiness:
python -B tools/validate_video_subtitles.py target/video-subtitles/podcast-work/candidates/<youtubeId>.enriched.json --min-ipa 95

# Bước 3: Kiểm định offline toàn bộ thư mục bundles trước khi import:
.\video-import.ps1 -Mode validate -Path src/main/resources/listening/bundles

# Bước 4: Nạp an toàn vào PostgreSQL (không xóa lịch sử học cũ, tự ẩn 16 video đã retire):
.\video-import.ps1 -Mode import -Path src/main/resources/listening/bundles
```
