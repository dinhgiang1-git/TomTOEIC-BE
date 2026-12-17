package com.tomtoeic.workplace;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.grammar.GrammarAiBudget;
import com.tomtoeic.listening.DictationDiff;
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
import static com.tomtoeic.workplace.WorkplaceModels.*;

@Service
public class WorkplaceService {
    @org.springframework.beans.factory.annotation.Autowired private com.tomtoeic.billing.SubmissionReceipts receipts;
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.tomtoeic.billing.ContentAccess access;
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private static final int MAX_MESSAGE_LENGTH = 2500;
    private static final int DEFAULT_HISTORY_LIMIT = 20;
    private static final int MAX_HISTORY_LIMIT = 50;

    private final JdbcClient db;
    private final ObjectMapper json;
    private final WorkplaceAiEngine ai;
    private final GrammarAiBudget aiBudget;
    private final Clock clock;
    private final TransactionTemplate tx;

    public WorkplaceService(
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

    private record SessionRow(
        String id,
        String userId,
        String scenarioId,
        String status,
        int turnCount,
        int avgScore,
        OffsetDateTime createdAt,
        OffsetDateTime updatedAt
    ) {}

    public ScenarioListResponse listScenarios(String industryFilter) {
        String baseSql = """
            SELECT id, slug, industry, difficulty, title, title_vi, role_user, role_partner,
                   situation_vi, opening_message_en, key_phrases_json, goal_vi
            FROM workplace.scenarios
            WHERE active = true
            """;
        List<ScenarioView> items;
        if (industryFilter != null && !industryFilter.isBlank()) {
            Industry industry = Industry.parse(industryFilter);
            items = db.sql(baseSql + " AND industry = :industry ORDER BY id ASC")
                .param("industry", industry.name())
                .query(this::mapScenario)
                .list();
        } else {
            items = db.sql(baseSql + " ORDER BY id ASC")
                .query(this::mapScenario)
                .list();
        }
        return new ScenarioListResponse(ai.aiAvailable(), items);
    }

    public SessionDetailResponse startSession(String userId, StartSessionRequest request) {
        if (request == null || request.scenarioSlug() == null || request.scenarioSlug().isBlank() || request.scenarioSlug().length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vui lòng chọn tình huống hợp lệ.");
        }
        if(access!=null) access.check(userId,"workplace",request.scenarioSlug().trim(),false);
        ScenarioView scenario = findActiveScenarioBySlug(request.scenarioSlug().trim());

        String sessionId = AssessmentJson.id();
        String openingTurnId = AssessmentJson.id();
        OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);

        tx.executeWithoutResult(status -> {
            long activeUser = db.sql("SELECT count(*) FROM auth.users WHERE id = :id AND deactivated_at IS NULL")
                .param("id", userId)
                .query(Long.class)
                .single();
            if (activeUser != 1) {
                throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Tài khoản không hợp lệ hoặc đã bị khóa.");
            }
            db.sql("""
                INSERT INTO workplace.sessions (id, user_id, scenario_id, status, turn_count, avg_score, created_at, updated_at)
                VALUES (:id, :userId, :scenarioId, 'ACTIVE', 0, 0, :now, :now)
                """)
                .param("id", sessionId)
                .param("userId", userId)
                .param("scenarioId", scenario.id())
                .param("now", now)
                .update();

            db.sql("""
                INSERT INTO workplace.turns (id, session_id, turn_index, speaker, message_en, created_at)
                VALUES (:id, :sessionId, 0, 'PARTNER', :message, :now)
                """)
                .param("id", openingTurnId)
                .param("sessionId", sessionId)
                .param("message", scenario.openingMessageEn())
                .param("now", now)
                .update();
        });

        TurnView opening = new TurnView(
            openingTurnId, 0, "PARTNER", scenario.openingMessageEn(),
            null, null, null, null, null, null, null, now.toInstant().toString()
        );
        return new SessionDetailResponse(
            sessionId, scenario, "ACTIVE", 0, MAX_USER_TURNS, 0,
            List.of(opening), now.toInstant().toString(), now.toInstant().toString()
        );
    }

