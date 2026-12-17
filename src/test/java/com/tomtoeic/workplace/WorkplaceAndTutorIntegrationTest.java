package com.tomtoeic.workplace;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomtoeic.assessment.AssessmentJson;
import java.time.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Sql(scripts = "/workplace-test.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class WorkplaceAndTutorIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @MockitoBean(name = "learningClock") Clock clock;

    String user;
    String other;
    String testId;
    String groupId;
    String questionId;
    String submittedAttemptId;
    String draftAttemptId;
    Instant now = Instant.parse("2026-12-09T14:00:00Z");

    @BeforeEach
    void setup() {
        when(clock.instant()).thenAnswer(inv -> now);
        user = createUser();
        other = createUser();

        testId = AssessmentJson.id();
        groupId = AssessmentJson.id();
        questionId = AssessmentJson.id();
        submittedAttemptId = AssessmentJson.id();
        draftAttemptId = AssessmentJson.id();

        OffsetDateTime ts = now.atOffset(ZoneOffset.UTC);
        db.sql("""
            INSERT INTO exam.tests (id, slug, title, test_type, duration_minutes, is_premium, published, content_version)
            VALUES (:id, :slug, 'Tutor Synthetic Test', 'PART_DRILL', 15, false, true, 'v1')
            """)
            .param("id", testId)
            .param("slug", "tutor-qa-" + testId.toLowerCase(Locale.ROOT))
            .update();

        db.sql("""
            INSERT INTO exam.question_groups (id, test_id, content_version, source_key, part, position, instructions)
            VALUES (:id, :testId, 'v1', 'p5-1', 5, 0, 'Choose the best option.')
            """)
            .param("id", groupId)
            .param("testId", testId)
            .update();

        String optionsJson = "[{\"key\":\"A\",\"text\":\"efficient\"},{\"key\":\"B\",\"text\":\"efficiently\"},{\"key\":\"C\",\"text\":\"efficiency\"},{\"key\":\"D\",\"text\":\"efficiencies\"}]";
        db.sql("""
            INSERT INTO exam.questions (id, group_id, question_number, skill_tag, prompt, options, correct_key, explanation_vi)
            VALUES (:id, :groupId, 101, 'word_form', 'We built an ____ workflow for the team.', :options, 'A', 'Trước danh từ workflow cần tính từ efficient.')
            """)
            .param("id", questionId)
            .param("groupId", groupId)
            .param("options", optionsJson)
            .update();

        db.sql("""
            INSERT INTO exam.attempts (id, user_id, test_id, status, content_snapshot, request_id, started_at, expires_at, submitted_at)
            VALUES (:id, :userId, :testId, 'SUBMITTED', '{}', :reqId, :started, :expires, :submitted)
            """)
            .param("id", submittedAttemptId)
            .param("userId", user)
            .param("testId", testId)
            .param("reqId", UUID.randomUUID().toString())
            .param("started", ts)
            .param("expires", ts.plusMinutes(15))
            .param("submitted", ts.plusMinutes(5))
            .update();

        db.sql("""
            INSERT INTO exam.answers (id, attempt_id, question_id, selected_key, is_correct, flagged, updated_at)
            VALUES (:id, :attemptId, :questionId, 'B', false, false, :now)
            """)
            .param("id", AssessmentJson.id())
            .param("attemptId", submittedAttemptId)
            .param("questionId", questionId)
            .param("now", ts.plusMinutes(5))
            .update();

        db.sql("""
            INSERT INTO exam.attempts (id, user_id, test_id, status, content_snapshot, request_id, started_at, expires_at)
            VALUES (:id, :userId, :testId, 'IN_PROGRESS', '{}', :reqId, :started, :expires)
            """)
            .param("id", draftAttemptId)
            .param("userId", user)
            .param("testId", testId)
            .param("reqId", UUID.randomUUID().toString())
            .param("started", ts)
            .param("expires", ts.plusMinutes(15))
            .update();
    }

    @AfterEach
    void cleanup() {
        for (String u : List.of(user, other)) {
            db.sql("DELETE FROM workplace.exam_explanations WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM workplace.sessions WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM exam.attempts WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM auth.users WHERE id = :u").param("u", u).update();
        }
        db.sql("DELETE FROM exam.questions WHERE id = :id").param("id", questionId).update();
        db.sql("DELETE FROM exam.question_groups WHERE id = :id").param("id", groupId).update();
        db.sql("DELETE FROM exam.tests WHERE id = :id").param("id", testId).update();
    }

    private String createUser() {
        String id = AssessmentJson.id();
        db.sql("INSERT INTO auth.users(id, email, display_name, role) VALUES(:id, :email, 'TomWork Tester', 'USER')")
            .param("id", id)
            .param("email", id + "@example.com")
            .update();
        return id;
    }

    private ResultActions performGet(String path, String asUser) throws Exception {
        var req = get(path);
        if (asUser != null) req.with(jwt().jwt(j -> j.subject(asUser)));
        return mvc.perform(req);
    }

    private ResultActions performPost(String path, String asUser, Object body) throws Exception {
        var req = post(path);
        if (asUser != null) req.with(jwt().jwt(j -> j.subject(asUser)));
        if (body != null) req.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body));
        return mvc.perform(req);
    }

    private JsonNode parse(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    @Test
    void examTutorEnforcesAuthOwnershipSubmittedStatusAndCachesExplanation() throws Exception {
        String explainPath = "/api/exams/attempts/" + submittedAttemptId + "/questions/" + questionId + "/explain";

        // Guest -> 401
        performPost(explainPath, null, null).andExpect(status().isUnauthorized());

        // Another user -> 403
        performPost(explainPath, other, null).andExpect(status().isForbidden());

        // Unsubmitted attempt -> 400
        performPost("/api/exams/attempts/" + draftAttemptId + "/questions/" + questionId + "/explain", user, null)
            .andExpect(status().isBadRequest());

        // Unknown attempt / unknown question -> 404
        performPost("/api/exams/attempts/01JZZZZZZZZZZZZZZZZZZZZZZZ/questions/" + questionId + "/explain", user, null)
            .andExpect(status().isNotFound());
        performPost("/api/exams/attempts/" + submittedAttemptId + "/questions/01JZZZZZZZZZZZZZZZZZZZZZZZ/explain", user, null)
            .andExpect(status().isNotFound());

        // First call -> generates & stores heuristic explanation (cached = false)
        MvcResult first = performPost(explainPath, user, null)
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.cached").value(false))
            .andExpect(jsonPath("$.mode").value("heuristic"))
            .andExpect(jsonPath("$.selectedKey").value("B"))
            .andExpect(jsonPath("$.correctKey").value("A"))
            .andExpect(jsonPath("$.isCorrect").value(false))
            .andExpect(jsonPath("$.trapAnalysisVi").isNotEmpty())
            .andExpect(jsonPath("$.correctReasonVi").isNotEmpty())
            .andExpect(jsonPath("$.grammarTipVi").isNotEmpty())
            .andExpect(jsonPath("$.memoryHookVi").isNotEmpty())
            .andReturn();
        JsonNode firstBody = parse(first);

        // Second call -> returns cached row immediately (cached = true, same id)
        MvcResult second = performPost(explainPath, user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.cached").value(true))
            .andExpect(jsonPath("$.id").value(firstBody.path("id").asText()))
            .andExpect(jsonPath("$.trapAnalysisVi").value(firstBody.path("trapAnalysisVi").asText()))
            .andReturn();
        assertThat(parse(second).path("memoryHookVi").asText()).isEqualTo(firstBody.path("memoryHookVi").asText());

        long rowCount = db.sql("SELECT count(*) FROM workplace.exam_explanations WHERE attempt_id = :a AND question_id = :q")
            .param("a", submittedAttemptId)
            .param("q", questionId)
            .query(Long.class)
            .single();
        assertThat(rowCount).isEqualTo(1L);
    }

    @Test
    void scenariosCatalogListingAndFilteringAreAccurate() throws Exception {
        performGet("/api/workplace/scenarios", user)
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.aiAvailable").value(false))
            .andExpect(jsonPath("$.items.length()").value(6));

        performGet("/api/workplace/scenarios?industry=FINANCE", user)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].slug").value("finance-q3-budget-variance"));

        performGet("/api/workplace/scenarios?industry=UNKNOWN", user)
            .andExpect(status().isBadRequest());
    }

    @Test
    void scenariosEndpointIsPublicForGuests() throws Exception {
        performGet("/api/workplace/scenarios", null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(6));
    }

    @Test
    void roleplaySessionMultiTurnLifecycleOwnershipAndCompletionWorkEndToEnd() throws Exception {
        // Auth checks on private workplace routes
        performPost("/api/workplace/sessions", null, new WorkplaceModels.StartSessionRequest("it-production-outage-update"))
            .andExpect(status().isUnauthorized());
        performGet("/api/workplace/sessions/me", null)
            .andExpect(status().isUnauthorized());

        // Start session
        MvcResult created = performPost("/api/workplace/sessions", user, new WorkplaceModels.StartSessionRequest("it-production-outage-update"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.status").value("ACTIVE"))
            .andExpect(jsonPath("$.turnCount").value(0))
            .andExpect(jsonPath("$.maxTurns").value(4))
            .andExpect(jsonPath("$.turns.length()").value(1))
            .andExpect(jsonPath("$.turns[0].speaker").value("PARTNER"))
            .andReturn();
        String sessionId = parse(created).path("id").asText();

        // Ownership checks -> 403 for other user
        performGet("/api/workplace/sessions/" + sessionId, other).andExpect(status().isForbidden());
        performPost("/api/workplace/sessions/" + sessionId + "/respond", other, new WorkplaceModels.RespondRequest("Hello team", false))
            .andExpect(status().isForbidden());

        // Blank message -> 400
        performPost("/api/workplace/sessions/" + sessionId + "/respond", user, new WorkplaceModels.RespondRequest("   ", false))
            .andExpect(status().isBadRequest());

        // 4 user turns -> auto-completes on turn 4
        String[] replies = {
            "Thanks for flagging this. Roughly 15% of impacted users are seeing high latency, so I recommend an immediate rollback within 10 minutes as mitigation.",
            "The schema is backward-compatible so in-flight payments remain safe, and we expect estimated recovery under 300ms within 15 minutes.",
            "I will update enterprise support every 10 minutes and lead the root cause investigation once the rollback completes.",
            "Confirmed — I will circulate the full post-mortem with preventive safeguards by tomorrow at 9 AM."
        };
        for (int i = 0; i < replies.length; i++) {
            now = now.plusSeconds(30);
            String expectedStatus = (i == 3) ? "COMPLETED" : "ACTIVE";
            performPost("/api/workplace/sessions/" + sessionId + "/respond", user, new WorkplaceModels.RespondRequest(replies[i], false,"retry-"+i))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.session.status").value(expectedStatus))
                .andExpect(jsonPath("$.session.turnCount").value(i + 1))
                .andExpect(jsonPath("$.userTurn.speaker").value("USER"))
                .andExpect(jsonPath("$.userTurn.gradingMode").value("heuristic"))
                .andExpect(jsonPath("$.userTurn.overallScore").isNumber())
                .andExpect(jsonPath("$.userTurn.feedbackVi").isNotEmpty())
                .andExpect(jsonPath("$.userTurn.betterVersionEn").isNotEmpty())
                .andExpect(jsonPath("$.partnerTurn.speaker").value("PARTNER"))
                .andExpect(jsonPath("$.partnerTurn.messageEn").isNotEmpty());
        }

        // 5th turn on completed session -> 409 Conflict
        performPost("/api/workplace/sessions/" + sessionId + "/respond", user,
            new WorkplaceModels.RespondRequest(replies[3],false,"retry-3"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.session.turnCount").value(4));
        performPost("/api/workplace/sessions/" + sessionId + "/respond", user, new WorkplaceModels.RespondRequest("One more message", false))
            .andExpect(status().isConflict());

        // Early finish on a second session
        now = now.plusSeconds(60);
        String secondId = parse(
            performPost("/api/workplace/sessions", user, new WorkplaceModels.StartSessionRequest("meeting-scope-creep-pushback"))
                .andExpect(status().isCreated())
                .andReturn()
        ).path("id").asText();

        performPost("/api/workplace/sessions/" + secondId + "/respond", user,
            new WorkplaceModels.RespondRequest("We appreciate the priority. To protect quality assurance, let us move this to phase two next week.", true))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.session.status").value("COMPLETED"))
            .andExpect(jsonPath("$.session.turnCount").value(1));

        // History returns both sessions newest-first and isolates other user
        performGet("/api/workplace/sessions/me", user)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].id").value(secondId))
            .andExpect(jsonPath("$.items[1].id").value(sessionId));

        performGet("/api/workplace/sessions/me", other)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty());
    }
}
