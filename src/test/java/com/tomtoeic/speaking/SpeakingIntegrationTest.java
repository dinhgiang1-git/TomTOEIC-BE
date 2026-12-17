package com.tomtoeic.speaking;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomtoeic.assessment.AssessmentJson;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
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
@Sql(scripts = "/speaking-test.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class SpeakingIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @MockitoBean(name = "learningClock") Clock clock;

    String user;
    String other;
    Instant now = Instant.parse("2026-12-09T12:00:00Z");

    @BeforeEach
    void setup() {
        when(clock.instant()).thenAnswer(inv -> now);
        user = createUser("USER");
        other = createUser("USER");
    }

    @AfterEach
    void cleanup() {
        for (String u : List.of(user, other)) {
            db.sql("DELETE FROM speaking.attempts WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM analytics.learning_events WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM leaderboard.awards WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM leaderboard.activity_days WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM auth.users WHERE id = :u").param("u", u).update();
        }
    }

    private String createUser(String role) {
        String id = AssessmentJson.id();
        db.sql("INSERT INTO auth.users(id, email, display_name, role) VALUES(:id, :email, 'Speaking Learner', :role)")
            .param("id", id)
            .param("email", id + "@example.com")
            .param("role", role)
            .update();
        return id;
    }

    private ResultActions performGet(String path, String asUser) throws Exception {
        var req = get(path);
        if (asUser != null) req.with(jwt().jwt(j -> j.subject(asUser)));
        return mvc.perform(req);
    }

    private ResultActions performPost(String path, String asUser, Object body) throws Exception {
        var req = post(path)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(body));
        if (asUser != null) req.with(jwt().jwt(j -> j.subject(asUser)));
        return mvc.perform(req);
    }

    private JsonNode parseBody(MvcResult res) throws Exception {
        return json.readTree(res.getResponse().getContentAsString());
    }

    @Test
    void promptCatalogListingFilteringAndDetailAreAccurate() throws Exception {
        performGet("/api/speaking/prompts", user)
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.aiAvailable").value(false))
            .andExpect(jsonPath("$.items.length()").value(8));

        performGet("/api/speaking/prompts?taskType=DESCRIBE_PICTURE", user)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].taskType").value("DESCRIBE_PICTURE"))
            .andExpect(jsonPath("$.items[0].imageUrl").isNotEmpty());

        performGet("/api/speaking/prompts?taskType=INVALID_TASK", user)
            .andExpect(status().isBadRequest());

        performGet("/api/speaking/prompts/read-aloud-flight-boarding", user)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.slug").value("read-aloud-flight-boarding"))
            .andExpect(jsonPath("$.taskType").value("READ_ALOUD"))
            .andExpect(jsonPath("$.sampleAnswer").isNotEmpty())
            .andExpect(jsonPath("$.keyVocabulary.length()").value(7))
            .andExpect(jsonPath("$.prepSeconds").value(45))
            .andExpect(jsonPath("$.speakSeconds").value(45));

        performGet("/api/speaking/prompts/does-not-exist", user)
            .andExpect(status().isNotFound());
    }

    @Test
    void promptCatalogEndpointsArePublicForGuests() throws Exception {
        performGet("/api/speaking/prompts", null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(8));

        performGet("/api/speaking/prompts/read-aloud-flight-boarding", null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.slug").value("read-aloud-flight-boarding"));
    }

    @Test
    void attemptsAndHistoryRequireAuthentication() throws Exception {
        performPost(
            "/api/speaking/prompts/read-aloud-flight-boarding/attempts",
            null,
            new SpeakingModels.SubmitAttemptRequest("Good afternoon passengers", 12)
        ).andExpect(status().isUnauthorized());

        performGet("/api/speaking/attempts/me", null)
            .andExpect(status().isUnauthorized());
    }

    @Test
    void submitAttemptValidatesInputPersistsHeuristicScoreAndIsolatesHistory() throws Exception {
        // Invalid inputs -> 400
        performPost(
            "/api/speaking/prompts/read-aloud-flight-boarding/attempts",
            user,
            new SpeakingModels.SubmitAttemptRequest("   ", 20)
        ).andExpect(status().isBadRequest());

        performPost(
            "/api/speaking/prompts/read-aloud-flight-boarding/attempts",
            user,
            new SpeakingModels.SubmitAttemptRequest("Good afternoon", 0)
        ).andExpect(status().isBadRequest());

        performPost(
            "/api/speaking/prompts/read-aloud-flight-boarding/attempts",
            user,
            new SpeakingModels.SubmitAttemptRequest("Good afternoon", 301)
        ).andExpect(status().isBadRequest());

        performPost(
            "/api/speaking/prompts/unknown-prompt-slug/attempts",
            user,
            new SpeakingModels.SubmitAttemptRequest("Good afternoon passengers", 15)
        ).andExpect(status().isNotFound());

        // Valid submission 1: READ_ALOUD
        String readAloudTranscript = "Good afternoon, passengers on Flight 408 to Singapore. We are now ready to begin boarding at Gate 14. Please have your boarding pass and passport ready for inspection. Families with young children and priority members may board first. Once inside the cabin, please place large bags in the overhead bins and keep the aisles clear.";
        MvcResult firstRes = performPost(
            "/api/speaking/prompts/read-aloud-flight-boarding/attempts",
            user,
            new SpeakingModels.SubmitAttemptRequest(readAloudTranscript, 28,false,"retry-1")
        )
            .andExpect(status().isCreated())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.promptSlug").value("read-aloud-flight-boarding"))
            .andExpect(jsonPath("$.gradingMode").value("heuristic"))
            .andExpect(jsonPath("$.overallScore").isNumber())
            .andExpect(jsonPath("$.cefrLevel").isNotEmpty())
            .andExpect(jsonPath("$.feedbackVi").isNotEmpty())
            .andExpect(jsonPath("$.strengthsVi").isArray())
            .andExpect(jsonPath("$.improvementsVi").isArray())
            .andExpect(jsonPath("$.improvedSample").isNotEmpty())
            .andReturn();
        performPost("/api/speaking/prompts/read-aloud-flight-boarding/attempts",user,
            new SpeakingModels.SubmitAttemptRequest(readAloudTranscript,28,false,"retry-1"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.gradingMode").value("heuristic"));
        performPost("/api/speaking/prompts/read-aloud-flight-boarding/attempts",user,
            new SpeakingModels.SubmitAttemptRequest("Changed text",28,false,"retry-1"))
            .andExpect(status().isConflict());

        JsonNode firstAttempt = parseBody(firstRes);
        assertThat(firstAttempt.path("overallScore").asInt()).isBetween(160, 200);
        assertThat(firstAttempt.path("wordsPerMinute").asInt()).isBetween(100, 150);

        // Valid attempt 2 (later timestamp): EXPRESS_OPINION
        now = now.plusSeconds(120);
        String opinionTranscript = "In my opinion, remote work is better because it eliminates commuting and improves productivity. First, employees feel refreshed and meet deadlines. For example, saving travel time supports work-life balance.";
        MvcResult secondRes = performPost(
            "/api/speaking/prompts/express-opinion-remote-work/attempts",
            user,
            new SpeakingModels.SubmitAttemptRequest(opinionTranscript, 25)
        )
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.taskType").value("EXPRESS_OPINION"))
            .andReturn();
        JsonNode secondAttempt = parseBody(secondRes);

        // History returns newest first + accurate summary stats
        performGet("/api/speaking/attempts/me", user)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(2))
            .andExpect(jsonPath("$.items[0].id").value(secondAttempt.path("id").asText()))
            .andExpect(jsonPath("$.items[1].id").value(firstAttempt.path("id").asText()))
            .andExpect(jsonPath("$.summary.totalAttempts").value(2))
            .andExpect(jsonPath("$.summary.bestOverallScore").value(
                Math.max(firstAttempt.path("overallScore").asInt(), secondAttempt.path("overallScore").asInt())
            ));

        // Filter history by slug
        performGet("/api/speaking/attempts/me?slug=read-aloud-flight-boarding", user)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].promptSlug").value("read-aloud-flight-boarding"))
            .andExpect(jsonPath("$.summary.totalAttempts").value(1));

        // Isolation: other user sees empty history
        performGet("/api/speaking/attempts/me", other)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty())
            .andExpect(jsonPath("$.summary.totalAttempts").value(0));

        // Verify Speaking telemetry & leaderboard rewards were recorded for passing attempts
        long speakingEvents = db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id = :u AND domain = 'SPEAKING' AND event_type = 'SPEAKING_ATTEMPT'")
            .param("u", user).query(Long.class).single();
        assertThat(speakingEvents).isEqualTo(2);
        long speakingAwards = db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id = :u AND kind = 'SPEAKING'")
            .param("u", user).query(Long.class).single();
        assertThat(speakingAwards).isGreaterThanOrEqualTo(1);
    }
}
