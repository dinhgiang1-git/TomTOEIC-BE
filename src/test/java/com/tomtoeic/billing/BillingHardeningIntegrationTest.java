package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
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
@Sql(scripts = "/billing-test.sql",
     executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class BillingHardeningIntegrationTest {
    private static final String WEBHOOK_SECRET = "test-payos-webhook-secret-32bytes";

    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired EntitlementService entitlements;
    @Autowired LearningPolicy policy;
    @Autowired AiUsage ledger;
    @Autowired BillingService billingService;
    @Autowired BillingFulfillmentService fulfillmentService;
    @Autowired BillingAccountLedger accountLedger;
    @Autowired BillingProperties properties;
    @Autowired ContentAccess contentAccess;
    @Autowired BillingAdminService adminService;
    @Autowired BillingAnalyticsService analyticsService;
    @Autowired GrowthService growthService;
    @Autowired PlatformTransactionManager txManager;

    @MockitoBean(name = "learningClock") Clock clock;

    private Instant now;
    private final List<String> createdUsers = new ArrayList<>();
    private final List<String> createdOrderCodes = new ArrayList<>();

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-12-18T03:00:00Z");
        when(clock.instant()).thenAnswer(inv -> now);
    }

    @AfterEach
    void tearDown() {
        for (String code : createdOrderCodes) {
            db.sql("DELETE FROM billing.webhook_events WHERE order_code = :c").param("c", code).update();
        }
        createdOrderCodes.clear();
        for (String u : createdUsers) {
            db.sql("DELETE FROM billing.gift_passes WHERE owner_user_id = :u OR redeemed_by_user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.referrals WHERE referrer_user_id = :u OR referee_user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.referral_codes WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.ai_usage WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.ai_credit_wallets WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.subscriptions WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.orders WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM analytics.learning_events WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM auth.users WHERE id = :u").param("u", u).update();
        }
        createdUsers.clear();
    }

    private String createUser(String displayName) {
        String id = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id, email, display_name, role, created_at) VALUES(:id, :email, :name, 'USER', :at)")
            .param("id", id)
            .param("email", id + "@hardening.local")
            .param("name", displayName)
            .param("at", now.atOffset(ZoneOffset.UTC))
            .update();
        createdUsers.add(id);
        return id;
    }

    private String signedWebhook(String providerOrderCode, Integer amountVnd, String dataCode) {
        ObjectNode data = json.createObjectNode()
            .put("orderCode", Long.parseLong(providerOrderCode))
            .put("description", "TOMTOEIC HARDENING")
            .put("code", dataCode);
        if (amountVnd != null) {
            data.put("amount", amountVnd);
        }
        String signature = PayOsPaymentGateway.signData(data, WEBHOOK_SECRET);
        ObjectNode root = json.createObjectNode()
            .put("code", dataCode)
            .put("desc", "00".equals(dataCode) ? "success" : "failed")
            .put("success", "00".equals(dataCode))
            .put("signature", signature);
        root.set("data", data);
        return root.toString();
    }

    @Test
    void webhookRejectsNullAmountPersistsAuditAndHandlesLateSettledCancelledOrder() throws Exception {
        String user = createUser("Webhook Hardening");
        MvcResult created = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(user)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PRO_MONTHLY\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        JsonNode order = json.readTree(created.getResponse().getContentAsString());
        String orderId = order.path("id").asText();
        String orderCode = order.path("providerOrderCode").asText();
        createdOrderCodes.add(orderCode);

        // Order codes come from billing.order_code_seq (>= 1_000_000_000_000L)
        assertThat(Long.parseLong(orderCode)).isGreaterThanOrEqualTo(1_000_000_000_000L);

        // Signed webhook with NULL amount MUST be rejected with 400 and audited in billing.webhook_events
        String nullAmountPayload = signedWebhook(orderCode, null, "00");
        mvc.perform(post("/api/billing/webhooks/payos")
                .contentType(MediaType.APPLICATION_JSON)
                .content(nullAmountPayload))
            .andExpect(status().isBadRequest());
        assertThat(entitlements.of(user).canAccessPremiumExams()).isFalse();

        List<String> statusesAfterNull = db.sql("""
                SELECT status FROM billing.webhook_events
                WHERE order_code = :code
                ORDER BY received_at ASC
                """).param("code", orderCode).query(String.class).list();
        assertThat(statusesAfterNull).containsExactly("REJECTED_AMOUNT");

        // Cancel the PENDING order
        mvc.perform(post("/api/billing/orders/" + orderId + "/cancel")
                .with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("CANCELLED"));

        // Late-settled verified paid webhook arrives for CANCELLED order -> 200 LATE_SETTLED_RECONCILE + audit row
        String latePaidPayload = signedWebhook(orderCode, 149000, "00");
        mvc.perform(post("/api/billing/webhooks/payos")
                .contentType(MediaType.APPLICATION_JSON)
                .content(latePaidPayload))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.received").value(true))
            .andExpect(jsonPath("$.processed").value(false))
            .andExpect(jsonPath("$.status").value("LATE_SETTLED_RECONCILE"))
            .andExpect(jsonPath("$.orderId").value(orderId));

        assertThat(entitlements.of(user).canAccessPremiumExams()).isFalse();
        record AuditRow(String status, String errorNote) {}
        List<AuditRow> audits = db.sql("""
                SELECT status, error_note FROM billing.webhook_events
                WHERE order_code = :code
                ORDER BY id ASC
                """).param("code", orderCode)
            .query((rs, i) -> new AuditRow(rs.getString("status"), rs.getString("error_note")))
            .list();
        assertThat(audits).hasSize(2);
        assertThat(audits.get(1).status()).isEqualTo("LATE_SETTLED_RECONCILE");
        assertThat(audits.get(1).errorNote()).contains(orderId).contains("149000");
    }

    @Test
    void createOrderCallsPaymentGatewayOutsideAnyDatabaseTransaction() {
        String user = createUser("No Tx Http User");
        AtomicBoolean txActiveDuringGatewayCall = new AtomicBoolean(true);

        PaymentGateway spyGateway = new PaymentGateway() {
            @Override
            public CreatePaymentResult createPaymentLink(CreatePaymentRequest request) {
                txActiveDuringGatewayCall.set(TransactionSynchronizationManager.isActualTransactionActive());
                return new CreatePaymentResult(
                    "PAYOS",
                    String.valueOf(request.orderCode()),
                    "https://pay.payos.vn/web/" + request.orderCode(),
                    "000201MOCKQR",
                    true
                );
            }

            @Override
            public VerifiedWebhook verifyWebhook(String rawBody, String headerSignature) {
                throw new UnsupportedOperationException();
            }

            @Override
            public boolean isStubMode() {
                return true;
            }
        };

        BillingService serviceWithSpy = new BillingService(
            db,
            spyGateway,
            entitlements,
            properties,
            policy,
            contentAccess,
            clock,
            txManager,
            accountLedger,
            fulfillmentService,
            adminService,
            analyticsService
        );

        var order = serviceWithSpy.createOrder(user, "PRO_MONTHLY");
        assertThat(txActiveDuringGatewayCall.get())
            .as("PaymentGateway.createPaymentLink must run OUTSIDE any active DB transaction")
            .isFalse();
        assertThat(order.status()).isEqualTo("PENDING");
        assertThat(Long.parseLong(order.providerOrderCode())).isGreaterThanOrEqualTo(1_000_000_000_000L);
    }

    @Test
    void mintGiftPassesRetriesOnDuplicateKeyWithoutAbortingTransaction() {
        String user = createUser("Gift Collision User");
        String existingCode = "GFT-COLLID";
        db.sql("""
                INSERT INTO billing.gift_passes(
                    id, code, owner_user_id, source_order_id, pass_type,
                    duration_days, status, expires_at, created_at
                ) VALUES (
                    :id, :code, :owner, NULL, 'FRIEND_GIFT_7D',
                    7, 'AVAILABLE', :exp, :at
                )
                """)
            .param("id", UlidCreator.getMonotonicUlid().toString())
            .param("code", existingCode)
            .param("owner", user)
            .param("exp", now.plus(Duration.ofDays(90)).atOffset(ZoneOffset.UTC))
            .param("at", now.atOffset(ZoneOffset.UTC))
            .update();

        AtomicInteger attempts = new AtomicInteger();
        String freshCode = "GFT-UNIQUE";
        TransactionTemplate tx = new TransactionTemplate(txManager);
        tx.executeWithoutResult(status -> fulfillmentService.mintGiftPasses(
            user,
            null,
            "FRIEND_GIFT_7D",
            7,
            1,
            90,
            now,
            prefix -> attempts.incrementAndGet() <= 2 ? existingCode : freshCode
        ));

        assertThat(attempts.get()).isEqualTo(3);
        List<String> codes = db.sql("SELECT code FROM billing.gift_passes WHERE owner_user_id = :u ORDER BY code")
            .param("u", user).query(String.class).list();
        assertThat(codes).containsExactly(existingCode, freshCode);
    }

    @Test
    void aiUsageSupportsMultiWalletDebitReapsExpiredHoldsAndCompletesSlightlyLateHeldTickets() {
        boolean prevV3 = policy.creditsV3;
        policy.creditsV3 = true;
        try {
            String user = createUser("Wallet Hardening User");

            // Exhaust free 15 credits/day
            for (int i = 0; i < 3; i++) {
                try (var t = ledger.reserve(user, "WRITING", "exhaust-" + i)) {
                    assertThat(t.allowed()).isTrue();
                    t.complete("ai");
                }
            }
            try (var t = ledger.reserve(user, "SPEAKING", "exhaust-s")) {
                assertThat(t.allowed()).isTrue();
                t.complete("ai");
            }
            assertThat(policy.usage(user).credits().remaining()).isZero();

            // Seed two active wallets: Wallet A (2 pts, expires in 5d) and Wallet B (10 pts, expires in 30d)
            String walletA = UlidCreator.getMonotonicUlid().toString();
            String walletB = UlidCreator.getMonotonicUlid().toString();
            insertWallet(walletA, user, 2, now.plus(Duration.ofDays(5)));
            insertWallet(walletB, user, 10, now.plus(Duration.ofDays(30)));

            // 1) Multi-wallet debit for WRITING (4 pts): drains 2 from A and 2 from B; close() refunds BOTH atomically
            try (var t = ledger.reserve(user, "WRITING", "multi-refund")) {
                assertThat(t.allowed()).isTrue();
                assertThat(walletRemaining(walletA)).isEqualTo(0);
                assertThat(walletRemaining(walletB)).isEqualTo(8);
                // Do NOT call complete -> close() refunds both wallets
            }
            assertThat(walletRemaining(walletA)).isEqualTo(2);
            assertThat(walletRemaining(walletB)).isEqualTo(10);

            // 2) Simulated crash (leaked HELD ticket without close()): reaper refunds BOTH wallets after expires_at
            var leaked = ledger.reserve(user, "WRITING", "leaked-hold");
            assertThat(leaked.allowed()).isTrue();
            assertThat(walletRemaining(walletA)).isEqualTo(0);
            assertThat(walletRemaining(walletB)).isEqualTo(8);
            // Before expiry: reaper does nothing
            assertThat(ledger.reapExpiredHeldReservations()).isZero();
            assertThat(walletRemaining(walletA)).isEqualTo(0);
            assertThat(walletRemaining(walletB)).isEqualTo(8);

            // Advance clock past 180s expiry -> reaper transitions to RELEASED and refunds both wallets
            now = now.plusSeconds(181);
            assertThat(ledger.reapExpiredHeldReservations()).isEqualTo(1);
            assertThat(walletRemaining(walletA)).isEqualTo(2);
            assertThat(walletRemaining(walletB)).isEqualTo(10);
            String leakedState = db.sql("SELECT state FROM billing.ai_usage WHERE id = :id")
                .param("id", leaked.id()).query(String.class).single();
            assertThat(leakedState).isEqualTo("RELEASED");
            // Calling close() later on already-reaped ticket must NOT double-refund!
            leaked.close();
            assertThat(walletRemaining(walletA)).isEqualTo(2);
            assertThat(walletRemaining(walletB)).isEqualTo(10);

            // 3) Slightly late completion: expires_at just passed before reaper ran -> complete("ai") still succeeds!
            try (var slow = ledger.reserve(user, "WRITING", "slow-ai-call")) {
                assertThat(slow.allowed()).isTrue();
                assertThat(walletRemaining(walletA)).isEqualTo(0);
                assertThat(walletRemaining(walletB)).isEqualTo(8);
                now = now.plusSeconds(200);
                slow.complete("ai");
            }
            assertThat(walletRemaining(walletA)).isEqualTo(0);
            assertThat(walletRemaining(walletB)).isEqualTo(8);
            assertThat(ledger.reapExpiredHeldReservations()).isZero();
        } finally {
            policy.creditsV3 = prevV3;
        }
    }

    @Test
    void concurrentReferralQualificationEnforcesReferrer90DayAnnualCapWithoutDeadlock() throws Exception {
        String referrer = createUser("Cap Referrer");
        String refCode = growthService.ensureReferralCode(referrer);

        // Seed 12 already-qualified referrals = 84 days earned in last year (only 6 days left under 90-day cap)
        for (int i = 0; i < 12; i++) {
            String pastReferee = createUser("Past Referee " + i);
            db.sql("""
                    INSERT INTO billing.referrals(
                        id, referrer_user_id, referee_user_id, referral_code, status,
                        referrer_reward_days, referee_reward_days, qualified_at, created_at
                    ) VALUES (
                        :id, :r, :e, :c, 'QUALIFIED', 7, 3, :at, :at
                    )
                    """)
                .param("id", UlidCreator.getMonotonicUlid().toString())
                .param("r", referrer)
                .param("e", pastReferee)
                .param("c", refCode)
                .param("at", now.minus(Duration.ofDays(10)).atOffset(ZoneOffset.UTC))
                .update();
        }

        // Prepare 2 new referees with pending referrals and completed study activity
        String referee1 = createUser("Concurrent Referee 1");
        String referee2 = createUser("Concurrent Referee 2");
        growthService.applyReferral(referee1, refCode);
        growthService.applyReferral(referee2, refCode);
        for (String ref : List.of(referee1, referee2)) {
            db.sql("""
                    INSERT INTO analytics.learning_events(id, user_id, domain, event_type, content_id, skill_tag, is_correct, occurred_at)
                    VALUES(:id, :u, 'GRAMMAR', 'GRAMMAR_GRADE', 'lesson-cap', 'tenses', true, :at)
                    """)
                .param("id", UlidCreator.getMonotonicUlid().toString())
                .param("u", ref)
                .param("at", now.atOffset(ZoneOffset.UTC))
                .update();
        }

        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch start = new CountDownLatch(1);
        try (var pool = Executors.newFixedThreadPool(2)) {
            Callable<GrowthService.ReferralActionResponse> task1 = () -> {
                ready.countDown();
                start.await();
                return growthService.qualifyReferral(referee1);
            };
            Callable<GrowthService.ReferralActionResponse> task2 = () -> {
                ready.countDown();
                start.await();
                return growthService.qualifyReferral(referee2);
            };
            Future<GrowthService.ReferralActionResponse> f1 = pool.submit(task1);
            Future<GrowthService.ReferralActionResponse> f2 = pool.submit(task2);
            ready.await();
            start.countDown();
            var r1 = f1.get();
            var r2 = f2.get();

            assertThat(r1.qualified()).isTrue();
            assertThat(r2.qualified()).isTrue();
            assertThat(r1.referrerRewardDays() + r2.referrerRewardDays()).isEqualTo(6);
        }

        Integer totalEarned = db.sql("""
                SELECT COALESCE(SUM(referrer_reward_days), 0)
                FROM billing.referrals
                WHERE referrer_user_id = :r AND status = 'QUALIFIED'
                """).param("r", referrer).query(Integer.class).single();
        assertThat(totalEarned).isEqualTo(GrowthService.REFERRER_ANNUAL_CAP_DAYS);
    }

    private void insertWallet(String walletId, String userId, int points, Instant expiresAt) {
        db.sql("""
                INSERT INTO billing.ai_credit_wallets(
                    id, user_id, order_id, source, initial_points, remaining_points, expires_at, created_at
                ) VALUES (
                    :id, :u, NULL, 'TOPUP', :pts, :pts, :exp, :at
                )
                """)
            .param("id", walletId)
            .param("u", userId)
            .param("pts", points)
            .param("exp", expiresAt.atOffset(ZoneOffset.UTC))
            .param("at", now.atOffset(ZoneOffset.UTC))
            .update();
    }

    private int walletRemaining(String walletId) {
        return db.sql("SELECT remaining_points FROM billing.ai_credit_wallets WHERE id = :id")
            .param("id", walletId)
            .query(Integer.class)
            .single();
    }
}
