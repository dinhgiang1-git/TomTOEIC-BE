package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies fail-closed behavior when app.billing.stub-mode is NOT configured and PayOS keys are missing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = "app.billing.stub-mode=")
@Sql(scripts = "/billing-test.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class BillingFailClosedDefaultIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired BillingProperties properties;

    String user;
    String orderId;

    @BeforeEach
    void setUp() {
        user = UlidCreator.getMonotonicUlid().toString();
        orderId = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id, email, display_name, role) VALUES(:id, :email, 'Fail Closed User', 'USER')")
            .param("id", user)
            .param("email", user + "@example.com")
            .update();
        Instant now = Instant.now();
        db.sql("""
                INSERT INTO billing.orders(
                    id, user_id, plan_code, amount_vnd, provider, provider_order_code, status, created_at, expires_at
                ) VALUES (
                    :id, :u, 'PRO_MONTHLY', 149000, 'PAYOS', :code, 'PENDING', :now, :exp
                )
                """)
            .param("id", orderId)
            .param("u", user)
            .param("code", "FAIL_CLOSED_" + orderId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("exp", now.plusSeconds(1800).atOffset(ZoneOffset.UTC))
            .update();
    }

    @AfterEach
    void tearDown() {
        db.sql("DELETE FROM billing.subscriptions WHERE user_id = :u").param("u", user).update();
        db.sql("DELETE FROM billing.orders WHERE user_id = :u").param("u", user).update();
        db.sql("DELETE FROM auth.users WHERE id = :u").param("u", user).update();
    }

    @Test
    void unsetStubModeWithMissingPayOsKeysStaysFailClosedAndBlocksSimulatePay() throws Exception {
        assertThat(properties.stubMode()).isNull();
        assertThat(properties.isStubModeEnabled()).isFalse();
        assertThat(properties.isLivePayOsConfigured()).isFalse();

        mvc.perform(get("/api/billing/plans"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stubMode").value(false));

        mvc.perform(post("/api/billing/orders/" + orderId + "/simulate-pay")
                .with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isForbidden());

        mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content(json.createObjectNode().put("planCode", "PRO_MONTHLY").toString()))
            .andExpect(status().isServiceUnavailable());
    }
}
