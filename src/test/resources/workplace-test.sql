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