    public RespondResponse respond(String userId, String sessionId, RespondRequest request) {
        if (request == null || request.message() == null || request.message().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung phản hồi không được để trống.");
        }
        String message = request.message().trim();
        if (message.length() > MAX_MESSAGE_LENGTH) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung phản hồi tối đa 2500 ký tự.");
        }
        if (DictationDiff.tokens(message).isEmpty()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Nội dung phản hồi cần chứa ít nhất một từ hợp lệ.");
        }

        var receipt=receipts.key(userId,"TOMWORK",request.requestId(),sessionId+"|"+request.finish()+"|"+message);
        String previous=receipts.find(receipt);
        if(previous!=null) {
            var detail=getSession(userId,sessionId);
            var sent=detail.turns().stream().filter(t->t.id().equals(previous)).findFirst().orElseThrow();
            var reply=detail.turns().stream().filter(t->t.turnIndex()==sent.turnIndex()+1).findFirst().orElseThrow();
            return new RespondResponse(detail,sent,reply);
        }
        SessionRow session = loadOwnedSession(userId, sessionId);
        if (!"ACTIVE".equals(session.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Phiên hội thoại này đã kết thúc. Hãy bắt đầu phiên mới.");
        }
        ScenarioView scenario = findScenarioById(session.scenarioId());
        List<TurnView> history = loadTurns(session.id());

        int nextUserTurnNumber = session.turnCount() + 1;
        boolean finishRequested = Boolean.TRUE.equals(request.finish());
        boolean isFinalTurn = finishRequested || nextUserTurnNumber >= MAX_USER_TURNS;

        // Keep external AI HTTP call outside DB transaction.
        try (var ticket = aiBudget.reserve(userId, "TOMWORK", sessionId+"|"+nextUserTurnNumber, ai.aiAvailable())) {
            boolean aiPermit = ticket.allowed() && aiBudget.enter("user:" + userId, true);
            RoleplayEvaluation eval;
            try {
                eval = ai.evaluateAndReply(scenario, history, message, nextUserTurnNumber, isFinalTurn, aiPermit);
            } finally {
                if (aiPermit) {
                    aiBudget.exit();
                }
            }

            String userTurnId = AssessmentJson.id();
            String partnerTurnId = AssessmentJson.id();
            OffsetDateTime userTime = clock.instant().atOffset(ZoneOffset.UTC);
            OffsetDateTime partnerTime = userTime.plusSeconds(1);

            return tx.execute(status -> {
                SessionRow locked = db.sql("""
                    SELECT id, user_id, scenario_id, status, turn_count, avg_score, created_at, updated_at
                    FROM workplace.sessions
                    WHERE id = :id
                    FOR UPDATE
                    """)
                    .param("id", session.id())
                    .query(this::mapSessionRow)
                    .optional()
                    .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy phiên hội thoại."));

                if (!locked.userId().equals(userId)) {
                    throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền truy cập phiên hội thoại này.");
                }
                if (!"ACTIVE".equals(locked.status())) {
                    throw new ResponseStatusException(HttpStatus.CONFLICT, "Phiên hội thoại này đã kết thúc. Hãy bắt đầu phiên mới.");
                }

                Integer maxIndex = db.sql("SELECT COALESCE(MAX(turn_index), -1) FROM workplace.turns WHERE session_id = :id")
                    .param("id", locked.id())
                    .query(Integer.class)
                    .single();
                int userTurnIndex = maxIndex + 1;
                int partnerTurnIndex = maxIndex + 2;

                db.sql("""
                    INSERT INTO workplace.turns (
                        id, session_id, turn_index, speaker, message_en,
                        clarity_score, tone_score, vocab_score, overall_score,
                        feedback_vi, better_version_en, grading_mode, created_at
                    ) VALUES (
                        :id, :sessionId, :turnIndex, 'USER', :message,
                        :clarity, :tone, :vocab, :overall,
                        :feedback, :better, :mode, :createdAt
                    )
                    """)
                    .param("id", userTurnId)
                    .param("sessionId", locked.id())
                    .param("turnIndex", userTurnIndex)
                    .param("message", message)
                    .param("clarity", eval.clarityScore())
                    .param("tone", eval.toneScore())
                    .param("vocab", eval.vocabScore())
                    .param("overall", eval.overallScore())
                    .param("feedback", eval.feedbackVi())
                    .param("better", eval.betterVersionEn())
                    .param("mode", eval.gradingMode())
                    .param("createdAt", userTime)
                    .update();

                db.sql("""
                    INSERT INTO workplace.turns (id, session_id, turn_index, speaker, message_en, created_at)
                    VALUES (:id, :sessionId, :turnIndex, 'PARTNER', :message, :createdAt)
                    """)
                    .param("id", partnerTurnId)
                    .param("sessionId", locked.id())
                    .param("turnIndex", partnerTurnIndex)
                    .param("message", eval.partnerReplyEn())
                    .param("createdAt", partnerTime)
                    .update();

                int newTurnCount = locked.turnCount() + 1;
                int newAvgScore = db.sql("""
                    SELECT COALESCE(CAST(ROUND(AVG(overall_score)) AS integer), 0)
                    FROM workplace.turns
                    WHERE session_id = :id AND speaker = 'USER' AND overall_score IS NOT NULL
                    """)
                    .param("id", locked.id())
                    .query(Integer.class)
                    .single();
                String newStatus = (finishRequested || newTurnCount >= MAX_USER_TURNS) ? "COMPLETED" : "ACTIVE";

                db.sql("""
                    UPDATE workplace.sessions
                    SET status = :status, turn_count = :turnCount, avg_score = :avgScore, updated_at = :updatedAt
                    WHERE id = :id
                    """)
                    .param("status", newStatus)
                    .param("turnCount", newTurnCount)
                    .param("avgScore", newAvgScore)
                    .param("updatedAt", partnerTime)
                    .param("id", locked.id())
                    .update();

                List<TurnView> allTurns = loadTurns(locked.id());
                TurnView userTurn = allTurns.stream().filter(t -> t.id().equals(userTurnId)).findFirst().orElseThrow();
                TurnView partnerTurn = allTurns.stream().filter(t -> t.id().equals(partnerTurnId)).findFirst().orElseThrow();
                SessionDetailResponse detail = new SessionDetailResponse(
                    locked.id(),
                    scenario,
                    newStatus,
                    newTurnCount,
                    MAX_USER_TURNS,
                    newAvgScore,
                    allTurns,
                    locked.createdAt().toInstant().toString(),
                    partnerTime.toInstant().toString()
                );
                receipts.save(receipt,userTurnId);
                ticket.complete(eval.gradingMode());
                return new RespondResponse(detail, userTurn, partnerTurn);
            });
        }
    }

