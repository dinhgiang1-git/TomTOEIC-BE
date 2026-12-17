package com.tomtoeic.writing;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.analytics.LearningEventModels.*;
import com.tomtoeic.analytics.LearningEventService;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.grammar.GrammarAiBudget;
import com.tomtoeic.leaderboard.LeaderboardModels;
import com.tomtoeic.leaderboard.LearningRewards;
import com.tomtoeic.vocabulary.VocabularyReviewQueue;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import static com.tomtoeic.assessment.AssessmentJson.*;

@Service
public class WritingService {
    private static final String ATTEMPT_WITH_JOB_SELECT = """
        SELECT a.id, a.prompt_id, a.prompt_snapshot, a.status, a.revision, a.text,
               a.last_save_request, a.last_save_hash, a.submit_hash, a.submit_receipt,
               a.started_at, a.expires_at,
               j.id AS job_id, j.status AS job_status, j.locale AS job_locale,
               j.overall_score AS job_overall_score, j.cefr_level AS job_cefr_level,
               j.grading_mode AS job_grading_mode, j.result_json AS job_result_json,
               j.completed_at AS job_completed_at, j.created_at AS job_created_at
        FROM writing.attempts a
        LEFT JOIN writing.jobs j ON j.attempt_id = a.id AND j.user_id = a.user_id
        """;

    private final JdbcClient db;
    private final AssessmentJson json;
    private final WritingPromptStore prompts;
    private final VocabularyReviewQueue users;
    private final WritingAiGrader grader;
    private final GrammarAiBudget aiBudget;
    private final LearningRewards rewards;
    private final LearningEventService events;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final boolean postgres;

    public WritingService(
        JdbcClient db,
        AssessmentJson json,
        WritingPromptStore prompts,
        VocabularyReviewQueue users,
        WritingAiGrader grader,
        GrammarAiBudget aiBudget,
        LearningRewards rewards,
        LearningEventService events,
        @Qualifier("learningClock") Clock clock,
        TransactionTemplate tx,
        DatabaseDialect dialect
    ) {
        this.db = db;
        this.json = json;
        this.prompts = prompts;
        this.users = users;
        this.grader = grader;
        this.aiBudget = aiBudget;
        this.rewards = rewards;
        this.events = events;
        this.clock = clock;
        this.tx = tx;
        this.postgres = dialect.postgres();
    }

    private String cast(String key) {
        return postgres ? "CAST(:" + key + " AS jsonb)" : ":" + key;
    }

    private record Attempt(
        String id,
        String promptId,
        String promptSnapshot,
        String status,
        long revision,
        String text,
        String lastSaveRequest,
        String lastSaveHash,
        String submitHash,
        String submitReceipt,
        OffsetDateTime startedAt,
        OffsetDateTime expiresAt
    ) {}

    private Attempt owned(String user, String id) {
        return db.sql("""
                SELECT id, prompt_id, prompt_snapshot, status, revision, text,
                       last_save_request, last_save_hash, submit_hash, submit_receipt,
                       started_at, expires_at
                FROM writing.attempts
                WHERE user_id = :user AND id = :id
                """)
            .param("user", user)
            .param("id", id)
            .query(Attempt.class)
            .optional()
            .orElseThrow(AssessmentJson::missing);
    }

    private boolean expired(Attempt a) {
        return !clock.instant().isBefore(a.expiresAt().toInstant());
    }

    private boolean expired(OffsetDateTime expiresAt) {
        return !clock.instant().isBefore(expiresAt.toInstant());
    }

    private ObjectNode buildJobNode(
        String jobId,
        String status,
        String locale,
        Integer overallScore,
        String cefrLevel,
        String gradingMode,
        String resultJson,
        OffsetDateTime completedAt,
        OffsetDateTime createdAt
    ) {
        var node = json.object()
            .put("id", jobId)
            .put("status", status)
            .put("locale", locale);
        if (gradingMode == null) node.putNull("gradingMode");
        else node.put("gradingMode", gradingMode);
        if (overallScore == null) node.putNull("overallScore");
        else node.put("overallScore", overallScore);
        if (cefrLevel == null) node.putNull("cefrLevel");
        else node.put("cefrLevel", cefrLevel);
        node.put("createdAt", createdAt.toString());
        if (completedAt == null) node.putNull("completedAt");
        else node.put("completedAt", completedAt.toString());
        if (resultJson == null || resultJson.isBlank()) node.putNull("result");
        else node.set("result", json.parse(resultJson));
        if ("WAITING_PROVIDER".equals(status)) node.put("reason", "PROVIDER_NOT_CONFIGURED");
        else node.putNull("reason");
        return node;
    }

