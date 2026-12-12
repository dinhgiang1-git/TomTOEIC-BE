-- V25: Phase 1 out-of-the-box seed content (zero fabricated audio or unverified external media)
-- 1) 30 realistic TOEIC Reading Diagnostic questions covering Parts 5, 6, and 7 (12 Part 5, 8 Part 6, 10 Part 7)
--    across Easy / Medium / Hard difficulty bands. Part 1-4 Listening items are intentionally omitted until real
--    reviewed audio files are hosted; DiagnosticQuestionStore runs honestly in reading_only mode until then.
-- 2) 2 free published TOEIC Reading Mini-Tests (toeic-mini-1, toeic-mini-2) with 15 questions each (Parts 5-7).
-- All inserts use valid Crockford Base32 ULIDs and idempotent WHERE NOT EXISTS guards.

-- ============================================================================
-- PART A: 30 TOEIC Reading Diagnostic Questions (assessment.diagnostic_questions)
-- ============================================================================
INSERT INTO assessment.diagnostic_questions (
    id, source_key, part, skill_tag, difficulty, prompt, passage,
    audio_url, image_url, options, correct_key, explanation_vi,
    active, source_url, rights_note, media_reviewed, content_hash
)
SELECT
    seed.id, seed.source_key, seed.part, seed.skill_tag, seed.difficulty, seed.prompt, seed.passage,
    NULL, NULL, CAST(seed.options AS jsonb), seed.correct_key, seed.explanation_vi,
    true,
    'https://example.com/tomtoeic-internal-seed/diagnostic-v1',
    'Original in-house Phase 1 TOEIC Reading diagnostic item authored for TomTOEIC (text-only, no third-party media).',
    false,
    md5(seed.source_key || ':v25a') || md5(seed.source_key || ':v25b')
