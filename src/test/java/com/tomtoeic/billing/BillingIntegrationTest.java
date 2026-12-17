package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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
import org.springframework.test.web.servlet.ResultActions;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
    "app.billing.webhook-secret=test-payos-webhook-secret-32bytes",
    "app.billing.stub-mode=true"
})
@Sql(scripts = "/billing-test.sql", executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class BillingIntegrationTest {
    private static final String WEBHOOK_SECRET = "test-payos-webhook-secret-32bytes";

    @Test
    @org.springframework.transaction.annotation.Transactional
    @Sql("/db/migration/V38__premium_periods.sql")
    void versionIsPurchasedOnceAndResetsAtActivationTime() throws Exception {
        policy.sellNew=true;
        policy.enforce=true;
        try {
            var start=now;
            var order=readBody(call("POST","/api/billing/orders",user,json.createObjectNode().put("planCode","PREMIUM_YEARLY"))
                .andExpect(status().isCreated()).andReturn());
            policy.sellNew=false;
            call("POST","/api/billing/orders/"+order.path("id").asText()+"/simulate-pay",user,null).andExpect(status().isOk());
            var usage=policy.usage(user);
            assertThat(usage.policyVersion()).isEqualTo(2);
            assertThat(usage.study().periodLimit()).isEqualTo(600);
            assertThat(usage.translation().periodLimit()).isEqualTo(360);
            try(var t=ledger.reserve(user,"GRAMMAR","same")){t.completeGrade("partial","Tip");}
            assertThat(ledger.grade(user,"same")).isPresent();
            assertThat(ledger.grade(other,"same")).isEmpty();
            assertThat(policy.usage(user).study().periodUsed()).isOne();
            now=start.plus(Duration.ofDays(30));
            assertThat(policy.usage(user).study().periodUsed()).isZero();
            assertThat(ledger.grade(user,"same")).isEmpty();
            now=start.plus(Duration.ofDays(360));
            assertThat(policy.usage(user).study().periodLimit()).isEqualTo(100);
            assertThat(policy.usage(user).translation().periodLimit()).isEqualTo(60);
            now=start.plus(Duration.ofDays(365));
            assertThat(policy.usage(user).planCode()).isEqualTo("FREE");
        } finally {policy.sellNew=false;policy.enforce=false;}
    }

    @Test void usageEndpointOnlyShowsOwnBalances() throws Exception {
        mvc.perform(get("/api/billing/usage")).andExpect(status().isUnauthorized());
        try(var t=ledger.reserve(user,"SPEAKING","a")){t.complete("ai");}
        call("GET","/api/billing/usage",user,null).andExpect(status().isOk())
            .andExpect(jsonPath("$.study.remaining").value(4))
            .andExpect(jsonPath("$.translation.remaining").value(80))
            .andExpect(jsonPath("$.orders").doesNotExist());
        call("GET","/api/billing/usage",other,null).andExpect(status().isOk())
            .andExpect(jsonPath("$.study.remaining").value(5));
    }

    @Autowired ContentAccess content;

    @Test void contentDefaultsProtectVideoAndAllowContinuationOnlyForOpenedContent() throws Exception {
        db.sql("INSERT INTO billing.content_access(kind,content_id,slug,locked) VALUES('video','paid-video','lesson',true)").update();
        try {
            String path="/api/listening/videos/paid-video";
            mvc.perform(get(path)).andExpect(status().isForbidden());
            mvc.perform(get(path+"/transcript").with(jwt().jwt(j->j.subject(user)))).andExpect(status().isForbidden());
            mvc.perform(post(path+"/cues/one/hint")).andExpect(status().isForbidden());
            call("POST","/api/admin/billing/grant",admin,json.createObjectNode()
                .put("userId",user).put("planCode","PRO_MONTHLY")).andExpect(status().isCreated());
            now=now.plus(Duration.ofDays(30)).minusSeconds(60);
            content.check(user,"video","paid-video",true);
            now=now.plusSeconds(60);
            assertThat(entitlements.of(user).canAccessPremiumExams()).isFalse();
            content.check(user,"video","paid-video",false);
            assertThat(content.locked(user,"video")).isEmpty();
            assertThat(content.locked(other,"video")).contains("paid-video");
            now=now.plus(Duration.ofHours(24));
            assertThat(content.locked(user,"video")).contains("paid-video");
            mvc.perform(get(path).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isForbidden());
        } finally {
            db.sql("DELETE FROM billing.content_access WHERE content_id='paid-video'").update();
        }
    }

    @Test void contentRolloutHonorsCohortAndDirectUrls() throws Exception {
        var from=policy.from;
        int percent=policy.percent;
        boolean enabled=content.enabled;
        db.sql("INSERT INTO billing.content_access(kind,content_id,slug,locked,free_alternative) VALUES('grammar','test-rule','b1/locked',true,'b1/free')").update();
        try {
            content.enabled=true;
            policy.from="2020-01-01T00:00:00Z";
            policy.percent=100;
            call("GET","/api/billing/plans",user,null).andExpect(status().isOk())
                .andExpect(jsonPath("$.library[0].premium").value(1))
                .andExpect(jsonPath("$.library[0].free").value(0))
                .andExpect(jsonPath("$.freeTerms.studyDaily").value(5));
            content.enabled=false;
            call("GET","/api/billing/plans",user,null)
                .andExpect(jsonPath("$.library[0].free").value(1));
            content.enabled=true;
            mvc.perform(get("/api/billing/access").with(jwt().jwt(j->j.subject(user))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].freeAlternative").value("b1/free"));
            mvc.perform(get("/api/grammar/books/b1/lessons/locked/patterns").with(jwt().jwt(j->j.subject(user))))
                .andExpect(status().isForbidden());
            mvc.perform(get("/api/grammar/books/b1/lessons/locked")).andExpect(status().isForbidden());
            policy.percent=0;
            mvc.perform(get("/api/billing/access").with(jwt().jwt(j->j.subject(user))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.enabled").value(false));
        } finally {
            policy.from=from;
            content.enabled=enabled;
            policy.percent=percent;
            db.sql("DELETE FROM billing.content_access WHERE content_id='test-rule'").update();
        }
    }

    @Autowired AiUsage ledger;
    @Autowired LearningPolicy policy;

    @Test void previewAndAnnualBoundaries() {
        var start=Instant.parse("2026-01-01T03:00:00Z");
        var end=start.plus(Duration.ofDays(365));
        for(int day:new int[]{0,29,30,89,90,359,360,364}) {
            var p=LearningPolicy.period("sub",start,end,start.plus(Duration.ofDays(day)));
            assertThat(p.key()).isEqualTo("sub-"+day/30);
            var terms=LearningPolicy.terms("PREMIUM_YEARLY",60,true,p.days());
            assertThat(terms.studyPeriod()).isEqualTo(day>=360?100:600);
            assertThat(terms.translationPeriod()).isEqualTo(day>=360?60:360);
        }
        assertThat(LearningPolicy.terms("PREMIUM_QUARTERLY",60,true,30).translationPeriod()).isEqualTo(270);
        assertThat(LearningPolicy.terms("PREMIUM_MONTHLY",60,true,30).translationPeriod()).isEqualTo(180);
        assertThat(LearningPolicy.terms("PREMIUM_YEARLY",60,false,30).translationDaily()).isEqualTo(80);
    }

    @Test void successfulOnlySeparateBucketsAndVietnamMidnight() {
        try(var ticket=ledger.reserve(user,"GRAMMAR","x")){
            assertThat(policy.usage(user).study().remaining()).isEqualTo(4);
            assertThatThrownBy(()->ledger.reserve(user,"GRAMMAR","x"))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            ticket.complete("heuristic");
        }
        assertThat(policy.usage(user).study().remaining()).isEqualTo(5);
        for(int i=0;i<4;i++)try(var t=ledger.reserve(user,"TRANSLATE","d"+i)){ t.complete("ai"); }
        assertThat(policy.usage(user).translation().remaining()).isEqualTo(76);
        assertThat(db.sql("SELECT count(*) FROM billing.ai_usage WHERE user_id=:u AND over_preview=true")
            .param("u",user).query(Integer.class).single()).isOne();
        now=Instant.parse("2026-12-10T16:59:59Z");
        assertThat(policy.usage(user).translation().remaining()).isEqualTo(76);
        now=now.plusSeconds(1);
        assertThat(policy.usage(user).translation().remaining()).isEqualTo(80);
    }

    @Test void twoTabsCannotSpendLastTurnTwice() throws Exception {
        for(int i=0;i<4;i++)try(var t=ledger.reserve(user,"GRAMMAR","x"+i)){t.complete("ai");}
        try(var pool=java.util.concurrent.Executors.newFixedThreadPool(2)){
            var first=pool.submit(()->ledger.reserve(user,"WRITING","a"));
            var second=pool.submit(()->ledger.reserve(user,"SPEAKING","b"));
            try(var one=first.get();var two=second.get()){
                assertThat(one.allowed()).isNotEqualTo(two.allowed());
                one.complete("ai");
                two.complete("ai");
            }
        }
        assertThat(policy.usage(user).study().remaining()).isZero();
        assertThat(policy.usage(other).study().remaining()).isEqualTo(5);
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired EntitlementService entitlements;
    @MockitoBean(name = "learningClock") Clock clock;

    String user;
    String other;
    String admin;
    Instant now;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-12-09T17:00:01Z");
        when(clock.instant()).thenAnswer(inv -> now);
        user = createAccount("USER");
        other = createAccount("USER");
        admin = createAccount("ADMIN");
    }

    @AfterEach
    void tearDown() {
        for (String u : List.of(user, other, admin)) {
            db.sql("DELETE FROM billing.subscriptions WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM billing.orders WHERE user_id = :u").param("u", u).update();
            db.sql("DELETE FROM auth.users WHERE id = :u").param("u", u).update();
        }
    }

    private String createAccount(String role) {
        String id = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id, email, display_name, role) VALUES(:id, :email, 'Billing Test', :role)")
            .param("id", id)
            .param("email", id + "@example.com")
            .param("role", role)
            .update();
        return id;
    }

    private JsonNode readBody(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private ResultActions call(String method, String path, String asUser, Object payload) throws Exception {
        var req = switch (method) {
            case "POST" -> post(path);
            case "PUT" -> put(path);
            case "DELETE" -> delete(path);
            default -> get(path);
        };
        if (asUser != null) {
            req.with(jwt().jwt(j -> j.subject(asUser)));
        }
        if (payload != null) {
            String raw = payload instanceof String s ? s : json.writeValueAsString(payload);
            req.contentType(MediaType.APPLICATION_JSON).content(raw);
        }
        return mvc.perform(req);
    }

    private String signedPayOsWebhook(String providerOrderCode, int amountVnd, boolean paid) {
        ObjectNode data = json.createObjectNode()
            .put("orderCode", Long.parseLong(providerOrderCode))
            .put("amount", amountVnd)
            .put("description", "TOMTOEIC TEST")
            .put("code", paid ? "00" : "01");
        String signature = PayOsPaymentGateway.signData(data, WEBHOOK_SECRET);
        ObjectNode root = json.createObjectNode()
            .put("code", paid ? "00" : "01")
            .put("desc", paid ? "success" : "failed")
            .put("success", paid)
            .put("signature", signature);
        root.set("data", data);
        return root.toString();
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    @Sql("/db/migration/V38__premium_periods.sql")
    void premiumCatalogMatchesCheckoutAndRetiresOldOffers() throws Exception {
        var result = readBody(call("GET", "/api/billing/plans", null, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.stubMode").value(true))
            .andExpect(jsonPath("$.plans.length()").value(3)).andReturn());
        var codes = List.of("PREMIUM_MONTHLY", "PREMIUM_QUARTERLY", "PREMIUM_YEARLY");
        var prices = List.of(59000, 149000, 399000);
        var days = List.of(30, 90, 365);
        for (int i = 0; i < codes.size(); i++) {
            var plan = result.path("plans").get(i);
            assertThat(plan.path("code").asText()).isEqualTo(codes.get(i));
            assertThat(plan.path("priceVnd").asInt()).isEqualTo(prices.get(i));
            assertThat(plan.path("durationDays").asInt()).isEqualTo(days.get(i));
            assertThat(plan.path("aiDailyLimit").asInt()).isEqualTo(60);
            call("POST", "/api/billing/orders", user, json.createObjectNode().put("planCode", codes.get(i)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.tier").value("INTENSIVE"))
                .andExpect(jsonPath("$.amountVnd").value(prices.get(i)))
                .andExpect(jsonPath("$.durationDays").value(days.get(i)));
        }
        for (String code : List.of("PRO_MONTHLY", "PRO_QUARTERLY", "PRO_YEARLY", "INTENSIVE_MONTHLY")) {
            call("POST", "/api/billing/orders", user, json.createObjectNode().put("planCode", code))
                .andExpect(status().isBadRequest());
        }
    }

    @Test
    void defaultEntitlementIsFreeAndMeRequiresAuthentication() throws Exception {
        call("GET", "/api/billing/me", null, null).andExpect(status().isUnauthorized());

        call("GET", "/api/billing/me", user, null)
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.entitlement.tier").value("FREE"))
            .andExpect(jsonPath("$.entitlement.aiDailyLimit").value(5))
            .andExpect(jsonPath("$.entitlement.canAccessPremiumExams").value(false))
            .andExpect(jsonPath("$.entitlement.activeUntil").doesNotExist())
            .andExpect(jsonPath("$.subscriptions").isEmpty())
            .andExpect(jsonPath("$.orders").isEmpty());

        var ent = entitlements.of(user);
        assertThat(ent.tier()).isEqualTo("FREE");
        assertThat(ent.activeUntil()).isNull();
        assertThat(ent.aiDailyLimit()).isEqualTo(5);
        assertThat(ent.canAccessPremiumExams()).isFalse();
    }

    @Test
    void orderCreationWebhookHmacVerificationAndIdempotentReplay() throws Exception {
        call("POST", "/api/billing/orders", null, json.createObjectNode().put("planCode", "PRO_MONTHLY"))
            .andExpect(status().isUnauthorized());

        var order = readBody(call("POST", "/api/billing/orders", user, json.createObjectNode().put("planCode", "PRO_MONTHLY"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.planCode").value("PRO_MONTHLY"))
            .andExpect(jsonPath("$.amountVnd").value(149000))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.stubMode").value(true))
            .andExpect(jsonPath("$.qrCode").isNotEmpty())
            .andExpect(jsonPath("$.checkoutUrl").isNotEmpty())
            .andReturn());

        String orderId = order.path("id").asText();
        String providerOrderCode = order.path("providerOrderCode").asText();

        // Other user cannot inspect or simulate-pay this order
        call("GET", "/api/billing/orders/" + orderId, other, null).andExpect(status().isNotFound());
        call("POST", "/api/billing/orders/" + orderId + "/simulate-pay", other, null).andExpect(status().isNotFound());

        // Reject invalid HMAC signature
        String badWebhook = signedPayOsWebhook(providerOrderCode, 149000, true).replace("\"signature\":\"", "\"signature\":\"0000");
        call("POST", "/api/billing/webhooks/payos", null, badWebhook).andExpect(status().isUnauthorized());

        // Reject missing signature
        ObjectNode unsignedData = json.createObjectNode()
            .put("orderCode", Long.parseLong(providerOrderCode))
            .put("amount", 149000);
        ObjectNode unsigned = json.createObjectNode().put("code", "00").put("success", true);
        unsigned.set("data", unsignedData);
        call("POST", "/api/billing/webhooks/payos", null, unsigned.toString()).andExpect(status().isUnauthorized());

        // Reject underpaid webhook even if signed
        String underpaid = signedPayOsWebhook(providerOrderCode, 1000, true);
        call("POST", "/api/billing/webhooks/payos", null, underpaid).andExpect(status().isBadRequest());
        assertThat(entitlements.of(user).tier()).isEqualTo("FREE");

        // Valid signed PayOS webhook activates PRO subscription
        String validWebhook = signedPayOsWebhook(providerOrderCode, 149000, true);
        call("POST", "/api/billing/webhooks/payos", null, validWebhook)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.received").value(true))
            .andExpect(jsonPath("$.processed").value(true))
            .andExpect(jsonPath("$.status").value("PAID"))
            .andExpect(jsonPath("$.orderId").value(orderId));

        Instant expectedEnd = now.plus(Duration.ofDays(30));
        var afterFirst = entitlements.of(user);
        assertThat(afterFirst.tier()).isEqualTo("PRO");
        assertThat(afterFirst.aiDailyLimit()).isEqualTo(60);
        assertThat(afterFirst.canAccessPremiumExams()).isTrue();
        assertThat(afterFirst.activeUntil()).isEqualTo(expectedEnd);

        // Idempotent webhook replay: returns 200 OK, processed=false, does NOT extend days or duplicate subscription
        call("POST", "/api/billing/webhooks/payos", null, validWebhook)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.received").value(true))
            .andExpect(jsonPath("$.processed").value(false))
            .andExpect(jsonPath("$.status").value("PAID"))
            .andExpect(jsonPath("$.orderId").value(orderId));

        Long subCount = db.sql("SELECT COUNT(*) FROM billing.subscriptions WHERE user_id = :u")
            .param("u", user).query(Long.class).single();
        assertThat(subCount).isEqualTo(1L);
        assertThat(entitlements.of(user).activeUntil()).isEqualTo(expectedEnd);
    }

    @Test
    void subscriptionStackingPreservesRemainingDaysAndSupportsTierUpgrade() throws Exception {
        Instant initialNow = now;

        // First purchase via stub simulate-pay: PRO_MONTHLY (30 days)
        var firstOrder = readBody(call("POST", "/api/billing/orders", user, json.createObjectNode().put("planCode", "PRO_MONTHLY"))
            .andExpect(status().isCreated()).andReturn());
        call("POST", "/api/billing/orders/" + firstOrder.path("id").asText() + "/simulate-pay", user, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PAID"));

        // Advance clock by 5 days; 25 days remain
        now = initialNow.plus(Duration.ofDays(5));

        // Second purchase via webhook: PRO_QUARTERLY (90 days) -> starts at initialNow + 30d, ends at initialNow + 120d
        var secondOrder = readBody(call("POST", "/api/billing/orders", user, json.createObjectNode().put("planCode", "PRO_QUARTERLY"))
            .andExpect(status().isCreated()).andReturn());
        call("POST", "/api/billing/webhooks/payos", null,
            signedPayOsWebhook(secondOrder.path("providerOrderCode").asText(), 349000, true))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.processed").value(true));

        var afterStack = entitlements.of(user);
        assertThat(afterStack.tier()).isEqualTo("PRO");
        // Future-stacked subscription starts at initialNow + 30d, so active window right now ends at +30d.
        assertThat(afterStack.activeUntil()).isEqualTo(initialNow.plus(Duration.ofDays(30)));

        // Third purchase: upgrade to INTENSIVE_MONTHLY (30 days) -> stacks at initialNow + 120d..150d and does NOT activate early
        var thirdOrder = readBody(call("POST", "/api/billing/orders", user, json.createObjectNode().put("planCode", "INTENSIVE_MONTHLY"))
            .andExpect(status().isCreated()).andReturn());
        call("POST", "/api/billing/orders/" + thirdOrder.path("id").asText() + "/simulate-pay", user, null)
            .andExpect(status().isOk());

        var beforeUpgradeStarts = entitlements.of(user);
        assertThat(beforeUpgradeStarts.tier()).isEqualTo("PRO");
        assertThat(beforeUpgradeStarts.aiDailyLimit()).isEqualTo(60);
        assertThat(beforeUpgradeStarts.canAccessPremiumExams()).isTrue();

        // Advance into the second (PRO_QUARTERLY) period: day 35 -> active until day 120
        now = initialNow.plus(Duration.ofDays(35));
        var secondPeriod = entitlements.of(user);
        assertThat(secondPeriod.tier()).isEqualTo("PRO");
        assertThat(secondPeriod.activeUntil()).isEqualTo(initialNow.plus(Duration.ofDays(120)));

        // Advance into the third (INTENSIVE_MONTHLY) period: day 121 -> INTENSIVE now active until day 150
        now = initialNow.plus(Duration.ofDays(121));
        var afterUpgrade = entitlements.of(user);
        assertThat(afterUpgrade.tier()).isEqualTo("INTENSIVE");
        assertThat(afterUpgrade.aiDailyLimit()).isEqualTo(200);
        assertThat(afterUpgrade.canAccessPremiumExams()).isTrue();
        assertThat(afterUpgrade.activeUntil()).isEqualTo(initialNow.plus(Duration.ofDays(150)));

        // Advance past expiry -> reverts to FREE
        now = initialNow.plus(Duration.ofDays(151));
        var expired = entitlements.of(user);
        assertThat(expired.tier()).isEqualTo("FREE");
        assertThat(expired.activeUntil()).isNull();
        assertThat(expired.aiDailyLimit()).isEqualTo(5);
        assertThat(expired.canAccessPremiumExams()).isFalse();
    }

    @Test
    void futureDatedSubscriptionDoesNotActivateBeforeStartsAt() {
        Instant initialNow = now;
        Instant futureStart = initialNow.plus(Duration.ofDays(10));
        Instant futureEnd = initialNow.plus(Duration.ofDays(40));

        db.sql("""
                INSERT INTO billing.subscriptions (id, user_id, order_id, tier, ai_daily_limit, starts_at, ends_at, status, created_at)
                VALUES (:id, :userId, NULL, 'INTENSIVE', 200, :startsAt, :endsAt, 'ACTIVE', :createdAt)
                """)
            .param("id", UlidCreator.getMonotonicUlid().toString())
            .param("userId", user)
            .param("startsAt", futureStart.atOffset(java.time.ZoneOffset.UTC))
            .param("endsAt", futureEnd.atOffset(java.time.ZoneOffset.UTC))
            .param("createdAt", initialNow.atOffset(java.time.ZoneOffset.UTC))
            .update();

        // Before starts_at -> user remains FREE
        var before = entitlements.of(user);
        assertThat(before.tier()).isEqualTo("FREE");
        assertThat(before.canAccessPremiumExams()).isFalse();
        assertThat(before.aiDailyLimit()).isEqualTo(5);

        // Exactly at starts_at -> subscription activates
        now = futureStart;
        var atStart = entitlements.of(user);
        assertThat(atStart.tier()).isEqualTo("INTENSIVE");
        assertThat(atStart.canAccessPremiumExams()).isTrue();
        assertThat(atStart.aiDailyLimit()).isEqualTo(200);
        assertThat(atStart.activeUntil()).isEqualTo(futureEnd);
    }

    @Test
    void adminGrantRequiresAdminRoleAndStacksSubscriptions() throws Exception {
        ObjectNode grantReq = json.createObjectNode()
            .put("userId", user)
            .put("planCode", "PRO_MONTHLY");

        // Unauthenticated -> 401; non-admin -> 403
        call("POST", "/api/admin/billing/grant", null, grantReq).andExpect(status().isUnauthorized());
        call("POST", "/api/admin/billing/grant", user, grantReq).andExpect(status().isForbidden());

        // Admin grants PRO_MONTHLY
        call("POST", "/api/admin/billing/grant", admin, grantReq)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.subscription.tier").value("PRO"))
            .andExpect(jsonPath("$.subscription.aiDailyLimit").value(60))
            .andExpect(jsonPath("$.entitlement.tier").value("PRO"))
            .andExpect(jsonPath("$.entitlement.activeUntil").value(now.plus(Duration.ofDays(30)).toString()));

        // Admin grants custom 15 days INTENSIVE -> stacks after existing 30d (does NOT activate early)
        ObjectNode customGrant = json.createObjectNode()
            .put("userId", user)
            .put("tier", "INTENSIVE")
            .put("durationDays", 15);
        call("POST", "/api/admin/billing/grant", admin, customGrant)
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.subscription.tier").value("INTENSIVE"))
            .andExpect(jsonPath("$.subscription.startsAt").value(now.plus(Duration.ofDays(30)).toString()))
            .andExpect(jsonPath("$.subscription.endsAt").value(now.plus(Duration.ofDays(45)).toString()))
            .andExpect(jsonPath("$.entitlement.tier").value("PRO"))
            .andExpect(jsonPath("$.entitlement.aiDailyLimit").value(60))
            .andExpect(jsonPath("$.entitlement.activeUntil").value(now.plus(Duration.ofDays(30)).toString()));

        // Admin can inspect user billing state (current entitlement is PRO; both subscriptions listed)
        call("GET", "/api/admin/billing/users/" + user, admin, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.entitlement.tier").value("PRO"))
            .andExpect(jsonPath("$.subscriptions.length()").value(2));

        // Once the first 30 days elapse, INTENSIVE becomes active
        now = now.plus(Duration.ofDays(30));
        call("GET", "/api/admin/billing/users/" + user, admin, null)
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.entitlement.tier").value("INTENSIVE"))
            .andExpect(jsonPath("$.entitlement.aiDailyLimit").value(200))
            .andExpect(jsonPath("$.entitlement.activeUntil").value(now.plus(Duration.ofDays(15)).toString()));
    }
}
