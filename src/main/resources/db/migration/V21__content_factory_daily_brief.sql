CREATE SCHEMA brief;

CREATE TABLE brief.articles (
    id vocabulary.ulid PRIMARY KEY,
    slug varchar(140) NOT NULL UNIQUE CHECK (slug ~ '^[a-z0-9]+(?:-[a-z0-9]+)*$'),
    publish_date date NOT NULL,
    category varchar(20) NOT NULL CHECK (category IN ('BUSINESS', 'TECH', 'FINANCE', 'WORKPLACE')),
    level varchar(8) NOT NULL CHECK (level IN ('A2', 'B1', 'B2')),
    title varchar(220) NOT NULL CHECK (length(btrim(title)) > 0),
    summary_vi text NOT NULL CHECK (length(btrim(summary_vi)) > 0),
    body_en text NOT NULL CHECK (length(btrim(body_en)) > 0),
    vocab_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    questions_json jsonb NOT NULL DEFAULT '[]'::jsonb,
    translation_prompt_en text NOT NULL CHECK (length(btrim(translation_prompt_en)) > 0),
    translation_sample_vi text NOT NULL CHECK (length(btrim(translation_sample_vi)) > 0),
    status varchar(16) NOT NULL CHECK (status IN ('DRAFT', 'PUBLISHED', 'ARCHIVED')),
    source_type varchar(16) NOT NULL CHECK (source_type IN ('MANUAL', 'AI_FACTORY')),
    created_by varchar(26) REFERENCES auth.users(id),
    created_at timestamptz NOT NULL DEFAULT now(),
    updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX brief_articles_pub_idx ON brief.articles(status, publish_date DESC, created_at DESC);
CREATE INDEX brief_articles_cat_lvl_idx ON brief.articles(category, level, publish_date DESC) WHERE status = 'PUBLISHED';

CREATE TABLE brief.article_completions (
    id vocabulary.ulid PRIMARY KEY,
    article_id vocabulary.ulid NOT NULL REFERENCES brief.articles(id) ON DELETE CASCADE,
    user_id varchar(26) NOT NULL REFERENCES auth.users(id),
    correct_count smallint NOT NULL CHECK (correct_count >= 0),
    total_questions smallint NOT NULL CHECK (total_questions >= 1),
    completed_at timestamptz NOT NULL DEFAULT now(),
    UNIQUE (article_id, user_id),
    CHECK (correct_count <= total_questions)
);
CREATE INDEX brief_completions_user_idx ON brief.article_completions(user_id, completed_at DESC);

INSERT INTO brief.articles (
    id, slug, publish_date, category, level, title, summary_vi, body_en,
    vocab_json, questions_json, translation_prompt_en, translation_sample_vi,
    status, source_type, created_by
) VALUES
(
    '01JBRF00000000000000000001',
    'asean-warehouses-accelerate-automated-sorting',
    DATE '2026-12-09',
    'BUSINESS',
    'B2',
    'Southeast Asian Warehouses Accelerate Automated Sorting Ahead of Peak Season',
    'Các trung tâm kho vận tại Đông Nam Á đang đẩy nhanh triển khai hệ thống phân loại tự động để giảm tồn đọng đơn hàng cuối năm và giữ ổn định chi phí vận chuyển.',
    'Regional logistics operators across Vietnam, Thailand, and Malaysia are expanding automated parcel sorting lines before the year-end retail surge. According to a quarterly operations report released by Pacific Freight Group, mid-sized distribution hubs that installed barcode-guided conveyors cut average dispatch times by 31 percent during the third quarter. Rather than replacing full-time warehouse staff, managers have reallocated experienced technicians to exception handling, inventory audits, and preventive equipment maintenance. Executives noted that tighter delivery commitments from cross-border e-commerce platforms leave little margin for manual bottlenecks. Although initial capital expenditure remains a concern for smaller carriers, leasing models offered by robotics vendors have shortened the payback period to under eighteen months.',
    '[
      {"term":"dispatch","pos":"n/v","meaningVi":"điều phối, xuất kho giao hàng","exampleEn":"Automated conveyors cut average dispatch times by 31 percent."},
      {"term":"reallocate","pos":"v","meaningVi":"phân bổ lại (nhân sự/nguồn lực)","exampleEn":"Managers reallocated technicians to preventive equipment maintenance."},
      {"term":"bottleneck","pos":"n","meaningVi":"điểm nghẽn trong quy trình","exampleEn":"Tighter delivery commitments leave little margin for manual bottlenecks."},
      {"term":"capital expenditure","pos":"n","meaningVi":"chi phí đầu tư tài sản cố định","exampleEn":"Initial capital expenditure remains a concern for smaller carriers."},
      {"term":"payback period","pos":"n","meaningVi":"thời gian hoàn vốn","exampleEn":"Leasing models shortened the payback period to under eighteen months."}
    ]'::jsonb,
    '[
      {
        "index": 0,
        "question": "What is the main purpose of the article?",
        "options": [
          {"key":"A","text":"To announce a merger between two e-commerce platforms"},
          {"key":"B","text":"To explain how regional logistics hubs are adopting automated sorting"},
          {"key":"C","text":"To warn consumers about rising holiday shipping fees"},
          {"key":"D","text":"To recruit technicians for a new Malaysian robotics factory"}
        ],
        "correctKey": "B",
        "explanationVi": "Toàn bài tập trung vào việc các trung tâm kho vận Đông Nam Á mở rộng dây chuyền phân loại tự động và tác động của nó lên tốc độ giao hàng, nhân sự và chi phí."
      },
      {
        "index": 1,
        "question": "How have warehouse managers handled existing full-time staff after installing conveyors?",
        "options": [
          {"key":"A","text":"They moved experienced staff to specialized tasks such as maintenance and audits."},
          {"key":"B","text":"They reduced full-time shifts by 31 percent in the third quarter."},
          {"key":"C","text":"They transferred warehouse workers to customer support teams."},
          {"key":"D","text":"They hired external contractors to handle all barcode scanning."}
        ],
        "correctKey": "A",
        "explanationVi": "Bài nêu rõ: \"Rather than replacing full-time warehouse staff, managers have reallocated experienced technicians to exception handling, inventory audits, and preventive equipment maintenance.\""
      },
      {
        "index": 2,
        "question": "What has made automation more affordable for smaller logistics carriers?",
        "options": [
          {"key":"A","text":"Government tax rebates on cross-border parcels"},
          {"key":"B","text":"Lower electricity prices during the third quarter"},
          {"key":"C","text":"Equipment leasing models offered by robotics vendors"},
          {"key":"D","text":"Shared warehouses operated by Pacific Freight Group"}
        ],
        "correctKey": "C",
        "explanationVi": "Câu cuối ghi: \"leasing models offered by robotics vendors have shortened the payback period to under eighteen months.\""
      }
    ]'::jsonb,
    'Rather than replacing full-time warehouse staff, managers have reallocated experienced technicians to exception handling and preventive maintenance.',
    'Thay vì thay thế nhân viên kho toàn thời gian, các quản lý đã phân bổ lại kỹ thuật viên giàu kinh nghiệm sang xử lý ngoại lệ và bảo trì phòng ngừa.',
    'PUBLISHED',
    'MANUAL',
    NULL
),
(
    '01JBRF00000000000000000002',
    'hybrid-meeting-etiquette-cuts-calendar-fatigue',
    DATE '2026-12-08',
    'WORKPLACE',
    'B1',
    'Companies Introduce Strict Hybrid Meeting Guidelines to Reduce Calendar Fatigue',
    'Nhiều doanh nghiệp áp dụng quy tắc họp kết hợp rõ ràng như gửi trước chương trình họp và giới hạn thời lượng 25 phút để giảm quá tải lịch họp.',
    'A growing number of corporate offices in Ho Chi Minh City and Singapore are revising internal communication policies after employee surveys highlighted severe calendar fatigue. Starting next month, Harborline Solutions will require every recurring meeting to include a written agenda at least four hours in advance; invitations without clear action items may be declined automatically. Standard sync sessions will also be shortened from thirty minutes to twenty-five minutes so employees have a brief buffer between video calls. Team leads report that recording short asynchronous updates for routine status checks has freed up nearly four hours of focused project work per employee each week. Human resources directors emphasize that the policy is designed to improve decision quality rather than limit collaboration across departments.',
    '[
      {"term":"agenda","pos":"n","meaningVi":"chương trình họp, danh mục nội dung họp","exampleEn":"Every recurring meeting must include a written agenda four hours in advance."},
      {"term":"recurring","pos":"adj","meaningVi":"định kỳ, lặp lại","exampleEn":"Harborline reviewed all recurring weekly team meetings."},
      {"term":"buffer","pos":"n","meaningVi":"khoảng đệm (thời gian chuyển tiếp)","exampleEn":"Shorter sessions give employees a five-minute buffer between calls."},
      {"term":"asynchronous","pos":"adj","meaningVi":"không đồng bộ (không cần trực tuyến cùng lúc)","exampleEn":"Asynchronous updates replaced routine status check meetings."},
      {"term":"action item","pos":"n","meaningVi":"đầu việc cần thực hiện sau cuộc họp","exampleEn":"Invitations without clear action items may be declined."}
    ]'::jsonb,
    '[
      {
        "index": 0,
        "question": "Under Harborline Solutions'' new policy, when may an employee decline a recurring meeting?",
        "options": [
          {"key":"A","text":"When the meeting lasts longer than twenty-five minutes"},
          {"key":"B","text":"When the invitation lacks clear action items"},
          {"key":"C","text":"When fewer than four departments are invited"},
          {"key":"D","text":"When the team lead is working remotely"}
        ],
        "correctKey": "B",
        "explanationVi": "Đoạn văn nêu rõ: \"invitations without clear action items may be declined automatically.\""
      },
      {
        "index": 1,
        "question": "Why are standard sync sessions being shortened to twenty-five minutes?",
        "options": [
          {"key":"A","text":"To save on video conferencing software costs"},
          {"key":"B","text":"To allow a short break between consecutive video calls"},
          {"key":"C","text":"To require teams to submit written reports instead"},
          {"key":"D","text":"To match the schedule of international clients"}
        ],
        "correctKey": "B",
        "explanationVi": "Mục đích là \"so employees have a brief buffer between video calls\" (có khoảng nghỉ đệm giữa các cuộc gọi)."
      },
      {
        "index": 2,
        "question": "What benefit did team leads observe from using asynchronous status updates?",
        "options": [
          {"key":"A","text":"Staff gained almost four extra hours per week for focused work."},
          {"key":"B","text":"Cross-department hiring speed increased significantly."},
          {"key":"C","text":"Employee survey participation doubled in one month."},
          {"key":"D","text":"Office attendance rose on Mondays and Fridays."}
        ],
        "correctKey": "A",
        "explanationVi": "Bài viết ghi: \"freed up nearly four hours of focused project work per employee each week.\""
      }
    ]'::jsonb,
    'Every recurring meeting must include a written agenda at least four hours in advance so participants can prepare decisions efficiently.',
    'Mọi cuộc họp định kỳ phải kèm theo chương trình họp bằng văn bản trước ít nhất bốn giờ để người tham dự có thể chuẩn bị quyết định hiệu quả.',
    'PUBLISHED',
    'MANUAL',
    NULL
),
(
    '01JBRF00000000000000000003',
    'midsize-firms-adopt-instant-qr-invoicing',
    DATE '2026-12-07',
    'FINANCE',
    'A2',
    'Midsize Suppliers Switch to Instant QR Invoicing to Speed Up Cash Flow',
    'Các nhà cung cấp quy mô vừa chuyển sang hóa đơn tích hợp mã QR tức thì giúp rút ngắn thời gian đối soát công nợ và cải thiện dòng tiền.',
    'More than four hundred wholesale suppliers in southern Vietnam have upgraded their billing systems to print dynamic QR payment codes directly on digital invoices. Previously, accounting clerks spent two days each week manually matching bank transfer descriptions with open customer accounts. With instant QR reconciliation, each payment automatically carries a unique invoice reference, allowing funds to be confirmed within minutes. Several food and packaging distributors stated that faster cash collection helped them negotiate early-payment discounts with raw material vendors. Finance advisors expect small retailers to adopt similar tools over the next year as banks waive setup fees for merchant accounts.',
    '[
      {"term":"invoice","pos":"n","meaningVi":"hóa đơn thanh toán","exampleEn":"Suppliers now print dynamic QR codes directly on digital invoices."},
      {"term":"reconciliation","pos":"n","meaningVi":"đối soát kế toán","exampleEn":"Instant QR reconciliation confirms incoming funds within minutes."},
      {"term":"cash flow","pos":"n","meaningVi":"dòng tiền","exampleEn":"Faster invoice settlement strengthens monthly cash flow."},
      {"term":"waive","pos":"v","meaningVi":"miễn (phí, điều kiện)","exampleEn":"Banks waive setup fees for newly registered merchant accounts."},
      {"term":"wholesale","pos":"adj/n","meaningVi":"bán buôn, bán sỉ","exampleEn":"Over four hundred wholesale suppliers upgraded their billing tools."}
    ]'::jsonb,
    '[
      {
        "index": 0,
        "question": "What problem did accounting clerks previously face?",
        "options": [
          {"key":"A","text":"They could not print paper receipts for retail shoppers."},
          {"key":"B","text":"They spent two days a week manually matching bank transfers to accounts."},
          {"key":"C","text":"They had to pay high fees for international wire transfers."},
          {"key":"D","text":"They lacked software to track raw material inventory."}
        ],
        "correctKey": "B",
        "explanationVi": "Câu 2 nêu rõ: \"accounting clerks spent two days each week manually matching bank transfer descriptions with open customer accounts.\""
      },
      {
        "index": 1,
        "question": "How did faster cash collection benefit food and packaging distributors?",
        "options": [
          {"key":"A","text":"It allowed them to open branches in Singapore."},
          {"key":"B","text":"It helped them negotiate early-payment discounts with vendors."},
          {"key":"C","text":"It eliminated the need for digital invoices."},
          {"key":"D","text":"It doubled the number of wholesale customers in one week."}
        ],
        "correctKey": "B",
        "explanationVi": "Bài nêu: \"faster cash collection helped them negotiate early-payment discounts with raw material vendors.\""
      },
      {
        "index": 2,
        "question": "Why do finance advisors expect small retailers to adopt QR invoicing next year?",
        "options": [
          {"key":"A","text":"Banks are waiving setup fees for merchant accounts."},
          {"key":"B","text":"Paper invoices will be banned nationwide."},
          {"key":"C","text":"Wholesale suppliers require cash-on-delivery payments."},
          {"key":"D","text":"Accounting clerks are transitioning to sales roles."}
        ],
        "correctKey": "A",
        "explanationVi": "Câu cuối ghi: \"as banks waive setup fees for merchant accounts.\""
      }
    ]'::jsonb,
    'With instant QR reconciliation, each payment automatically carries a unique invoice reference so funds can be confirmed within minutes.',
    'Nhờ đối soát QR tức thì, mỗi giao dịch thanh toán tự động đính kèm mã tham chiếu hóa đơn riêng giúp xác nhận tiền về chỉ trong vài phút.',
    'PUBLISHED',
    'MANUAL',
    NULL
);
