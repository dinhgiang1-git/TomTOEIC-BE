# Full Test 1 Listening — bản thảo nguyên bản

## Phạm vi và trạng thái

Biên soạn mới cho Office Operations & Everyday Business, mục tiêu 450–750. Đây là draft nội dung; chưa xuất bản, chưa có reviewer độc lập. Không sao chép câu hỏi/audio ETS hoặc thương mại; không gọi mạng, AI/provider, TTS, tạo/tải ảnh, upload hay ghi DB.

Đủ 54 nhóm / 100 câu: Part1 6 nhóm Q1–6; Part2 25 nhóm Q7–31; Part3 13 nhóm ×3 Q32–70; Part4 10 nhóm ×3 Q71–100. Mỗi nhóm có transcript đầy đủ, mỗi câu có đáp án và giải thích Việt. position từ0 trong từngPart, sourceKey p1_01…p4_10.

Part1/2 option.text rỗng khi thi; transcript/audioScripts có đầy đủ câu nghe và các lựa chọn A-D/A-C. AudioScripts có số câu/nhóm và từng lượt nói, locale dự kiến US/GB/AU/CA, pauseAfterMs đề xuất. Chưa chọn concrete voice/model, chưa có file âm thanh, chưa chứng nhận accent hay pacing. Part3 có p3_03 ba người, các nhóm còn lại hai người. Part3/4 không đọc lại câu hỏi trên màn hình theo kế hoạch.

## Media và kiểm duyệt còn thiếu

Tất cả audioUrl/imageUrl null có chủ ý. Draft chưa đủ điều kiện import/publish vì Listening cần media HTTPS thật. Sáu brief ảnhPart1 mô tả chính xác cảnh cần sản xuất/chọn hợp pháp; đáp án phụ thuộc ảnh thực. Sau khi có ảnh phải kiểm tra từng distractor không vô tình đúng, hành động/trạng thái nhìn thấy được; không thay bằng ảnh gần giống. Không khẳng định ảnh hiện hữu, media-reviewed hoặc rights-reviewed.

Bốn graphic groups nguyên bản: p3_06 (courier), p3_11 (lịch workshop cũ), p4_05 (map chợ), p4_08 (tuyến tình nguyện). imageBriefs ghi đầy đủ nhãn/bảng/sơ đồ để render. p3_11 cố ý hiển thị lịch CŨ để xác định ô đổi Q&A; transcript chuyển coffee đến11:15 sau closing, tránh chồng giờ. Tổng10 briefs (6ảnh+4graphics), nhiều hơn8–9 gợi ý plan để đáp ứng2graphicsPart3+2graphicsPart4. Đây là briefs, chưa phải assets. Muốn giảm media phải editor sửa/duyệt câu tương ứng, không chỉ xóa ảnh.

Các đoạn có nội dung đời sống công sở, chi tiết, paraphrase, dụng ý và hành động tiếp theo. Chưa đo thời lượng thu âm, từ/phút, độ khó thực nghiệm hoặc calibrated score. Hội thoại pilot tương đối ngắn, cần nghe thử để cân nhắc mở rộng tự nhiên và pacing trước release. Đây là tài liệu riêng chứa key/transcript; không đưa dưới static public hoặc learner catalog/start DTO.

## Kiểm tra offline

Assert đối tượng trước ghi:54groups, groups từngPart6/25/13/10; câu mỗi nhóm1/1/3/3; số câu liên tục1–100; key thuộc options; P2 ba options, Parts khác bốn; P1/2 text trống, P3/4 text có; transcripts/explanations không rỗng;54audioScripts;10imageBriefs. Chưa chạy canonical Java full200 normalize, media validation, HTTP checks hoặc import. Parent ghép Reading draft để kiểm tra full200.

Phân bố key theoPart:
{
  "1": {
    "B": 1,
    "A": 2,
    "D": 2,
    "C": 1
  },
  "2": {
    "B": 8,
    "A": 9,
    "C": 8
  },
  "3": {
    "A": 10,
    "B": 10,
    "C": 10,
    "D": 9
  },
  "4": {
    "B": 8,
    "C": 8,
    "D": 7,
    "A": 7
  }
}

## Handoff

Ghép groups vào ExamDraft full200 sau khi Reading sẵn sàng. audioScripts ở đây dùng turns theo phân công authoring; chuyển đổi có kiểm tra sang manifest schemaVersion1 của generate_exam_audio.py (segments và explicitvoices do operator chọn). Speaker IDs cục bộ từnggroup; tránh vô tình gán một voice cho mọi nhân vật.

Chủ dự án/editor cần ghi nguồn original/rightsNote/sourceUrl đúng quy trình và kiểm duyệt độc lập. Không tự chọn URL, reviewer, ngày duyệt, voice hoặc model. Chỉ đặt mediaReviewed/published khi đã kiểm duyệt nội dung, tài sản, transcript alignment và HTTPS thực.

Final editorial check: P3/P4 option positions đã hoán vị deterministic để bỏ thứ tự key tuần hoànABCD; bảo toàn đúng nguyên văn correct-answer text và count từngkey. P1/P2 labels/transcript/audioScripts giữ nguyên.