FROM (
    VALUES
    -- Part 5 (12 questions: 4 easy, 4 medium, 4 hard)
    (
        '01JDAG00000000000000000001',
        'p5_pronoun_case_easy',
        5,
        'part5_pronoun',
        -1.40,
        'Please submit the travel expense receipts to Mr. Quang so that _____ can approve the reimbursement before Friday.',
        NULL,
        '[{"key":"A","text":"he"},{"key":"B","text":"him"},{"key":"C","text":"his"},{"key":"D","text":"himself"}]',
        'A',
        'Vị trí trống đứng trước trợ động từ "can approve", cần đại từ nhân xưng làm chủ ngữ -> "he" (đáp án A).'
    ),
    (
        '01JDAG00000000000000000002',
        'p5_verb_tense_easy',
        5,
        'part5_verb_tense',
        -1.20,
        'Our logistics partner _____ a new regional distribution hub in Da Nang next quarter.',
        NULL,
        '[{"key":"A","text":"opened"},{"key":"B","text":"will open"},{"key":"C","text":"was opening"},{"key":"D","text":"has opened"}]',
        'B',
        'Trạng từ chỉ thời gian tương lai "next quarter" đòi hỏi thì tương lai đơn "will open" -> đáp án B.'
    ),
    (
        '01JDAG00000000000000000003',
        'p5_preposition_time_easy',
        5,
        'part5_preposition',
        -1.10,
        'The reception desk operates from 8:00 A.M. _____ 6:00 P.M. Monday through Friday.',
        NULL,
        '[{"key":"A","text":"until"},{"key":"B","text":"among"},{"key":"C","text":"during"},{"key":"D","text":"beside"}]',
        'A',
        'Cấu trúc chỉ khoảng thời gian "from ... until/to ..." -> đáp án A ("until").'
    ),
    (
        '01JDAG00000000000000000004',
        'p5_noun_form_easy',
        5,
        'part5_word_form',
        -1.00,
        'Every new employee receives a printed handbook during the first-day _____ session.',
        NULL,
        '[{"key":"A","text":"orient"},{"key":"B","text":"oriented"},{"key":"C","text":"orientation"},{"key":"D","text":"orienting"}]',
        'C',
        'Cụm danh từ ghép chuẩn trong tiếng Anh công sở là "orientation session" (buổi định hướng nhân sự mới) -> đáp án C.'
    ),
    (
        '01JDAG00000000000000000005',
        'p5_word_form_medium',
        5,
        'part5_word_form',
        -0.30,
        'The engineering team completed the server migration _____ ahead of the scheduled maintenance window.',
        NULL,
        '[{"key":"A","text":"smooth"},{"key":"B","text":"smoothly"},{"key":"C","text":"smoothness"},{"key":"D","text":"smoothed"}]',
        'B',
        'Cần trạng từ bổ nghĩa cho động từ "completed" (hoàn thành một cách suôn sẻ) -> "smoothly" (đáp án B).'
    ),
    (
        '01JDAG00000000000000000006',
        'p5_subject_verb_medium',
        5,
        'part5_subject_verb',
        -0.10,
        'Neither the operations director nor the branch managers _____ approved the revised overtime schedule yet.',
        NULL,
        '[{"key":"A","text":"has"},{"key":"B","text":"have"},{"key":"C","text":"is"},{"key":"D","text":"was"}]',
        'B',
        'Với cấu trúc "Neither A nor B", động từ chia theo chủ ngữ gần nhất B ("the branch managers" - số nhiều) -> "have" (đáp án B).'
    ),
    (
        '01JDAG00000000000000000007',
        'p5_preposition_conjunction_medium',
        5,
        'part5_conjunction',
        0.30,
        '_____ the brief power outage on Tuesday afternoon, all customer orders were processed without delay.',
        NULL,
        '[{"key":"A","text":"Although"},{"key":"B","text":"Despite"},{"key":"C","text":"Because"},{"key":"D","text":"Unless"}]',
        'B',
        'Phía sau chỗ trống là cụm danh từ "the brief power outage" và mang nghĩa tương phản -> dùng giới từ "Despite" (đáp án B). "Although" cần mệnh đề S+V.'
    ),
    (
        '01JDAG00000000000000000008',
        'p5_relative_pronoun_medium',
        5,
        'part5_relative_clause',
        0.60,
        'Clients _____ subscriptions renew automatically will receive a reminder e-mail seven days in advance.',
        NULL,
        '[{"key":"A","text":"who"},{"key":"B","text":"whom"},{"key":"C","text":"whose"},{"key":"D","text":"which"}]',
        'C',
        'Trước danh từ "subscriptions" cần đại từ quan hệ sở hữu "whose" (khách hàng có gói đăng ký tự động gia hạn) -> đáp án C.'
    ),
    (
        '01JDAG00000000000000000009',
        'p5_collocation_vocab_hard',
        5,
        'part5_vocabulary',
        1.00,
        'All suppliers must _____ with the revised packaging standards before shipments will be accepted at the port.',
        NULL,
        '[{"key":"A","text":"comply"},{"key":"B","text":"adhere"},{"key":"C","text":"conform"},{"key":"D","text":"observe"}]',
        'A',
        'Động từ đi với giới từ "with" mang nghĩa tuân thủ tiêu chuẩn là "comply with". "Adhere" và "conform" đi với "to"; "observe" không đi với "with".'
    ),
    (
        '01JDAG00000000000000000010',
        'p5_subjunctive_hard',
        5,
        'part5_subjunctive',
        1.20,
        'The audit committee recommended that every department _____ its vendor invoices quarterly.',
        NULL,
        '[{"key":"A","text":"reconciles"},{"key":"B","text":"reconcile"},{"key":"C","text":"reconciling"},{"key":"D","text":"reconciled"}]',
        'B',
        'Cấu trúc giả định sau "recommended that + S + V nguyên thể không to" -> "reconcile" (đáp án B).'
    ),
    (
        '01JDAG00000000000000000011',
        'p5_participle_clause_hard',
        5,
        'part5_participle',
        1.40,
        '_____ by rising raw material costs, the manufacturer negotiated long-term fixed-price contracts with two local mills.',
        NULL,
        '[{"key":"A","text":"Prompting"},{"key":"B","text":"Prompted"},{"key":"C","text":"To prompt"},{"key":"D","text":"Having prompted"}]',
        'B',
        'Mệnh đề phân từ rút gọn mang nghĩa bị động (the manufacturer was prompted by rising costs -> Prompted by...) -> đáp án B.'
    ),
    (
        '01JDAG00000000000000000012',
        'p5_inversion_conditional_hard',
        5,
        'part5_conditional',
        1.50,
        '_____ the regional courier fail to deliver the samples by noon, our sales team will present digital mockups instead.',
        NULL,
        '[{"key":"A","text":"Should"},{"key":"B","text":"Were"},{"key":"C","text":"Had"},{"key":"D","text":"Unless"}]',
        'A',
        'Đảo ngữ điều kiện loại 1 với động từ nguyên thể "fail": "Should + S + V nguyên thể..." (= If the courier should fail...) -> đáp án A.'
    ),

    -- Part 6 (8 questions: 2 easy, 3 medium, 3 hard; all with passage)
    (
        '01JDAG00000000000000000013',
        'p6_memo_vocab_easy',
        6,
        'part6_vocabulary',
        -1.20,
        'Choose the best word to fill blank [1] in the internal memo.',
        'MEMORANDUM — To: All Staff. Starting May 1, the badge readers at the north entrance will undergo an [1] _____ to improve building security. During the two-day installation, please enter through the main lobby.',
        '[{"key":"A","text":"upgrade"},{"key":"B","text":"applicant"},{"key":"C","text":"itinerary"},{"key":"D","text":"invoice"}]',
        'A',
        'Cụm "undergo an upgrade" (được nâng cấp) phù hợp ngữ cảnh cải thiện an ninh tòa nhà -> đáp án A.'
    ),
    (
        '01JDAG00000000000000000014',
        'p6_email_preposition_easy',
        6,
        'part6_preposition',
        -1.00,
        'Choose the best preposition to fill blank [2] in the customer service reply.',
        'Dear Ms. Linh, Thank you for contacting Harbor Electronics. Your replacement power adapter was shipped this morning and should arrive [2] _____ three business days. A tracking link is attached below.',
        '[{"key":"A","text":"within"},{"key":"B","text":"between"},{"key":"C","text":"onto"},{"key":"D","text":"below"}]',
        'A',
        'Cụm "within three business days" (trong vòng 3 ngày làm việc) dùng giới từ "within" -> đáp án A.'
    ),
    (
        '01JDAG00000000000000000015',
        'p6_memo_tense_medium',
        6,
        'part6_verb_tense',
        -0.30,
        'Choose the best verb form to fill blank [3] in the notice.',
        'Customer Notice: We appreciate your patience while our billing portal was offline last night. Our technical team [3] _____ the database issue at 2:00 A.M., and all online payment features are now operating normally.',
        '[{"key":"A","text":"resolves"},{"key":"B","text":"resolved"},{"key":"C","text":"will resolve"},{"key":"D","text":"is resolving"}]',
        'B',
        'Hành động đã kết thúc tại thời điểm xác định trong quá khứ ("at 2:00 A.M." trong bối cảnh "last night") -> dùng quá khứ đơn "resolved" (đáp án B).'
    ),
    (
        '01JDAG00000000000000000016',
        'p6_connector_medium',
        6,
        'part6_transition',
        0.20,
        'Choose the best transition word to fill blank [4] in the email.',
        'Dear Valued Subscriber, Thank you for renewing your annual software plan. Your account now includes priority chat support at no extra charge. [4] _____, you can invite up to five team members to your shared workspace starting today.',
        '[{"key":"A","text":"However"},{"key":"B","text":"Otherwise"},{"key":"C","text":"In addition"},{"key":"D","text":"Instead"}]',
        'C',
        'Câu sau bổ sung thêm một quyền lợi mới bên cạnh hỗ trợ chat ưu tiên -> dùng từ nối bổ sung "In addition" (đáp án C).'
    ),
    (
        '01JDAG00000000000000000017',
        'p6_word_form_medium',
        6,
        'part6_word_form',
        0.50,
        'Choose the best word to fill blank [5] in the vendor update.',
        'Supply Update: Because port inspections have lengthened transit times this month, we encourage retail partners to place holiday restock orders [5] _____ earlier than usual.',
        '[{"key":"A","text":"consider"},{"key":"B","text":"considerable"},{"key":"C","text":"considerably"},{"key":"D","text":"consideration"}]',
        'C',
        'Trước tính từ/trạng từ so sánh hơn "earlier" cần trạng từ nhấn mạnh mức độ -> "considerably earlier" (sớm hơn đáng kể) -> đáp án C.'
    ),
    (
        '01JDAG00000000000000000018',
        'p6_sentence_insert_hard',
        6,
        'part6_sentence_insertion',
        1.00,
        'Choose the sentence that best fits blank [6] in the HR announcement.',
        'HR Update: Our annual health checkup clinic will be held in Conference Hall B on June 18 and 19. Employees may choose either a morning or an afternoon time slot via the HR portal. [6] _____ Please bring your employee ID card to check in quickly.',
        '[{"key":"A","text":"Appointments must be booked no later than June 12 so the clinic can confirm staffing."},{"key":"B","text":"The cafeteria will serve a new seafood menu next month."},{"key":"C","text":"Parking permits expired at the end of last year."},{"key":"D","text":"Several conference rooms are being repainted in July."}]',
        'A',
        'Câu A kết nối mạch lạc giữa câu trước (chọn khung giờ trên cổng HR) và câu sau (mang thẻ nhân viên để check-in) bằng cách nêu hạn đăng ký lịch hẹn.'
    ),
    (
        '01JDAG00000000000000000019',
        'p6_contrast_transition_hard',
        6,
        'part6_transition',
        1.20,
        'Choose the best connector to fill blank [7] in the quarterly report excerpt.',
        'Q2 Operations Review: Domestic freight revenue declined slightly in April due to seasonal warehouse closures. [7] _____, strong demand for cold-chain deliveries pushed total quarterly earnings six percent above forecast.',
        '[{"key":"A","text":"Nevertheless"},{"key":"B","text":"Therefore"},{"key":"C","text":"Likewise"},{"key":"D","text":"Namely"}]',
        'A',
        'Hai câu mang nghĩa đối lập (doanh thu tháng 4 giảm nhẹ >< tổng lợi nhuận quý vẫn vượt dự báo 6%) -> dùng "Nevertheless" (tuy nhiên) -> đáp án A.'
    ),
    (
        '01JDAG00000000000000000020',
        'p6_sentence_insert_policy_hard',
        6,
        'part6_sentence_insertion',
        1.40,
        'Choose the sentence that best completes blank [8] in the IT security notice.',
        'IT Security Policy: Beginning August 1, all remote laptops must enroll in hardware passkey verification before accessing client repositories. [8] _____ Support engineers will host drop-in setup sessions every afternoon this week in Room 402.',
        '[{"key":"A","text":"Employees who have not completed enrollment by the deadline will temporarily lose VPN access."},{"key":"B","text":"Our office chairs were replaced by an ergonomic furniture supplier."},{"key":"C","text":"The marketing team launched a new podcast series in March."},{"key":"D","text":"Annual performance reviews are scheduled for late December."}]',
        'A',
        'Câu A nêu hệ quả nếu không hoàn tất đăng ký passkey trước hạn, giải thích lý do đội IT mở các buổi hỗ trợ cài đặt ở câu tiếp theo -> đáp án A.'
    ),

    -- Part 7 (10 questions: 3 easy, 4 medium, 3 hard; all with realistic passages)
    (
        '01JDAG00000000000000000021',
        'p7_notice_detail_easy',
        7,
        'part7_detail',
        -1.30,
        'According to the notice, when will the shuttle service operate?',
        'NOTICE TO EMPLOYEES: Starting Monday, June 2, the company shuttle between Ben Thanh Station and the Saigon Hi-Tech Park campus will depart every 20 minutes from 7:00 A.M. to 9:00 A.M., and return trips will run from 5:00 P.M. to 7:00 P.M. on weekdays only.',
        '[{"key":"A","text":"Monday through Friday during morning and evening commute hours"},{"key":"B","text":"Every hour on weekends and holidays"},{"key":"C","text":"Twenty-four hours a day throughout June"},{"key":"D","text":"Only on Monday mornings"}]',
        'A',
        'Thông báo ghi rõ xe chạy vào "weekdays only" (Thứ Hai đến Thứ Sáu) trong khung giờ sáng 7:00–9:00 và chiều 17:00–19:00 -> đáp án A.'
    ),
    (
        '01JDAG00000000000000000022',
        'p7_invoice_detail_easy',
        7,
        'part7_detail',
        -1.10,
        'What is the payment deadline for Invoice #4092?',
        'APEX PRINTING SERVICES — INVOICE #4092\nClient: Horizon Events Co. | Issue Date: October 4\nItems: 500 Full-Color Event Brochures ($420) + Express Local Delivery ($30) = Total Due: $450.\nTerms: Net 15 days from issue date. Please include the invoice number on your bank transfer.',
        '[{"key":"A","text":"October 4"},{"key":"B","text":"October 19"},{"key":"C","text":"November 4"},{"key":"D","text":"November 15"}]',
        'B',
        'Ngày xuất hóa đơn là October 4 và điều khoản thanh toán là "Net 15 days" -> hạn thanh toán là 4 + 15 = October 19 (đáp án B).'
    ),
    (
        '01JDAG00000000000000000023',
        'p7_chat_detail_easy',
        7,
        'part7_detail',
        -1.00,
        'What does Tuan ask Mai to bring to Room 305?',
        'Team Chat (9:12 A.M.):\nTuan: Hi Mai, the client arrived ten minutes early for the demo, and the HDMI adapter in Room 305 is missing.\nMai: No problem — I have a spare USB-C to HDMI dongle at my desk. Want me to bring the printed handouts too?\nTuan: We already have the handouts here, just the adapter please!',
        '[{"key":"A","text":"Printed presentation handouts"},{"key":"B","text":"A spare HDMI adapter"},{"key":"C","text":"A projector remote control"},{"key":"D","text":"Coffee for the client"}]',
        'B',
        'Tuan nói tài liệu in đã có sẵn và chỉ cần Mai mang "the adapter" (đầu chuyển HDMI) -> đáp án B.'
    ),
    (
        '01JDAG00000000000000000024',
        'p7_email_purpose_medium',
        7,
        'part7_main_purpose',
        -0.40,
        'What is the main purpose of Ms. Pham''s email?',
        'Subject: Revised Agenda — Q3 Product Launch\nHi Team,\nBecause our packaging vendor moved the sample delivery to Thursday afternoon, I have pushed the packaging sign-off item to Friday''s meeting. Tomorrow''s session will focus exclusively on launch pricing and regional distributor targets. Please review the attached pricing sheet beforehand.\nBest,\nLan Pham',
        '[{"key":"A","text":"To inform staff about changes to a meeting agenda"},{"key":"B","text":"To introduce a new packaging supplier"},{"key":"C","text":"To announce a delay in the Q3 launch date"},{"key":"D","text":"To request feedback on regional distributors"}]',
        'A',
        'Tiêu đề "Revised Agenda" và nội dung chuyển mục duyệt bao bì sang thứ Sáu cho thấy mục đích chính là thông báo điều chỉnh chương trình họp -> đáp án A.'
    ),
    (
        '01JDAG00000000000000000025',
        'p7_vocab_in_context_medium',
        7,
        'part7_vocabulary_context',
        0.10,
        'In the press release, the word "streamline" is closest in meaning to which option?',
        'Local Press Release: Pacific Logistics announced today that it has adopted a cloud-based customs platform across six Southeast Asian ports. Executives stated that the software will streamline clearance documentation, cutting average inspection wait times by nearly forty percent.',
        '[{"key":"A","text":"simplify and make more efficient"},{"key":"B","text":"postpone indefinitely"},{"key":"C","text":"duplicate manually"},{"key":"D","text":"restrict to senior staff"}]',
        'A',
        '"Streamline" trong ngữ cảnh cắt giảm 40% thời gian chờ thông quan mang nghĩa tinh gọn, đơn giản hóa quy trình để hiệu quả hơn -> đáp án A.'
    ),
    (
        '01JDAG00000000000000000026',
        'p7_policy_detail_medium',
        7,
        'part7_detail',
        0.40,
        'Who is eligible to apply for the remote-work equipment stipend?',
        'HR Policy #14 — Home Office Stipend\nFull-time employees who have completed their 60-day probation period may claim up to $300 per calendar year for ergonomic chairs, external monitors, or noise-canceling headsets. Part-time contractors and interns are not covered under this allowance. Receipts must be submitted within 30 days of purchase.',
        '[{"key":"A","text":"All interns during their first month"},{"key":"B","text":"Part-time external contractors"},{"key":"C","text":"Full-time staff who have passed probation"},{"key":"D","text":"Any employee on their first day of work"}]',
        'C',
        'Chính sách nêu rõ chỉ nhân viên toàn thời gian đã hoàn thành thử việc 60 ngày ("Full-time employees who have completed their 60-day probation period") mới đủ điều kiện -> đáp án C.'
    ),
    (
        '01JDAG00000000000000000027',
        'p7_schedule_change_medium',
        7,
        'part7_inference',
        0.60,
        'What should attendees of the 2:00 P.M. Cloud Security talk do?',
        'TechExpo Notice (11:45 A.M.): Due to unexpectedly high registration for the 2:00 P.M. "Cloud Security at Scale" session, we have moved the talk from Seminar Room B (capacity 60) to the Grand Ballroom (capacity 250). Start time and speaker remain unchanged; your original QR badge grants entry.',
        '[{"key":"A","text":"Download a new QR ticket before 2:00 P.M."},{"key":"B","text":"Go to the Grand Ballroom instead of Seminar Room B"},{"key":"C","text":"Arrive an hour later because the start time changed"},{"key":"D","text":"Watch a recorded video because the talk is full"}]',
        'B',
        'Buổi nói chuyện giữ nguyên giờ và mã QR cũ, chỉ chuyển địa điểm từ Seminar Room B sang Grand Ballroom -> đáp án B.'
    ),
    (
        '01JDAG00000000000000000028',
        'p7_not_true_hard',
        7,
        'part7_negative_detail',
        1.00,
        'Which of the following is NOT mentioned as an included benefit of the GreenDesk Corporate Membership?',
        'GreenDesk Coworking — Corporate Membership\nOur monthly corporate pass ($180/member) includes 24/7 keypad access to all three downtown locations, four hours of private meeting room credit per month, complimentary specialty coffee, and high-speed fiber Wi-Fi. Dedicated private lockers are available for an additional $25 monthly fee.',
        '[{"key":"A","text":"Round-the-clock entry to downtown sites"},{"key":"B","text":"Monthly meeting room booking allowance"},{"key":"C","text":"Free coffee for members"},{"key":"D","text":"Free personal storage lockers"}]',
        'D',
        'Bài nêu rõ tủ đồ cá nhân (Dedicated private lockers) phải trả thêm phụ phí 25$/tháng chứ KHÔNG bao gồm miễn phí -> đáp án D.'
    ),
    (
        '01JDAG00000000000000000029',
        'p7_inference_double_hard',
        7,
        'part7_inference',
        1.30,
        'What can be inferred about Order #88412 from the two messages?',
        'Message 1 (Customer Support, 10:15 A.M.): Dear Mr. Hoang, thank you for ordering the NovaDesk Pro monitor arm (#88412). All orders placed before 2:00 P.M. qualify for same-day courier dispatch if the item is stocked in our HCMC warehouse.\nMessage 2 (Warehouse Alert, 11:05 A.M.): Note to Support — NovaDesk Pro monitor arms sold out in HCMC this morning; next transfer arrives from Hanoi tomorrow at 9:00 A.M.',
        '[{"key":"A","text":"It will not be dispatched today because local stock is depleted."},{"key":"B","text":"It was canceled by Mr. Hoang before 2:00 P.M."},{"key":"C","text":"It has already arrived at the Hanoi warehouse for pickup."},{"key":"D","text":"It qualifies for a fifty percent shipping discount."}]',
        'A',
        'Kết hợp 2 tin nhắn: đơn chỉ giao trong ngày nếu còn hàng tại kho TP.HCM, nhưng kho TP.HCM đã hết hàng sáng nay và phải đợi chuyển từ Hà Nội vào 9 giờ sáng mai -> suy ra đơn #88412 sẽ không xuất kho hôm nay (đáp án A).'
    ),
    (
        '01JDAG00000000000000000030',
        'p7_cross_ref_pricing_hard',
        7,
        'part7_inference',
        1.50,
        'Based on the two notices, how much total will Mekong Coffee pay for its two-day trade booth?',
        'Notice 1 (Expo Rates): Standard 3x3m booth = $600/day. Exhibitors who book two consecutive days receive a 10% discount on the total booth fee. Corner-aisle placement adds a flat $80 surcharge.\nNotice 2 (Booking Confirmation — Mekong Coffee): Reserved 3x3m standard booth for Nov 14 & Nov 15 (inline row, non-corner).',
        '[{"key":"A","text":"$1,080"},{"key":"B","text":"$1,160"},{"key":"C","text":"$1,200"},{"key":"D","text":"$1,280"}]',
        'A',
        'Hai ngày liên tiếp: $600 × 2 = $1,200, giảm 10% còn $1,080. Vì gian hàng nằm ở dãy giữa ("inline row, non-corner") nên không cộng phụ phí góc $80 -> tổng $1,080 (đáp án A).'
    )
) AS seed(
    id, source_key, part, skill_tag, difficulty, prompt, passage,
    options, correct_key, explanation_vi
)
WHERE NOT EXISTS (
    SELECT 1 FROM assessment.diagnostic_questions q WHERE q.source_key = seed.source_key
);

