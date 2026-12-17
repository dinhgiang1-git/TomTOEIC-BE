package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.grammar.GrammarAiBudget;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.billing.webhook-secret=test-payos-webhook-secret-32bytes",
    "app.billing.stub-mode=true"
})
@Sql(scripts = {"/billing-test.sql", "/db/migration/V38__premium_periods.sql", "/db/migration/V44__growth_monetization_v3.sql"},
     executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class GrowthMonetizationV3IntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired LearningPolicy policy;
    @Autowired AiUsage ledger;
    @Autowired ContentAccess content;
    @Autowired EntitlementService entitlements;
    @Autowired GrammarAiBudget budget;

    @MockitoBean(name = "learningClock") Clock clock;

    private Instant now;
    private String user;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-12-17T03:00:00Z"); // 10:00 VN
        when(clock.instant()).thenAnswer(inv -> now);
        user = UlidCreator.getMonotonicUlid().toString();
        db.sql("""
            INSERT INTO auth.users(id,email,display_name,role)
            VALUES(:id,:email,'Learner V3','USER')
            """).param("id", user).param("email", user + "@test.local").update();
    }

    @Test
    @Transactional
    void weightedAiCreditsEnforceFeatureWeightsAndRefundFailedWalletDraws() throws Exception {
        boolean prev = policy.creditsV3;
        policy.creditsV3 = true;
        try {
            // Free user starts with 15 credits/day
            var initial = policy.usage(user);
            assertThat(initial.policyVersion()).isEqualTo(3);
            assertThat(initial.credits().dailyLimit()).isEqualTo(15);
            assertThat(initial.credits().remaining()).isEqualTo(15);

            // Spend 1 (GRAMMAR) + 2 (TRANSLATE) + 3 (SPEAKING) + 4 (WRITING) = 10 credits -> 5 left
            try (var t = ledger.reserve(user, "GRAMMAR", "g1")) { assertThat(t.allowed()).isTrue(); t.completeGrade("correct", "ok"); }
            try (var t = ledger.reserve(user, "TRANSLATE", "t1")) { assertThat(t.allowed()).isTrue(); t.complete("ai"); }
            try (var t = ledger.reserve(user, "SPEAKING", "s1")) { assertThat(t.allowed()).isTrue(); t.complete("ai"); }
            try (var t = ledger.reserve(user, "WRITING", "w1")) { assertThat(t.allowed()).isTrue(); t.complete("ai"); }
            assertThat(policy.usage(user).credits().dailyUsed()).isEqualTo(10);
            assertThat(policy.usage(user).credits().remaining()).isEqualTo(5);

            // Another WRITING (4 pts) leaves 1 credit
            try (var t = ledger.reserve(user, "WRITING", "w2")) { assertThat(t.allowed()).isTrue(); t.complete("ai"); }
            assertThat(policy.usage(user).credits().remaining()).isEqualTo(1);

            // TRANSLATE (2 pts) denied because only 1 credit remains, but GRAMMAR (1 pt) succeeds
            try (var t = ledger.reserve(user, "TRANSLATE", "t2")) { assertThat(t.allowed()).isFalse(); }
            try (var t = ledger.reserve(user, "GRAMMAR", "g2")) { assertThat(t.allowed()).isTrue(); t.completeGrade("correct", "ok"); }
            assertThat(policy.usage(user).credits().remaining()).isZero();

            // Purchase AI_TOPUP_500 -> does not alter subscription tier, adds 500 reserve points
            JsonNode order = createAndPay(user, "AI_TOPUP_500");
            assertThat(order.path("planType").asText()).isEqualTo("TOPUP");
            assertThat(order.path("creditAmount").asInt()).isEqualTo(500);
            assertThat(entitlements.of(user).canAccessPremiumExams()).isFalse();
            assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(500);
            assertThat(policy.usage(user).credits().remaining()).isEqualTo(500);

            // Failed/released draw from Top-up wallet refunds atomically
            try (var t = ledger.reserve(user, "WRITING", "w-fail")) {
                assertThat(t.allowed()).isTrue();
                assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(496);
                // Do not call complete("ai") -> close() releases and refunds 4 points
            }
            assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(500);

            // Completed draw from Top-up wallet persists deduction
            try (var t = ledger.reserve(user, "WRITING", "w-ok")) {
                assertThat(t.allowed()).isTrue();
                t.complete("ai");
            }
            assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(496);
        } finally {
            policy.creditsV3 = prev;
        }
    }

    @Test
    @Transactional
    void sprintPassGrants420CreditsAndAutoApplies19kUpgradeDiscountOnce() throws Exception {
        boolean prev = policy.creditsV3;
        policy.creditsV3 = true;
        try {
            // Buy Sprint 7D (19,000 VND)
            JsonNode sprintOrder = createAndPay(user, "PREMIUM_SPRINT_7D");
            assertThat(sprintOrder.path("amountVnd").asInt()).isEqualTo(19000);
            assertThat(entitlements.of(user).canAccessPremiumExams()).isTrue();

            var usage = policy.usage(user);
            assertThat(usage.policyVersion()).isEqualTo(3);
            assertThat(usage.credits().dailyLimit()).isEqualTo(180);
            assertThat(usage.credits().periodLimit()).isEqualTo(420); // 7 days * 60/day

            // Within 7 days, plans show 19k Sprint upgrade credit on Quarterly & Yearly
            now = now.plus(Duration.ofDays(3));
            MvcResult plansRes = mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(user))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sprintCredit.eligible").value(true))
                .andExpect(jsonPath("$.sprintCredit.discountVnd").value(19000))
                .andReturn();
            JsonNode plans = json.readTree(plansRes.getResponse().getContentAsString()).path("plans");
            JsonNode quarterly = findPlan(plans, "PREMIUM_QUARTERLY");
            JsonNode yearly = findPlan(plans, "PREMIUM_YEARLY");
            assertThat(quarterly.path("upgradeDiscountVnd").asInt()).isEqualTo(19000);
            assertThat(quarterly.path("effectivePriceVnd").asInt()).isEqualTo(130000);
            assertThat(yearly.path("effectivePriceVnd").asInt()).isEqualTo(380000);

            // Upgrading to Quarterly charges 130,000 VND (19k discount) and consumes the Sprint credit
            JsonNode upgraded = createAndPay(user, "PREMIUM_QUARTERLY");
            assertThat(upgraded.path("amountVnd").asInt()).isEqualTo(130000);
            assertThat(upgraded.path("discountVnd").asInt()).isEqualTo(19000);

            // Credit can only be redeemed once
            mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(user))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.sprintCredit.eligible").value(false));
        } finally {
            policy.creditsV3 = prev;
        }
    }

    @Test
    @Transactional
    void dailyUnlockPassUnlocksOneLockedLessonFor24HoursAndResetsAtVnMidnight() throws Exception {
        db.sql("INSERT INTO billing.content_access(kind,content_id,slug,locked,free_alternative) VALUES('video','pass-vid-1','vid-1',true,'free-vid')").update();
        db.sql("INSERT INTO billing.content_access(kind,content_id,slug,locked,free_alternative) VALUES('video','pass-vid-2','vid-2',true,'free-vid')").update();

        // Initially locked & 1 pass available
        mvc.perform(get("/api/listening/videos/pass-vid-1").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isForbidden());
        mvc.perform(get("/api/billing/passes").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.remainingToday").value(1));

        // Redeem Daily Pass for pass-vid-1
        mvc.perform(post("/api/billing/passes/unlock")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"video\",\"contentId\":\"pass-vid-1\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.contentId").value("pass-vid-1"))
            .andExpect(jsonPath("$.passes.remainingToday").value(0));

        // Now pass-vid-1 passes check and is no longer locked
        content.check(user, "video", "pass-vid-1", false);
        assertThat(content.locked(user, "video")).doesNotContain("pass-vid-1").contains("pass-vid-2");

        // Second unlock same VN day is rejected with 409 CONFLICT
        mvc.perform(post("/api/billing/passes/unlock")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"kind\":\"video\",\"contentId\":\"pass-vid-2\"}"))
            .andExpect(status().isConflict());

        // Next VN day resets pass allowance
        now = now.plus(Duration.ofHours(16)); // crosses 00:00 VN
        mvc.perform(get("/api/billing/passes").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.remainingToday").value(1));

        // After 24h total from unlock, pass-vid-1 locks again
        now = now.plus(Duration.ofHours(9));
        assertThat(content.locked(user, "video")).contains("pass-vid-1");
    }

    @Test
    void priorityLanesAllowMoreThanTwoConcurrentCallsAndCostEstimatorWorks() {
        assertThat(ProviderMeter.estimateVnd("gemini-2.5-flash-lite", 1800, 800)).isCloseTo(13.0, org.assertj.core.data.Offset.offset(0.1));
        assertThat(ProviderMeter.estimateVnd("gpt-4o", 1800, 800)).isGreaterThan(300.0);

        List<Thread> workers = new ArrayList<>();
        int[] acquired = {0};
        Object lock = new Object();
        for (int i = 0; i < 4; i++) {
            String id = "user:burst-" + i;
            Thread t = new Thread(() -> {
                if (budget.enter(id, true)) {
                    try {
                        synchronized (lock) { acquired[0]++; }
                        Thread.sleep(50);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                    } finally {
                        budget.exit();
                    }
                }
            });
            workers.add(t);
            t.start();
        }
        for (Thread t : workers) {
            try { t.join(5000); } catch (InterruptedException ignored) {}
        }
        assertThat(acquired[0]).isEqualTo(4);
    }

    @Test
    @Transactional
    void quarterlyPlusMonthlyStacksEndDateAndExposesPaidThroughWithoutResettingCredits() throws Exception {
        boolean prev = policy.creditsV3;
        policy.creditsV3 = true;
        try {
            Instant start = now;
            createAndPay(user, "PREMIUM_QUARTERLY"); // 90d
            try (var t = ledger.reserve(user, "WRITING", "q-w1")) { assertThat(t.allowed()).isTrue(); t.complete("ai"); }
            assertThat(policy.usage(user).credits().periodUsed()).isEqualTo(4);

            // Day 20: buy PREMIUM_MONTHLY (30d) on top of Quarterly -> stacked day 90..120
            now = start.plus(Duration.ofDays(20));
            createAndPay(user, "PREMIUM_MONTHLY");

            var ent = entitlements.of(user);
            assertThat(ent.activeUntil()).isEqualTo(start.plus(Duration.ofDays(90)));
            assertThat(ent.paidThrough()).isEqualTo(start.plus(Duration.ofDays(120)));
            // Buying Monthly does NOT reset current Quarterly period usage
            assertThat(policy.usage(user).credits().periodUsed()).isEqualTo(4);

            // Day 91: transitions smoothly into Monthly subscription with fresh 1800 AI credits
            now = start.plus(Duration.ofDays(91));
            var nextEnt = entitlements.of(user);
            assertThat(nextEnt.activeUntil()).isEqualTo(start.plus(Duration.ofDays(120)));
            assertThat(nextEnt.paidThrough()).isEqualTo(start.plus(Duration.ofDays(120)));
            assertThat(policy.usage(user).planCode()).isEqualTo("PREMIUM_MONTHLY");
            assertThat(policy.usage(user).credits().periodLimit()).isEqualTo(1800);
            assertThat(policy.usage(user).credits().periodUsed()).isZero();
        } finally {
            policy.creditsV3 = prev;
        }
    }

    @Test
    @Transactional
    void sprint7dIsBlockedForActivePremiumAndLimitedToOncePerAccount() throws Exception {
        // Active Premium cannot buy Sprint 7D
        createAndPay(user, "PREMIUM_QUARTERLY");
        mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sprintOfferEligible").value(false));
        mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PREMIUM_SPRINT_7D\"}"))
            .andExpect(status().isConflict());

        // New user can buy Sprint 7D once, but NOT a second time after expiry
        String secondUser = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Sprint Once','USER')")
            .param("id", secondUser).param("email", secondUser + "@test.local").update();
        createAndPay(secondUser, "PREMIUM_SPRINT_7D");
        now = now.plus(Duration.ofDays(10)); // Sprint expired -> back to Free
        assertThat(entitlements.of(secondUser).canAccessPremiumExams()).isFalse();
        mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(secondUser))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sprintOfferEligible").value(false));
        mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(secondUser)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PREMIUM_SPRINT_7D\"}"))
            .andExpect(status().isConflict());
    }

    @Test
    @Transactional
    void pendingOrderReuseSwitchingPlansAndManualCancelPreserveSprintCredit() throws Exception {
        createAndPay(user, "PREMIUM_SPRINT_7D");

        // Open Quarterly order (130k with 19k Sprint credit)
        MvcResult first = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PREMIUM_QUARTERLY\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.amountVnd").value(130000))
            .andReturn();
        String quarterlyOrderId = json.readTree(first.getResponse().getContentAsString()).path("id").asText();

        // Clicking Quarterly again reuses the exact same PENDING order (no duplicate QR)
        MvcResult second = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PREMIUM_QUARTERLY\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        assertThat(json.readTree(second.getResponse().getContentAsString()).path("id").asText()).isEqualTo(quarterlyOrderId);

        // Switching to Yearly auto-cancels Quarterly PENDING and keeps full 19k Sprint discount (380k)
        MvcResult yearlyRes = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PREMIUM_YEARLY\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.amountVnd").value(380000))
            .andExpect(jsonPath("$.discountVnd").value(19000))
            .andReturn();
        String yearlyOrderId = json.readTree(yearlyRes.getResponse().getContentAsString()).path("id").asText();

        mvc.perform(get("/api/billing/orders/" + quarterlyOrderId).with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Manually cancelling Yearly frees Sprint credit again
        mvc.perform(post("/api/billing/orders/" + yearlyOrderId + "/cancel").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));
        mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.sprintCredit.eligible").value(true));
    }

    @Test
    @Transactional
    void multipleTopupPurchasesConsolidateLeftoverCreditsWithoutStranding() throws Exception {
        boolean prev = policy.creditsV3;
        policy.creditsV3 = true;
        try {
            // Exhaust Free 15 credits
            for (int i = 0; i < 3; i++) {
                try (var t = ledger.reserve(user, "WRITING", "free-" + i)) { t.complete("ai"); }
            }
            try (var t = ledger.reserve(user, "SPEAKING", "free-s")) { t.complete("ai"); }
            assertThat(policy.usage(user).credits().remaining()).isZero();

            // Buy first Top-up (500), simulate 2 leftover points remaining
            createAndPay(user, "AI_TOPUP_500");
            db.sql("UPDATE billing.ai_credit_wallets SET remaining_points = 2 WHERE user_id = :u")
                .param("u", user).update();
            assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(2);

            // Buy second Top-up (500) -> consolidates into 1 active wallet of 502 points
            createAndPay(user, "AI_TOPUP_500");
            assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(502);
            Integer activeWallets = db.sql("SELECT count(*) FROM billing.ai_credit_wallets WHERE user_id=:u AND remaining_points>0")
                .param("u", user).query(Integer.class).single();
            assertThat(activeWallets).isEqualTo(1);

            // Writing (4 pts) succeeds cleanly without stranding leftover points
            try (var t = ledger.reserve(user, "WRITING", "topup-w")) {
                assertThat(t.allowed()).isTrue();
                t.complete("ai");
            }
            assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(498);
        } finally {
            policy.creditsV3 = prev;
        }
    }

    @Test
    @Transactional
    void adminCanRevokeSubscriptionAndCreditWallet() throws Exception {
        String adminId = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Admin Revoke','ADMIN')")
            .param("id", adminId).param("email", adminId + "@test.local").update();

        createAndPay(user, "PREMIUM_MONTHLY");
        createAndPay(user, "AI_TOPUP_500");
        assertThat(entitlements.of(user).canAccessPremiumExams()).isTrue();
        assertThat(policy.usage(user).credits().topupRemaining()).isEqualTo(500);

        String subId = db.sql("SELECT id FROM billing.subscriptions WHERE user_id=:u LIMIT 1")
            .param("u", user).query(String.class).single();
        String walletId = db.sql("SELECT id FROM billing.ai_credit_wallets WHERE user_id=:u AND remaining_points>0 LIMIT 1")
            .param("u", user).query(String.class).single();

        mvc.perform(post("/api/admin/billing/subscriptions/" + subId + "/revoke")
                .with(jwt().jwt(j -> j.subject(adminId).claim("role", "ADMIN"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.subscription.status").value("REVOKED"))
            .andExpect(jsonPath("$.entitlement.tier").value("FREE"));
        assertThat(entitlements.of(user).canAccessPremiumExams()).isFalse();

        mvc.perform(post("/api/admin/billing/wallets/" + walletId + "/revoke")
                .with(jwt().jwt(j -> j.subject(adminId).claim("role", "ADMIN"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.revokedPoints").value(500))
            .andExpect(jsonPath("$.remainingTopupPoints").value(0));
        assertThat(policy.usage(user).credits().topupRemaining()).isZero();
    }

    private JsonNode createAndPay(String uid, String planCode) throws Exception {
        MvcResult created = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(uid)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"" + planCode + "\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        String orderId = json.readTree(created.getResponse().getContentAsString()).path("id").asText();
        MvcResult paid = mvc.perform(post("/api/billing/orders/" + orderId + "/simulate-pay")
                .with(jwt().jwt(j -> j.subject(uid))))
            .andExpect(status().isOk())
            .andReturn();
        return json.readTree(paid.getResponse().getContentAsString());
    }

    private static JsonNode findPlan(JsonNode plans, String code) {
        for (JsonNode p : plans) {
            if (code.equals(p.path("code").asText())) return p;
        }
        throw new AssertionError("Plan not found: " + code);
    }
}
