CREATE SCHEMA IF NOT EXISTS auth;
CREATE TABLE IF NOT EXISTS auth.users (
  id varchar(26) PRIMARY KEY, email varchar(254) UNIQUE NOT NULL,
  display_name varchar(100) NOT NULL, password_hash varchar(255), deactivated_at timestamp with time zone,
  google_subject varchar(255) UNIQUE, avatar_url varchar(2048), created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
  role varchar(10) NOT NULL DEFAULT 'USER' CHECK (role IN ('USER', 'ADMIN', 'EDITOR', 'SUPPORT'))
);
CREATE TABLE IF NOT EXISTS auth.sessions (
  id varchar(26) PRIMARY KEY, user_id varchar(26) REFERENCES auth.users(id),
  refresh_hash varchar(64) UNIQUE NOT NULL,
  created_at timestamp with time zone DEFAULT CURRENT_TIMESTAMP,
  expires_at timestamp with time zone NOT NULL, revoked_at timestamp with time zone
);

CREATE SCHEMA IF NOT EXISTS support;
CREATE TABLE IF NOT EXISTS support.messages (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 sender varchar(12) NOT NULL CHECK(sender IN ('learner','support')),body varchar(2000) NOT NULL DEFAULT '',
 image text,client_request_id varchar(36),request_hash varchar(64),created_at timestamp with time zone NOT NULL DEFAULT now(),
 CHECK(length(trim(body))>0 OR image IS NOT NULL),UNIQUE(user_id,sender,client_request_id)
);
CREATE INDEX IF NOT EXISTS support_messages_timeline_idx ON support.messages(user_id,created_at DESC,id DESC);

CREATE SCHEMA IF NOT EXISTS analytics;
CREATE TABLE IF NOT EXISTS analytics.learning_events (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 event_type varchar(40) NOT NULL CHECK(event_type IN ('VOCAB_REVIEW','GRAMMAR_GRADE','LISTENING_CHECK','DIAGNOSTIC_ANSWER','EXAM_ANSWER','EXAM_COMPLETE','SPEAKING_ATTEMPT','WRITING_SUBMIT')),
 domain varchar(24) NOT NULL CHECK(domain IN ('VOCABULARY','GRAMMAR','LISTENING','DIAGNOSTIC','EXAM','SPEAKING','WRITING')),
 content_id varchar(64) NOT NULL,skill_tag varchar(64),is_correct boolean,score_value numeric(6,2),
 duration_ms integer CHECK(duration_ms IS NULL OR duration_ms BETWEEN 0 AND 3600000),payload text NOT NULL DEFAULT '{}',
 occurred_at timestamp with time zone NOT NULL DEFAULT now(),
 CHECK((event_type='VOCAB_REVIEW' AND domain='VOCABULARY') OR (event_type='GRAMMAR_GRADE' AND domain='GRAMMAR') OR
 (event_type='LISTENING_CHECK' AND domain='LISTENING') OR (event_type='DIAGNOSTIC_ANSWER' AND domain='DIAGNOSTIC') OR
 (event_type IN ('EXAM_ANSWER','EXAM_COMPLETE') AND domain='EXAM') OR
 (event_type='SPEAKING_ATTEMPT' AND domain='SPEAKING') OR (event_type='WRITING_SUBMIT' AND domain='WRITING'))
);
CREATE INDEX IF NOT EXISTS learning_events_user_time_idx ON analytics.learning_events(user_id,occurred_at DESC);
CREATE INDEX IF NOT EXISTS learning_events_user_domain_idx ON analytics.learning_events(user_id,domain,occurred_at DESC);
CREATE INDEX IF NOT EXISTS learning_events_skill_idx ON analytics.learning_events(user_id,skill_tag);
CREATE INDEX IF NOT EXISTS learning_events_user_time_skill_idx ON analytics.learning_events(user_id,occurred_at DESC,skill_tag);

CREATE SCHEMA IF NOT EXISTS leaderboard;
CREATE TABLE IF NOT EXISTS leaderboard.awards (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 kind varchar(12) NOT NULL CHECK(kind IN ('GRAMMAR','VOCABULARY','VIDEO','EXAM','SPEAKING','WRITING','GRAMMAR_BOSS')),
 content_id varchar(26) NOT NULL,earned_at timestamp with time zone NOT NULL,earned_on date NOT NULL,
 UNIQUE(user_id,kind,content_id)
);
CREATE TABLE IF NOT EXISTS leaderboard.activity_days (
 id varchar(26) PRIMARY KEY,user_id varchar(26) NOT NULL REFERENCES auth.users(id),
 activity_date date NOT NULL,first_verified_at timestamp with time zone NOT NULL,
 UNIQUE(user_id,activity_date)
);

-- FSRS test DDL loads after vocabulary-api-test.sql through application-test.yml.

-- assessment-test.sql initializes V14-compatible H2 tables/indexes after vocabulary.

CREATE SCHEMA IF NOT EXISTS billing;