-- ============================================================================
-- PART B: 2 Free Published TOEIC Reading Mini-Tests (exam.tests / groups / questions)
-- ============================================================================
INSERT INTO exam.tests (
    id, slug, title, test_type, duration_minutes, is_premium, published,
    source_url, rights_note, media_reviewed, version, content_version
)
SELECT
    seed.id, seed.slug, seed.title, 'MINI_TEST', seed.duration_minutes, false, true,
    seed.source_url, seed.rights_note, false, 0, seed.content_version
FROM (
    VALUES
    (
        '01JEXM00000000000000000001',
        'toeic-mini-1',
        'TOEIC Mini-Test 1 — Office Operations & Business Reading',
        20,
        'https://example.com/tomtoeic-internal-seed/toeic-mini-1',
        'Original in-house Phase 1 free TOEIC Reading mini-test authored for TomTOEIC (text-only, no third-party media).',
        'v25-seed-toeic-mini-1-r1'
    ),
    (
        '01JEXM00000000000000000002',
        'toeic-mini-2',
        'TOEIC Mini-Test 2 — Workplace HR, Travel & Finance Reading',
        20,
        'https://example.com/tomtoeic-internal-seed/toeic-mini-2',
        'Original in-house Phase 1 free TOEIC Reading mini-test authored for TomTOEIC (text-only, no third-party media).',
        'v25-seed-toeic-mini-2-r1'
    )
) AS seed(id, slug, title, duration_minutes, source_url, rights_note, content_version)
WHERE NOT EXISTS (
    SELECT 1 FROM exam.tests t WHERE t.slug = seed.slug
);

