-- Supplement the two introductory lessons without touching existing source rows or first_example_id.
WITH pairs(lesson,position,en1,vi1,en2,vi2) AS (VALUES
('a1-to-be',1,'She is ready for work.','Cô ấy đã sẵn sàng đi làm.','We are on time.','Chúng tôi đến đúng giờ.'),
('a1-to-be',2,'The printers are upstairs.','Các máy in ở tầng trên.','The invoice is on my desk.','Hóa đơn ở trên bàn tôi.'),
('a1-to-be',3,'The keys are in the drawer.','Chìa khóa ở trong ngăn kéo.','My sister is a chef.','Chị tôi là đầu bếp.'),
('a1-to-be',4,'They''re my colleagues.','Họ là đồng nghiệp của tôi.','She''s our new director.','Cô ấy là giám đốc mới của chúng tôi.'),
('a1-to-be',5,'We are not late.','Chúng tôi không đến muộn.','The shop is not open today.','Hôm nay cửa hàng không mở cửa.'),
('a1-to-be',6,'These seats are not available.','Những chỗ này không còn trống.','My keys are not in the car.','Chìa khóa của tôi không ở trong xe.'),
('a1-to-be',7,'The orders aren''t ready.','Các đơn hàng chưa sẵn sàng.','The lift isn''t operational.','Thang máy không hoạt động.'),
('a1-to-be',8,'He''s not at reception.','Anh ấy không ở quầy lễ tân.','They''re not on duty.','Họ không trong ca trực.'),
('a1-to-be-questions',1,'Are we early?','Chúng ta đến sớm à?','Is she your supervisor?','Cô ấy là người giám sát của bạn à?'),
('a1-to-be-questions',2,'Is the desk free? - Yes, it is.','Bàn này còn trống không? – Có.','Are they here? - Yes, they are.','Họ ở đây à? – Đúng vậy.'),
('a1-to-be-questions',3,'Is he in? - No, he isn''t.','Anh ấy có ở đây không? – Không.','Are the rooms ready? - No, they aren''t.','Các phòng đã sẵn sàng chưa? – Chưa.'),
('a1-to-be-questions',4,'Are the doors locked?','Các cửa đã khóa chưa?','Is Anna in the office?','Anna có ở văn phòng không?')
)
INSERT INTO grammar.examples(id,pattern_id,source_id,position,example_en,example_vi)
SELECT '01M9B05500000000000000'||lpad((case when l.slug='a1-to-be' then 0 else 100 end+p.position*2+n)::text,4,'0'),
p.id,'boss-original-'||n,n,case when n=2 then en1 else en2 end,case when n=2 then vi1 else vi2 end
FROM pairs x JOIN grammar.lessons l ON l.slug=x.lesson JOIN grammar.books b ON b.id=l.book_id AND b.slug='a1'
JOIN grammar.patterns p ON p.lesson_id=l.id AND p.position=x.position CROSS JOIN generate_series(2,3) n
WHERE NOT EXISTS(SELECT 1 FROM grammar.examples e WHERE e.pattern_id=p.id AND e.position=n);