CREATE TABLE IF NOT EXISTS billing.plans (
    code varchar(32) PRIMARY KEY,
    name_vi varchar(100) NOT NULL,
    name_en varchar(100) NOT NULL,
    description_vi varchar(300) NOT NULL DEFAULT '',
    description_en varchar(300) NOT NULL DEFAULT '',
    price_vnd integer NOT NULL CHECK (price_vnd > 0),
    duration_days integer NOT NULL CHECK (duration_days > 0),
    tier varchar(16) NOT NULL CHECK (tier IN ('PRO', 'INTENSIVE')),
    ai_daily_limit integer NOT NULL CHECK (ai_daily_limit > 0),
    sort_order integer NOT NULL DEFAULT 0,
    active boolean NOT NULL DEFAULT true
);

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'PRO_MONTHLY', 'Pro Tháng', 'Pro Monthly', 'Mở khóa toàn bộ đề thi thử, lộ trình cá nhân và 60 lượt AI/ngày trong 30 ngày.', 'Unlock all mock exams, personalized roadmap, and 60 AI turns/day for 30 days.', 149000, 30, 'PRO', 60, 1, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PRO_MONTHLY');

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'PRO_QUARTERLY', 'Pro Quý (3 tháng)', 'Pro Quarterly (3 months)', 'Tiết kiệm 22% cho lộ trình tăng điểm TOEIC 90 ngày với đầy đủ đề thi và AI.', 'Save 22% for a 90-day TOEIC score sprint with all mock exams and AI.', 349000, 90, 'PRO', 60, 2, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PRO_QUARTERLY');

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'PRO_YEARLY', 'Pro Năm', 'Pro Yearly', 'Lựa chọn tiết kiệm nhất — học toàn diện suốt 365 ngày với 60 lượt AI/ngày.', 'Best value — comprehensive TOEIC preparation for 365 days with 60 AI turns/day.', 990000, 365, 'PRO', 60, 3, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'PRO_YEARLY');

INSERT INTO billing.plans (code, name_vi, name_en, description_vi, description_en, price_vnd, duration_days, tier, ai_daily_limit, sort_order, active)
SELECT 'INTENSIVE_MONTHLY', 'Intensive S&W AI Coach', 'Intensive S&W AI Coach', 'Toàn bộ quyền lợi Pro cộng thêm 200 lượt AI Speaking & Writing Coach mỗi ngày.', 'All Pro benefits plus 200 AI Speaking & Writing Coach turns every day.', 499000, 30, 'INTENSIVE', 200, 4, true
WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code = 'INTENSIVE_MONTHLY');

CREATE TABLE IF NOT EXISTS billing.orders (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    plan_code varchar(32) NOT NULL REFERENCES billing.plans(code),
    amount_vnd integer NOT NULL CHECK (amount_vnd >= 0),
    provider varchar(24) NOT NULL CHECK (provider IN ('PAYOS', 'SEPAY', 'MANUAL_ADMIN')),
    provider_order_code varchar(64) NOT NULL UNIQUE,
    checkout_url text,
    qr_code text,
    status varchar(16) NOT NULL CHECK (status IN ('PENDING', 'PAID', 'CANCELLED', 'EXPIRED')),
    paid_at timestamp with time zone,
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    expires_at timestamp with time zone NOT NULL
);

CREATE INDEX IF NOT EXISTS orders_user_created_idx
    ON billing.orders(user_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS orders_pending_expires_idx
    ON billing.orders(status, expires_at);

CREATE TABLE IF NOT EXISTS billing.subscriptions (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    order_id varchar(26) UNIQUE REFERENCES billing.orders(id),
    tier varchar(16) NOT NULL CHECK (tier IN ('PRO', 'INTENSIVE')),
    ai_daily_limit integer NOT NULL CHECK (ai_daily_limit > 0),
    starts_at timestamp with time zone NOT NULL,
    ends_at timestamp with time zone NOT NULL,
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'REVOKED')),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    CHECK (ends_at > starts_at)
);

CREATE INDEX IF NOT EXISTS subscriptions_user_active_idx
    ON billing.subscriptions(user_id, status, ends_at DESC);

CREATE SCHEMA IF NOT EXISTS speaking;

