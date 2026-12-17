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

-- Freeze the catalog at rollout. Explicitly curate later imports before enabling the gate.
WITH content AS (
 SELECT 'grammar' AS kind,l.id::text AS id,b.slug||'/'||l.slug AS slug,b.slug AS category,
     b.premium AND row_number() over(partition by b.id order by l.available desc,l.position,l.id)>2 AS locked
 FROM grammar.books b JOIN grammar.lessons l ON l.book_id=b.id
 UNION ALL
 SELECT 'vocabulary',u.id,b.slug||'/'||u.slug,b.slug,
     b.premium AND row_number() over(partition by b.id order by u.sort_order,u.id)>2
 FROM vocabulary.books b JOIN vocabulary.units u ON u.book_id=b.id
 UNION ALL
 SELECT 'video',id,slug,level,row_number() over(partition by level order by slug)>
     CASE WHEN level in ('A1','A2') THEN 3 ELSE 1 END FROM listening.videos WHERE catalog_active
 UNION ALL
 SELECT 'writing',id,slug,content->>'taskType',row_number() over(partition by content->>'taskType' order by slug)>
     CASE content->>'taskType' WHEN 'EMAIL_REPLY' THEN 5 WHEN 'OPINION' THEN 3 ELSE 1 END
 FROM writing.prompts WHERE published AND archived_at IS NULL
 UNION ALL
 SELECT 'speaking',id,slug,task_type,row_number() over(partition by task_type order by sort_order,slug)>1
 FROM speaking.prompts WHERE published
 UNION ALL
 SELECT 'workplace',id,slug,'all',slug NOT IN ('interview-behavioral-project-conflict','meeting-scope-creep-pushback')
 FROM workplace.scenarios WHERE active
 UNION ALL
 SELECT 'exam',id,slug,'full',slug NOT IN ('toeic-lr-collection-1-test-1','toeic-lr-collection-1-test-2','toeic-lr-collection-1-test-3')
 FROM exam.tests WHERE test_type='FULL_TEST' AND published AND archived_at IS NULL
)
INSERT INTO billing.content_access(kind,content_id,slug,locked,free_alternative)
SELECT kind,id,slug,locked,CASE WHEN locked THEN min(slug) FILTER (WHERE NOT locked)
 OVER (PARTITION BY kind,category) END FROM content;
