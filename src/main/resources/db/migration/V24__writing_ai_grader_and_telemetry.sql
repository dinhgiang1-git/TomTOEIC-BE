-- V24: Writing Coach AI/heuristic grader schema, 6 TOEIC Writing prompts, and Speaking/Writing telemetry & rewards.

-- 1. Expand writing.jobs for real grading lifecycle & persisted rubric results (backward-compatible with WAITING_PROVIDER).
ALTER TABLE writing.jobs DROP CONSTRAINT IF EXISTS jobs_status_check;
ALTER TABLE writing.jobs ADD CONSTRAINT jobs_status_check
    CHECK (status IN ('WAITING_PROVIDER', 'PENDING', 'GRADING', 'COMPLETED', 'FAILED'));

ALTER TABLE writing.jobs
    ADD COLUMN IF NOT EXISTS overall_score smallint CHECK (overall_score IS NULL OR overall_score BETWEEN 0 AND 200),
    ADD COLUMN IF NOT EXISTS cefr_level varchar(4),
    ADD COLUMN IF NOT EXISTS grading_mode varchar(16) CHECK (grading_mode IS NULL OR grading_mode IN ('ai', 'heuristic')),
    ADD COLUMN IF NOT EXISTS result_json jsonb,
    ADD COLUMN IF NOT EXISTS completed_at timestamptz;

-- 2. Expand analytics.learning_events to accept SPEAKING and WRITING events + add composite skill index.
ALTER TABLE analytics.learning_events DROP CONSTRAINT IF EXISTS learning_events_event_type_check;
ALTER TABLE analytics.learning_events DROP CONSTRAINT IF EXISTS learning_events_domain_check;
ALTER TABLE analytics.learning_events DROP CONSTRAINT IF EXISTS learning_events_check;

ALTER TABLE analytics.learning_events ADD CONSTRAINT learning_events_event_type_check
    CHECK (event_type IN (
        'VOCAB_REVIEW', 'GRAMMAR_GRADE', 'LISTENING_CHECK',
        'DIAGNOSTIC_ANSWER', 'EXAM_ANSWER', 'EXAM_COMPLETE',
        'SPEAKING_ATTEMPT', 'WRITING_SUBMIT'
    ));

ALTER TABLE analytics.learning_events ADD CONSTRAINT learning_events_domain_check
    CHECK (domain IN (
        'VOCABULARY', 'GRAMMAR', 'LISTENING', 'DIAGNOSTIC', 'EXAM',
        'SPEAKING', 'WRITING'
    ));

ALTER TABLE analytics.learning_events ADD CONSTRAINT learning_events_check
    CHECK (
        (event_type = 'VOCAB_REVIEW' AND domain = 'VOCABULARY') OR
        (event_type = 'GRAMMAR_GRADE' AND domain = 'GRAMMAR') OR
        (event_type = 'LISTENING_CHECK' AND domain = 'LISTENING') OR
        (event_type = 'DIAGNOSTIC_ANSWER' AND domain = 'DIAGNOSTIC') OR
        (event_type IN ('EXAM_ANSWER', 'EXAM_COMPLETE') AND domain = 'EXAM') OR
        (event_type = 'SPEAKING_ATTEMPT' AND domain = 'SPEAKING') OR
        (event_type = 'WRITING_SUBMIT' AND domain = 'WRITING')
    );

CREATE INDEX IF NOT EXISTS learning_events_user_time_skill_idx
    ON analytics.learning_events(user_id, occurred_at DESC, skill_tag)
    WHERE skill_tag IS NOT NULL;

-- 3. Expand leaderboard.awards kind constraint for SPEAKING and WRITING.
ALTER TABLE leaderboard.awards DROP CONSTRAINT IF EXISTS awards_kind_check;
ALTER TABLE leaderboard.awards ADD CONSTRAINT awards_kind_check
    CHECK (kind IN ('GRAMMAR', 'VOCABULARY', 'VIDEO', 'EXAM', 'SPEAKING', 'WRITING'));

