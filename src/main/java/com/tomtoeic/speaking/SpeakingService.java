package com.tomtoeic.speaking;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomtoeic.analytics.LearningEventModels;
import com.tomtoeic.analytics.LearningEventService;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.grammar.GrammarAiBudget;
import com.tomtoeic.leaderboard.LeaderboardModels;
import com.tomtoeic.leaderboard.LearningRewards;
import com.tomtoeic.listening.DictationDiff;
import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.speaking.SpeakingModels.*;

@Service
public class SpeakingService {
    @org.springframework.beans.factory.annotation.Autowired private com.tomtoeic.billing.SubmissionReceipts receipts;
    private static final int MAX_TRANSCRIPT_LENGTH = 6000;
    private static final int MIN_DURATION_SECONDS = 1;
    private static final int MAX_DURATION_SECONDS = 300;
    private static final int DEFAULT_HISTORY_LIMIT = 20;
    private static final int MAX_HISTORY_LIMIT = 50;

    private final JdbcClient db;
    private final ObjectMapper json;
    private final SpeakingPromptService prompts;
    private final SpeakingAiGrader grader;
    private final GrammarAiBudget aiBudget;
    private final LearningEventService events;
    private final LearningRewards rewards;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final boolean postgres;

    public SpeakingService(
        JdbcClient db,
        ObjectMapper json,
        SpeakingPromptService prompts,
        SpeakingAiGrader grader,
        GrammarAiBudget aiBudget,
        LearningEventService events,
        LearningRewards rewards,
        @Qualifier("learningClock") Clock clock,
        TransactionTemplate tx,
        DatabaseDialect dialect
    ) {
        this.db = db;
        this.json = json;
        this.prompts = prompts;
        this.grader = grader;
        this.aiBudget = aiBudget;
        this.events = events;
        this.rewards = rewards;
        this.clock = clock;
        this.tx = tx;
        this.postgres = dialect.postgres();
    }

    public PromptListResponse listPrompts(String taskType) {
        return new PromptListResponse(grader.aiAvailable(), prompts.listPublished(taskType));
    }

    public PromptDetail getPrompt(String slug) {
        return prompts.getPublishedBySlug(slug, grader.aiAvailable());
    }

