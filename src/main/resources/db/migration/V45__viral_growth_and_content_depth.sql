-- Phase 3 & Content Depth:
-- 1) Study Squad 3-person plans & Quarterly/Yearly Gift Pass perks
-- 2) Viral Referral codes, Referrals, and Gift Passes tables
-- 3) Expand Speaking library (8 -> 24 prompts) & TomWork library (6 -> 20 scenarios) with Premium locks

ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS seat_count integer NOT NULL DEFAULT 1;
ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS gift_pass_count integer NOT NULL DEFAULT 0;

UPDATE billing.plans SET gift_pass_count = 1 WHERE code = 'PREMIUM_QUARTERLY';
UPDATE billing.plans SET gift_pass_count = 2 WHERE code = 'PREMIUM_YEARLY';

INSERT INTO billing.plans
    (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active, plan_type, credit_amount, seat_count, gift_pass_count)
SELECT 'SQUAD_QUARTERLY_3', 'Nhóm Học Chung 3 người · Quý', 'Study Squad (3 Seats · Quarterly)',
       '1 người thanh toán, 3 tài khoản riêng hưởng trọn 90 ngày Premium (chỉ ~99.667đ/người).',
       'One payment unlocks 3 separate 90-day Premium accounts (~99,667 VND/person).',
       299000, 90, 'INTENSIVE', 60, 20, true, 'SQUAD', 0, 3, 0
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'SQUAD_QUARTERLY_3');

INSERT INTO billing.plans
    (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active, plan_type, credit_amount, seat_count, gift_pass_count)
SELECT 'SQUAD_YEARLY_3', 'Nhóm Học Chung 3 người · Năm', 'Study Squad (3 Seats · Yearly)',
       '1 người thanh toán, 3 tài khoản riêng hưởng trọn 365 ngày Premium (chỉ ~266.333đ/người).',
       'One payment unlocks 3 separate 365-day Premium accounts (~266,333 VND/person).',
       799000, 365, 'INTENSIVE', 60, 21, true, 'SQUAD', 0, 3, 0
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'SQUAD_YEARLY_3');