-- 4. Seed 6 realistic TOEIC Writing prompts (2 PHOTO_SENTENCE, 2 EMAIL_REPLY, 2 OPINION), idempotent by slug.
INSERT INTO writing.prompts (id, slug, version, content_version, content, published)
SELECT seed.id, seed.slug, 0, seed.content_version, CAST(seed.content AS jsonb), true
FROM (
    VALUES
    (
        '01JWRT00000000000000000001',
        'photo-office-team-discussion',
        'v24-seed-photo-office-team-discussion-01',
        $${
          "slug": "photo-office-team-discussion",
          "taskType": "PHOTO_SENTENCE",
          "title": "Describe a Picture: Office Team Review",
          "instructions": "Write ONE or TWO accurate, natural sentences describing the photograph of an office team meeting. You MUST use both target words/phrases: colleagues / review.\n\nTips: Describe who is in the room, what they are doing around the table, and use correct tense (present continuous) with clear articles and prepositions.",
          "minWords": 12,
          "maxWords": 45,
          "timeLimitSeconds": 240,
          "published": true,
          "imageUrl": "https://images.unsplash.com/photo-1552664730-d307ca884978?auto=format&fit=crop&w=1200&q=80",
          "sourceUrl": "https://tomtoeic.vn/curriculum/writing-prompts/photo-office-team-discussion",
          "rightsNote": "Original TOEIC Writing practice prompt authored for TomTOEIC; Unsplash license photo.",
          "rubric": [
            {"key": "task_completion", "label": "Hoàn thành yêu cầu & từ khóa", "weight": 30, "description": "Sử dụng đúng cả hai từ khóa (colleagues, review) và mô tả sát bối cảnh bức ảnh."},
            {"key": "grammar_accuracy", "label": "Chính xác ngữ pháp", "weight": 30, "description": "Chia đúng thì hiện tại tiếp diễn, hòa hợp chủ-vị, mạo từ a/an/the và giới từ."},
            {"key": "vocabulary_range", "label": "Từ vựng & diễn đạt", "weight": 20, "description": "Dùng từ vựng văn phòng tự nhiên, tránh dịch từng chữ từ tiếng Việt."},
            {"key": "organization_coherence", "label": "Độ rõ ràng & độ dài", "weight": 20, "description": "Câu hoàn chỉnh, có dấu chấm câu rõ ràng và nằm trong khoảng 12–45 từ."}
          ],
          "sampleAnswer": "Several colleagues are gathered around a wooden conference table in a bright office to review project plans on a laptop together."
        }$$
    ),
    (
        '01JWRT00000000000000000002',
        'photo-cafe-customer-service',
        'v24-seed-photo-cafe-customer-service-01',
        $${
          "slug": "photo-cafe-customer-service",
          "taskType": "PHOTO_SENTENCE",
          "title": "Describe a Picture: Coffee Shop Counter",
          "instructions": "Write ONE or TWO clear, grammatically accurate sentences describing the photograph of a coffee shop checkout counter. You MUST use both target words/phrases: customer / counter.\n\nTips: Mention the action happening at the counter and check singular/plural endings (-s) and verb agreement carefully.",
          "minWords": 12,
          "maxWords": 45,
          "timeLimitSeconds": 240,
          "published": true,
          "imageUrl": "https://images.unsplash.com/photo-1556742049-0cfed4f6a45d?auto=format&fit=crop&w=1200&q=80",
          "sourceUrl": "https://tomtoeic.vn/curriculum/writing-prompts/photo-cafe-customer-service",
          "rightsNote": "Original TOEIC Writing practice prompt authored for TomTOEIC; Unsplash license photo.",
          "rubric": [
            {"key": "task_completion", "label": "Hoàn thành yêu cầu & từ khóa", "weight": 30, "description": "Lồng ghép chính xác cả hai từ khóa (customer, counter) và mô tả đúng cảnh giao dịch."},
            {"key": "grammar_accuracy", "label": "Chính xác ngữ pháp", "weight": 30, "description": "Sử dụng đúng cấu trúc is/are + V-ing, mạo từ và giới từ vị trí (at/behind)."},
            {"key": "vocabulary_range", "label": "Từ vựng & diễn đạt", "weight": 20, "description": "Dùng từ vựng giao dịch bán lẻ tự nhiên (barista, payment, order, smiling)."},
            {"key": "organization_coherence", "label": "Độ rõ ràng & độ dài", "weight": 20, "description": "Câu mạch lạc, đúng chính tả và nằm trong khoảng 12–45 từ."}
          ],
          "sampleAnswer": "A customer is standing at the wooden counter to pay for an order while a smiling barista assists from behind the terminal."
        }$$
    ),
    (
        '01JWRT00000000000000000003',
        'email-reschedule-client-meeting',
        'v24-seed-email-reschedule-client-meeting-01',
        $${
          "slug": "email-reschedule-client-meeting",
          "taskType": "EMAIL_REPLY",
          "title": "Respond to an Email: Rescheduling a Client Review",
          "instructions": "From: Hannah Brooks, Account Director (h.brooks@northstarlogistics.com)\nSubject: Quarterly Review Meeting — Thursday at 2:00 PM\n\nHi,\nI am looking forward to our quarterly review meeting this Thursday at 2:00 PM. Could you confirm whether the updated delivery metrics will be ready before we meet? Also, our regional manager would like to join remotely if possible.\nBest regards,\nHannah\n\nDirections: Respond to the email as a project coordinator. In your email, you MUST:\n1. Politely explain ONE reason why you need to reschedule Thursday's meeting.\n2. Propose TWO alternative time slots on Friday.\n3. Confirm that the updated delivery metrics and a video meeting link will be shared in advance.",
          "minWords": 80,
          "maxWords": 180,
          "timeLimitSeconds": 600,
          "published": true,
          "imageUrl": null,
          "sourceUrl": "https://tomtoeic.vn/curriculum/writing-prompts/email-reschedule-client-meeting",
          "rightsNote": "Original TOEIC Writing practice prompt authored for TomTOEIC.",
          "rubric": [
            {"key": "task_completion", "label": "Đáp ứng đủ 3 yêu cầu email", "weight": 30, "description": "Nêu rõ lý do dời lịch, đề xuất 2 khung giờ thứ Sáu và xác nhận gửi số liệu + link họp trực tuyến."},
            {"key": "grammar_accuracy", "label": "Ngữ pháp & cấu trúc câu", "weight": 25, "description": "Dùng đúng câu lịch sự (Could we..., Would ... work for you?), chia thì tương lai chính xác."},
            {"key": "vocabulary_range", "label": "Văn phong email công sở", "weight": 25, "description": "Từ vựng chuyên nghiệp, có lời chào (Dear Hannah,) và lời kết (Best regards,)."},
            {"key": "organization_coherence", "label": "Bố cục & liên kết ý", "weight": 20, "description": "Chia đoạn rõ ràng, mạch lạc, đạt khoảng 80–180 từ."}
          ],
          "sampleAnswer": "Dear Hannah,\n\nThank you for your email. I am also looking forward to our quarterly review; however, I need to request a brief reschedule of Thursday's meeting because our operations team is conducting a mandatory warehouse audit that afternoon.\n\nWould either Friday at 10:00 AM or Friday at 3:00 PM work for you and your regional manager? Please let me know which time slot is more convenient.\n\nI can confirm that the updated delivery metrics report will be finalized by Thursday evening, and I will send the document along with a video conference link at least two hours before our meeting so your regional manager can join seamlessly.\n\nThank you for your understanding, and I apologize for any inconvenience.\n\nBest regards,\nMinh Nguyen\nProject Coordinator"
        }$$
    ),
    (
        '01JWRT00000000000000000004',
        'email-respond-supplier-delay',
        'v24-seed-email-respond-supplier-delay-01',
        $${
          "slug": "email-respond-supplier-delay",
          "taskType": "EMAIL_REPLY",
          "title": "Respond to an Email: Addressing a Shipment Delay",
          "instructions": "From: David Chen, Procurement Lead (d.chen@pacificretail.com)\nSubject: Order #PR-4821 — Status Inquiry\n\nHello,\nOur distribution center expected Order #PR-4821 (500 wireless scanners) to arrive yesterday, but we have not received a tracking update. Since our holiday promotion begins next Wednesday, please let us know what caused the delay and when we can expect delivery.\nThanks,\nDavid\n\nDirections: Respond to the email as a customer operations specialist. In your email, you MUST:\n1. Apologize for the delay and briefly explain the cause.\n2. Provide a concrete revised delivery date before next Wednesday (or propose a partial express shipment).\n3. Offer ONE goodwill solution or follow-up commitment.",
          "minWords": 80,
          "maxWords": 180,
          "timeLimitSeconds": 600,
          "published": true,
          "imageUrl": null,
          "sourceUrl": "https://tomtoeic.vn/curriculum/writing-prompts/email-respond-supplier-delay",
          "rightsNote": "Original TOEIC Writing practice prompt authored for TomTOEIC.",
          "rubric": [
            {"key": "task_completion", "label": "Đáp ứng đủ 3 yêu cầu", "weight": 30, "description": "Xin lỗi & giải thích nguyên nhân, nêu ngày giao mới/phương án giao gấp và cam kết hỗ trợ."},
            {"key": "grammar_accuracy", "label": "Ngữ pháp & thì động từ", "weight": 25, "description": "Dùng chính xác quá khứ đơn/hiện tại hoàn thành khi nêu nguyên nhân và tương lai khi cam kết."},
            {"key": "vocabulary_range", "label": "Từ vựng chuỗi cung ứng & CSKH", "weight": 25, "description": "Sử dụng văn phong lịch sự, chuyên nghiệp (apologize, customs inspection, expedited, tracking)."},
            {"key": "organization_coherence", "label": "Bố cục email chuẩn", "weight": 20, "description": "Đủ lời chào, thân bài chia đoạn hợp lý, lời kết lịch sự trong khoảng 80–180 từ."}
          ],
          "sampleAnswer": "Dear David,\n\nThank you for contacting us regarding Order #PR-4821. Please accept our sincere apologies for the unexpected delay and for the missing tracking notification. Your shipment was temporarily held at the regional port for a routine customs inspection, which has now been cleared.\n\nTo ensure your holiday promotion starts on schedule next Wednesday, we have upgraded your order to express courier delivery at no additional cost. All 500 wireless scanners are scheduled to arrive at your distribution center by Monday afternoon, and I will email the live tracking number by 5:00 PM today.\n\nAs a gesture of goodwill, we will also apply a 5% credit toward your next purchase order. Please let me know if you need any further assistance.\n\nBest regards,\nLinh Tran\nCustomer Operations Specialist"
        }$$
    ),
    (
        '01JWRT00000000000000000005',
        'opinion-remote-vs-office-work',
        'v24-seed-opinion-remote-vs-office-work-01',
        $${
          "slug": "opinion-remote-vs-office-work",
          "taskType": "OPINION",
          "title": "Opinion Essay: Hybrid Remote Work vs. Full-Time Office",
          "instructions": "Directions: Read the question below and write an essay of 220–380 words giving your opinion. Support your point of view with specific reasons and examples.\n\nQuestion: Many companies are deciding whether to require employees to work in the office five days a week or to allow a hybrid schedule with two or three remote days. Which arrangement do you think is more effective for both employees and organizations? Explain your opinion with clear reasons and real-world examples.",
          "minWords": 220,
          "maxWords": 380,
          "timeLimitSeconds": 1800,
          "published": true,
          "imageUrl": null,
          "sourceUrl": "https://tomtoeic.vn/curriculum/writing-prompts/opinion-remote-vs-office-work",
          "rightsNote": "Original TOEIC Writing practice prompt authored for TomTOEIC.",
          "rubric": [
            {"key": "task_completion", "label": "Quan điểm rõ & lập luận thuyết phục", "weight": 30, "description": "Nêu luận điểm rõ ràng từ mở bài, phát triển ít nhất 2 lý do kèm ví dụ cụ thể."},
            {"key": "grammar_accuracy", "label": "Độ chính xác & đa dạng ngữ pháp", "weight": 25, "description": "Kết hợp câu đơn và câu phức (although, whereas, which), ít lỗi chia động từ và mạo từ."},
            {"key": "vocabulary_range", "label": "Từ vựng học thuật & công sở", "weight": 25, "description": "Paraphrase linh hoạt (productivity, collaboration, commuting, retention), tránh lặp từ."},
            {"key": "organization_coherence", "label": "Bố cục 4 đoạn & từ nối", "weight": 20, "description": "Có Mở bài – 2 Thân bài – Kết bài rõ ràng với từ nối mạch lạc, đạt 220–380 từ."}
          ],
          "sampleAnswer": "As workplace expectations evolve, organizations must decide whether full-time office attendance or a hybrid schedule delivers better results. In my opinion, a hybrid arrangement that combines in-office collaboration with two or three remote workdays is significantly more effective for both employees and employers.\n\nFirst, hybrid schedules boost individual productivity and employee well-being by eliminating unnecessary commuting. In major cities, daily traffic can easily consume ninety minutes or more. When professionals work from home on designated focus days, they can channel that saved time and energy into demanding tasks such as financial modeling, report writing, or software development without constant office interruptions. For example, a marketing analyst who spends Tuesday and Thursday working remotely can finish quarterly data audits faster while maintaining a healthier work-life balance.\n\nSecond, retaining regular in-office days preserves team culture, mentorship, and spontaneous problem-solving. While purely remote arrangements can occasionally leave new hires feeling isolated, gathering at headquarters two or three days a week allows departments to hold strategic workshops, onboard junior staff effectively, and strengthen cross-functional trust. Organizations also benefit financially because flexible attendance lowers office overhead and improves long-term talent retention.\n\nAlthough critics argue that hybrid policies require stronger coordination, setting shared core office days and clear performance metrics easily resolves this concern. Overall, a structured hybrid model captures the deep focus of remote work alongside the collaborative energy of an office, making it the most sustainable choice for modern businesses."
        }$$
    ),
    (
        '01JWRT00000000000000000006',
        'opinion-company-training-investment',
        'v24-seed-opinion-company-training-investment-01',
        $${
          "slug": "opinion-company-training-investment",
          "taskType": "OPINION",
          "title": "Opinion Essay: Employer-Funded Skill Training",
          "instructions": "Directions: Read the question below and write an essay of 220–380 words giving your opinion. Support your point of view with specific reasons and examples.\n\nQuestion: Do you agree or disagree with the following statement? Companies should invest in paid professional training for existing employees rather than relying mainly on hiring external specialists. Use specific reasons and examples to support your opinion.",
          "minWords": 220,
          "maxWords": 380,
          "timeLimitSeconds": 1800,
          "published": true,
          "imageUrl": null,
          "sourceUrl": "https://tomtoeic.vn/curriculum/writing-prompts/opinion-company-training-investment",
          "rightsNote": "Original TOEIC Writing practice prompt authored for TomTOEIC.",
          "rubric": [
            {"key": "task_completion", "label": "Luận điểm & ví dụ cụ thể", "weight": 30, "description": "Trả lời trực diện đồng ý/không đồng ý, chứng minh bằng ít nhất 2 lập luận rõ ràng và ví dụ."},
            {"key": "grammar_accuracy", "label": "Độ chính xác & đa dạng ngữ pháp", "weight": 25, "description": "Sử dụng chính xác mệnh đề quan hệ, câu điều kiện, cấu trúc song song và hòa hợp chủ-vị."},
            {"key": "vocabulary_range", "label": "Từ vựng kinh doanh & nhân sự", "weight": 25, "description": "Dùng chính xác các cụm từ chuyên ngành (upskilling, institutional knowledge, turnover, ROI)."},
            {"key": "organization_coherence", "label": "Bố cục đoạn văn & liên kết", "weight": 20, "description": "Phân đoạn hợp lý (Mở – Thân – Kết), chuyển ý tự nhiên, độ dài 220–380 từ."}
          ],
          "sampleAnswer": "When rapid technological changes create skill gaps, businesses often debate whether to upskill current staff or recruit specialists from outside. I strongly agree that companies should prioritize investing in paid professional training for their existing employees rather than relying primarily on external hiring.\n\nTo begin with, upskilling current team members leverages valuable institutional knowledge that outside hires need months to acquire. Long-standing employees already understand internal workflows, customer expectations, and company standards. For instance, if a logistics firm sponsors its experienced operations coordinators to learn automated inventory analytics, they can immediately apply those new technical skills to real bottlenecks. In contrast, an external specialist may bring technical expertise but still struggle to align new tools with legacy processes.\n\nFurthermore, employer-funded training substantially lowers recruitment costs and strengthens employee loyalty. Recruiting, interviewing, and onboarding senior specialists is expensive and carries the risk of a poor cultural fit. When organizations fund certifications or language courses for existing staff, workers feel recognized and see a clear career path inside the company. As a result, voluntary turnover declines and teams become more adaptable during periods of change.\n\nAdmittedly, hiring outside talent is occasionally necessary when a firm enters an entirely new market and requires immediate leadership. Nevertheless, building a structured internal training budget yields higher long-term returns in both productivity and retention. Therefore, investing in the growth of existing employees is the wisest strategy for sustainable success."
        }$$
    )
) AS seed(id, slug, content_version, content)
WHERE NOT EXISTS (
    SELECT 1 FROM writing.prompts p WHERE p.slug = seed.slug
);