    private ObjectNode mapAttemptWithJob(ResultSet rs, int rowNum) throws SQLException {
        String rawStatus = rs.getString("status");
        OffsetDateTime startedAt = rs.getObject("started_at", OffsetDateTime.class);
        OffsetDateTime expiresAt = rs.getObject("expires_at", OffsetDateTime.class);
        String effectiveStatus = "DRAFT".equals(rawStatus) && expired(expiresAt) ? "EXPIRED" : rawStatus;

        var n = json.object()
            .put("id", rs.getString("id"))
            .put("status", effectiveStatus)
            .put("revision", rs.getLong("revision"))
            .put("text", rs.getString("text"))
            .put("startedAt", startedAt.toString())
            .put("expiresAt", expiresAt.toString())
            .put("serverNow", clock.instant().toString());
        n.set("prompt", json.parse(rs.getString("prompt_snapshot")));

        String jobId = rs.getString("job_id");
        if (jobId != null) {
            Number scoreRaw = (Number) rs.getObject("job_overall_score");
            Integer overallScore = scoreRaw == null ? null : scoreRaw.intValue();
            n.set("job", buildJobNode(
                jobId,
                rs.getString("job_status"),
                rs.getString("job_locale"),
                overallScore,
                rs.getString("job_cefr_level"),
                rs.getString("job_grading_mode"),
                rs.getString("job_result_json"),
                rs.getObject("job_completed_at", OffsetDateTime.class),
                rs.getObject("job_created_at", OffsetDateTime.class)
            ));
        } else {
            n.putNull("job");
        }
        return n;
    }

    public ObjectNode job(String user, String id) {
        return db.sql("""
                SELECT id, status, locale, overall_score, cefr_level, grading_mode,
                       result_json, completed_at, created_at
                FROM writing.jobs
                WHERE id = :id AND user_id = :user
                """)
            .param("id", id)
            .param("user", user)
            .query((rs, i) -> {
                Number scoreRaw = (Number) rs.getObject("overall_score");
                Integer overallScore = scoreRaw == null ? null : scoreRaw.intValue();
                return buildJobNode(
                    rs.getString("id"),
                    rs.getString("status"),
                    rs.getString("locale"),
                    overallScore,
                    rs.getString("cefr_level"),
                    rs.getString("grading_mode"),
                    rs.getString("result_json"),
                    rs.getObject("completed_at", OffsetDateTime.class),
                    rs.getObject("created_at", OffsetDateTime.class)
                );
            })
            .optional()
            .orElseThrow(AssessmentJson::missing);
    }

    public ObjectNode get(String user, String id) {
        return db.sql(ATTEMPT_WITH_JOB_SELECT + " WHERE a.user_id = :user AND a.id = :id")
            .param("user", user)
            .param("id", id)
            .query(this::mapAttemptWithJob)
            .optional()
            .orElseThrow(AssessmentJson::missing);
    }

    public ObjectNode catalog() {
        var n = json.object()
            .put("gradingAvailable", true)
            .put("aiAvailable", grader.aiAvailable());
        var items = n.putArray("items");
        for (ObjectNode prompt : prompts.listPublished()) {
            var item = items.addObject();
            for (String key : List.of("id", "slug", "title", "taskType",
                "timeLimitSeconds", "minWords", "maxWords", "version")) {
                item.set(key, prompt.path(key));
            }
        }
        return n;
    }

    public ObjectNode current(String user, String slug) {
        require(slug != null && slug.length() <= 120, "slug không hợp lệ.");
        var attempt = db.sql(ATTEMPT_WITH_JOB_SELECT + """
                JOIN writing.prompts p ON p.id = a.prompt_id
                WHERE a.user_id = :user AND p.slug = :slug AND a.status = 'DRAFT' AND a.expires_at > :now
                ORDER BY a.started_at DESC, a.id DESC
                LIMIT 1
                """)
            .param("user", user)
            .param("slug", slug)
            .param("now", clock.instant().atOffset(ZoneOffset.UTC))
            .query(this::mapAttemptWithJob)
            .optional();
        var n = json.object();
        if (attempt.isPresent()) n.set("attempt", attempt.get());
        else n.putNull("attempt");
        return n;
    }

    public ObjectNode history(String user) {
        var n = json.object();
        var items = n.putArray("items");
        db.sql(ATTEMPT_WITH_JOB_SELECT + """
                WHERE a.user_id = :user
                ORDER BY a.started_at DESC, a.id DESC
                LIMIT 30
                """)
            .param("user", user)
            .query(this::mapAttemptWithJob)
            .list()
            .forEach(items::add);
        return n;
    }