    public SessionHistoryResponse listMySessions(String userId, Integer limit) {
        int safeLimit = limit == null ? DEFAULT_HISTORY_LIMIT : Math.clamp(limit, 1, MAX_HISTORY_LIMIT);
        List<SessionSummaryView> items = db.sql("""
            SELECT s.id, s.scenario_id, sc.slug AS scenario_slug, sc.title AS scenario_title, sc.title_vi AS scenario_title_vi,
                   sc.industry, sc.difficulty, sc.role_user, sc.role_partner,
                   s.status, s.turn_count, s.avg_score, s.created_at, s.updated_at
            FROM workplace.sessions s
            JOIN workplace.scenarios sc ON sc.id = s.scenario_id
            WHERE s.user_id = :userId
            ORDER BY s.updated_at DESC, s.id DESC
            LIMIT :limit
            """)
            .param("userId", userId)
            .param("limit", safeLimit)
            .query((rs, rowNum) -> new SessionSummaryView(
                rs.getString("id"),
                rs.getString("scenario_id"),
                rs.getString("scenario_slug"),
                rs.getString("scenario_title"),
                rs.getString("scenario_title_vi"),
                rs.getString("industry"),
                rs.getString("difficulty"),
                rs.getString("role_user"),
                rs.getString("role_partner"),
                rs.getString("status"),
                rs.getInt("turn_count"),
                MAX_USER_TURNS,
                rs.getInt("avg_score"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant().toString(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant().toString()
            ))
            .list();
        return new SessionHistoryResponse(items);
    }

    public SessionDetailResponse getSession(String userId, String sessionId) {
        SessionRow session = loadOwnedSession(userId, sessionId);
        ScenarioView scenario = findScenarioById(session.scenarioId());
        List<TurnView> turns = loadTurns(session.id());
        return new SessionDetailResponse(
            session.id(),
            scenario,
            session.status(),
            session.turnCount(),
            MAX_USER_TURNS,
            session.avgScore(),
            turns,
            session.createdAt().toInstant().toString(),
            session.updatedAt().toInstant().toString()
        );
    }

    private SessionRow loadOwnedSession(String userId, String sessionId) {
        if (sessionId == null || sessionId.isBlank() || sessionId.length() > 26) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã phiên hội thoại không hợp lệ.");
        }
        SessionRow row = db.sql("""
            SELECT id, user_id, scenario_id, status, turn_count, avg_score, created_at, updated_at
            FROM workplace.sessions
            WHERE id = :id
            """)
            .param("id", sessionId.trim())
            .query(this::mapSessionRow)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy phiên hội thoại."));
        if (!row.userId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Bạn không có quyền truy cập phiên hội thoại này.");
        }
        return row;
    }

    private ScenarioView findActiveScenarioBySlug(String slug) {
        return db.sql("""
            SELECT id, slug, industry, difficulty, title, title_vi, role_user, role_partner,
                   situation_vi, opening_message_en, key_phrases_json, goal_vi
            FROM workplace.scenarios
            WHERE slug = :slug AND active = true
            """)
            .param("slug", slug)
            .query(this::mapScenario)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tình huống TomWork."));
    }

    private ScenarioView findScenarioById(String id) {
        return db.sql("""
            SELECT id, slug, industry, difficulty, title, title_vi, role_user, role_partner,
                   situation_vi, opening_message_en, key_phrases_json, goal_vi
            FROM workplace.scenarios
            WHERE id = :id
            """)
            .param("id", id)
            .query(this::mapScenario)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy tình huống TomWork."));
    }

    private List<TurnView> loadTurns(String sessionId) {
        return db.sql("""
            SELECT id, turn_index, speaker, message_en, clarity_score, tone_score, vocab_score,
                   overall_score, feedback_vi, better_version_en, grading_mode, created_at
            FROM workplace.turns
            WHERE session_id = :sessionId
            ORDER BY turn_index ASC
            """)
            .param("sessionId", sessionId)
            .query((rs, rowNum) -> new TurnView(
                rs.getString("id"),
                rs.getInt("turn_index"),
                rs.getString("speaker"),
                rs.getString("message_en"),
                rs.getObject("clarity_score", Integer.class),
                rs.getObject("tone_score", Integer.class),
                rs.getObject("vocab_score", Integer.class),
                rs.getObject("overall_score", Integer.class),
                rs.getString("feedback_vi"),
                rs.getString("better_version_en"),
                rs.getString("grading_mode"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant().toString()
            ))
            .list();
    }

    private SessionRow mapSessionRow(ResultSet rs, int rowNum) throws SQLException {
        return new SessionRow(
            rs.getString("id"),
            rs.getString("user_id"),
            rs.getString("scenario_id"),
            rs.getString("status"),
            rs.getInt("turn_count"),
            rs.getInt("avg_score"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class)
        );
    }

    private ScenarioView mapScenario(ResultSet rs, int rowNum) throws SQLException {
        return new ScenarioView(
            rs.getString("id"),
            rs.getString("slug"),
            rs.getString("industry"),
            rs.getString("difficulty"),
            rs.getString("title"),
            rs.getString("title_vi"),
            rs.getString("role_user"),
            rs.getString("role_partner"),
            rs.getString("situation_vi"),
            rs.getString("opening_message_en"),
            parseStringList(rs.getString("key_phrases_json")),
            rs.getString("goal_vi")
        );
    }

    private List<String> parseStringList(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return List.of();
        try {
            List<String> list = json.readValue(rawJson, STRING_LIST);
            return list == null ? List.of() : List.copyOf(list);
        } catch (Exception ex) {
            return List.of();
        }
    }
}
