package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties="app.billing.stub-mode=true")
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Sql({"/billing-test.sql","/db/migration/V43__premium_visits.sql"})
@Transactional
class PremiumJourneyTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    String user;

    @BeforeEach void seed() {
        do {user=UlidCreator.getMonotonicUlid().toString();}
        while(AiUsage.digest("benefits-v1|"+user).charAt(0)<'8');
        db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:u,:mail,'Test','USER')")
            .param("u",user).param("mail",user+"@example.com").update();
        for(int i=0;i<3;i++) db.sql("""
            INSERT INTO analytics.learning_events(id,user_id,event_type,domain,content_id,skill_tag,is_correct,occurred_at)
            VALUES(:id,:u,'GRAMMAR_GRADE','GRAMMAR','ex','grammar_translation_en',false,:time)
            """).param("id",UlidCreator.getMonotonicUlid().toString()).param("u",user)
            .param("time",java.time.OffsetDateTime.now().minusHours(1)).update();
    }

    @Test void keepsFirstVisitAndRejectsFreeCoach() throws Exception {
        mvc.perform(post("/api/billing/visit?source=grammar")).andExpect(status().isUnauthorized());
        for(String source:new String[]{"grammar","direct"}) {
            mvc.perform(post("/api/billing/visit?source="+source).with(jwt().jwt(j->j.subject(user))))
                .andExpect(status().isOk()).andExpect(jsonPath("$.variant").value("B"))
                .andExpect(jsonPath("$.domain").value("GRAMMAR")).andExpect(jsonPath("$.attempts").value(3));
        }
        assertThat(db.sql("SELECT source FROM billing.premium_visits WHERE user_id=:u").param("u",user)
            .query(String.class).single()).isEqualTo("grammar");
        mvc.perform(get("/api/billing/coach").with(jwt().jwt(j->j.subject(user)))).andExpect(status().isForbidden());
    }

    @Test void premiumAnalysisUsesOwnStatsWithoutChargingAi() throws Exception {
        var now=java.time.OffsetDateTime.now();
        db.sql("""
            INSERT INTO billing.subscriptions(id,user_id,tier,ai_daily_limit,starts_at,ends_at,status,created_at)
            VALUES(:id,:u,'PRO',60,:start,:end,'ACTIVE',:start)
            """).param("id",UlidCreator.getMonotonicUlid().toString()).param("u",user)
            .param("start",now.minusHours(1)).param("end",now.plusDays(1)).update();
        mvc.perform(get("/api/billing/coach").with(jwt().jwt(j->j.subject(user))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.domain").value("GRAMMAR"))
            .andExpect(jsonPath("$.attempts").value(3)).andExpect(jsonPath("$.retest").value(1));
        assertThat(db.sql("SELECT count(*) FROM billing.ai_usage WHERE user_id=:u").param("u",user)
            .query(Integer.class).single()).isZero();
    }
}