CREATE TABLE IF NOT EXISTS speaking.prompts (
    id varchar(26) PRIMARY KEY,
    slug varchar(120) NOT NULL UNIQUE,
    task_type varchar(32) NOT NULL CHECK (task_type IN ('READ_ALOUD', 'DESCRIBE_PICTURE', 'RESPOND_QUESTIONS', 'EXPRESS_OPINION')),
    title varchar(200) NOT NULL CHECK (length(trim(title)) > 0),
    title_vi varchar(200) NOT NULL CHECK (length(trim(title_vi)) > 0),
    prompt_text text NOT NULL CHECK (length(trim(prompt_text)) > 0),
    prompt_text_vi text NOT NULL CHECK (length(trim(prompt_text_vi)) > 0),
    sample_answer text NOT NULL CHECK (length(trim(sample_answer)) > 0),
    key_vocabulary text NOT NULL DEFAULT '[]',
    prep_seconds integer NOT NULL CHECK (prep_seconds BETWEEN 0 AND 120),
    speak_seconds integer NOT NULL CHECK (speak_seconds BETWEEN 10 AND 180),
    tip_vi text NOT NULL CHECK (length(trim(tip_vi)) > 0),
    image_url varchar(500),
    difficulty varchar(16) NOT NULL DEFAULT 'INTERMEDIATE' CHECK (difficulty IN ('BEGINNER', 'INTERMEDIATE', 'ADVANCED')),
    sort_order integer NOT NULL DEFAULT 0 CHECK (sort_order >= 0),
    published boolean NOT NULL DEFAULT true,
    created_at timestamp with time zone NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS speaking_prompts_task_sort_idx
    ON speaking.prompts(task_type, sort_order, id);

CREATE TABLE IF NOT EXISTS speaking.attempts (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    prompt_id varchar(26) NOT NULL REFERENCES speaking.prompts(id),
    transcript text NOT NULL CHECK (length(trim(transcript)) > 0),
    duration_seconds integer NOT NULL CHECK (duration_seconds BETWEEN 1 AND 300),
    words_per_minute integer NOT NULL CHECK (words_per_minute BETWEEN 0 AND 400),
    pronunciation_score integer NOT NULL CHECK (pronunciation_score BETWEEN 0 AND 100),
    grammar_score integer NOT NULL CHECK (grammar_score BETWEEN 0 AND 100),
    vocabulary_score integer NOT NULL CHECK (vocabulary_score BETWEEN 0 AND 100),
    coherence_score integer NOT NULL CHECK (coherence_score BETWEEN 0 AND 100),
    overall_score integer NOT NULL CHECK (overall_score BETWEEN 0 AND 200),
    feedback_vi text NOT NULL CHECK (length(trim(feedback_vi)) > 0),
    strengths_vi text NOT NULL DEFAULT '[]',
    improvements_vi text NOT NULL DEFAULT '[]',
    improved_sample text NOT NULL CHECK (length(trim(improved_sample)) > 0),
    grading_mode varchar(16) NOT NULL CHECK (grading_mode IN ('ai', 'heuristic')),
    created_at timestamp with time zone NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS speaking_attempts_user_created_idx
    ON speaking.attempts(user_id, created_at DESC, id DESC);

CREATE INDEX IF NOT EXISTS speaking_attempts_user_prompt_idx
    ON speaking.attempts(user_id, prompt_id, created_at DESC);

INSERT INTO speaking.prompts (
    id, slug, task_type, title, title_vi, prompt_text, prompt_text_vi,
    sample_answer, key_vocabulary, prep_seconds, speak_seconds, tip_vi,
    image_url, difficulty, sort_order, published
)
SELECT * FROM (
    VALUES
    (
        '01JSPC00000000000000000001',
        'read-aloud-flight-boarding',
        'READ_ALOUD',
        'Airport Gate Boarding Announcement',
        'Thông báo lên máy bay tại cổng khởi hành',
        'Good afternoon, passengers on Flight 408 to Singapore. We are now ready to begin boarding at Gate 14. Please have your boarding pass and passport ready for inspection. Families with young children and priority members may board first. Once inside the cabin, please place large bags in the overhead bins and keep the aisles clear.',
        'Đọc to đoạn thông báo tại sân bay một cách rõ ràng, tự nhiên, ngắt nghỉ đúng dấu câu và nhấn trọng âm vào các thông tin chính (số hiệu chuyến bay, cổng, đối tượng ưu tiên).',
        'Good afternoon, passengers on Flight 408 to Singapore. We are now ready to begin boarding at Gate 14. Please have your boarding pass and passport ready for inspection. Families with young children and priority members may board first. Once inside the cabin, please place large bags in the overhead bins and keep the aisles clear.',
        '["passengers","boarding","inspection","priority","cabin","overhead","aisles"]',
        45,
        45,
        'Chú ý bật rõ âm cuối -s/-z ở passengers, families, members, bags, bins, aisles và nối âm tự nhiên ở "ready to", "board first". Giữ tốc độ 115–145 từ/phút.',
        CAST(NULL AS varchar(500)),
        'BEGINNER',
        1,
        true
    ),
    (
        '01JSPC00000000000000000002',
        'read-aloud-office-wellness',
        'READ_ALOUD',
        'Workplace Wellness Program Update',
        'Thông báo chương trình sức khỏe doanh nghiệp',
        'Welcome to this week''s company announcement. Starting next Monday, our headquarters will launch a monthly wellness program designed to reduce stress and improve focus. Employees can join guided stretching sessions every Tuesday and Thursday afternoon in the rooftop lounge. To reserve a spot, simply register on the internal portal before Friday at five o''clock.',
        'Đọc to bản tin nội bộ công ty với giọng điệu chuyên nghiệp, nhấn mạnh thời gian, địa điểm và hành động cần thực hiện.',
        'Welcome to this week''s company announcement. Starting next Monday, our headquarters will launch a monthly wellness program designed to reduce stress and improve focus. Employees can join guided stretching sessions every Tuesday and Thursday afternoon in the rooftop lounge. To reserve a spot, simply register on the internal portal before Friday at five o''clock.',
        '["announcement","headquarters","wellness","designed","stretching","reserve","internal"]',
        45,
        45,
        'Người Việt hay nuốt âm đuôi -ed trong "designed", "guided" và âm /s/ trong "stress", "focus", "sessions". Lên giọng nhẹ ở mệnh đề mở đầu và hạ giọng ở cuối câu.',
        CAST(NULL AS varchar(500)),
        'INTERMEDIATE',
        2,
        true
    ),
    (
        '01JSPC00000000000000000003',
        'describe-picture-team-meeting',
        'DESCRIBE_PICTURE',
        'Office Team Strategy Meeting',
        'Mô tả bức ảnh cuộc họp nhóm văn phòng',
        'Describe the picture in as much detail as you can. Focus on who is in the room, what they are doing, what objects are on the table, and the overall atmosphere of the office.',
        'Mô tả chi tiết bức ảnh cuộc họp nhóm tại văn phòng: bối cảnh chung, trang phục và hành động của từng người, đồ vật trên bàn và không khí chung.',
        'This photograph shows a small business team having a productive meeting in a bright, modern office. In the foreground, several colleagues dressed in smart casual attire are gathered around a wooden conference table. A woman on the left is pointing at a laptop screen while explaining a project plan, and her teammates are listening attentively and taking notes in their notebooks. In the background, there is a glass wall with colorful sticky notes and charts, creating a collaborative and focused atmosphere.',
        '["foreground","colleagues","conference","pointing","attentively","background","collaborative","atmosphere"]',
        45,
        30,
        'Dùng cấu trúc 4 bước chuẩn TOEIC: (1) Khung cảnh chung (This picture shows...), (2) Chủ thể chính ở tiền cảnh (In the foreground...), (3) Hành động bằng thì hiện tại tiếp diễn (is pointing / are discussing), (4) Hậu cảnh và cảm nhận chung (In the background... Overall...).',
        'https://images.unsplash.com/photo-1552664730-d307ca884978?auto=format&fit=crop&w=1200&q=80',
        'INTERMEDIATE',
        3,
        true
    ),
    (
        '01JSPC00000000000000000004',
        'describe-picture-cafe-checkout',
        'DESCRIBE_PICTURE',
        'Busy Coffee Shop Counter',
        'Mô tả bức ảnh quầy thanh toán quán cà phê',
        'Describe the picture in as much detail as you can. Mention the customer, the barista behind the counter, the items on display, and the lighting in the shop.',
        'Mô tả bức ảnh quầy phục vụ trong quán cà phê: khách hàng đang gọi đồ/thanh toán, nhân viên pha chế phía sau quầy, đồ uống/bánh bày trên kệ và ánh sáng trong quán.',
        'This picture was taken inside a cozy, well-lit coffee shop. In the center of the image, a customer is standing at the wooden counter and paying for an order with a contactless card. Behind the counter, a barista wearing a dark apron is smiling warmly while operating the payment terminal. On the shelf to the right, pastries and coffee cups are neatly arranged, and warm pendant lights hang from the ceiling. Overall, the cafe looks welcoming and organized.',
        '["cozy","counter","barista","apron","payment","pastries","arranged","welcoming"]',
        45,
        30,
        'Chú ý chia đúng động từ to-be với thì hiện tại tiếp diễn ("is standing", "is smiling", "are arranged") và dùng giới từ vị trí rõ ràng ("in the center", "behind the counter", "to the right").',
        'https://images.unsplash.com/photo-1556742049-0cfed4f6a45d?auto=format&fit=crop&w=1200&q=80',
        'BEGINNER',
        4,
        true
    ),
    (
        '01JSPC00000000000000000005',
        'respond-questions-commute-habits',
        'RESPOND_QUESTIONS',
        'Daily Commute & Public Transit Survey',
        'Trả lời khảo sát về việc đi làm hàng ngày',
        'Imagine a city transportation agency is conducting a phone survey. Question: What are the biggest advantages and challenges of your daily commute, and what single improvement would make traveling to work or school much easier for you?',
        'Giả định cơ quan giao thông đang gọi điện khảo sát: Hãy nêu ưu điểm, khó khăn lớn nhất trong hành trình đi làm/đi học mỗi ngày và đề xuất một cải tiến thiết thực nhất.',
        'During my daily commute, the main advantage is that I can listen to English podcasts while riding the bus, which helps me use my travel time productively. However, the biggest challenge is heavy traffic congestion during rush hour, which often makes my trip unpredictable. If the city could add dedicated bus lanes and more accurate real-time arrival displays, commuting would become faster, more reliable, and far less stressful.',
        '["commute","advantage","congestion","rush hour","unpredictable","dedicated","reliable"]',
        15,
        30,
        'Trả lời trực tiếp từng ý của câu hỏi theo khung: Ưu điểm (First / The main advantage is...) -> Khó khăn (However, the biggest challenge is...) -> Đề xuất cụ thể (If the city could...). Không cần câu mở dài dòng.',
        CAST(NULL AS varchar(500)),
        'INTERMEDIATE',
        5,
        true
    ),
    (
        '01JSPC00000000000000000006',
        'respond-questions-online-shopping',
        'RESPOND_QUESTIONS',
        'Online Shopping Experience Interview',
        'Trả lời phỏng vấn về thói quen mua sắm trực tuyến',
        'Imagine a retail research firm is interviewing you by phone. Question: What factors do you check most carefully before buying a product online, and why do customer reviews matter to your decision?',
        'Giả định công ty nghiên cứu thị trường phỏng vấn bạn qua điện thoại: Bạn kiểm tra yếu tố nào kỹ nhất trước khi mua hàng online và vì sao đánh giá từ khách hàng lại quan trọng?',
        'Before purchasing anything online, I carefully check the product specifications, shipping fee, and return policy to avoid unexpected costs. Customer reviews matter greatly because they show real photos and honest feedback about durability and sizing after actual use. For example, reading verified reviews recently helped me choose a much more reliable backpack instead of a cheaper one with weak zippers.',
        '["purchasing","specifications","return policy","reviews","durability","verified","reliable"]',
        15,
        30,
        'Đưa ít nhất 1 ví dụ thực tế ngắn bắt đầu bằng "For example, ..." để tăng mạnh điểm phát triển ý (Content & Coherence) trong 30 giây.',
        CAST(NULL AS varchar(500)),
        'INTERMEDIATE',
        6,
        true
    ),
    (
        '01JSPC00000000000000000007',
        'express-opinion-remote-work',
        'EXPRESS_OPINION',
        'Remote Work vs. Traditional Office',
        'Trình bày quan điểm: Làm việc từ xa hay tại văn phòng',
        'Some people prefer working remotely from home, while others prefer working together in a traditional office. Which arrangement do you think is better for most professionals? Give specific reasons and examples to support your opinion.',
        'Một số người thích làm việc từ xa tại nhà, trong khi người khác thích làm việc tại văn phòng truyền thống. Theo bạn, mô hình nào tốt hơn? Hãy nêu lý do và ví dụ cụ thể.',
        'In my opinion, a flexible remote work arrangement is better for most professionals today for two main reasons. First, working from home eliminates long commutes, giving employees more energy and extra time to focus on deep tasks or family life. For instance, saving ninety minutes of travel each day allows me to start work refreshed and finish complex reports faster. Second, remote work encourages clearer written communication because teams document goals and deadlines instead of holding unnecessary meetings. Although working in an office makes casual brainstorming easier, regular video check-ins can bridge that gap effectively. Overall, remote work improves both productivity and work-life balance.',
        '["arrangement","eliminates","productivity","refreshed","deadlines","brainstorming","work-life balance"]',
        45,
        60,
        'Với bài 60 giây Express an Opinion, áp dụng khung PREP: (1) Nêu quan điểm rõ ngay câu đầu ("In my opinion..."), (2) Lý do 1 + ví dụ ("First... For instance..."), (3) Lý do 2 ("Second..."), (4) Nhượng bộ ngắn ("Although...") + kết luận ("Overall...").',
        CAST(NULL AS varchar(500)),
        'ADVANCED',
        7,
        true
    ),
    (
        '01JSPC00000000000000000008',
        'express-opinion-lifelong-learning',
        'EXPRESS_OPINION',
        'Employer-Sponsored Skill Training',
        'Trình bày quan điểm: Doanh nghiệp tài trợ khóa học kỹ năng',
        'Do you agree or disagree that companies should pay for employees to take job-related training courses outside regular working hours? Support your opinion with specific reasons and examples.',
        'Bạn đồng ý hay không đồng ý rằng doanh nghiệp nên chi trả cho nhân viên tham gia các khóa đào tạo kỹ năng ngoài giờ làm việc? Hãy chứng minh bằng lý do và ví dụ.',
        'I strongly agree that companies should sponsor job-related training courses for their employees. First of all, investing in employee skills directly improves team performance and helps the organization stay competitive. For example, when a marketing team learns modern data analytics, they can design campaigns with higher returns and fewer wasted budgets. In addition, paying for professional development boosts loyalty and reduces costly staff turnover, because workers feel valued and see a clear career path. While training budgets require upfront spending, the long-term gains in efficiency and retention clearly outweigh the cost. Therefore, employer-sponsored learning is a smart investment for both sides.',
        '["sponsor","competitive","analytics","professional","loyalty","turnover","retention","investment"]',
        45,
        60,
        'Tránh lặp từ "company / worker" quá nhiều — thay thế linh hoạt bằng "organization / employer / staff / employees". Chú ý âm cuối ở "skills", "campaigns", "budgets", "gains".',
        CAST(NULL AS varchar(500)),
        'ADVANCED',
        8,
        true
    )
) AS seed(
    id, slug, task_type, title, title_vi, prompt_text, prompt_text_vi,
    sample_answer, key_vocabulary, prep_seconds, speak_seconds, tip_vi,
    image_url, difficulty, sort_order, published
)
WHERE NOT EXISTS (
    SELECT 1 FROM speaking.prompts p WHERE p.slug = seed.slug
);

CREATE SCHEMA IF NOT EXISTS workplace;

CREATE TABLE IF NOT EXISTS workplace.exam_explanations (
    id varchar(26) PRIMARY KEY,
    attempt_id varchar(26) NOT NULL,
    question_id varchar(26) NOT NULL,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    trap_analysis_vi text NOT NULL CHECK (length(trim(trap_analysis_vi)) > 0),
    correct_reason_vi text NOT NULL CHECK (length(trim(correct_reason_vi)) > 0),
    grammar_tip_vi text NOT NULL CHECK (length(trim(grammar_tip_vi)) > 0),
    memory_hook_vi text NOT NULL CHECK (length(trim(memory_hook_vi)) > 0),
    mode varchar(16) NOT NULL CHECK (mode IN ('ai', 'heuristic')),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    UNIQUE (attempt_id, question_id)
);

CREATE INDEX IF NOT EXISTS workplace_exam_explanations_user_idx
    ON workplace.exam_explanations(user_id, created_at DESC);

CREATE TABLE IF NOT EXISTS workplace.scenarios (
    id varchar(26) PRIMARY KEY,
    slug varchar(120) NOT NULL UNIQUE,
    industry varchar(24) NOT NULL CHECK (industry IN ('IT', 'FINANCE', 'MARKETING', 'LOGISTICS', 'INTERVIEW', 'MEETING')),
    difficulty varchar(8) NOT NULL CHECK (difficulty IN ('B1', 'B2', 'C1')),
    title varchar(200) NOT NULL CHECK (length(trim(title)) > 0),
    title_vi varchar(200) NOT NULL CHECK (length(trim(title_vi)) > 0),
    role_user varchar(120) NOT NULL CHECK (length(trim(role_user)) > 0),
    role_partner varchar(120) NOT NULL CHECK (length(trim(role_partner)) > 0),
    situation_vi text NOT NULL CHECK (length(trim(situation_vi)) > 0),
    opening_message_en text NOT NULL CHECK (length(trim(opening_message_en)) > 0),
    key_phrases_json text NOT NULL DEFAULT '[]',
    goal_vi text NOT NULL CHECK (length(trim(goal_vi)) > 0),
    active boolean NOT NULL DEFAULT true,
    created_at timestamp with time zone NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS workplace_scenarios_industry_idx
    ON workplace.scenarios(industry, difficulty, id);

CREATE TABLE IF NOT EXISTS workplace.sessions (
    id varchar(26) PRIMARY KEY,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    scenario_id varchar(26) NOT NULL REFERENCES workplace.scenarios(id),
    status varchar(16) NOT NULL CHECK (status IN ('ACTIVE', 'COMPLETED')),
    turn_count integer NOT NULL DEFAULT 0 CHECK (turn_count >= 0),
    avg_score integer NOT NULL DEFAULT 0 CHECK (avg_score BETWEEN 0 AND 100),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    updated_at timestamp with time zone NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS workplace_sessions_user_idx
    ON workplace.sessions(user_id, updated_at DESC, id DESC);

CREATE TABLE IF NOT EXISTS workplace.turns (
    id varchar(26) PRIMARY KEY,
    session_id varchar(26) NOT NULL REFERENCES workplace.sessions(id) ON DELETE CASCADE,
    turn_index integer NOT NULL CHECK (turn_index >= 0),
    speaker varchar(12) NOT NULL CHECK (speaker IN ('USER', 'PARTNER')),
    message_en text NOT NULL CHECK (length(trim(message_en)) > 0),
    clarity_score integer CHECK (clarity_score IS NULL OR clarity_score BETWEEN 0 AND 100),
    tone_score integer CHECK (tone_score IS NULL OR tone_score BETWEEN 0 AND 100),
    vocab_score integer CHECK (vocab_score IS NULL OR vocab_score BETWEEN 0 AND 100),
    overall_score integer CHECK (overall_score IS NULL OR overall_score BETWEEN 0 AND 100),
    feedback_vi text,
    better_version_en text,
    grading_mode varchar(16) CHECK (grading_mode IS NULL OR grading_mode IN ('ai', 'heuristic')),
    created_at timestamp with time zone NOT NULL DEFAULT now(),
    UNIQUE (session_id, turn_index)
);

CREATE INDEX IF NOT EXISTS workplace_turns_session_idx
    ON workplace.turns(session_id, turn_index ASC);

INSERT INTO workplace.scenarios (
    id, slug, industry, difficulty, title, title_vi,
    role_user, role_partner, situation_vi, opening_message_en,
    key_phrases_json, goal_vi, active
)
SELECT * FROM (
    VALUES
    (
        '01JWRK00000000000000000001',
        'it-production-outage-update',
        'IT',
        'B2',
        'Production Latency Spike & Rollback Briefing',
        'Báo cáo sự cố chậm hệ thống và phương án rollback',
        'Senior Backend Engineer',
        'VP of Engineering',
        'Sau đợt phát hành tối qua, API thanh toán tăng độ trễ gấp 4 lần và ảnh hưởng khoảng 15% yêu cầu. VP of Engineering nhắn hỏi gấp tình trạng hiện tại, nguyên nhân sơ bộ và mốc khôi phục.',
        'Hi, I just saw the alert on our checkout API latency spiking above two seconds. How many customers are affected right now, and should we roll back the latest release immediately?',
        '["root cause","rollback","mitigation","estimated recovery","impacted users","post-mortem"]',
        'Trình bày rõ phạm vi ảnh hưởng, đề xuất phương án rollback/giảm thiểu rủi ro, đưa mốc thời gian xử lý cụ thể và cam kết báo cáo post-mortem.',
        true
    ),
    (
        '01JWRK00000000000000000002',
        'finance-q3-budget-variance',
        'FINANCE',
        'C1',
        'Defending Q3 Budget Variance to the CFO',
        'Giải trình chênh lệch ngân sách Quý 3 với CFO',
        'FP&A Financial Analyst',
        'Chief Financial Officer (CFO)',
        'Chi phí vận hành Quý 3 vượt dự toán 12% do tăng hạ tầng cloud và chiến dịch thu hút khách hàng doanh nghiệp. CFO yêu cầu giải thích rõ khoản chi vượt và kế hoạch kiểm soát cho Quý 4.',
        'Thanks for sending over the Q3 variance report. Before the board meeting, can you walk me through why operating expenses came in 12% above forecast and how we plan to bring Q4 back on track?',
        '["variance","forecast","cost drivers","return on investment","reallocate","margin"]',
        'Giải thích rành mạch các nguyên nhân tăng chi phí gắn với ROI, tránh giọng phòng thủ và đưa kế hoạch tái phân bổ ngân sách Quý 4 có số liệu cụ thể.',
        true
    ),
    (
        '01JWRK00000000000000000003',
        'marketing-product-launch-pitch',
        'MARKETING',
        'B2',
        'B2B Product Launch Timeline & KPI Alignment',
        'Thống nhất tiến độ và KPI chiến dịch ra mắt sản phẩm B2B',
        'Growth Marketing Lead',
        'Regional Marketing Director',
        'Sản phẩm mới chuẩn bị ra mắt sau 3 tuần nhưng tài liệu case study từ nhóm sản phẩm bị chậm 5 ngày. Bạn cần thuyết phục Giám đốc khu vực giữ ngày ra mắt bằng chiến lược phân kỳ nội dung.',
        'We are three weeks away from the B2B launch, and I heard the customer case studies are delayed. Do we need to push back the launch date, or can we still hit our lead target on schedule?',
        '["phased rollout","qualified leads","conversion rate","messaging","contingency plan","deliverables"]',
        'Giữ vững tự tin, đề xuất phương án phân kỳ (phased rollout), bảo vệ mục tiêu lead và chốt mốc bàn giao rõ ràng.',
        true
    ),
    (
        '01JWRK00000000000000000004',
        'logistics-supplier-delay-negotiation',
        'LOGISTICS',
        'B1',
        'Negotiating Urgent Freight After Port Delay',
        'Đàm phán vận chuyển gấp với nhà cung cấp khi cảng bị trễ',
        'Supply Chain Coordinator',
        'Overseas Supplier Account Manager',
        'Lô linh kiện chính bị kẹt tàu 10 ngày, có nguy cơ làm chậm dây chuyền sản xuất tuần tới. Bạn cần đàm phán tách một phần hàng đi đường hàng không và chia sẻ chi phí phát sinh.',
        'Hello, we received the carrier notice that the vessel will be delayed by ten days due to port congestion. How would you like us to handle your purchase order for next week?',
        '["partial shipment","air freight","lead time","cost sharing","priority","confirm in writing"]',
        'Đề xuất tách lô gấp bằng đường hàng không để không đứt chuyền, thương lượng chia đôi phụ phí và yêu cầu xác nhận lịch giao bằng văn bản.',
        true
    ),
    (
        '01JWRK00000000000000000005',
        'interview-behavioral-project-conflict',
        'INTERVIEW',
        'B2',
        'Behavioral Interview: Resolving Cross-Team Conflict',
        'Phỏng vấn hành vi: Xử lý xung đột tiến độ giữa các phòng ban',
        'Job Candidate (Product Lead)',
        'Hiring Manager',
        'Trong vòng phỏng vấn cuối, Hiring Manager hỏi tình huống thực tế khi bạn và một nhóm khác bất đồng về ưu tiên công việc trước hạn chót quan trọng.',
        'Tell me about a time you disagreed with another team about project priorities under a tight deadline. How did you handle the conversation, and what was the outcome?',
        '["aligned on goals","trade-offs","data-driven","stakeholders","compromise","measurable result"]',
        'Trả lời mạch lạc theo khung STAR (Situation - Task - Action - Result), thể hiện thái độ hợp tác dựa trên dữ liệu và nêu kết quả đo lường được.',
        true
    ),
    (
        '01JWRK00000000000000000006',
        'meeting-scope-creep-pushback',
        'MEETING',
        'C1',
        'Diplomatic Pushback on Mid-Sprint Scope Creep',
        'Từ chối khéo yêu cầu phát sinh giữa sprint với khách hàng lớn',
        'Client Delivery Manager',
        'Enterprise Client Sponsor',
        'Khách hàng doanh nghiệp lớn muốn thêm tính năng xuất báo cáo tùy chỉnh ngay trong bản phát hành thứ Sáu này mà không đổi ngân sách hay hạn chót. Bạn cần từ chối khéo và đề xuất lộ trình thay thế.',
        'Our leadership team really wants the custom analytics export included in Friday''s release. It looks like a small addition from our side — can your team squeeze it in without moving the deadline?',
        '["appreciate the priority","quality assurance","trade-off","phase two","timeline impact","next steps"]',
        'Ghi nhận nhu cầu khách hàng một cách chuyên nghiệp, giải thích rủi ro chất lượng nếu nhồi việc, và đưa ra 2 lựa chọn (giữ hạn chót + đưa vào Phase 2 hoặc lùi lịch).',
        true
    )
) AS seed(
    id, slug, industry, difficulty, title, title_vi,
    role_user, role_partner, situation_vi, opening_message_en,
    key_phrases_json, goal_vi, active
)
WHERE NOT EXISTS (
    SELECT 1 FROM workplace.scenarios s WHERE s.slug = seed.slug
);

ALTER TABLE support.messages ADD COLUMN IF NOT EXISTS admin_read_at timestamp with time zone;
ALTER TABLE support.messages ADD COLUMN IF NOT EXISTS learner_read_at timestamp with time zone;
CREATE TABLE IF NOT EXISTS support.email_outbox (message_id varchar(26) PRIMARY KEY REFERENCES support.messages(id) ON DELETE CASCADE, attempts integer NOT NULL DEFAULT 0, next_attempt_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP, sent_at timestamp with time zone);

CREATE TABLE IF NOT EXISTS billing.order_policy (
 order_id varchar(26) PRIMARY KEY REFERENCES billing.orders(id) ON DELETE CASCADE,
 version integer NOT NULL, plan_code varchar(32) NOT NULL,
 duration_days integer NOT NULL, tier varchar(16) NOT NULL, daily_limit integer NOT NULL
);
CREATE TABLE IF NOT EXISTS billing.ai_usage (
 id varchar(36) PRIMARY KEY, user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 feature varchar(24) NOT NULL, bucket varchar(12) NOT NULL,
 request_hash varchar(64) NOT NULL, state varchar(12) NOT NULL,
 started_at timestamp with time zone NOT NULL, expires_at timestamp with time zone NOT NULL,
 period_key varchar(64) NOT NULL, over_preview boolean NOT NULL,
 CHECK (state IN ('HELD','USED','RELEASED'))
);
CREATE INDEX IF NOT EXISTS ai_usage_user_time ON billing.ai_usage(user_id,bucket,started_at);
CREATE INDEX IF NOT EXISTS ai_usage_request ON billing.ai_usage(user_id,request_hash,started_at);
CREATE TABLE IF NOT EXISTS billing.content_access (
 kind varchar(20) NOT NULL, content_id varchar(26) NOT NULL, slug varchar(350) NOT NULL,
 locked boolean NOT NULL, free_alternative varchar(350), PRIMARY KEY(kind,content_id)
);
CREATE INDEX IF NOT EXISTS content_access_slug ON billing.content_access(kind,slug);
CREATE TABLE IF NOT EXISTS billing.learning_sessions (
 user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 kind varchar(20) NOT NULL, content_id varchar(26) NOT NULL, until_at timestamp with time zone NOT NULL,
 PRIMARY KEY(user_id,kind,content_id)
);
CREATE TABLE IF NOT EXISTS billing.ai_receipts (
 user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 feature varchar(24) NOT NULL, request_id varchar(64) NOT NULL, request_hash varchar(64) NOT NULL,
 result_id varchar(26) NOT NULL, PRIMARY KEY(user_id,feature,request_id)
);
ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS plan_type varchar(16) NOT NULL DEFAULT 'SUBSCRIPTION';
ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS credit_amount integer NOT NULL DEFAULT 0;
ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS seat_count integer NOT NULL DEFAULT 1;
ALTER TABLE billing.plans ADD COLUMN IF NOT EXISTS gift_pass_count integer NOT NULL DEFAULT 0;
ALTER TABLE billing.orders ADD COLUMN IF NOT EXISTS discount_vnd integer NOT NULL DEFAULT 0;
ALTER TABLE billing.orders ADD COLUMN IF NOT EXISTS credit_from_order_id varchar(26);
ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS verdict varchar(24);
ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS feedback text;
ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS points integer NOT NULL DEFAULT 1;
ALTER TABLE billing.ai_usage ADD COLUMN IF NOT EXISTS wallet_id varchar(26);
CREATE TABLE IF NOT EXISTS billing.ai_credit_wallets (
 id varchar(26) PRIMARY KEY, user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 order_id varchar(26) UNIQUE, source varchar(24) NOT NULL DEFAULT 'TOPUP',
 initial_points integer NOT NULL CHECK (initial_points > 0),
 remaining_points integer NOT NULL CHECK (remaining_points >= 0),
 expires_at timestamp with time zone NOT NULL,
 created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS ai_credit_wallets_user_exp ON billing.ai_credit_wallets(user_id,expires_at);
CREATE TABLE IF NOT EXISTS billing.daily_pass_redemptions (
 id varchar(26) PRIMARY KEY, user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 pass_day date NOT NULL, kind varchar(20) NOT NULL, content_id varchar(26) NOT NULL,
 unlocked_until timestamp with time zone NOT NULL,
 created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS daily_pass_user_day ON billing.daily_pass_redemptions(user_id,pass_day);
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
 status varchar(16) NOT NULL CHECK (status IN ('PENDING','QUALIFIED')),
 referrer_reward_days integer NOT NULL DEFAULT 7,
 referee_reward_days integer NOT NULL DEFAULT 3,
 qualified_at timestamp with time zone,
 created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP,
 CHECK (referrer_user_id <> referee_user_id)
);
CREATE INDEX IF NOT EXISTS referrals_referrer_idx ON billing.referrals(referrer_user_id,created_at DESC);
CREATE TABLE IF NOT EXISTS billing.gift_passes (
 id varchar(26) PRIMARY KEY,
 code varchar(24) NOT NULL UNIQUE,
 owner_user_id varchar(26) NOT NULL REFERENCES auth.users(id) ON DELETE CASCADE,
 source_order_id varchar(26),
 pass_type varchar(24) NOT NULL CHECK (pass_type IN ('FRIEND_GIFT_7D','SQUAD_SEAT')),
 duration_days integer NOT NULL CHECK (duration_days > 0),
 status varchar(16) NOT NULL CHECK (status IN ('AVAILABLE','REDEEMED','REVOKED')),
 redeemed_by_user_id varchar(26) REFERENCES auth.users(id),
 redeemed_at timestamp with time zone,
 expires_at timestamp with time zone NOT NULL,
 created_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS gift_passes_owner_idx ON billing.gift_passes(owner_user_id,created_at DESC);
CREATE INDEX IF NOT EXISTS gift_passes_redeemed_by_idx ON billing.gift_passes(redeemed_by_user_id);
CREATE INDEX IF NOT EXISTS orders_paid_at_idx ON billing.orders(paid_at);
CREATE INDEX IF NOT EXISTS orders_credit_from_order_idx ON billing.orders(credit_from_order_id);
CREATE INDEX IF NOT EXISTS ai_usage_held_expires_idx ON billing.ai_usage(state,expires_at);
CREATE SEQUENCE IF NOT EXISTS billing.order_code_seq START WITH 1000000000000 INCREMENT BY 1;
CREATE TABLE IF NOT EXISTS billing.webhook_events (
 id varchar(26) PRIMARY KEY,
 provider varchar(24) NOT NULL,
 order_code varchar(64),
 status varchar(32) NOT NULL,
 payload_json text NOT NULL,
 error_note text,
 received_at timestamp with time zone NOT NULL DEFAULT CURRENT_TIMESTAMP
);
CREATE INDEX IF NOT EXISTS webhook_events_order_code_idx ON billing.webhook_events(order_code,received_at DESC);
CREATE INDEX IF NOT EXISTS webhook_events_status_received_idx ON billing.webhook_events(status,received_at DESC);
CREATE TABLE IF NOT EXISTS billing.ai_usage_wallet_debits (
 usage_id varchar(36) NOT NULL REFERENCES billing.ai_usage(id) ON DELETE CASCADE,
 wallet_id varchar(26) NOT NULL REFERENCES billing.ai_credit_wallets(id) ON DELETE CASCADE,
 points integer NOT NULL CHECK (points > 0),
 PRIMARY KEY (usage_id,wallet_id)
);
