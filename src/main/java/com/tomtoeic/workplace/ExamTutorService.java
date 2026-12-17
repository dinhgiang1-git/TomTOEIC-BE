package com.tomtoeic.workplace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.grammar.GrammarAiBudget;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.workplace.WorkplaceModels.*;

@Service
public class ExamTutorService {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final WorkplaceAiEngine ai;
    private final GrammarAiBudget aiBudget;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ExamTutorService(
        JdbcClient db,
        ObjectMapper json,
        WorkplaceAiEngine ai,
        GrammarAiBudget aiBudget,
        @Qualifier("learningClock") Clock clock,
        TransactionTemplate tx
    ) {
        this.db = db;
        this.json = json;
        this.ai = ai;
        this.aiBudget = aiBudget;
        this.clock = clock;
        this.tx = tx;
    }

    private record AttemptMeta(String id, String userId, String testId, String status) {}

    private record CachedExplanation(
        String id,
        String trapAnalysisVi,
        String correctReasonVi,
        String grammarTipVi,
        String memoryHookVi,
        String mode,
        OffsetDateTime createdAt
    ) {}

    public ExamExplanationResponse explain(String userId, String attemptId, String questionId) {
        if (attemptId == null || attemptId.isBlank() || attemptId.length() > 26
            || questionId == null || questionId.isBlank() || questionId.length() > 26) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã lượt thi hoặc mã câu hỏi không hợp lệ.");
        }

        AttemptMeta attempt = db.sql("SELECT id, user_id, test_id, status FROM exam.attempts WHERE id = :id")
            .param("id", attemptId.trim())
            .query(AttemptMeta.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy lượt thi."));

        if (!attempt.userId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền xem lời giải của lượt thi này.");
        }
        if (!"SUBMITTED".equals(attempt.status())) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Chỉ có thể giải thích câu hỏi sau khi bạn đã nộp bài thi.");
        }

        ExamQuestionContext ctx = loadQuestionContext(attempt, questionId.trim());

        Optional<CachedExplanation> cached = findCached(attempt.id(), ctx.questionId());
        if (cached.isPresent() && ("ai".equals(cached.get().mode()) || !ai.aiAvailable())) {
            return toResponse(ctx, cached.get(), true);
        }