    @Transactional
    public ObjectNode start(String user, String slug, JsonNode input) {
        String request = requestId(input);
        users.lockUser(user);
        var previous = db.sql("SELECT id FROM writing.attempts WHERE user_id = :user AND request_id = :request")
            .param("user", user)
            .param("request", request)
            .query(String.class)
            .optional();
        if (previous.isPresent()) {
            var result = get(user, previous.get());
            if (!result.path("prompt").path("slug").asText().equals(slug)) {
                throw conflict("requestId đã dùng cho đề khác.");
            }
            return result;
        }
        var prompt = prompts.published(slug);
        if (current(user, slug).path("attempt").isObject()) {
            throw conflict("Bạn có bài viết đang làm. Hãy tiếp tục bài cũ.");
        }
        String id = id();
        Instant now = clock.instant();
        db.sql("INSERT INTO writing.attempts(id,user_id,prompt_id,prompt_snapshot,status,request_id,started_at,expires_at) VALUES(:id,:user,:prompt,"
                + cast("snapshot") + ",'DRAFT',:request,:now,:expires)")
            .param("id", id)
            .param("user", user)
            .param("prompt", prompt.path("id").asText())
            .param("snapshot", prompts.safe(prompt).toString())
            .param("request", request)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("expires", now.plusSeconds(prompt.path("timeLimitSeconds").asLong()).atOffset(ZoneOffset.UTC))
            .update();
        return get(user, id);
    }

    private String writingText(JsonNode input) {
        require(input.path("text").isTextual() && input.path("text").asText().length() <= 10000,
            "text phải là chuỗi tối đa 10000 ký tự.");
        return input.path("text").asText();
    }

    @Transactional
    public ObjectNode save(String user, String id, JsonNode input) {
        String request = requestId(input);
        String text = writingText(input);
        String hash = json.hash(input);
        long rev = revision(input, "expectedRevision");
        users.lockUser(user);
        var a = owned(user, id);
        if (request.equals(a.lastSaveRequest())) {
            if (!hash.equals(a.lastSaveHash())) {
                throw conflict("requestId đã dùng với nội dung khác.");
            }
            return get(user, id);
        }
        if (!a.status().equals("DRAFT") || expired(a)) {
            throw conflict("Bài đã nộp hoặc hết thời gian.");
        }
        if (rev != a.revision()) {
            throw conflict("Bài viết đã đổi từ nơi khác. Tải lại trước khi lưu.");
        }
        db.sql("UPDATE writing.attempts SET text=:text,revision=revision+1,last_save_request=:request,last_save_hash=:hash WHERE id=:id")
            .param("text", text)
            .param("request", request)
            .param("hash", hash)
            .param("id", id)
            .update();
        return get(user, id);
    }

