package com.tomtoeic;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminMonitoringIntegrationTest {
    private static final String ORIGIN = "http://localhost:3000";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;

    private String registerAndGetToken(String email, String displayName) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/register")
                .header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password-123\",\"displayName\":\"" + displayName + "\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }

    @Test
    void monitoringEndpointRequiresAdminAndReturnsStructuredSnapshot() throws Exception {
        String email = "monitor-" + UUID.randomUUID() + "@example.com";
        String bearer = "Bearer " + registerAndGetToken(email, "Monitor Admin");

        mvc.perform(get("/api/admin/monitoring?days=7").header("Authorization", bearer))
            .andExpect(status().isForbidden());

        db.sql("UPDATE auth.users SET role = 'ADMIN' WHERE email = :email")
            .param("email", email)
            .update();

        mvc.perform(get("/api/admin/monitoring?days=7").header("Authorization", bearer))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.windowDays").value(7))
            .andExpect(jsonPath("$.accounts.total").isNumber())
            .andExpect(jsonPath("$.accounts.activeSessions").isNumber())
            .andExpect(jsonPath("$.engagement.totalEvents").isNumber())
            .andExpect(jsonPath("$.dailySeries.length()").value(7))
            .andExpect(jsonPath("$.contentInventory.speakingPromptsPublished").isNumber())
            .andExpect(jsonPath("$.recentOrders").isArray())
            .andExpect(jsonPath("$.topLearners").isArray());
    }

    @Test
    void overviewSupportsSearchAndFilters() throws Exception {
        String adminEmail = "filter-admin-" + UUID.randomUUID() + "@example.com";
        String learnerEmail = "searchable-learner-" + UUID.randomUUID() + "@example.com";
        String bearer = "Bearer " + registerAndGetToken(adminEmail, "Admin Filter");
        registerAndGetToken(learnerEmail, "Searchable Learner");

        db.sql("UPDATE auth.users SET role = 'ADMIN' WHERE email = :email")
            .param("email", adminEmail)
            .update();

        mvc.perform(get("/api/admin/overview")
                .param("q", "searchable-learner")
                .param("role", "USER")
                .param("status", "ACTIVE")
                .param("tier", "FREE")
                .header("Authorization", bearer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalFiltered").value(1))
            .andExpect(jsonPath("$.recent[0].email").value(learnerEmail))
            .andExpect(jsonPath("$.recent[0].tier").value("FREE"))
            .andExpect(jsonPath("$.recent[0].events30d").isNumber());

        // Wildcard characters % and _ must be escaped in LIKE query.
        mvc.perform(get("/api/admin/overview")
                .param("q", "%_")
                .header("Authorization", bearer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalFiltered").value(0))
            .andExpect(jsonPath("$.recent.length()").value(0));
    }

    @Test
    void dailySeriesAggregatesSignupsEventsAndPaidOrdersInSql() throws Exception {
        String adminEmail = "series-admin-" + UUID.randomUUID() + "@example.com";
        String learnerEmail = "series-learner-" + UUID.randomUUID() + "@example.com";
        String bearer = "Bearer " + registerAndGetToken(adminEmail, "Series Admin");
        registerAndGetToken(learnerEmail, "Series Learner");
        db.sql("UPDATE auth.users SET role = 'ADMIN' WHERE email = :email").param("email", adminEmail).update();
        String learnerId = db.sql("SELECT id FROM auth.users WHERE email = :email").param("email", learnerEmail).query(String.class).single();

        String eventId = com.github.f4b6a3.ulid.UlidCreator.getMonotonicUlid().toString();
        String orderId = com.github.f4b6a3.ulid.UlidCreator.getMonotonicUlid().toString();
        try {
            db.sql("""
                INSERT INTO analytics.learning_events(id, user_id, event_type, domain, content_id, is_correct, occurred_at)
                VALUES(:id, :uid, 'VOCAB_REVIEW', 'VOCABULARY', :cid, true, CURRENT_TIMESTAMP)
                """).param("id", eventId).param("uid", learnerId).param("cid", eventId).update();

            db.sql("""
                INSERT INTO billing.orders(id, user_id, plan_code, amount_vnd, provider, provider_order_code, status, paid_at, created_at, expires_at)
                VALUES(:id, :uid, 'PRO_MONTHLY', 149000, 'PAYOS', :code, 'PAID', CURRENT_TIMESTAMP, CURRENT_TIMESTAMP, CURRENT_TIMESTAMP)
                """).param("id", orderId).param("uid", learnerId).param("code", "ORD-" + orderId).update();

            var res = mvc.perform(get("/api/admin/monitoring?days=3").header("Authorization", bearer))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.dailySeries.length()").value(3))
                .andReturn();
            var series = json.readTree(res.getResponse().getContentAsString()).path("dailySeries");
            var todayBucket = series.get(series.size() - 1);
            org.assertj.core.api.Assertions.assertThat(todayBucket.path("signups").asLong()).isGreaterThanOrEqualTo(2L);
            org.assertj.core.api.Assertions.assertThat(todayBucket.path("activeLearners").asLong()).isGreaterThanOrEqualTo(1L);
            org.assertj.core.api.Assertions.assertThat(todayBucket.path("learningEvents").asLong()).isGreaterThanOrEqualTo(1L);
            org.assertj.core.api.Assertions.assertThat(todayBucket.path("paidOrders").asLong()).isGreaterThanOrEqualTo(1L);
            org.assertj.core.api.Assertions.assertThat(todayBucket.path("revenueVnd").asLong()).isGreaterThanOrEqualTo(149000L);
        } finally {
            db.sql("DELETE FROM analytics.learning_events WHERE id = :id").param("id", eventId).update();
            db.sql("DELETE FROM billing.orders WHERE id = :id").param("id", orderId).update();
        }
    }
}
