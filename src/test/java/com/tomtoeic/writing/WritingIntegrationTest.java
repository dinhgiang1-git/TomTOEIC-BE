package com.tomtoeic.writing;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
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
import org.springframework.test.web.servlet.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = "app.analytics.strict=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class WritingIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired WritingPromptStore store;

    @MockitoBean(name = "learningClock") Clock clock;
    @MockitoBean(name = "leaderboardClock") Clock leaderboardClock;

    String user, other, admin;
    Instant now = Instant.parse("2026-12-09T17:00:01Z");

    @BeforeEach
    void seed() {
        when(clock.instant()).thenAnswer(i -> now);
        when(leaderboardClock.instant()).thenAnswer(i -> now);
        user = account("USER");
        other = account("USER");
        admin = account("ADMIN");
    }

    String account(String role) {
        String id = AssessmentJson.id();
        db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Writing test',:role)")
            .param("id", id).param("email", id + "@example.com").param("role", role).update();
        return id;
    }

    @AfterEach
    void cleanup() {
        for (String u : List.of(user, other, admin)) {
            db.sql("DELETE FROM writing.jobs WHERE user_id=:u").param("u", u).update();
            db.sql("DELETE FROM writing.attempts WHERE user_id=:u").param("u", u).update();
            db.sql("DELETE FROM analytics.learning_events WHERE user_id=:u").param("u", u).update();
            db.sql("DELETE FROM leaderboard.awards WHERE user_id=:u").param("u", u).update();
            db.sql("DELETE FROM leaderboard.activity_days WHERE user_id=:u").param("u", u).update();
            db.sql("DELETE FROM auth.users WHERE id=:u").param("u", u).update();
        }
        db.sql("DELETE FROM writing.prompts WHERE slug LIKE 'writing-qa-%'").update();
    }

    JsonNode body(MvcResult r) throws Exception {
        return json.readTree(r.getResponse().getContentAsString());
    }

    ResultActions send(String method, String path, String as, JsonNode in) throws Exception {
        var req = switch (method) {
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "DELETE" -> delete(path);
            default -> get(path);
        };
        if (as != null) req.with(jwt().jwt(j -> j.subject(as)));
        if (in != null) req.contentType(MediaType.APPLICATION_JSON).content(in.toString());
        return mvc.perform(req);
    }

    public static ObjectNode fixture(ObjectMapper json, String slug) {
        var n = json.createObjectNode()
            .put("slug", slug)
            .put("title", "Synthetic writing fixture")
            .put("taskType", "EMAIL_REPLY")
            .put("instructions", "Reply to this synthetic prompt about rescheduling Thursday's project meeting to Friday and sharing delivery metrics.")
            .put("minWords", 50)
            .put("maxWords", 150)
            .put("timeLimitSeconds", 60)
            .put("published", true)
            .put("sourceUrl", "https://example.com/test-source")
            .put("rightsNote", "Synthetic isolated fixture only")
            .put("sampleAnswer", "Dear Team,\n\nThank you for your email. Could we reschedule Thursday's meeting to Friday at 10:00 AM? I will share the updated metrics in advance.\n\nBest regards,\nMinh");
        n.putArray("rubric")
            .addObject()
            .put("key", "meaning")
            .put("label", "Meaning")
            .put("weight", 100)
            .put("description", "Answer the prompt.");
        return n;
    }

    ObjectNode input(long rev, String text) {
        return json.createObjectNode()
            .put("requestId", UUID.randomUUID().toString())
            .put("expectedRevision", rev)
            .put("text", text)
            .put("locale", "vi");
    }

    JsonNode start(String slug) throws Exception {
        return body(send("POST", "/api/writing/" + slug + "/attempts", user, input(0, ""))
            .andExpect(status().isOk()).andReturn());
    }

    @Test
    void catalogPaginationDuplicateSlugAndCmsValidationWorkCleanly() throws Exception {
        send("GET", "/api/writing", null, null).andExpect(status().isUnauthorized());
        send("GET", "/api/writing", user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty())
            .andExpect(jsonPath("$.gradingAvailable").value(true))
            .andExpect(jsonPath("$.aiAvailable").value(false));
        send("GET", "/api/admin/writing/prompts", user, null).andExpect(status().isForbidden());

        var draft = fixture(json, "writing-qa-cms");
        ((ObjectNode) draft.path("rubric").get(0)).put("weight", 99);
        send("POST", "/api/admin/writing/prompts/import", admin, draft).andExpect(status().isBadRequest());
        assertThat(db.sql("SELECT count(*) FROM writing.prompts").query(Long.class).single()).isZero();

        ((ObjectNode) draft.path("rubric").get(0)).put("weight", 100);
        var created = body(send("POST", "/api/admin/writing/prompts/import", admin, draft)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("inserted"))
            .andReturn());
        String id = created.path("prompt").path("id").asText();
        send("POST", "/api/admin/writing/prompts/import", admin, draft)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.outcome").value("unchanged"));

        // Duplicate slug on create must return 409 Conflict with clean message, not 500
        send("POST", "/api/admin/writing/prompts", admin, fixture(json, "writing-qa-cms"))
            .andExpect(status().isConflict());

        // Create second prompt and verify pagination metadata
        send("POST", "/api/admin/writing/prompts", admin, fixture(json, "writing-qa-cms-2"))
            .andExpect(status().isCreated());
        send("GET", "/api/admin/writing/prompts?page=0&size=1", admin, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.page").value(0))
            .andExpect(jsonPath("$.size").value(1))
            .andExpect(jsonPath("$.total").value(2));

        draft.put("title", "Changed").put("expectedVersion", 0);
        send("PUT", "/api/admin/writing/prompts/" + id, admin, draft)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.version").value(1));
        send("PUT", "/api/admin/writing/prompts/" + id, admin, draft).andExpect(status().isConflict());
        draft.put("taskType", "PHOTO_SENTENCE").put("expectedVersion", 1);
        send("PUT", "/api/admin/writing/prompts/" + id, admin, draft).andExpect(status().isBadRequest());
    }

    @Test
    void autosaveSnapshotSubmissionGradedJobTelemetryAndRewardsAreIdempotent() throws Exception {
        var prompt = store.create(fixture(json, "writing-qa-submit"));
        var startReq = input(0, "");
        var a = body(send("POST", "/api/writing/writing-qa-submit/attempts", user, startReq)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.prompt.sampleAnswer").doesNotExist())
            .andReturn());
        String id = a.path("id").asText();
        String path = "/api/writing/attempts/" + id;

        send("POST", "/api/writing/writing-qa-submit/attempts", user, startReq)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.id").value(id));
        send("POST", "/api/writing/writing-qa-submit/attempts", user, input(0, ""))
            .andExpect(status().isConflict());
        send("GET", path, other, null).andExpect(status().isNotFound());

        var save = input(0, "My private draft.");
        send("PUT", path, user, save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        send("PUT", path, user, save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        send("PUT", path, user, input(0, "Stale")).andExpect(status().isConflict());
        send("PUT", path, user, save.deepCopy().put("text", "Changed same UUID")).andExpect(status().isConflict());

        var edit = fixture(json, "writing-qa-submit")
            .put("instructions", "Changed prompt")
            .put("expectedVersion", 0);
        store.update(prompt.path("id").asText(), edit);
        store.archive(prompt.path("id").asText());
        send("GET", path, user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.prompt.instructions").value(
                "Reply to this synthetic prompt about rescheduling Thursday's project meeting to Friday and sharing delivery metrics."
            ));

        String strongEmail = """
            Dear Hannah,

            Thank you for your email regarding Thursday's project meeting. Unfortunately, I need to reschedule our session because our operations team is running an important warehouse audit on Thursday afternoon.

            However, I am available on Friday at either 10:00 AM or 2:30 PM. Please let me know which time slot works better for you and your manager.

            In addition, I can confirm that the updated delivery metrics and a video meeting link will be emailed ahead of schedule.

            Best regards,
            Minh
            """;

        now = now.plusSeconds(30);
        var submit = input(1, strongEmail);
        var receipt = body(send("POST", path + "/submit", user, submit)
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("SUBMITTED"))
            .andExpect(jsonPath("$.job.status").value("COMPLETED"))
            .andExpect(jsonPath("$.job.gradingMode").value("heuristic"))
            .andExpect(jsonPath("$.job.completedAt").isNotEmpty())
            .andExpect(jsonPath("$.job.reason").isEmpty())
            .andExpect(jsonPath("$.job.overallScore").value(org.hamcrest.Matchers.greaterThanOrEqualTo(100)))
            .andExpect(jsonPath("$.job.result.wordCountStatus").value("IN_RANGE"))
            .andExpect(jsonPath("$.job.result.pointsAwarded").value(1))
            .andExpect(jsonPath("$.job.result.feedbackVi").isNotEmpty())
            .andExpect(jsonPath("$.job.result.strengthsVi").isArray())
            .andExpect(jsonPath("$.job.result.improvementsVi").isArray())
            .andExpect(jsonPath("$.job.result.improvedSample").isNotEmpty())
            .andReturn());

        // Exact retry is idempotent: same receipt, still 1 job, 1 event, 1 leaderboard award
        assertThat(body(send("POST", path + "/submit", user, submit).andExpect(status().isAccepted()).andReturn()))
            .isEqualTo(receipt);
        send("POST", path + "/submit", user, input(1, "Changed")).andExpect(status().isConflict());

        String jobId = receipt.path("job").path("id").asText();
        send("GET", "/api/writing/jobs/" + jobId, other, null).andExpect(status().isNotFound());
        send("GET", "/api/writing/jobs/" + jobId, user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("COMPLETED"))
            .andExpect(jsonPath("$.gradingMode").value("heuristic"))
            .andExpect(jsonPath("$.result.overallScore").value(receipt.path("job").path("overallScore").asInt()));

        assertThat(db.sql("SELECT count(*) FROM writing.jobs WHERE user_id=:u").param("u", user).query(Long.class).single())
            .isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND domain='WRITING' AND event_type='WRITING_SUBMIT'")
            .param("u", user).query(Long.class).single()).isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u AND kind='WRITING'")
            .param("u", user).query(Long.class).single()).isEqualTo(1);

        send("GET", "/api/writing/history", other, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items").isEmpty());
        send("GET", "/api/writing/history", user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.items[0].text").value(strongEmail))
            .andExpect(jsonPath("$.items[0].job.status").value("COMPLETED"))
            .andExpect(jsonPath("$.items[0].job.result.wordCountStatus").value("IN_RANGE"));
    }

    @Test
    void shortWeakSubmissionGradesBelowThresholdAndDoesNotAwardLeaderboardPoints() throws Exception {
        store.create(fixture(json, "writing-qa-short"));
        var a = start("writing-qa-short");
        String path = "/api/writing/attempts/" + a.path("id").asText();

        send("POST", path + "/submit", user, input(0, "My short answer."))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.job.status").value("COMPLETED"))
            .andExpect(jsonPath("$.job.result.wordCountStatus").value("UNDER"))
            .andExpect(jsonPath("$.job.overallScore").value(org.hamcrest.Matchers.lessThan(100)))
            .andExpect(jsonPath("$.job.result.pointsAwarded").value(0));

        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u").param("u", user).query(Long.class).single())
            .isZero();
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND domain='WRITING' AND is_correct=false")
            .param("u", user).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void expirationOnlySubmitsPreviouslySavedDraftAndRejectsLateReplacement() throws Exception {
        store.create(fixture(json, "writing-qa-expiry"));
        var a = start("writing-qa-expiry");
        String path = "/api/writing/attempts/" + a.path("id").asText();

        send("PUT", path, user, input(0, "Saved before deadline.")).andExpect(status().isOk());
        now = now.plusSeconds(60);
        send("PUT", path, user, input(1, "Late edit")).andExpect(status().isConflict());
        send("GET", path, user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("EXPIRED"));
        send("POST", path + "/submit", user, input(1, "Late new text"))
            .andExpect(status().isAccepted())
            .andExpect(jsonPath("$.text").value("Saved before deadline."))
            .andExpect(jsonPath("$.job.status").value("COMPLETED"));
    }

    @Test
    void blankExpiredDraftAndBadInputNeverCreateAJob() throws Exception {
        store.create(fixture(json, "writing-qa-blank"));
        var a = start("writing-qa-blank");
        String path = "/api/writing/attempts/" + a.path("id").asText();

        send("POST", path + "/submit", user, input(0, "   ")).andExpect(status().isBadRequest());
        send("PUT", path, user, input(0, "x".repeat(10001))).andExpect(status().isBadRequest());
        send("POST", path + "/submit", user, input(0, "text").put("locale", "xx")).andExpect(status().isBadRequest());
        now = now.plusSeconds(60);
        send("POST", path + "/submit", user, input(0, "Only late text")).andExpect(status().isBadRequest());
        assertThat(db.sql("SELECT count(*) FROM writing.jobs WHERE user_id=:u").param("u", user).query(Long.class).single())
            .isZero();
    }

    @Test
    void legacyWaitingProviderJobStillSerializesBackwardCompatibly() throws Exception {
        var prompt = store.create(fixture(json, "writing-qa-legacy"));
        var a = start("writing-qa-legacy");
        String attemptId = a.path("id").asText();
        String jobId = AssessmentJson.id();
        db.sql("UPDATE writing.attempts SET status='SUBMITTED', text='Legacy text' WHERE id=:id")
            .param("id", attemptId).update();
        db.sql("INSERT INTO writing.jobs(id,attempt_id,user_id,status,locale,created_at) VALUES(:id,:attempt,:user,'WAITING_PROVIDER','vi',:now)")
            .param("id", jobId)
            .param("attempt", attemptId)
            .param("user", user)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .update();

        send("GET", "/api/writing/jobs/" + jobId, user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("WAITING_PROVIDER"))
            .andExpect(jsonPath("$.reason").value("PROVIDER_NOT_CONFIGURED"))
            .andExpect(jsonPath("$.result").isEmpty());
    }
}