    public ObjectNode submit(String user, String id, JsonNode input) {
        requestId(input);
        String rawText = writingText(input);
        String locale = text(input, "locale", 5, true);
        String hash = json.hash(input);
        require(Set.of("vi", "en").contains(locale), "locale chỉ hỗ trợ vi hoặc en.");
        long rev = revision(input, "expectedRevision");

        // Phase 1: fast read-only validation & idempotency check (no DB tx / lock held during external HTTP I/O).
        Attempt snapshotAttempt = owned(user, id);
        if ("SUBMITTED".equals(snapshotAttempt.status())) {
            if (!hash.equals(snapshotAttempt.submitHash())) {
                throw conflict("Bài đã nộp, không thay đổi nội dung.");
            }
            return (ObjectNode) json.parse(snapshotAttempt.submitReceipt());
        }
        if (rev != snapshotAttempt.revision()) {
            throw conflict("Bài viết đã thay đổi. Tải lại trước khi nộp.");
        }
        String candidateText = expired(snapshotAttempt) ? snapshotAttempt.text() : rawText;
        require(!candidateText.isBlank(), "Bài viết trống. Không thể nộp nội dung mới sau khi hết giờ.");

        JsonNode promptNode = json.parse(snapshotAttempt.promptSnapshot());
        String sampleAnswer = prompts.sampleAnswer(snapshotAttempt.promptId());
        WritingAiGrader.PromptContext promptCtx = new WritingAiGrader.PromptContext(
            promptNode.path("slug").asText(""),
            promptNode.path("taskType").asText("OPINION"),
            promptNode.path("title").asText(""),
            promptNode.path("instructions").asText(""),
            promptNode.path("minWords").asInt(0),
            promptNode.path("maxWords").asInt(300),
            sampleAnswer,
            promptNode.path("imageUrl").asText(null)
        );

        // Phase 2: external AI / deterministic heuristic grading strictly OUTSIDE any DB transaction.
        try (var ticket = aiBudget.reserve(user, "WRITING", id, input.path("useAi").asBoolean(true) && grader.aiAvailable())) {
            boolean aiPermit = ticket.allowed() && aiBudget.enter("user:" + user, true);
            WritingAiGrader.GradingResult gradedOutsideTx;
            try {
                gradedOutsideTx = grader.grade(promptCtx, candidateText, locale, aiPermit);
            } finally {
                if (aiPermit) {
                    aiBudget.exit();
                }
            }

            // Phase 3: atomic commit of attempt, completed job, rewards, and telemetry under user lock.
            return tx.execute(status -> {
                users.lockUser(user);
                Attempt latest = owned(user, id);
                if ("SUBMITTED".equals(latest.status())) {
                    if (!hash.equals(latest.submitHash())) {
                        throw conflict("Bài đã nộp, không thay đổi nội dung.");
                    }
                    return (ObjectNode) json.parse(latest.submitReceipt());
                }
                if (rev != latest.revision()) {
                    throw conflict("Bài viết đã thay đổi. Tải lại trước khi nộp.");
                }
                String finalText = expired(latest) ? latest.text() : rawText;
                require(!finalText.isBlank(), "Bài viết trống. Không thể nộp nội dung mới sau khi hết giờ.");

                WritingAiGrader.GradingResult finalGraded = finalText.equals(candidateText)
                    ? gradedOutsideTx
                    : grader.gradeHeuristic(promptCtx, finalText, locale);

                Instant now = clock.instant();
                OffsetDateTime nowUtc = now.atOffset(ZoneOffset.UTC);

                int pointsAwarded = finalGraded.overallScore() >= 100
                    ? rewards.verifiedCorrect(user, LeaderboardModels.Kind.WRITING, latest.promptId())
                    : 0;

                ObjectNode resultNode = json.object()
                    .put("taskScore", finalGraded.taskScore())
                    .put("grammarScore", finalGraded.grammarScore())
                    .put("vocabularyScore", finalGraded.vocabularyScore())
                    .put("organizationScore", finalGraded.organizationScore())
                    .put("overallScore", finalGraded.overallScore())
                    .put("cefrLevel", finalGraded.cefrLevel())
                    .put("wordCount", finalGraded.wordCount())
                    .put("wordCountStatus", finalGraded.wordCountStatus())
                    .put("feedbackVi", finalGraded.feedbackVi())
                    .put("improvedSample", finalGraded.improvedSample())
                    .put("gradingMode", finalGraded.gradingMode())
                    .put("pointsAwarded", pointsAwarded);
                var strengthsArr = resultNode.putArray("strengthsVi");
                finalGraded.strengthsVi().forEach(strengthsArr::add);
                var improvementsArr = resultNode.putArray("improvementsVi");
                finalGraded.improvementsVi().forEach(improvementsArr::add);

                db.sql("UPDATE writing.attempts SET status='SUBMITTED',revision=revision+1,text=:text,submit_hash=:hash WHERE id=:id")
                    .param("id", id)
                    .param("text", finalText)
                    .param("hash", hash)
                    .update();

                String jobId = id();
                db.sql("""
                        INSERT INTO writing.jobs (
                            id, attempt_id, user_id, status, locale,
                            overall_score, cefr_level, grading_mode, result_json, completed_at, created_at
                        ) VALUES (
                            :id, :attempt, :user, 'COMPLETED', :locale,
                            :overallScore, :cefrLevel, :gradingMode, """ + cast("resultJson") + ", :completedAt, :createdAt)")
                    .param("id", jobId)
                    .param("attempt", id)
                    .param("user", user)
                    .param("locale", locale)
                    .param("overallScore", finalGraded.overallScore())
                    .param("cefrLevel", finalGraded.cefrLevel())
                    .param("gradingMode", finalGraded.gradingMode())
                    .param("resultJson", resultNode.toString())
                    .param("completedAt", nowUtc)
                    .param("createdAt", nowUtc)
                    .update();

                int durationMs = (int) Math.clamp(
                    Duration.between(latest.startedAt().toInstant(), now).toMillis(),
                    0L,
                    3_600_000L
                );
                String taskTag = promptCtx.taskType() == null
                    ? "writing"
                    : "writing_" + promptCtx.taskType().toLowerCase(Locale.ROOT);
                events.record(new EventInput(
                    user,
                    Type.WRITING_SUBMIT,
                    Domain.WRITING,
                    latest.promptId(),
                    taskTag,
                    finalGraded.overallScore() >= 100,
                    BigDecimal.valueOf(finalGraded.overallScore()),
                    durationMs,
                    Map.of(
                        "mode", finalGraded.gradingMode(),
                        "verdict", finalGraded.wordCountStatus(),
                        "source", "server"
                    )
                ));

                var receipt = get(user, id);
                db.sql("UPDATE writing.attempts SET submit_receipt=" + cast("receipt") + " WHERE id=:id")
                    .param("id", id)
                    .param("receipt", receipt.toString())
                    .update();
                ticket.complete(finalGraded.gradingMode());
                return receipt;
            });
        }
    }
}
