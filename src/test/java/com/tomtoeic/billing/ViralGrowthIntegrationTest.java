package com.tomtoeic.billing;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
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
@Sql(scripts = {"/billing-test.sql", "/db/migration/V44__growth_monetization_v3.sql"},
     executionPhase = Sql.ExecutionPhase.BEFORE_TEST_CLASS)
class ViralGrowthIntegrationTest {

    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    @Autowired ObjectMapper json;
    @Autowired EntitlementService entitlements;

    @MockitoBean(name = "learningClock") Clock clock;

    private Instant now;
    private String referrer;
    private String referee;
    private String friend2;

    @BeforeEach
    void setUp() {
        now = Instant.parse("2026-12-17T04:00:00Z");
        when(clock.instant()).thenAnswer(inv -> now);

        // Ensure V38 + V45 plans exist idempotently in shared H2 test DB
        db.sql("""
            INSERT INTO billing.plans(code,name_vi,name_en,description_vi,description_en,price_vnd,duration_days,tier,ai_daily_limit,sort_order,active)
            SELECT 'PREMIUM_MONTHLY','Premium Tháng','Premium Monthly','30 ngày','30 days',59000,30,'INTENSIVE',60,1,true
            WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code='PREMIUM_MONTHLY')
            """).update();
        db.sql("""
            INSERT INTO billing.plans(code,name_vi,name_en,description_vi,description_en,price_vnd,duration_days,tier,ai_daily_limit,sort_order,active)
            SELECT 'PREMIUM_QUARTERLY','Premium Quý','Premium Quarterly','90 ngày','90 days',149000,90,'INTENSIVE',60,2,true
            WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code='PREMIUM_QUARTERLY')
            """).update();
        db.sql("""
            INSERT INTO billing.plans(code,name_vi,name_en,description_vi,description_en,price_vnd,duration_days,tier,ai_daily_limit,sort_order,active)
            SELECT 'PREMIUM_YEARLY','Premium Năm','Premium Yearly','365 ngày','365 days',399000,365,'INTENSIVE',60,3,true
            WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code='PREMIUM_YEARLY')
            """).update();
        db.sql("UPDATE billing.plans SET gift_pass_count = 1 WHERE code = 'PREMIUM_QUARTERLY'").update();
        db.sql("UPDATE billing.plans SET gift_pass_count = 2 WHERE code = 'PREMIUM_YEARLY'").update();
        db.sql("""
            INSERT INTO billing.plans(code,name_vi,name_en,description_vi,description_en,price_vnd,duration_days,tier,ai_daily_limit,sort_order,active,plan_type,credit_amount,seat_count,gift_pass_count)
            SELECT 'SQUAD_QUARTERLY_3','Nhóm 3 · Quý','Squad 3 · Quarterly','','',299000,90,'INTENSIVE',60,20,true,'SQUAD',0,3,0
            WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code='SQUAD_QUARTERLY_3')
            """).update();
        db.sql("""
            INSERT INTO billing.plans(code,name_vi,name_en,description_vi,description_en,price_vnd,duration_days,tier,ai_daily_limit,sort_order,active,plan_type,credit_amount,seat_count,gift_pass_count)
            SELECT 'SQUAD_YEARLY_3','Nhóm 3 · Năm','Squad 3 · Yearly','','',799000,365,'INTENSIVE',60,21,true,'SQUAD',0,3,0
            WHERE NOT EXISTS (SELECT 1 FROM billing.plans WHERE code='SQUAD_YEARLY_3')
            """).update();

        referrer = createUser("Minh Anh");
        referee = createUser("Hoang Nam");
        friend2 = createUser("Thu Trang");
    }