    public AttemptResponse submitAttempt(String userId, String slug, SubmitAttemptRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu dữ liệu bài nói.");
        }
        String transcript = request.transcript() == null ? "" : request.transcript().trim();
        if (transcript.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung transcript không được để trống.");
        }
        if (transcript.length() > MAX_TRANSCRIPT_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung transcript tối đa 6000 ký tự.");
        }
        List<String> tokens = DictationDiff.tokens(transcript);
        if (tokens.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung transcript cần chứa ít nhất một từ hợp lệ.");
        }
        if (request.durationSeconds() == null
            || request.durationSeconds() < MIN_DURATION_SECONDS
            || request.durationSeconds() > MAX_DURATION_SECONDS) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thời lượng nói phải từ 1 đến 300 giây.");
        }
        int durationSeconds = request.durationSeconds();
        int wordsPerMinute = Math.clamp(Math.round((tokens.size() * 60.0f) / durationSeconds), 0, 400);

        var receipt=receipts.key(userId,"SPEAKING",request.requestId(),
            slug+"|"+durationSeconds+"|"+request.useAi()+"|"+transcript);
        String previous=receipts.find(receipt);
        if(previous!=null) return db.sql("""
            SELECT a.*,p.slug AS prompt_slug,p.title AS prompt_title,p.title_vi AS prompt_title_vi,p.task_type
            FROM speaking.attempts a JOIN speaking.prompts p ON p.id=a.prompt_id
            WHERE a.id=:id AND a.user_id=:u
            """).param("id",previous).param("u",userId).query(this::mapAttempt).single();

        PromptRecord prompt = prompts.findPublishedRecord(slug);

        // Enforce GrammarAiBudget before any external AI provider call; keep external HTTP I/O outside DB tx.
        try (var ticket = aiBudget.reserve(userId, "SPEAKING", slug+"|"+transcript+"|"+durationSeconds, !Boolean.FALSE.equals(request.useAi()) && grader.aiAvailable())) {
            boolean aiPermit = ticket.allowed() && aiBudget.enter("user:" + userId, true);
            GradingResult graded;
            try {
                graded = grader.grade(prompt, transcript, durationSeconds, wordsPerMinute, aiPermit);
            } finally {
                if (aiPermit) {
                    aiBudget.exit();
                }
            }

            String attemptId = AssessmentJson.id();
            OffsetDateTime createdAt = clock.instant().atOffset(ZoneOffset.UTC);
            String strengthsJson = writeJsonList(graded.strengthsVi());
            String improvementsJson = writeJsonList(graded.improvementsVi());

            tx.executeWithoutResult(status -> {
                receipts.save(receipt,attemptId);
                ticket.complete(graded.gradingMode());
                long activeUser = db.sql("SELECT count(*) FROM auth.users WHERE id = :id AND deactivated_at IS NULL")
                    .param("id", userId)
                    .query(Long.class)
                    .single();
                if (activeUser != 1) {
                    throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản không hợp lệ hoặc đã bị khóa.");
                }
                String sql = """
                    INSERT INTO speaking.attempts (
                        id, user_id, prompt_id, transcript, duration_seconds, words_per_minute,
                        pronunciation_score, grammar_score, vocabulary_score, coherence_score, overall_score,
                        feedback_vi, strengths_vi, improvements_vi, improved_sample, grading_mode, created_at
                    ) VALUES (
                        :id, :userId, :promptId, :transcript, :durationSeconds, :wordsPerMinute,
                        :pronunciationScore, :grammarScore, :vocabularyScore, :coherenceScore, :overallScore,
                        :feedbackVi, %s, %s, :improvedSample, :gradingMode, :createdAt
                    )
                    """.formatted(jsonParam("strengthsVi"), jsonParam("improvementsVi"));
                db.sql(sql)
                    .param("id", attemptId)
                    .param("userId", userId)
                    .param("promptId", prompt.id())
                    .param("transcript", transcript)
                    .param("durationSeconds", durationSeconds)
                    .param("wordsPerMinute", wordsPerMinute)
                    .param("pronunciationScore", graded.pronunciationScore())
                    .param("grammarScore", graded.grammarScore())
                    .param("vocabularyScore", graded.vocabularyScore())
                    .param("coherenceScore", graded.coherenceScore())
                    .param("overallScore", graded.overallScore())
                    .param("feedbackVi", graded.feedbackVi())
                    .param("strengthsVi", strengthsJson)
                    .param("improvementsVi", improvementsJson)
                    .param("improvedSample", graded.improvedSample())
                    .param("gradingMode", graded.gradingMode())
                    .param("createdAt", createdAt)
                    .update();

                boolean passed = graded.overallScore() >= 100;
                if (passed) {
                    rewards.verifiedCorrect(userId, LeaderboardModels.Kind.SPEAKING, prompt.id());
                }
                events.record(new LearningEventModels.EventInput(
                    userId,
                    LearningEventModels.Type.SPEAKING_ATTEMPT,
                    LearningEventModels.Domain.SPEAKING,
                    prompt.id(),
                    "speaking_" + prompt.taskType().name().toLowerCase(Locale.ROOT),
                    passed,
                    BigDecimal.valueOf(graded.overallScore()),
                    durationSeconds * 1000,
                    Map.of("mode", graded.gradingMode(), "source", "server")
                ));
            });

            return new AttemptResponse(
                attemptId,
                prompt.id(),
                prompt.slug(),
                prompt.title(),
                prompt.titleVi(),
                prompt.taskType().name(),
                transcript,
                durationSeconds,
                wordsPerMinute,
                graded.pronunciationScore(),
                graded.grammarScore(),
                graded.vocabularyScore(),
                graded.coherenceScore(),
                graded.overallScore(),
                cefrForOverallScore(graded.overallScore()),
                graded.feedbackVi(),
                graded.strengthsVi(),
                graded.improvementsVi(),
                graded.improvedSample(),
                graded.gradingMode(),
                createdAt.toInstant().toString()
            );
        }
    }

    public AttemptHistoryResponse listMyAttempts(String userId, String slugFilter, Integer limit) {
        int safeLimit = limit == null ? DEFAULT_HISTORY_LIMIT : Math.clamp(limit, 1, MAX_HISTORY_LIMIT);
        String cleanSlug = (slugFilter == null || slugFilter.isBlank()) ? null : slugFilter.trim();
        if (cleanSlug != null && cleanSlug.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "slug đề luyện nói không hợp lệ.");
        }

        String listSql = """
            SELECT a.id, a.prompt_id, p.slug AS prompt_slug, p.title AS prompt_title, p.title_vi AS prompt_title_vi,
                   p.task_type, a.transcript, a.duration_seconds, a.words_per_minute,
                   a.pronunciation_score, a.grammar_score, a.vocabulary_score, a.coherence_score, a.overall_score,
                   a.feedback_vi, a.strengths_vi, a.improvements_vi, a.improved_sample, a.grading_mode, a.created_at
            FROM speaking.attempts a
            JOIN speaking.prompts p ON p.id = a.prompt_id
            WHERE a.user_id = :userId
            """ + (cleanSlug != null ? " AND p.slug = :slug " : "") + """
            ORDER BY a.created_at DESC, a.id DESC
            LIMIT :limit
            """;

        var listStmt = db.sql(listSql).param("userId", userId).param("limit", safeLimit);
        if (cleanSlug != null) listStmt = listStmt.param("slug", cleanSlug);
        List<AttemptResponse> items = listStmt.query(this::mapAttempt).list();

        String statsSql = """
            SELECT COUNT(*) AS total_attempts,
                   COALESCE(CAST(ROUND(AVG(a.overall_score)) AS integer), 0) AS avg_score,
                   COALESCE(MAX(a.overall_score), 0) AS best_score
            FROM speaking.attempts a
            JOIN speaking.prompts p ON p.id = a.prompt_id
            WHERE a.user_id = :userId
            """ + (cleanSlug != null ? " AND p.slug = :slug " : "");
        var statsStmt = db.sql(statsSql).param("userId", userId);
        if (cleanSlug != null) statsStmt = statsStmt.param("slug", cleanSlug);
        AttemptSummaryStats summary = statsStmt.query((rs, rowNum) -> new AttemptSummaryStats(
            rs.getInt("total_attempts"),
            rs.getInt("avg_score"),
            rs.getInt("best_score")
        )).single();

        return new AttemptHistoryResponse(items, summary);
    }

    private AttemptResponse mapAttempt(ResultSet rs, int rowNum) throws SQLException {
        int overall = rs.getInt("overall_score");
        OffsetDateTime createdAt = rs.getObject("created_at", OffsetDateTime.class);
        return new AttemptResponse(
            rs.getString("id"),
            rs.getString("prompt_id"),
            rs.getString("prompt_slug"),
            rs.getString("prompt_title"),
            rs.getString("prompt_title_vi"),
            rs.getString("task_type"),
            rs.getString("transcript"),
            rs.getInt("duration_seconds"),
            rs.getInt("words_per_minute"),
            rs.getInt("pronunciation_score"),
            rs.getInt("grammar_score"),
            rs.getInt("vocabulary_score"),
            rs.getInt("coherence_score"),
            overall,
            cefrForOverallScore(overall),
            rs.getString("feedback_vi"),
            prompts.parseStringList(rs.getString("strengths_vi")),
            prompts.parseStringList(rs.getString("improvements_vi")),
            rs.getString("improved_sample"),
            rs.getString("grading_mode"),
            createdAt.toInstant().toString()
        );
    }

    private String jsonParam(String name) {
        return postgres ? "CAST(:" + name + " AS jsonb)" : ":" + name;
    }

    private String writeJsonList(List<String> list) {
        try {
            return json.writeValueAsString(list == null ? List.of() : list);
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to serialize speaking coaching list", ex);
        }
    }
}
