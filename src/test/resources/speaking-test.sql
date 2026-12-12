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