        try (var ticket = aiBudget.reserve(userId, "TUTOR", attempt.id()+"|"+ctx.questionId(), ai.aiAvailable())) {
            boolean aiPermit = ticket.allowed() && aiBudget.enter("user:" + userId, true);
            TutorExplanationDraft draft;
            try {
                draft = ai.explainExamQuestion(ctx, aiPermit);
            } finally {
                if (aiPermit) {
                    aiBudget.exit();
                }
            }

            if(cached.isPresent() && !"ai".equals(draft.mode())) return toResponse(ctx,cached.get(),true);
            String id = AssessmentJson.id();
            OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
            try {
                tx.executeWithoutResult(status -> {
                    if(cached.isPresent()) {
                        db.sql("DELETE FROM workplace.exam_explanations WHERE id=:id AND mode='heuristic'")
                            .param("id",cached.get().id()).update();
                    }
                    ticket.complete(draft.mode());
                    db.sql("""
                    INSERT INTO workplace.exam_explanations (
                        id, attempt_id, question_id, user_id,
                        trap_analysis_vi, correct_reason_vi, grammar_tip_vi, memory_hook_vi,
                        mode, created_at
                    ) VALUES (
                        :id, :attemptId, :questionId, :userId,
                        :trap, :reason, :tip, :hook,
                        :mode, :createdAt
                    )
                    """)
                    .param("id", id)
                    .param("attemptId", attempt.id())
                    .param("questionId", ctx.questionId())
                    .param("userId", userId)
                    .param("trap", draft.trapAnalysisVi())
                    .param("reason", draft.correctReasonVi())
                    .param("tip", draft.grammarTipVi())
                    .param("hook", draft.memoryHookVi())
                    .param("mode", draft.mode())
                    .param("createdAt", now)
                    .update();
                });
                return toResponse(
                    ctx,
                    new CachedExplanation(id, draft.trapAnalysisVi(), draft.correctReasonVi(), draft.grammarTipVi(), draft.memoryHookVi(), draft.mode(), now),
                    false
                );
            } catch (DataIntegrityViolationException duplicate) {
                CachedExplanation winner = findCached(attempt.id(), ctx.questionId())
                    .orElseThrow(() -> duplicate);
                return toResponse(ctx, winner, true);
            }
        }
    }

    private Optional<CachedExplanation> findCached(String attemptId, String questionId) {
        return db.sql("""
            SELECT id, trap_analysis_vi, correct_reason_vi, grammar_tip_vi, memory_hook_vi, mode, created_at
            FROM workplace.exam_explanations
            WHERE attempt_id = :attemptId AND question_id = :questionId
            """)
            .param("attemptId", attemptId)
            .param("questionId", questionId)
            .query((rs, rowNum) -> new CachedExplanation(
                rs.getString("id"),
                rs.getString("trap_analysis_vi"),
                rs.getString("correct_reason_vi"),
                rs.getString("grammar_tip_vi"),
                rs.getString("memory_hook_vi"),
                rs.getString("mode"),
                rs.getObject("created_at", OffsetDateTime.class)
            ))
            .optional();
    }

    private ExamQuestionContext loadQuestionContext(AttemptMeta attempt, String questionId) {
        Optional<ExamQuestionContext> fromAnswers = db.sql("""
            SELECT q.id AS question_id, q.question_number, g.part, q.skill_tag, q.prompt,
                   g.passage, g.transcript, q.options, q.correct_key, q.explanation_vi,
                   a.selected_key, a.is_correct
            FROM exam.answers a
            JOIN exam.questions q ON q.id = a.question_id
            JOIN exam.question_groups g ON g.id = q.group_id
            WHERE a.attempt_id = :attemptId AND a.question_id = :questionId
            """)
            .param("attemptId", attempt.id())
            .param("questionId", questionId)
            .query((rs, rowNum) -> new ExamQuestionContext(
                attempt.id(),
                rs.getString("question_id"),
                rs.getInt("question_number"),
                rs.getInt("part"),
                rs.getString("skill_tag"),
                rs.getString("prompt"),
                rs.getString("passage"),
                rs.getString("transcript"),
                parseOptions(rs.getString("options")),
                rs.getString("selected_key"),
                rs.getString("correct_key"),
                rs.getBoolean("is_correct"),
                rs.getString("explanation_vi")
            ))
            .optional();
        if (fromAnswers.isPresent()) {
            return fromAnswers.get();
        }

        return db.sql("""
            SELECT q.id AS question_id, q.question_number, g.part, q.skill_tag, q.prompt,
                   g.passage, g.transcript, q.options, q.correct_key, q.explanation_vi
            FROM exam.questions q
            JOIN exam.question_groups g ON g.id = q.group_id
            WHERE g.test_id = :testId AND q.id = :questionId
            """)
            .param("testId", attempt.testId())
            .param("questionId", questionId)
            .query((rs, rowNum) -> new ExamQuestionContext(
                attempt.id(),
                rs.getString("question_id"),
                rs.getInt("question_number"),
                rs.getInt("part"),
                rs.getString("skill_tag"),
                rs.getString("prompt"),
                rs.getString("passage"),
                rs.getString("transcript"),
                parseOptions(rs.getString("options")),
                null,
                rs.getString("correct_key"),
                false,
                rs.getString("explanation_vi")
            ))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy câu hỏi trong lượt thi này."));
    }

    private Map<String, String> parseOptions(String rawJson) {
        Map<String, String> out = new LinkedHashMap<>();
        if (rawJson == null || rawJson.isBlank()) return out;
        try {
            JsonNode root = json.readTree(rawJson);
            if (root.isArray()) {
                for (JsonNode item : root) {
                    String key = item.path("key").asText("");
                    String text = item.path("text").asText("");
                    if (!key.isBlank()) out.put(key, text);
                }
            } else if (root.isObject()) {
                root.fields().forEachRemaining(e -> out.put(e.getKey(), e.getValue().asText("")));
            }
        } catch (Exception ignored) {
            // Leave empty if malformed
        }
        return out;
    }

    private ExamExplanationResponse toResponse(ExamQuestionContext ctx, CachedExplanation row, boolean cached) {
        return new ExamExplanationResponse(
            row.id(),
            ctx.attemptId(),
            ctx.questionId(),
            ctx.questionNumber(),
            ctx.part(),
            ctx.skillTag(),
            ctx.selectedKey(),
            ctx.correctKey(),
            ctx.isCorrect(),
            row.trapAnalysisVi(),
            row.correctReasonVi(),
            row.grammarTipVi(),
            row.memoryHookVi(),
            row.mode(),
            cached,
            row.createdAt().toInstant().toString()
        );
    }
}