-- Question groups for toeic-mini-1 (Part 5 x6, Part 6 x1, Part 7 x1) & toeic-mini-2 (Part 5 x6, Part 6 x1, Part 7 x1)
INSERT INTO exam.question_groups (
    id, test_id, content_version, source_key, part, position,
    instructions, passage, audio_url, image_url, transcript
)
SELECT
    seed.id, seed.test_id, seed.content_version, seed.source_key, seed.part, seed.position,
    seed.instructions, seed.passage, NULL, NULL, NULL
FROM (
    VALUES
    -- toeic-mini-1 groups
    ('01JEXG00000000000000000101', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p5_1', 5, 0, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000102', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p5_2', 5, 1, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000103', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p5_3', 5, 2, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000104', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p5_4', 5, 3, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000105', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p5_5', 5, 4, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000106', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p5_6', 5, 5, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    (
        '01JEXG00000000000000000107', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p6_1', 6, 0,
        'Part 6: Read the office announcement and answer questions 7–10.',
        $$INTERNAL MEMO — Workspace Renovation Update
To: All Ho Chi Minh City Office Employees
From: Facilities Management

Beginning next Monday, the fourth-floor collaboration lounge will be closed for five business days while contractors install soundproof phone booths and updated lighting. We expect the renovation to finish [7] _____ schedule on Friday evening.

During this period, quiet meeting rooms on the third floor will remain open for individual calls. Employees who require a quiet space for client presentations should reserve a room through the booking calendar [8] _____ advance. [9] _____

We appreciate your cooperation as we work to make our workspace more [10] _____ for everyone.$$
    ),
    (
        '01JEXG00000000000000000108', '01JEXM00000000000000000001', 'v25-seed-toeic-mini-1-r1', 'm1_p7_1', 7, 0,
        'Part 7: Read the business article and email, then answer questions 11–15.',
        $$MERIDIAN LOGISTICS QUARTERLY NEWSLETTER — October Issue
Meridian Logistics has launched an automated parcel-tracking portal for its Southeast Asian e-commerce clients. Built over nine months by the company's Singapore engineering hub, the portal sends real-time customs notifications and lets merchants reroute delayed shipments without calling support. During a sixty-day trial with forty online retailers, customer inquiries about delivery status dropped by 38 percent.

Meridian charges existing Pro-tier merchants no extra fee to activate the portal, while Standard-tier accounts can add it for $45 per month. Chief Operations Officer Linh Nguyen noted that the next release in January will integrate automated return labels for cross-border orders.

---
Email from: Minh Khoa <mkhoa@vietcraft.example>
To: Meridian Account Team <accounts@meridianlogistics.example>
Subject: Portal Onboarding Request
Hello, VietCraft is currently a Standard-tier client shipping about 600 parcels a month to Singapore and Malaysia. We read your October newsletter and would like to enable the tracking portal next Monday. Could you also confirm whether our team can join the beta test for the January return-label feature?$$
    ),

    -- toeic-mini-2 groups
    ('01JEXG00000000000000000201', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p5_1', 5, 0, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000202', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p5_2', 5, 1, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000203', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p5_3', 5, 2, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000204', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p5_4', 5, 3, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000205', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p5_5', 5, 4, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    ('01JEXG00000000000000000206', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p5_6', 5, 5, 'Part 5: Choose the word or phrase that best completes the sentence.', NULL),
    (
        '01JEXG00000000000000000207', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p6_1', 6, 0,
        'Part 6: Read the travel reimbursement policy email and answer questions 7–10.',
        $$Subject: Updated Business Travel Reimbursement Policy
Dear Colleagues,

To speed up expense approvals, Finance [7] _____ a simplified travel reimbursement form effective July 1. Travelers should now upload clear photos of hotel and transit receipts directly in the mobile app within seven days of returning from a trip.

[8] _____, meal allowances for domestic trips have been raised by fifteen percent to reflect current prices. [9] _____

Please review the short handbook attached to this message and direct any questions to our [10] _____ team before your next business trip.$$
    ),
    (
        '01JEXG00000000000000000208', '01JEXM00000000000000000002', 'v25-seed-toeic-mini-2-r1', 'm2_p7_1', 7, 0,
        'Part 7: Read the conference invitation and schedule summary, then answer questions 11–15.',
        $$PACIFIC FINTECH SUMMIT 2026 — Attendee Registration Guide
Date: Thursday, November 12 | Venue: Grand Lotus Convention Center, Da Nang

Early-bird passes ($120) are available until October 15; standard registration ($175) remains open through November 5. Every pass includes admission to all keynote talks, the exhibition floor, lunch, and digital slide decks uploaded within 48 hours after the event. Hands-on compliance workshops require separate sign-up because each workshop room is capped at 30 attendees.

Key Sessions:
- 09:00 A.M. Keynote: Cross-Border QR Payments in ASEAN (Main Hall)
- 11:00 A.M. Workshop A: Fraud Detection with Real-Time Analytics (Room 204 — FULL)
- 01:30 P.M. Panel: Scaling Cloud Banking Infrastructure (Main Hall)
- 03:30 P.M. Workshop B: Open Banking API Security Standards (Room 208 — 6 seats left)

Cancellation Policy: Full refunds are granted for requests emailed at least ten days before the summit; name transfers to a colleague are free until November 10.$$
    )
) AS seed(id, test_id, content_version, source_key, part, position, instructions, passage)
WHERE EXISTS (SELECT 1 FROM exam.tests t WHERE t.id = seed.test_id)
  AND NOT EXISTS (
    SELECT 1 FROM exam.question_groups g
    WHERE g.test_id = seed.test_id AND g.content_version = seed.content_version AND g.source_key = seed.source_key
);