    private String createUser(String name) {
        String id = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id,email,display_name,role,created_at) VALUES(:id,:email,:name,'USER',:at)")
            .param("id", id)
            .param("email", id + "@test.local")
            .param("name", name)
            .param("at", now.atOffset(ZoneOffset.UTC))
            .update();
        return id;
    }

    @Test
    @Transactional
    void referralGives3DaysToRefereeAnd7DaysToReferrerAfterFirstStudyActivity() throws Exception {
        // Referrer generates unique TOM-XXXXXX code
        MvcResult summaryRes = mvc.perform(get("/api/growth/summary").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.referralCode").isNotEmpty())
            .andReturn();
        String code = json.readTree(summaryRes.getResponse().getContentAsString()).path("referralCode").asText();
        assertThat(code).startsWith("TOM-");

        // Public preview works without auth
        mvc.perform(get("/api/growth/referrals/preview").param("code", code))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.valid").value(true))
            .andExpect(jsonPath("$.referrerName").value("Minh Anh"))
            .andExpect(jsonPath("$.refereeRewardDays").value(3));

        // Self-referral is blocked
        mvc.perform(post("/api/growth/referrals/apply")
                .with(jwt().jwt(j -> j.subject(referrer)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}"))
            .andExpect(status().isBadRequest());

        // New referee applies code before studying -> PENDING (anti-abuse: no instant reward yet)
        mvc.perform(post("/api/growth/referrals/apply")
                .with(jwt().jwt(j -> j.subject(referee)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + code + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.qualified").value(false));
        assertThat(entitlements.of(referee).canAccessPremiumExams()).isFalse();
        assertThat(entitlements.of(referrer).canAccessPremiumExams()).isFalse();

        // Referee completes 1 real learning event
        db.sql("""
            INSERT INTO analytics.learning_events(id,user_id,domain,event_type,content_id,skill_tag,is_correct,occurred_at)
            VALUES(:id,:u,'GRAMMAR','GRAMMAR_GRADE','lesson-1','tenses',true,:at)
            """)
            .param("id", UlidCreator.getMonotonicUlid().toString())
            .param("u", referee)
            .param("at", now.atOffset(ZoneOffset.UTC))
            .update();

        // Qualify grants +3d to referee and +7d to referrer
        mvc.perform(post("/api/growth/referrals/qualify").with(jwt().jwt(j -> j.subject(referee))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("QUALIFIED"))
            .andExpect(jsonPath("$.qualified").value(true))
            .andExpect(jsonPath("$.refereeRewardDays").value(3))
            .andExpect(jsonPath("$.referrerRewardDays").value(7));

        assertThat(entitlements.of(referee).activeUntil()).isEqualTo(now.plus(Duration.ofDays(3)));
        assertThat(entitlements.of(referrer).activeUntil()).isEqualTo(now.plus(Duration.ofDays(7)));

        // Referrer summary reflects 1 qualified invite and 7 earned days
        mvc.perform(get("/api/growth/summary").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.invitedTotal").value(1))
            .andExpect(jsonPath("$.qualifiedCount").value(1))
            .andExpect(jsonPath("$.rewardDaysEarned").value(7));
    }

    @Test
    @Transactional
    void quarterlyAndYearlyMintFriendGiftPassesWithAntiAbuseGuards() throws Exception {
        // Buying Yearly mints 2 FRIEND_GIFT_7D passes
        createAndPay(referrer, "PREMIUM_YEARLY");
        MvcResult summaryRes = mvc.perform(get("/api/growth/summary").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode passes = json.readTree(summaryRes.getResponse().getContentAsString()).path("giftPasses");
        assertThat(passes).hasSize(2);
        String giftCode = passes.get(0).path("code").asText();
        assertThat(giftCode).startsWith("GFT-");
        assertThat(passes.get(0).path("durationDays").asInt()).isEqualTo(7);

        // Public preview works
        mvc.perform(get("/api/growth/gifts/preview").param("code", giftCode))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.valid").value(true))
            .andExpect(jsonPath("$.passType").value("FRIEND_GIFT_7D"))
            .andExpect(jsonPath("$.status").value("AVAILABLE"));

        // Owner cannot self-redeem
        mvc.perform(post("/api/growth/gifts/redeem")
                .with(jwt().jwt(j -> j.subject(referrer)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + giftCode + "\"}"))
            .andExpect(status().isBadRequest());

        // New friend redeems -> gets 7 days Premium
        mvc.perform(post("/api/growth/gifts/redeem")
                .with(jwt().jwt(j -> j.subject(referee)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + giftCode + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.durationDays").value(7));
        assertThat(entitlements.of(referee).activeUntil()).isEqualTo(now.plus(Duration.ofDays(7)));

        // Redeeming the same pass again returns 409
        mvc.perform(post("/api/growth/gifts/redeem")
                .with(jwt().jwt(j -> j.subject(friend2)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + giftCode + "\"}"))
            .andExpect(status().isConflict());

        // Same friend cannot farm the 2nd FRIEND_GIFT_7D pass
        String secondCode = passes.get(1).path("code").asText();
        mvc.perform(post("/api/growth/gifts/redeem")
                .with(jwt().jwt(j -> j.subject(referee)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + secondCode + "\"}"))
            .andExpect(status().isConflict());
    }

    @Test
    @Transactional
    void studySquadQuarterlyUnlocksBuyerAndMintsTwo90DayTeammateSeats() throws Exception {
        createAndPay(referrer, "SQUAD_QUARTERLY_3");
        assertThat(entitlements.of(referrer).activeUntil()).isEqualTo(now.plus(Duration.ofDays(90)));

        MvcResult summaryRes = mvc.perform(get("/api/growth/summary").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk())
            .andReturn();
        JsonNode passes = json.readTree(summaryRes.getResponse().getContentAsString()).path("giftPasses");
        assertThat(passes).hasSize(2);
        assertThat(passes.get(0).path("passType").asText()).isEqualTo("SQUAD_SEAT");
        assertThat(passes.get(0).path("durationDays").asInt()).isEqualTo(90);

        String seat1 = passes.get(0).path("code").asText();
        String seat2 = passes.get(1).path("code").asText();

        // Teammate 1 (Free) claims seat 1 -> 90 days Premium
        mvc.perform(post("/api/growth/gifts/redeem")
                .with(jwt().jwt(j -> j.subject(referee)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + seat1 + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.durationDays").value(90));
        assertThat(entitlements.of(referee).activeUntil()).isEqualTo(now.plus(Duration.ofDays(90)));

        // Teammate 2 already has Monthly (30d) -> claiming Squad Seat stacks +90d onto paidThrough (120d)
        createAndPay(friend2, "PREMIUM_MONTHLY");
        mvc.perform(post("/api/growth/gifts/redeem")
                .with(jwt().jwt(j -> j.subject(friend2)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"code\":\"" + seat2 + "\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.durationDays").value(90));
        assertThat(entitlements.of(friend2).paidThrough()).isEqualTo(now.plus(Duration.ofDays(120)));
    }

    @Test
    @Transactional
    void earlyRenewalBonusGrantsExtraDaysWhenExpiringWithin7Days() throws Exception {
        Instant start = now;
        createAndPay(referrer, "PREMIUM_MONTHLY"); // 30 days

        // Day 10 (20 days left) -> NOT eligible for early renewal yet
        now = start.plus(Duration.ofDays(10));
        mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.earlyRenewal.eligible").value(false));

        // Day 25 (5 days left <= 7 days) -> eligible for +5d Quarterly / +15d Yearly
        now = start.plus(Duration.ofDays(25));
        mvc.perform(get("/api/billing/plans").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.earlyRenewal.eligible").value(true))
            .andExpect(jsonPath("$.earlyRenewal.quarterlyBonusDays").value(5))
            .andExpect(jsonPath("$.earlyRenewal.yearlyBonusDays").value(15));

        MvcResult created = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(referrer)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"PREMIUM_QUARTERLY\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.durationDays").value(95))
            .andReturn();
        String orderId = json.readTree(created.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(post("/api/billing/orders/" + orderId + "/simulate-pay")
                .with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isOk());

        // Paid through = initial 30d + 95d = 125d
        assertThat(entitlements.of(referrer).paidThrough()).isEqualTo(start.plus(Duration.ofDays(125)));
    }

    @Test
    @Transactional
    void adminAnalyticsAggregatesRevenueViralAndAiCostMargin() throws Exception {
        String adminId = UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO auth.users(id,email,display_name,role,created_at) VALUES(:id,:email,'Admin Stats','ADMIN',:at)")
            .param("id", adminId).param("email", adminId + "@test.local").param("at", now.atOffset(ZoneOffset.UTC)).update();

        createAndPay(referrer, "PREMIUM_YEARLY"); // 399k + 2 friend gift passes
        createAndPay(friend2, "SQUAD_QUARTERLY_3"); // 299k + 2 squad seats

        // Non-admin is forbidden
        mvc.perform(get("/api/admin/billing/analytics?days=30").with(jwt().jwt(j -> j.subject(referrer))))
            .andExpect(status().isForbidden());

        // Admin receives aggregated metrics
        mvc.perform(get("/api/admin/billing/analytics?days=30").with(jwt().jwt(j -> j.subject(adminId).claim("role", "ADMIN"))))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.windowDays").value(30))
            .andExpect(jsonPath("$.totalPaidOrders").value(2))
            .andExpect(jsonPath("$.totalGrossVnd").value(698000))
            .andExpect(jsonPath("$.giftPassesMinted").value(2))
            .andExpect(jsonPath("$.squadSeatsMinted").value(2))
            .andExpect(jsonPath("$.revenueByPlan.length()").value(2));
    }

    private void createAndPay(String uid, String planCode) throws Exception {
        MvcResult created = mvc.perform(post("/api/billing/orders")
                .with(jwt().jwt(j -> j.subject(uid)))
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"planCode\":\"" + planCode + "\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        String orderId = json.readTree(created.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(post("/api/billing/orders/" + orderId + "/simulate-pay")
                .with(jwt().jwt(j -> j.subject(uid))))
            .andExpect(status().isOk());
    }
}