CREATE TABLE IF NOT EXISTS billing.referral_codes (
    user_id varchar(26) PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    code varchar(24) NOT NULL UNIQUE,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE IF NOT EXISTS billing.referrals (
    id varchar(26) PRIMARY KEY,
    referrer_user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    referee_user_id varchar(26) NOT NULL UNIQUE REFERENCES auth.users(id) ON DELETE CASCADE,
    referral_code varchar(24) NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'QUALIFIED')),
    referrer_reward_days integer NOT NULL DEFAULT 7,
    referee_reward_days integer NOT NULL DEFAULT 3,
    qualified_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (referrer_user_id <> referee_user_id)
);
CREATE INDEX IF NOT EXISTS referrals_referrer_idx ON billing.referrals(referrer_user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS billing.gift_passes (
    id varchar(26) PRIMARY KEY,
    code varchar(24) NOT NULL UNIQUE,
    owner_user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
    source_order_id varchar(26) REFERENCES billing.orders(id),
    pass_type varchar(24) NOT NULL CHECK (pass_type IN ('FRIEND_GIFT_7D', 'SQUAD_SEAT')),
    duration_days integer NOT NULL CHECK (duration_days > 0),
    status varchar(16) NOT NULL CHECK (status IN ('AVAILABLE', 'REDEEMED', 'REVOKED')),
    redeemed_by_user_id varchar(26) REFERENCES auth.users(id),
    redeemed_at timestamp with time zone,
    expires_at timestamp with time zone NOT NULL,
    created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS gift_passes_owner_idx ON billing.gift_passes(owner_user_id, created_at DESC);

-- ============================================================================
-- Expand Speaking Prompts: 8 -> 24 (16 new Premium prompts across all 4 tasks)
-- ============================================================================
INSERT INTO speaking.prompts (
    id, slug, task_type, title, title_vi, prompt_text, prompt_text_vi,
    sample_answer, key_vocabulary, prep_seconds, speak_seconds, tip_vi,
    image_url, difficulty, sort_order, published
) VALUES
-- +4 READ_ALOUD
(
    '01JSPC00000000000000000009', 'read-aloud-train-schedule-change', 'READ_ALOUD',
    'Express Train Platform Change Notice', 'Thông báo đổi sân ga tàu cao tốc',
    'Attention, commuters traveling on the 8:15 express train to Osaka. Due to routine track maintenance, today''s departure has been moved from Platform 3 to Platform 7. Please follow the illuminated signs along the main concourse and allow extra time when using the escalators. We appreciate your patience and wish you a pleasant journey.',
    'Đọc to thông báo thay đổi sân ga với ngữ điệu rõ ràng, nhấn đúng số hiệu tàu, thời gian và số sân ga mới.',
    'Attention, commuters traveling on the 8:15 express train to Osaka. Due to routine track maintenance, today''s departure has been moved from Platform 3 to Platform 7. Please follow the illuminated signs along the main concourse and allow extra time when using the escalators. We appreciate your patience and wish you a pleasant journey.',
    '["commuters","maintenance","departure","illuminated","concourse","escalators","appreciate"]'::jsonb,
    45, 45, 'Chú ý bật âm /t/ ở Platform, track, maintenance và đọc rõ cụm số 8:15, Platform 3, Platform 7.', NULL, 'INTERMEDIATE', 9, true
),
(
    '01JSPC00000000000000000010', 'read-aloud-museum-audio-tour', 'READ_ALOUD',
    'Art Museum Audio Guide Introduction', 'Lời mở đầu hướng dẫn tham quan bảo tàng',
    'Welcome to the Harbor Modern Art Museum. Your complimentary audio guide covers three floors of contemporary sculpture, photography, and digital installations. To hear commentary about any exhibit, simply enter the three-digit number displayed beside the artwork and press play. Flash photography is strictly prohibited inside all gallery rooms.',
    'Đọc to đoạn giới thiệu máy thuyết minh bảo tàng với nhịp điệu truyền cảm và ngắt cụm mạch lạc.',
    'Welcome to the Harbor Modern Art Museum. Your complimentary audio guide covers three floors of contemporary sculpture, photography, and digital installations. To hear commentary about any exhibit, simply enter the three-digit number displayed beside the artwork and press play. Flash photography is strictly prohibited inside all gallery rooms.',
    '["complimentary","contemporary","sculpture","installations","commentary","exhibit","prohibited"]'::jsonb,
    45, 45, 'Luyện nhấn đúng trọng âm các từ nhiều âm tiết: con-TEM-po-ra-ry, pho-TOG-ra-phy, ex-HI-bit, pro-HI-bi-ted.', NULL, 'INTERMEDIATE', 10, true
),
(
    '01JSPC00000000000000000011', 'read-aloud-conference-keynote-welcome', 'READ_ALOUD',
    'Annual Tech Summit Keynote Opening', 'Lời chào mừng phiên khai mạc hội nghị công nghệ',
    'Good morning, everyone, and thank you for joining the tenth annual Pacific Tech Summit. Before our opening keynote begins, please switch your mobile devices to silent mode and take your seats near the center aisles. Immediately following this session, light refreshments will be served in the Grand Atrium on the second level.',
    'Đọc to lời mở đầu hội nghị với phong thái tự tin, ngắt hơi tự nhiên ở mệnh đề điều kiện và cụm thời gian.',
    'Good morning, everyone, and thank you for joining the tenth annual Pacific Tech Summit. Before our opening keynote begins, please switch your mobile devices to silent mode and take your seats near the center aisles. Immediately following this session, light refreshments will be served in the Grand Atrium on the second level.',
    '["annual","keynote","devices","aisles","immediately","refreshments","atrium"]'::jsonb,
    45, 45, 'Giữ giọng trang trọng nhưng thân thiện; phát âm rõ từ "aisles" /aɪlz/ (âm s câm) và "refreshments".', NULL, 'INTERMEDIATE', 11, true
),
(
    '01JSPC00000000000000000012', 'read-aloud-quarterly-earnings-call', 'READ_ALOUD',
    'Quarterly Investor Briefing Statement', 'Thông cáo mở đầu họp nhà đầu tư hàng quý',
    'Thank you for participating in Meridian Logistics'' third-quarter earnings call. Despite global shipping disruptions, our automated fulfillment centers delivered a fourteen percent increase in recurring revenue. After prepared remarks from our Chief Executive Officer, we will open the line for questions from institutional analysts.',
    'Đọc to tuyên bố tài chính doanh nghiệp, chú ý ngữ điệu chuyên nghiệp và các thuật ngữ kinh tế.',
    'Thank you for participating in Meridian Logistics'' third-quarter earnings call. Despite global shipping disruptions, our automated fulfillment centers delivered a fourteen percent increase in recurring revenue. After prepared remarks from our Chief Executive Officer, we will open the line for questions from institutional analysts.',
    '["participating","disruptions","automated","fulfillment","recurring","revenue","institutional","analysts"]'::jsonb,
    45, 45, 'Tách nhịp rõ sau "Despite global shipping disruptions," và đọc rõ ràng "fourteen percent" (tránh nhầm với forty).', NULL, 'ADVANCED', 12, true
),
-- +4 DESCRIBE_PICTURE
(
    '01JSPC00000000000000000013', 'describe-picture-warehouse-logistics', 'DESCRIBE_PICTURE',
    'Modern Distribution Warehouse Floor', 'Mô tả kho hàng phân phối hiện đại',
    'Describe the picture in as much detail as you can. Mention the workers, their safety equipment, the shelves stacked with boxes, and what activity is taking place in the warehouse.',
    'Mô tả bức ảnh kho vận: nhân viên mặc đồ bảo hộ, kệ hàng cao chất đầy thùng carton và hoạt động kiểm kê/vận chuyển đang diễn ra.',
    'This photograph shows the interior of a large, well-organized logistics warehouse. In the foreground, two workers wearing high-visibility vests are inspecting shipping labels on stacked cardboard boxes while one checks a handheld tablet. Along both sides of the wide aisle, tall metal racks are filled with neatly wrapped pallets. Bright overhead lights illuminate the concrete floor, giving the facility a busy and efficient atmosphere.',
    '["warehouse","high-visibility","inspecting","cardboard","aisle","pallets","efficient"]'::jsonb,
    45, 30, 'Nhấn mạnh thì hiện tại tiếp diễn (are inspecting, is checking) và các giới từ chỉ vị trí (along both sides, in the foreground).',
    'https://images.unsplash.com/photo-1586528116311-ad8dd3c8310d?auto=format&fit=crop&w=1200&q=80', 'INTERMEDIATE', 13, true
),
(
    '01JSPC00000000000000000014', 'describe-picture-coworking-laptops', 'DESCRIBE_PICTURE',
    'Shared Co-working Space Lounge', 'Mô tả không gian làm việc chung hiện đại',
    'Describe the picture in as much detail as you can. Focus on the people working on laptops, the seating arrangement, natural light, and the overall mood of the space.',
    'Mô tả không gian co-working: những người đang làm việc trên máy tính xách tay, bàn ghế, ánh sáng tự nhiên và không khí chung.',
    'This picture captures a bright and contemporary co-working space filled with natural sunlight. Around a long communal wooden table in the center, several young professionals are working intently on their laptops, with notebooks and coffee mugs placed beside them. Large floor-to-ceiling windows line the far wall, and potted green plants add a fresh touch to the room. Overall, the environment looks calm, creative, and productive.',
    '["co-working","communal","intently","floor-to-ceiling","potted","contemporary","productive"]'::jsonb,
    45, 30, 'Kết hợp mô tả người + vật + ánh sáng (natural sunlight) để ghi điểm tối đa tiêu chí từ vựng miêu tả.',
    'https://images.unsplash.com/photo-1522071820081-009f0129c71c?auto=format&fit=crop&w=1200&q=80', 'INTERMEDIATE', 14, true
),
(
    '01JSPC00000000000000000015', 'describe-picture-conference-presentation', 'DESCRIBE_PICTURE',
    'Business Presentation in Auditorium', 'Mô tả buổi thuyết trình kinh doanh tại hội trường',
    'Describe the picture in as much detail as you can. Focus on the speaker on stage, the projection screen, the seated audience, and the lighting.',
    'Mô tả buổi thuyết trình trước khán giả: diễn giả trên sân khấu, màn chiếu, khán giả đang lắng nghe và ánh sáng hội trường.',
    'This image shows a formal business conference taking place in a dimly lit auditorium. On the brightly lit stage in the background, a speaker in a dark blazer is gesturing with one hand while presenting data displayed on a large screen behind him. In the foreground, rows of audience members are facing the stage attentively, and a few people are taking notes on tablets. The scene conveys a serious and engaging professional event.',
    '["auditorium","gesturing","projection","attentively","blazer","foreground","engaging"]'::jsonb,
    45, 30, 'Chú ý phân biệt tiền cảnh (rows of audience members) và hậu cảnh (on the stage in the background).',
    'https://images.unsplash.com/photo-1540575467063-178a50c2df87?auto=format&fit=crop&w=1200&q=80', 'ADVANCED', 15, true
),
(
    '01JSPC00000000000000000016', 'describe-picture-farmers-market-stall', 'DESCRIBE_PICTURE',
    'Outdoor Fresh Produce Market Stall', 'Mô tả gian hàng rau củ tại chợ ngoài trời',
    'Describe the picture in as much detail as you can. Mention the vendor, the shoppers, the colorful produce displayed in crates, and the outdoor setting.',
    'Mô tả gian hàng chợ ngoài trời: người bán, khách mua sắm, các loại trái cây rau củ bày trong thùng gỗ và bối cảnh xung quanh.',
    'This photograph depicts a lively outdoor farmers market on a sunny morning. Underneath a striped canopy, wooden crates are overflowing with fresh tomatoes, leafy greens, and bright citrus fruits with handwritten price signs. On the left, a smiling vendor is handing a paper bag to a shopper, while other customers browse nearby stalls in the background. The vibrant colors create a cheerful community atmosphere.',
    '["canopy","crates","overflowing","produce","vendor","browse","vibrant"]'::jsonb,
    45, 30, 'Dùng các tính từ gợi hình (lively, overflowing, vibrant, cheerful) để bài mô tả sống động và tự nhiên.',
    'https://images.unsplash.com/photo-1488459716781-31db52582fe9?auto=format&fit=crop&w=1200&q=80', 'BEGINNER', 16, true
),
-- +4 RESPOND_QUESTIONS
(
    '01JSPC00000000000000000017', 'respond-remote-work-habits', 'RESPOND_QUESTIONS',
    'Survey on Hybrid & Remote Work Habits', 'Trả lời khảo sát về thói quen làm việc linh hoạt',
    'Imagine an HR researcher is interviewing you about remote work. Answer clearly: How many days a week do you prefer working from home, what is your biggest productivity challenge outside the office, and what tool helps you stay aligned with teammates?',
    'Trả lời phỏng vấn nhanh 3 ý về làm việc hybrid: số ngày làm tại nhà mong muốn, khó khăn lớn nhất về hiệu suất và công cụ phối hợp nhóm.',
    'Ideally, I prefer working from home two days a week so I can handle deep-focus tasks without commuting while still collaborating in person on other days. My biggest challenge outside the office is separating work hours from personal rest time, because notifications can keep coming in after dinner. To stay aligned with my teammates, I rely heavily on a shared project board and brief fifteen-minute daily stand-up calls.',
    '["hybrid","commuting","deep-focus","boundaries","aligned","stand-up","notifications"]'::jsonb,
    3, 30, 'Trả lời thẳng từng ý theo thứ tự câu hỏi, dùng từ nối ngắn gọn (Ideally..., My biggest challenge..., To stay aligned...).', NULL, 'INTERMEDIATE', 17, true
),
(
    '01JSPC00000000000000000018', 'respond-online-learning-preferences', 'RESPOND_QUESTIONS',
    'Interview on Professional Skill Courses', 'Trả lời khảo sát về khóa học kỹ năng trực tuyến',
    'A training company is asking for your feedback on online courses. Answer: What professional skill would you like to learn next, do you prefer short daily lessons or weekend workshops, and what motivates you to finish a course?',
    'Trả lời 3 ý về việc học trực tuyến: kỹ năng muốn học tiếp theo, thích bài học ngắn hàng ngày hay workshop cuối tuần, và động lực hoàn thành.',
    'Next, I would like to strengthen my data visualization and business English presentation skills for client meetings. I strongly prefer short twenty-minute daily lessons over long weekend workshops because they fit easily into a busy weekday routine. What motivates me most to complete a course is seeing measurable progress through practical exercises and clear feedback on my mistakes.',
    '["visualization","routine","measurable","practical","workshops","motivated","consistency"]'::jsonb,
    3, 30, 'Với dạng Respond to Questions, thời gian chuẩn bị chỉ 3 giây — hãy bắt đầu ngay bằng cấu trúc trực tiếp và kèm 1 lý do cụ thể.', NULL, 'BEGINNER', 18, true
),
(
    '01JSPC00000000000000000019', 'respond-business-travel-hotel', 'RESPOND_QUESTIONS',
    'Guest Feedback on Business Hotels', 'Phản hồi về tiêu chí chọn khách sạn công tác',
    'A hospitality group is surveying frequent business travelers. Answer: What factor matters most when choosing a hotel for a work trip, how important is high-speed Wi-Fi and a quiet workspace, and would you pay extra for airport shuttle service?',
    'Trả lời 3 ý về khách sạn đi công tác: yếu tố quan trọng nhất, vai trò của Wi-Fi và bàn làm việc, và có sẵn sàng trả thêm cho xe đưa đón sân bay không.',
    'When traveling for work, location close to the client''s office or public transit matters most to me because it reduces stress before early meetings. Reliable high-speed Wi-Fi and a quiet desk are absolutely essential, since I often join video calls and finalize slides late at night. I would gladly pay a modest fee for an airport shuttle if I arrive after dark with heavy luggage.',
    '["transit","reliable","essential","finalize","shuttle","hospitality","luggage"]'::jsonb,
    3, 30, 'Tránh trả lời chỉ "Yes/No" cho câu hỏi thứ ba — luôn kèm điều kiện cụ thể (if I arrive after dark...).', NULL, 'INTERMEDIATE', 19, true
),
(
    '01JSPC00000000000000000020', 'respond-customer-support-experience', 'RESPOND_QUESTIONS',
    'Feedback on Digital Customer Support', 'Nhận xét về trải nghiệm chăm sóc khách hàng số',
    'A retail brand wants to improve customer service. Answer: Do you prefer live chat or phone support when solving an order issue, how long are you willing to wait for a response, and what makes a support agent memorable?',
    'Trả lời 3 ý về hỗ trợ khách hàng: thích live chat hay gọi điện, thời gian chờ chấp nhận được và điều gì tạo ấn tượng tốt về nhân viên hỗ trợ.',
    'For most order issues, I prefer live chat because I can easily attach screenshots and keep a written record of the resolution. I am comfortable waiting up to five minutes for a first reply as long as the system shows my queue position clearly. A support agent becomes truly memorable when they take ownership of the problem immediately instead of transferring me repeatedly.',
    '["screenshots","resolution","queue","ownership","transferring","memorable","prompt"]'::jsonb,
    3, 30, 'Dùng cụm từ công sở tự nhiên như "keep a written record", "take ownership of the problem".', NULL, 'ADVANCED', 20, true
),
-- +4 EXPRESS_OPINION
(
    '01JSPC00000000000000000021', 'opinion-four-day-workweek', 'EXPRESS_OPINION',
    'Should Companies Adopt a Four-Day Workweek?', 'Doanh nghiệp có nên áp dụng tuần làm việc 4 ngày?',
    'Some companies are testing a four-day workweek with the same pay to boost employee well-being. Do you agree or disagree that most office-based companies should adopt a four-day workweek? Give specific reasons and examples to support your opinion.',
    'Nêu quan điểm đồng ý hay không đồng ý với tuần làm việc 4 ngày giữ nguyên lương, kèm 2 lý do và ví dụ cụ thể trong 60 giây.',
    'I strongly agree that most office-based companies should transition toward a four-day workweek, provided expectations are focused on outcomes rather than hours logged. First, a shorter week pushes teams to eliminate unnecessary meetings and prioritize high-impact work. For example, when my previous department cut recurring status meetings in half, we delivered the same quarterly projects with fewer errors. Second, an extra day of rest significantly lowers burnout and employee turnover, which ultimately saves companies substantial recruiting and training costs. Therefore, a well-structured four-day schedule benefits both staff and long-term profitability.',
    '["outcomes","eliminate","prioritize","burnout","turnover","recruiting","profitability"]'::jsonb,
    45, 60, 'Dùng khung OREO trong 60 giây: Opinion (10s) → Reason 1 + Example (20s) → Reason 2 + Example (20s) → Conclusion (10s).', NULL, 'ADVANCED', 21, true
),
(
    '01JSPC00000000000000000022', 'opinion-ai-tools-in-workplace', 'EXPRESS_OPINION',
    'Does AI Improve or Weaken Workplace Skills?', 'Công cụ AI giúp nâng cao hay làm giảm kỹ năng làm việc?',
    'Many employees now use AI assistants daily to draft emails, summarize meetings, and analyze data. Do you believe relying on AI tools makes workers more capable, or does it weaken essential skills? Explain your viewpoint with concrete examples.',
    'Trình bày quan điểm về việc dùng trợ lý AI hàng ngày trong công việc: giúp nhân sự giỏi hơn hay làm mai một kỹ năng cốt lõi?',
    'In my view, AI tools make workers far more capable as long as employees treat them as co-pilots rather than replacements for critical thinking. First, automating repetitive tasks like summarizing long meeting notes frees up hours for strategic analysis and client relationships. For instance, an analyst who uses AI to clean raw data can spend more time interpreting trends and recommending business actions. Second, reviewing and editing AI drafts actually trains professionals to evaluate tone, accuracy, and clarity more carefully. In short, when paired with human judgment, AI elevates overall workplace performance.',
    '["co-pilots","critical thinking","automating","strategic","interpreting","judgment","elevates"]'::jsonb,
    45, 60, 'Lập luận có điều kiện ("as long as...") giúp bài nói đạt độ chín học thuật và tránh góc nhìn một chiều.', NULL, 'ADVANCED', 22, true
),
(
    '01JSPC00000000000000000023', 'opinion-open-office-vs-private', 'EXPRESS_OPINION',
    'Open-Plan Offices vs. Quiet Private Spaces', 'Văn phòng không gian mở hay phòng làm việc yên tĩnh?',
    'Some managers believe open-plan offices encourage teamwork, while others argue employees perform better in quiet private rooms. Which workspace design do you think is better for productivity? Support your answer with reasons and examples.',
    'Nêu quan điểm so sánh giữa văn phòng mở và không gian riêng yên tĩnh đối với hiệu suất làm việc.',
    'I believe a balanced layout with quiet focus rooms is much better for productivity than a fully open-plan office. While open areas make quick questions convenient, constant background chatter and phone calls frequently break concentration. Research and everyday office experience show that it takes many minutes to regain deep focus after a single interruption. For example, writers, engineers, and financial analysts need uninterrupted silence to prevent costly mistakes. Offering shared lounges for brainstorming alongside soundproof booths for individual work gives teams the best of both worlds.',
    '["open-plan","concentration","interruption","soundproof","brainstorming","uninterrupted","balanced"]'::jsonb,
    45, 60, 'Thừa nhận ngắn 1 mặt tốt của quan điểm đối lập ("While open areas...") rồi phản biện bằng ví dụ thực tế.', NULL, 'INTERMEDIATE', 23, true
),
(
    '01JSPC00000000000000000024', 'opinion-hiring-experience-vs-potential', 'EXPRESS_OPINION',
    'Hiring for Experience vs. Learning Potential', 'Tuyển dụng theo kinh nghiệm hay tiềm năng phát triển?',
    'When filling a mid-level position, should companies prioritize candidates with years of direct experience or candidates who show high adaptability and strong learning potential? Explain your opinion with reasons.',
    'Nêu quan điểm: ở vị trí nhân sự có kinh nghiệm, doanh nghiệp nên ưu tiên thâm niên trực tiếp hay khả năng thích nghi và học hỏi nhanh?',
    'I think companies should prioritize adaptability and learning potential over raw years of experience, especially in fast-changing industries. First, specific software tools and market tactics evolve every few years, so someone who learns quickly will stay valuable much longer than someone relying solely on past habits. Second, adaptable employees collaborate more openly and embrace constructive feedback, which strengthens team culture. For example, a motivated candidate with two years of related experience and strong problem-solving skills can often outperform a rigid veteran within a few months. Therefore, hiring for growth mindset delivers stronger long-term results.',
    '["adaptability","prioritize","evolve","constructive","outperform","rigid","growth mindset"]'::jsonb,
    45, 60, 'Dùng cấu trúc so sánh rõ ràng ("rather than", "outperform", "stronger long-term results") để chốt quan điểm thuyết phục.', NULL, 'ADVANCED', 24, true
)
ON CONFLICT (id) DO NOTHING;

-- ============================================================================
-- Expand TomWork Scenarios: 6 -> 20 (14 new Premium workplace scenarios)
-- ============================================================================
INSERT INTO workplace.scenarios (
    id, slug, industry, difficulty, title, title_vi,
    role_user, role_partner, situation_vi, opening_message_en,
    key_phrases_json, goal_vi, active
) VALUES
(
    '01JWRK00000000000000000007', 'it-security-audit-gap-plan', 'IT', 'C1',
    'Addressing Pre-Launch Security Audit Findings', 'Xử lý phát hiện kiểm thử bảo mật trước ngày ra mắt',
    'Tech Lead', 'Chief Information Security Officer',
    'Đội bảo mật phát hiện 2 lỗ hổng mức trung bình ở API xuất báo cáo ngay 4 ngày trước ngày ra mắt khách hàng doanh nghiệp. CISO hỏi liệu có cần dời lịch phát hành hay không.',
    'Our penetration test flagged two medium-severity authorization issues on the export endpoint. Can your team patch and retest both before Friday, or should we delay enterprise onboarding?',
    '["patch","regression test","authorization","feature flag","remediation","sign-off"]'::jsonb,
    'Đánh giá rủi ro trung thực, đề xuất phương án vá gấp trong 48h hoặc khóa tạm endpoint bằng feature flag và chốt lịch kiểm thử lại.', true
),
(
    '01JWRK00000000000000000008', 'it-legacy-migration-tradeoff', 'IT', 'B2',
    'Proposing Phased Database Migration', 'Đề xuất chuyển đổi cơ sở dữ liệu theo từng pha',
    'Data Platform Engineer', 'Product Engineering Manager',
    'Quản lý muốn chuyển toàn bộ hệ thống dữ liệu trong một cuối tuần duy nhất, nhưng bạn thấy rủi ro mất dữ liệu và downtime rất cao. Bạn cần thuyết phục chuyển sang lộ trình 2 pha an toàn hơn.',
    'The executive team wants the database migration wrapped up this Sunday in one cutover window. Are we ready to pull the trigger, or do you see blockers we haven''t accounted for?',
    '["zero downtime","dual-write","rollback plan","phased cutover","data integrity","risk mitigation"]'::jsonb,
    'Chỉ rõ rủi ro cắt chuyển 1 lần, đề xuất chiến lược dual-write/phased cutover và cam kết mốc hoàn tất cụ thể.', true
),
(
    '01JWRK00000000000000000009', 'finance-enterprise-payment-terms', 'FINANCE', 'B2',
    'Negotiating Net-60 vs. Net-30 Payment Terms', 'Đàm phán điều khoản thanh toán Net-60 với khách lớn',
    'Finance Operations Manager', 'Enterprise Procurement Lead',
    'Khách hàng doanh nghiệp lớn muốn kéo dài hạn thanh toán từ 30 ngày (Net-30) lên 60 ngày (Net-60) cho hợp đồng năm đầu. Bạn cần bảo vệ dòng tiền mà vẫn chốt được hợp đồng.',
    'We are ready to sign the annual agreement today, provided your finance team can update our invoicing terms from Net-30 to Net-60 to align with our corporate policy.',
    '["cash flow","Net-30","milestone billing","early payment discount","compromise","annual upfront"]'::jsonb,
    'Giữ thái độ hợp tác, đề xuất phương án trung dung (ví dụ Net-45, hoặc Net-60 kèm đặt cọc 30% / chiết khấu thanh toán sớm).', true
),
(
    '01JWRK00000000000000000010', 'finance-vendor-renewal-cost-cut', 'FINANCE', 'C1',
    'Renegotiating Annual SaaS Vendor Renewal', 'Đàm phán giảm phí gia hạn phần mềm doanh nghiệp',
    'Commercial Finance Lead', 'SaaS Enterprise Account Executive',
    'Nhà cung cấp phần mềm thông báo tăng giá gia hạn 18% cho năm tới, trong khi tỷ lệ sử dụng bản quyền thực tế của công ty chỉ đạt 72%. Bạn cần đàm phán giữ nguyên giá hoặc cắt giảm số ghế.',
    'Ahead of next month''s renewal, I sent over the updated contract reflecting our standard 18% platform increase for your 200 seats. Let me know if we can get this countersigned by Friday.',
    '["utilization rate","right-size","benchmark","multi-year lock","cap the increase","alternative vendors"]'::jsonb,
    'Đưa dữ liệu tỷ lệ sử dụng thực tế, yêu cầu tối ưu lại số ghế hoặc khóa mức tăng tối đa 3–5% đổi lấy cam kết 2 năm.', true
),
(
    '01JWRK00000000000000000011', 'marketing-pr-crisis-response', 'MARKETING', 'C1',
    'Handling Viral Negative Customer Review', 'Xử lý khủng hoảng đánh giá tiêu cực lan truyền',
    'Brand Communications Manager', 'Head of Customer Experience',
    'Một bài đăng phàn nàn về lỗi giao hàng chậm và thái độ hỗ trợ cứng nhắc đang lan truyền nhanh trên mạng xã hội. Trưởng bộ phận CX cần thống nhất thông điệp phản hồi công khai trong 1 giờ tới.',
    'That customer thread just passed two thousand shares, and local media accounts are commenting. Should we post a formal apology immediately, or wait until operations finishes its internal review?',
    '["acknowledge","empathy","transparency","holding statement","remediation","follow up offline"]'::jsonb,
    'Đề xuất phản hồi nhanh trong 30 phút thể hiện sự cầu thị, mời khách xử lý riêng kèm bồi hoàn thỏa đáng và hẹn cập nhật minh bạch.', true
),
(
    '01JWRK00000000000000000012', 'marketing-paid-ads-roi-review', 'MARKETING', 'B2',
    'Reallocating Underperforming Ad Budget', 'Tái phân bổ ngân sách quảng cáo có CPA tăng cao',
    'Performance Marketing Specialist', 'VP of Growth',
    'Chi phí trên mỗi khách hàng (CPA) trên kênh tìm kiếm tăng 35% trong 2 tuần qua, trong khi kênh đối tác nội dung đang hiệu quả hơn. VP of Growth muốn nghe phương án điều chỉnh tuần này.',
    'Our blended acquisition cost jumped sharply this fortnight. What is driving the spike on search campaigns, and where should we shift budget so we don''t miss our monthly target?',
    '["acquisition cost","conversion funnel","reallocate","A/B test","landing page","incremental lift"]'::jsonb,
    'Phân tích nguyên nhân tăng CPA, đề xuất cắt 30% nhóm quảng cáo kém hiệu quả sang kênh ROI cao và thử nghiệm lại landing page.', true
),
(
    '01JWRK00000000000000000013', 'logistics-customs-clearance-hold', 'LOGISTICS', 'B2',
    'Resolving Urgent Customs Documentation Hold', 'Xử lý lô hàng bị giữ tại hải quan do lệch chứng từ',
    'Import-Export Specialist', 'Customs Brokerage Supervisor',
    'Lô hàng mẫu chuẩn bị cho triển lãm thương mại bị hải quan giữ vì mã HS trên hóa đơn thương mại không khớp phiếu đóng gói. Bạn cần phối hợp sửa gấp để kịp thông quan trong 24 giờ.',
    'Customs just placed your exhibition shipment on hold because the HS code on the commercial invoice does not match the packing list. We need corrected paperwork before 4 p.m. to avoid storage fees.',
    '["commercial invoice","packing list","HS code","amended document","expedite clearance","demurrage"]'::jsonb,
    'Xác nhận lỗi chứng từ, cam kết gửi bản sửa đổi có đóng dấu trong 2 giờ và hỏi rõ quy trình ưu tiên thông quan để tránh phí lưu kho.', true
),
(
    '01JWRK00000000000000000014', 'logistics-warehouse-peak-capacity', 'LOGISTICS', 'B1',
    'Planning Extra Warehouse Capacity for Peak Season', 'Điều phối năng lực kho bãi cho mùa cao điểm cuối năm',
    'Operations Planner', 'Regional Warehouse Manager',
    'Dự báo đơn hàng tháng 11–12 tăng 60% so với bình thường, kho chính hiện đã đạt 88% công suất. Bạn cần thống nhất kế hoạch thuê thêm kho vệ tinh và ca làm tăng cường.',
    'Marketing just shared the holiday forecast, and order volume is projected to jump 60% next month. Our main warehouse is already near capacity—how should we prepare without blowing our overtime budget?',
    '["peak season","overflow storage","shift scheduling","cross-docking","bottleneck","buffer stock"]'::jsonb,
    'Đề xuất kết hợp thuê kho vệ tinh ngắn hạn cho hàng bán chạy, chia ca lệch giờ và chốt hạn tuyển nhân sự thời vụ.', true
),
(
    '01JWRK00000000000000000015', 'interview-salary-expectation-negotiation', 'INTERVIEW', 'B2',
    'Negotiating Final Compensation Offer', 'Đàm phán mức lương và phúc lợi ở vòng Offer',
    'Finalist Candidate', 'Senior Talent Acquisition Partner',
    'Bạn vừa nhận lời mời làm việc nhưng mức lương cơ bản thấp hơn kỳ vọng 12% so với mặt bằng thị trường và kinh nghiệm của bạn. Hãy đàm phán khéo léo, chuyên nghiệp mà không làm mất thiện cảm.',
    'We are thrilled to extend an offer for the Product Analyst role at 38 million VND gross per month. How does this package look to you, and are you ready to confirm your start date?',
    '["excited about the role","market benchmark","total compensation","signing bonus","performance review","mutually agreeable"]'::jsonb,
    'Bày tỏ sự hào hứng với vị trí, đưa con số kỳ vọng gắn với giá trị đóng góp thực tế và mở hướng thương lượng linh hoạt (lương cơ bản hoặc thưởng/review sớm).', true
),
(
    '01JWRK00000000000000000016', 'interview-career-gap-transition', 'INTERVIEW', 'B1',
    'Explaining a Career Switch with Confidence', 'Trình bày tự tin lý do chuyển ngành khi phỏng vấn',
    'Job Applicant', 'Hiring Manager',
    'Bạn chuyển từ ngành kiểm toán sang quản trị sản phẩm số và nhà tuyển dụng băn khoăn về việc thiếu kinh nghiệm trực tiếp ở vị trí mới. Hãy kết nối các kỹ năng chuyển đổi được (transferable skills).',
    'Your analytical background is impressive, though you haven''t held a formal product manager title before. What makes you confident you can ramp up quickly in this role?',
    '["transferable skills","stakeholder alignment","ramp up","hands-on project","data-driven","track record"]'::jsonb,
    'Biến nền tảng cũ thành lợi thế cạnh tranh (tư duy dữ liệu, quản lý bên liên quan) kèm 1 dự án thực tế chứng minh khả năng bắt nhịp nhanh.', true
),
(
    '01JWRK00000000000000000017', 'interview-failure-and-recovery', 'INTERVIEW', 'C1',
    'Answering "Tell Me About a Major Mistake"', 'Trả lời câu hỏi hành vi về sai lầm lớn nhất đã từng gặp',
    'Senior Candidate', 'Director of Operations',
    'Giám đốc vận hành hỏi về một lần bạn đánh giá sai tiến độ hoặc ra quyết định chưa đúng gây ảnh hưởng đến nhóm, và bạn đã sửa sai cũng như thay đổi quy trình ra sao.',
    'Could you walk me through a time when a project you owned missed an important deadline or fell short of expectations? How did you communicate it and prevent it from happening again?',
    '["take ownership","early escalation","root cause","corrective action","checklist","measurable improvement"]'::jsonb,
    'Dùng cấu trúc STAR: nhận trách nhiệm thẳng thắn, nêu hành động khắc phục tức thì và hệ thống phòng ngừa đã giúp các dự án sau thành công.', true
),
(
    '01JWRK00000000000000000018', 'meeting-cross-team-dependency', 'MEETING', 'B2',
    'Unblocking a Cross-Team API Dependency', 'Tháo gỡ điểm nghẽn phụ thuộc giữa hai phòng ban',
    'Project Coordinator', 'Partner Team Engineering Lead',
    'Nhóm bạn cần API xác thực mới từ đội đối tác vào thứ Năm để kịp kiểm thử, nhưng đội đối tác đang quá tải vì ưu tiên khác. Bạn cần đàm phán phương án trung gian hoặc hỗ trợ nguồn lực.',
    'I saw your message about needing the new authentication endpoint by Thursday. Honestly, my team is swamped with the billing release, so we probably can''t touch it until next Wednesday.',
    '["critical path","mock contract","minimum viable","reprioritize","escalate jointly","unblock"]'::jsonb,
    'Thể hiện sự thấu hiểu tải công việc của họ, đề xuất bản API giả lập/hợp đồng schema trước vào thứ Tư để hai đội chạy song song.', true
),
(
    '01JWRK00000000000000000019', 'meeting-executive-quarterly-update', 'MEETING', 'C1',
    'Delivering a Concise Executive Status Briefing', 'Báo cáo ngắn gọn tiến độ Quý cho Ban Giám đốc',
    'Program Manager', 'Chief Operating Officer (COO)',
    'Bạn chỉ có vài phút báo cáo cho COO về 3 sáng kiến trọng điểm: 2 sáng kiến đúng tiến độ, 1 sáng kiến đang có rủi ro chậm 2 tuần do tuyển dụng chậm. Cần báo cáo theo tư duy hướng giải pháp.',
    'We only have five minutes before the board call. Give me the bottom line on our Q4 transformation initiatives—what is green, what is at risk, and what decision do you need from me?',
    '["bottom line","on track","at risk","mitigation","decision needed","resource trade-off"]'::jsonb,
    'Đi thẳng vào kết luận (BLUF): báo cáo trạng thái Xanh/Vàng rõ ràng, nêu phương án khắc phục và đề xuất 1 quyết định cụ thể cần COO phê duyệt.', true
),
(
    '01JWRK00000000000000000020', 'meeting-client-renewal-objection', 'MEETING', 'B2',
    'Addressing a Key Client''s Renewal Hesitation', 'Thuyết phục khách hàng trọng điểm gia hạn hợp đồng',
    'Customer Success Manager', 'Client Operations Director',
    'Khách hàng B2B lớn do dự gia hạn vì nhân viên tuyến đầu chưa dùng hết tính năng nâng cao nên cảm thấy chi phí hơi cao. Bạn cần chứng minh giá trị đã đạt và đề xuất gói đào tạo đi kèm.',
    'To be candid, our leadership is questioning whether we should renew at the same tier next quarter. Several regional managers feel their teams aren''t getting enough value from the advanced modules.',
    '["adoption rate","onboarding workshop","success metrics","tailored training","quantifiable ROI","quarterly check-in"]'::jsonb,
    'Lắng nghe băn khoăn, dẫn chứng kết quả khách hàng đã đạt được và cam kết chương trình đào tạo thực chiến 2 tuần để tăng tỷ lệ sử dụng.', true
)
ON CONFLICT (id) DO NOTHING;

-- Lock all newly added Speaking prompts (16) and TomWork scenarios (14) for Premium, pointing to matching Free alternatives.
INSERT INTO billing.content_access(kind, content_id, slug, locked, free_alternative)
SELECT 'speaking', p.id, p.slug, true,
       COALESCE(
           (SELECT min(a.slug) FROM billing.content_access a
            JOIN speaking.prompts sp ON sp.id = a.content_id
            WHERE a.kind = 'speaking' AND NOT a.locked AND sp.task_type = p.task_type),
           'read-aloud-flight-boarding'
       )
FROM speaking.prompts p
WHERE p.id >= '01JSPC00000000000000000009'
ON CONFLICT (kind, content_id) DO NOTHING;

INSERT INTO billing.content_access(kind, content_id, slug, locked, free_alternative)
SELECT 'workplace', s.id, s.slug, true, 'interview-behavioral-project-conflict'
FROM workplace.scenarios s
WHERE s.id >= '01JWRK00000000000000000007'
ON CONFLICT (kind, content_id) DO NOTHING;