-- Questions for toeic-mini-1 (1..15) and toeic-mini-2 (1..15)
INSERT INTO exam.questions (
    id, group_id, question_number, skill_tag, prompt, options, correct_key, explanation_vi
)
SELECT
    seed.id, seed.group_id, seed.question_number, seed.skill_tag, seed.prompt,
    CAST(seed.options AS jsonb), seed.correct_key, seed.explanation_vi
FROM (
    VALUES
    -- toeic-mini-1: Part 5 (1-6)
    (
        '01JEXQ00000000000000000101', '01JEXG00000000000000000101', 1, 'part5_word_form',
        'All interns must attend the safety orientation _____ before entering the manufacturing floor.',
        '[{"key":"A","text":"session"},{"key":"B","text":"sessionally"},{"key":"C","text":"seated"},{"key":"D","text":"seating"}]',
        'A',
        'Cụm danh từ "the safety orientation session" (buổi định hướng an toàn) cần danh từ chính "session" -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000102', '01JEXG00000000000000000102', 2, 'part5_verb_tense',
        'Since the company redesigned its checkout page, mobile conversion rates _____ by nearly twenty percent.',
        '[{"key":"A","text":"rise"},{"key":"B","text":"have risen"},{"key":"C","text":"were rising"},{"key":"D","text":"will rise"}]',
        'B',
        'Mệnh đề "Since + quá khứ đơn" là dấu hiệu kinh điển của thì hiện tại hoàn thành ở mệnh đề chính -> "have risen" (đáp án B).'
    ),
    (
        '01JEXQ00000000000000000103', '01JEXG00000000000000000103', 3, 'part5_conjunction',
        'Please back up your project files _____ the IT department begins the overnight server update.',
        '[{"key":"A","text":"during"},{"key":"B","text":"before"},{"key":"C","text":"despite"},{"key":"D","text":"except"}]',
        'B',
        'Sau chỗ trống là một mệnh đề đầy đủ (the IT department begins...), cần liên từ thời gian "before" (trước khi) -> đáp án B. "During" và "despite" là giới từ.'
    ),
    (
        '01JEXQ00000000000000000104', '01JEXG00000000000000000104', 4, 'part5_vocabulary',
        'Because the keynote speaker''s flight was delayed, the organizers had to _____ the morning schedule.',
        '[{"key":"A","text":"adjust"},{"key":"B","text":"afford"},{"key":"C","text":"attract"},{"key":"D","text":"assemble"}]',
        'A',
        'Động từ "adjust" (điều chỉnh lịch trình) kết hợp tự nhiên nhất với "the morning schedule" -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000105', '01JEXG00000000000000000105', 5, 'part5_relative_clause',
        'The warehouse manager _____ oversees outbound shipments will retire at the end of December.',
        '[{"key":"A","text":"which"},{"key":"B","text":"whose"},{"key":"C","text":"who"},{"key":"D","text":"whom"}]',
        'C',
        'Thay thế cho danh từ chỉ người "The warehouse manager" và làm chủ ngữ cho động từ "oversees" -> dùng đại từ quan hệ "who" (đáp án C).'
    ),
    (
        '01JEXQ00000000000000000106', '01JEXG00000000000000000106', 6, 'part5_adjective',
        'Customer feedback indicated that the new user manual is far more _____ than the previous edition.',
        '[{"key":"A","text":"clarity"},{"key":"B","text":"clarify"},{"key":"C","text":"clearly"},{"key":"D","text":"clear"}]',
        'D',
        'Sau động từ to-be "is" và trạng từ so sánh "far more" cần tính từ -> "clear" (đáp án D).'
    ),
    -- toeic-mini-1: Part 6 (7-10)
    (
        '01JEXQ00000000000000000107', '01JEXG00000000000000000107', 7, 'part6_preposition',
        'Select the best preposition for blank [7].',
        '[{"key":"A","text":"on"},{"key":"B","text":"at"},{"key":"C","text":"into"},{"key":"D","text":"between"}]',
        'A',
        'Cụm cố định "on schedule" nghĩa là đúng tiến độ -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000108', '01JEXG00000000000000000107', 8, 'part6_preposition',
        'Select the best preposition for blank [8].',
        '[{"key":"A","text":"by"},{"key":"B","text":"in"},{"key":"C","text":"of"},{"key":"D","text":"to"}]',
        'B',
        'Cụm cố định "in advance" nghĩa là đặt trước -> đáp án B.'
    ),
    (
        '01JEXQ00000000000000000109', '01JEXG00000000000000000107', 9, 'part6_sentence_insertion',
        'Select the best sentence for blank [9].',
        '[{"key":"A","text":"Complimentary coffee and water will also be moved to the third-floor pantry until Friday."},{"key":"B","text":"The annual sales summit took place in Hanoi last spring."},{"key":"C","text":"New laptops must be registered with IT upon arrival."},{"key":"D","text":"Parking validation tickets are issued at the basement gate."}]',
        'A',
        'Câu A bổ sung thông tin trực tiếp liên quan đến việc di chuyển tiện ích sang tầng 3 trong thời gian sửa tầng 4 đến thứ Sáu -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000110', '01JEXG00000000000000000107', 10, 'part6_word_form',
        'Select the best word for blank [10].',
        '[{"key":"A","text":"comfort"},{"key":"B","text":"comfortable"},{"key":"C","text":"comfortably"},{"key":"D","text":"comforting"}]',
        'B',
        'Cấu trúc "make + O + adjective" (làm cho không gian làm việc thoải mái hơn) -> cần tính từ "comfortable" (đáp án B).'
    ),
    -- toeic-mini-1: Part 7 (11-15)
    (
        '01JEXQ00000000000000000111', '01JEXG00000000000000000108', 11, 'part7_detail',
        'What benefit did retailers experience during the 60-day trial of Meridian''s portal?',
        '[{"key":"A","text":"Shipping fees fell by 45 percent."},{"key":"B","text":"Customer delivery inquiries dropped by 38 percent."},{"key":"C","text":"Parcel volume doubled in Singapore."},{"key":"D","text":"Customs duties were completely waived."}]',
        'B',
        'Bản tin nêu rõ trong 60 ngày thử nghiệm, số câu hỏi khách hàng về trạng thái giao hàng giảm 38% -> đáp án B.'
    ),
    (
        '01JEXQ00000000000000000112', '01JEXG00000000000000000108', 12, 'part7_inference',
        'How much will VietCraft have to pay per month to activate the tracking portal?',
        '[{"key":"A","text":"Nothing, because it is free for all clients"},{"key":"B","text":"$45 per month"},{"key":"C","text":"$60 per month"},{"key":"D","text":"$600 per month"}]',
        'B',
        'Minh Khoa cho biết VietCraft hiện là khách hàng gói Standard-tier, và bản tin ghi Standard-tier trả 45$/tháng để thêm tính năng này -> đáp án B.'
    ),
    (
        '01JEXQ00000000000000000113', '01JEXG00000000000000000108', 13, 'part7_detail',
        'Which feature is scheduled to launch in January?',
        '[{"key":"A","text":"Real-time customs SMS alerts"},{"key":"B","text":"24/7 phone support in Malaysia"},{"key":"C","text":"Automated return labels for cross-border orders"},{"key":"D","text":"Same-day warehouse pickup in Singapore"}]',
        'C',
        'COO Linh Nguyen cho biết phiên bản tháng 1 sẽ tích hợp "automated return labels for cross-border orders" -> đáp án C.'
    ),
    (
        '01JEXQ00000000000000000114', '01JEXG00000000000000000108', 14, 'part7_detail',
        'Who built the automated parcel-tracking portal?',
        '[{"key":"A","text":"VietCraft''s internal developers"},{"key":"B","text":"Meridian''s Singapore engineering hub"},{"key":"C","text":"An external Malaysian software vendor"},{"key":"D","text":"A consortium of forty online retailers"}]',
        'B',
        'Bài viết ghi rõ: "Built over nine months by the company''s Singapore engineering hub" -> đáp án B.'
    ),
    (
        '01JEXQ00000000000000000115', '01JEXG00000000000000000108', 15, 'part7_main_purpose',
        'What does Minh Khoa ask in addition to activating the portal?',
        '[{"key":"A","text":"To upgrade VietCraft to Pro-tier immediately"},{"key":"B","text":"To join the beta test for the upcoming return-label feature"},{"key":"C","text":"To cancel 600 shipments to Malaysia"},{"key":"D","text":"To schedule an in-person meeting with Linh Nguyen"}]',
        'B',
        'Câu cuối email hỏi rõ liệu đội của họ có thể tham gia thử nghiệm beta tính năng nhãn hoàn hàng tháng 1 hay không -> đáp án B.'
    ),

    -- toeic-mini-2: Part 5 (1-6)
    (
        '01JEXQ00000000000000000201', '01JEXG00000000000000000201', 1, 'part5_word_form',
        'Ms. Hanh received an award for her _____ contribution to the regional onboarding program.',
        '[{"key":"A","text":"exception"},{"key":"B","text":"exceptional"},{"key":"C","text":"exceptionally"},{"key":"D","text":"excepted"}]',
        'B',
        'Trước danh từ "contribution" cần tính từ bổ nghĩa -> "exceptional" (xuất sắc, nổi bật) -> đáp án B.'
    ),
    (
        '01JEXQ00000000000000000202', '01JEXG00000000000000000202', 2, 'part5_subject_verb',
        'Each of the regional sales offices _____ required to submit a monthly inventory summary.',
        '[{"key":"A","text":"is"},{"key":"B","text":"are"},{"key":"C","text":"were being"},{"key":"D","text":"have been"}]',
        'A',
        'Chủ ngữ "Each of + danh từ số nhiều" luôn chia động từ ở ngôi thứ 3 số ít -> "is" (đáp án A).'
    ),
    (
        '01JEXQ00000000000000000203', '01JEXG00000000000000000203', 3, 'part5_conjunction',
        'The quarterly audit cannot be finalized _____ all branch managers verify their petty-cash logs.',
        '[{"key":"A","text":"until"},{"key":"B","text":"during"},{"key":"C","text":"regarding"},{"key":"D","text":"within"}]',
        'A',
        'Cần liên từ nối mệnh đề chỉ điều kiện thời gian "cannot be finalized until..." (không thể chốt cho đến khi...) -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000204', '01JEXG00000000000000000204', 4, 'part5_vocabulary',
        'Applicants for the senior analyst role should have at least five years of _____ experience in financial modeling.',
        '[{"key":"A","text":"relevant"},{"key":"B","text":"reluctant"},{"key":"C","text":"redundant"},{"key":"D","text":"remote"}]',
        'A',
        'Cụm từ phổ biến trong tuyển dụng TOEIC là "relevant experience" (kinh nghiệm liên quan) -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000205', '01JEXG00000000000000000205', 5, 'part5_passive_voice',
        'The revised travel itinerary will be _____ to all conference delegates by Tuesday morning.',
        '[{"key":"A","text":"distribute"},{"key":"B","text":"distributing"},{"key":"C","text":"distributed"},{"key":"D","text":"distribution"}]',
        'C',
        'Cấu trúc bị động tương lai "will be + V3/ed" (lịch trình sẽ được gửi tới các đại biểu) -> "distributed" (đáp án C).'
    ),
    (
        '01JEXQ00000000000000000206', '01JEXG00000000000000000206', 6, 'part5_conditional',
        'Should you _____ any discrepancy on your monthly pay statement, please notify Payroll immediately.',
        '[{"key":"A","text":"notice"},{"key":"B","text":"noticed"},{"key":"C","text":"noticing"},{"key":"D","text":"to notice"}]',
        'A',
        'Đảo ngữ câu điều kiện loại 1: "Should + S + V nguyên thể" (= If you should notice...) -> "notice" (đáp án A).'
    ),
    -- toeic-mini-2: Part 6 (7-10)
    (
        '01JEXQ00000000000000000207', '01JEXG00000000000000000207', 7, 'part6_verb_tense',
        'Select the best verb form for blank [7].',
        '[{"key":"A","text":"has introduced"},{"key":"B","text":"introducing"},{"key":"C","text":"was introduce"},{"key":"D","text":"introduce"}]',
        'A',
        'Chủ ngữ số ít "Finance" kết hợp thông báo chính sách mới ban hành có hiệu lực sắp tới -> dùng hiện tại hoàn thành "has introduced" (đáp án A).'
    ),
    (
        '01JEXQ00000000000000000208', '01JEXG00000000000000000207', 8, 'part6_transition',
        'Select the best transition for blank [8].',
        '[{"key":"A","text":"Furthermore"},{"key":"B","text":"Nevertheless"},{"key":"C","text":"Instead"},{"key":"D","text":"Otherwise"}]',
        'A',
        'Đoạn sau bổ sung thêm một thay đổi tích cực khác (tăng 15% phụ cấp ăn uống) -> dùng "Furthermore" (hơn nữa) -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000209', '01JEXG00000000000000000207', 9, 'part6_sentence_insertion',
        'Select the best sentence for blank [9].',
        '[{"key":"A","text":"Approved claims will now be deposited into employee bank accounts within five business days."},{"key":"B","text":"The company gym will close early for floor waxing this Saturday."},{"key":"C","text":"All marketing brochures were reprinted in English and Japanese."},{"key":"D","text":"New interns are invited to join the welcome lunch on Friday."}]',
        'A',
        'Câu A nói về thời gian chuyển khoản hoàn chi phí sau khi duyệt, ăn khớp chặt chẽ với chủ đề chính sách hoàn công tác phí -> đáp án A.'
    ),
    (
        '01JEXQ00000000000000000210', '01JEXG00000000000000000207', 10, 'part6_vocabulary',
        'Select the best word for blank [10].',
        '[{"key":"A","text":"accounting"},{"key":"B","text":"architectural"},{"key":"C","text":"manufacturing"},{"key":"D","text":"catering"}]',
        'A',
        'Email đến từ bộ phận Tài chính về hoàn ứng chi phí, nên mọi thắc mắc gửi về "our accounting team" (đội kế toán) -> đáp án A.'
    ),
    -- toeic-mini-2: Part 7 (11-15)
    (
        '01JEXQ00000000000000000211', '01JEXG00000000000000000208', 11, 'part7_detail',
        'How much does a pass cost if an attendee registers on October 20?',
        '[{"key":"A","text":"$120"},{"key":"B","text":"$150"},{"key":"C","text":"$175"},{"key":"D","text":"$200"}]',
        'C',
        'Vé Early-bird ($120) chỉ bán đến 15/10; đăng ký vào 20/10 áp dụng giá tiêu chuẩn $175 -> đáp án C.'
    ),
    (
        '01JEXQ00000000000000000212', '01JEXG00000000000000000208', 12, 'part7_detail',
        'Why do hands-on compliance workshops require separate registration?',
        '[{"key":"A","text":"They take place on a different day."},{"key":"B","text":"They are only open to keynote speakers."},{"key":"C","text":"Each workshop room is limited to 30 participants."},{"key":"D","text":"They require an additional $120 ticket."}]',
        'C',
        'Bài nêu rõ: "Hands-on compliance workshops require separate sign-up because each workshop room is capped at 30 attendees." -> đáp án C.'
    ),
    (
        '01JEXQ00000000000000000213', '01JEXG00000000000000000208', 13, 'part7_detail',
        'Which session still has seats available for separate sign-up?',
        '[{"key":"A","text":"Workshop A: Fraud Detection with Real-Time Analytics"},{"key":"B","text":"Workshop B: Open Banking API Security Standards"},{"key":"C","text":"Both Workshop A and Workshop B"},{"key":"D","text":"Neither workshop has seats remaining"}]',
        'B',
        'Workshop A ghi "FULL", còn Workshop B (Open Banking API Security Standards) ghi "6 seats left" -> đáp án B.'
    ),
    (
        '01JEXQ00000000000000000214', '01JEXG00000000000000000208', 14, 'part7_negative_detail',
        'Which item is NOT included with a standard summit pass?',
        '[{"key":"A","text":"Admission to keynote talks"},{"key":"B","text":"Lunch at the convention center"},{"key":"C","text":"Digital presentation slides after the event"},{"key":"D","text":"Hotel accommodation in Da Nang"}]',
        'D',
        'Vé bao gồm bài phát biểu chính, khu triển lãm, bữa trưa và slide bài giảng tải về sau 48 giờ; KHÔNG bao gồm khách sạn -> đáp án D.'
    ),
    (
        '01JEXQ00000000000000000215', '01JEXG00000000000000000208', 15, 'part7_inference',
        'By what date must an attendee email a cancellation request to receive a full refund?',
        '[{"key":"A","text":"October 15"},{"key":"B","text":"November 2"},{"key":"C","text":"November 10"},{"key":"D","text":"November 12"}]',
        'B',
        'Hội nghị diễn ra ngày 12/11 và chính sách yêu cầu gửi email hủy ít nhất 10 ngày trước sự kiện -> muộn nhất là ngày 2/11 (đáp án B). Ngày 10/11 là hạn đổi tên sang đồng nghiệp.'
    )
) AS seed(id, group_id, question_number, skill_tag, prompt, options, correct_key, explanation_vi)
WHERE EXISTS (SELECT 1 FROM exam.question_groups g WHERE g.id = seed.group_id)
  AND NOT EXISTS (
    SELECT 1 FROM exam.questions q
    WHERE q.group_id = seed.group_id AND q.question_number = seed.question_number
);
