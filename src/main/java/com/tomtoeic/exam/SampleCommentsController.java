package com.tomtoeic.exam;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/exams")
public class SampleCommentsController {
    private final JdbcClient db;
    private final com.tomtoeic.common.DecisionClient decisions;
    private final com.tomtoeic.grammar.GrammarAiBudget moderation = new com.tomtoeic.grammar.GrammarAiBudget();

    public SampleCommentsController(JdbcClient db,com.tomtoeic.common.DecisionClient decisions) {
        this.db=db;
        this.decisions=decisions;
    }

    private void moderate(String author,String body) {
        if (!decisions.available() || !moderation.enter("comment:"+author,false)) return;
        try {
            var p=decisions.probability("COMMENT",java.util.Map.of("comment",body),"abuse",
                "Is this clearly spam, unsolicited advertising, or targeted harassment? Allow criticism, exam discussion and quoted language examples.");
            if (p.isPresent() && p.getAsDouble()>=0.98)
                throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY,"Hãy kiểm tra nội dung bình luận.");
        } finally { moderation.exit(); }
    }

    public record Draft(UUID requestId, Long parentId, String body, Long replyToId) {}
    public record Comment(long id, Long parentId, String name, String body, OffsetDateTime createdAt, long replies, Long replyToId, String replyToName) {}
    public record Page(List<Comment> items, boolean more) {}

    private static final String SELECT = """
        SELECT c.id, c.parent_id, u.display_name AS name, c.body, c.created_at,
               (SELECT COUNT(*) FROM exam.sample_comments r WHERE r.paper=c.paper AND (r.reply_to_id=c.id OR (r.parent_id=c.id AND r.reply_to_id IS NULL))) AS replies,
               c.reply_to_id, target_author.display_name AS reply_to_name
        FROM exam.sample_comments c JOIN auth.users u ON u.id=c.user_id
        LEFT JOIN exam.sample_comments target ON target.id=c.reply_to_id
        LEFT JOIN auth.users target_author ON target_author.id=target.user_id
        WHERE c.paper=:paper
        """;

    // Stable IDs keep a discussion attached to its test when the slug changes.
    private String discussionKey(String slug) {
        return "exam:" + db.sql("SELECT id FROM exam.tests WHERE slug=:slug AND published=true AND archived_at IS NULL")
            .param("slug", slug).query(String.class).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
    }

    @GetMapping("/{slug}/comments")
    public Page listExam(@PathVariable String slug, @RequestParam(required=false) Long parentId,
                         @RequestParam(defaultValue="9223372036854775807") long before,
                         @RequestParam(defaultValue="0") long after) {
        return listFor(discussionKey(slug), parentId, before, after);
    }

    @PostMapping("/{slug}/comments")
    public Comment postExam(@PathVariable String slug, @AuthenticationPrincipal Jwt user, @RequestBody Draft draft) {
        return postFor(discussionKey(slug), user, draft);
    }

    private void checkPaper(int paper) {
        if (paper < 1 || paper > 10) throw new ResponseStatusException(HttpStatus.NOT_FOUND);
    }

    @GetMapping("/sample/{paper}/comments")
    public Page list(@PathVariable int paper, @RequestParam(required=false) Long parentId,
                     @RequestParam(defaultValue="9223372036854775807") long before,
                     @RequestParam(defaultValue="0") long after) {
        checkPaper(paper);
        return listFor(String.valueOf(paper), parentId, before, after);
    }

    private Page listFor(String paper, Long parentId, long before, long after) {
        String thread = parentId == null
            ? " AND c.parent_id IS NULL AND c.id<:cursor ORDER BY c.id DESC LIMIT 21"
            : " AND (c.reply_to_id=:parent OR (c.parent_id=:parent AND c.reply_to_id IS NULL)) AND c.id>:cursor ORDER BY c.id ASC LIMIT 21";
        var query = db.sql(SELECT + thread)
            .param("paper", paper).param("cursor", parentId == null ? before : after);
        if (parentId != null) query = query.param("parent", parentId);
        var rows = query.query(Comment.class).list();
        return new Page(rows.stream().limit(20).toList(), rows.size() > 20);
    }

    @PostMapping("/sample/{paper}/comments")
    public Comment post(@PathVariable int paper, @AuthenticationPrincipal Jwt user, @RequestBody Draft draft) {
        checkPaper(paper);
        return postFor(String.valueOf(paper), user, draft);
    }

    private Comment postFor(String paper, Jwt user, Draft draft) {
        String body = draft.body() == null ? "" : draft.body().strip();
        if (draft.requestId() == null || body.isBlank() || body.length() > 2000)
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        Long parent = draft.parentId();
        if (parent != null && db.sql("SELECT COUNT(*) FROM exam.sample_comments WHERE paper=:paper AND id=:parent AND parent_id IS NULL")
                .param("paper", paper).param("parent", parent).query(Long.class).single() == 0)
            throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        Long target = draft.replyToId();
        if (target != null) {
            if (parent == null || db.sql("SELECT COUNT(*) FROM exam.sample_comments WHERE paper=:paper AND id=:target AND parent_id=:parent")
                    .param("paper", paper).param("target", target).param("parent", parent).query(Long.class).single() == 0)
                throw new ResponseStatusException(HttpStatus.NOT_FOUND);
        }
        String token = draft.requestId().toString();
        if (decisions.available() && db.sql("SELECT COUNT(*) FROM exam.sample_comments WHERE user_id=:u AND request_id=:r")
                .param("u",user.getSubject()).param("r",token).query(Long.class).single()==0)
            moderate(user.getSubject(),body);
        try {
            db.sql("INSERT INTO exam.sample_comments(paper,parent_id,user_id,request_id,body,reply_to_id) VALUES(:paper,:parent,:user,:token,:body,:target)")
              .param("paper", paper).param("parent", parent, java.sql.Types.BIGINT)
              .param("user", user.getSubject()).param("token", token).param("body", body).param("target", target, java.sql.Types.BIGINT).update();
        } catch (DuplicateKeyException retry) {
            // Resolve a retried submission using the original author and request ID.
        }
        return db.sql(SELECT + " AND c.user_id=:user AND c.request_id=:token")
            .param("paper", paper).param("user", user.getSubject()).param("token", token)
            .query(Comment.class).optional().filter(c -> c.body().equals(body) && java.util.Objects.equals(c.parentId(), parent)
                && java.util.Objects.equals(c.replyToId(), target))
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT));
    }
}
