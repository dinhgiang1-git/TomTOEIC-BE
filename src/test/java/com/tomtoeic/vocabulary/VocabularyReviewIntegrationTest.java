package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.github.f4b6a3.ulid.UlidCreator;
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
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Sql({"/vocabulary-api-test.sql","/leaderboard-test.sql"}) @Transactional
class VocabularyReviewIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;
    @MockitoBean(name="learningClock") Clock clock;
    String user,other,word,privateWord,unit;Instant now=Instant.parse("2026-12-09T16:59:00Z");
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed() {
        when(clock.instant()).thenAnswer(invocation -> now);user=id();other=id();word=id();privateWord=id();String c=id(),b=id();unit=id();
        for(String u:List.of(user,other)) db.sql("INSERT INTO auth.users(id,email,display_name) VALUES(:id,:email,'Review test')").param("id",u).param("email",u+"@example.com").update();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','TOEIC',0)").param("id",c).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,:slug,'A1','A1',0)").param("id",b).param("c",c).param("slug",b).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'review','Review',0)").param("id",unit).param("b",b).update();
        for(String w:List.of(word,privateWord)) db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en) VALUES(:id,'friend','bạn','My friend is here.')").param("id",w).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",id()).param("u",unit).param("w",word).update();
        String notebook=id();db.sql("INSERT INTO vocabulary.notebooks(id,owner_user_id,title,visibility) VALUES(:id,:u,'Private','PRIVATE')").param("id",notebook).param("u",other).update();
        db.sql("INSERT INTO vocabulary.notebook_words(id,notebook_id,word_id,sort_order) VALUES(:id,:n,:w,0)").param("id",id()).param("n",notebook).param("w",privateWord).update();
    }
    JsonNode body(MvcResult result) throws Exception {return json.readTree(result.getResponse().getContentAsString());}
    JsonNode due(String as) throws Exception {return body(mvc.perform(get("/api/vocabulary/reviews/due").with(jwt().jwt(j -> j.subject(as)))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn());}
    void enqueue(String w,String as) throws Exception {mvc.perform(post("/api/vocabulary/reviews/"+w+"/enqueue").with(jwt().jwt(j -> j.subject(as)))).andExpect(status().isOk());}
    ObjectNode input(int rating,long revision) {return json.createObjectNode().put("rating",rating).put("expectedRevision",revision).put("requestId",UUID.randomUUID().toString()).put("durationMs",1000);}
    ResultActions review(String w,String as,ObjectNode in) throws Exception {return mvc.perform(post("/api/vocabulary/reviews/"+w).with(jwt().jwt(j -> j.subject(as))).contentType(MediaType.APPLICATION_JSON).content(in.toString()));}
    @Test void guestAndOwnershipBoundariesAndRequestLimitsAreEnforced() throws Exception {
        mvc.perform(get("/api/vocabulary/reviews/due")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/vocabulary/reviews/"+word+"/enqueue")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/vocabulary/reviews/"+privateWord+"/enqueue").with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isNotFound());
        enqueue(privateWord,other);assertThat(due(user).path("items").size()).isZero();assertThat(due(other).path("items").size()).isEqualTo(1);
        review(privateWord,user,input(3,0)).andExpect(status().isNotFound());
        for(String limit:List.of("0","101")) mvc.perform(get("/api/vocabulary/reviews/due").param("limit",limit).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isBadRequest());
        enqueue(word,user);for(int rating:List.of(0,5)) review(word,user,input(rating,0)).andExpect(status().isBadRequest());
        review(word,user,input(3,0).put("requestId","invalid")).andExpect(status().isBadRequest());
        var noRevision=input(3,0);noRevision.remove("expectedRevision");review(word,user,noRevision).andExpect(status().isBadRequest());
    }
    @Test void dueReviewRetryAndStaleTabsHaveExactlyOneEffectAndAwardPointsOnRecall() throws Exception {
        enqueue(word,user);var initial=due(user);assertThat(initial.path("dueCount").asLong()).isEqualTo(1);assertThat(initial.path("newCount").asLong()).isEqualTo(1);
        var card=initial.path("items").get(0);assertThat(card.path("word").path("term").asText()).isEqualTo("friend");assertThat(card.path("nextIntervals").size()).isEqualTo(4);assertThat(card.path("nextIntervals").get(2).path("intervalSeconds").asLong()).isEqualTo(600);
        var in=input(3,0);var first=body(review(word,user,in).andExpect(status().isOk()).andExpect(jsonPath("$.pointsAwarded").value(1)).andReturn());
        assertThat(first.path("card").path("revision").asLong()).isEqualTo(1);assertThat(first.path("card").path("state").asText()).isEqualTo("LEARNING");assertThat(due(user).path("dueCount").asLong()).isZero();
        assertThat(body(review(word,user,in).andExpect(status().isOk()).andReturn())).isEqualTo(first);
        review(word,user,in.deepCopy().put("rating",4)).andExpect(status().isConflict());review(word,user,input(3,0)).andExpect(status().isConflict());review(word,user,input(3,1)).andExpect(status().isConflict());
        enqueue(word,user);assertThat(due(user).path("dueCount").asLong()).isZero();
        assertThat(db.sql("SELECT count(*) FROM vocabulary.review_logs WHERE user_id=:u").param("u",user).query(Long.class).single()).isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND is_correct=true AND score_value=3").param("u",user).query(Long.class).single()).isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u AND kind='VOCABULARY'").param("u",user).query(Long.class).single()).isEqualTo(1);
        assertThat(due(user).path("reviewedToday").asLong()).isEqualTo(1);
    }
    @Test void graduatesThenLapsesAndRetrySnapshotSurvivesLaterReviews() throws Exception {
        enqueue(word,user);var old=input(3,0);var oldResponse=body(review(word,user,old).andExpect(status().isOk()).andReturn());
        now=now.plusSeconds(600);assertThat(due(user).path("dueCount").asLong()).isEqualTo(1);
        var graduated=body(review(word,user,input(3,1)).andExpect(status().isOk()).andReturn());assertThat(graduated.path("card").path("state").asText()).isEqualTo("REVIEW");
        // Post-review nextIntervals are computed at nextDueAt so Hard/Good/Easy are distinct.
        int hardDays=graduated.path("nextIntervals").get(1).path("scheduledDays").asInt();
        int goodDays=graduated.path("nextIntervals").get(2).path("scheduledDays").asInt();
        int easyDays=graduated.path("nextIntervals").get(3).path("scheduledDays").asInt();
        assertThat(goodDays).isGreaterThan(hardDays);assertThat(easyDays).isGreaterThan(goodDays);
        now=OffsetDateTime.parse(graduated.path("card").path("dueAt").asText()).toInstant();
        var lapse=body(review(word,user,input(1,2)).andExpect(status().isOk()).andExpect(jsonPath("$.pointsAwarded").value(0)).andReturn());assertThat(lapse.path("card").path("state").asText()).isEqualTo("RELEARNING");assertThat(lapse.path("card").path("lapses").asInt()).isEqualTo(1);
        assertThat(body(review(word,user,old).andExpect(status().isOk()).andReturn())).isEqualTo(oldResponse);
        assertThat(db.sql("SELECT count(*) FROM vocabulary.review_logs WHERE user_id=:u").param("u",user).query(Long.class).single()).isEqualTo(3);
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND is_correct=false AND score_value=1").param("u",user).query(Long.class).single()).isEqualTo(1);
    }
    @Test void oldKnownFlaggedStatesAreBackfilledWithoutFakeEventsAndSyncPreservesFlag() throws Exception {
        db.sql("INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged) VALUES(:id,:u,:unit,:w,true,true)").param("id",id()).param("u",user).param("unit",unit).param("w",word).update();
        assertThat(due(user).path("dueCount").asLong()).isEqualTo(1);assertThat(due(user).path("dueCount").asLong()).isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u").param("u",user).query(Long.class).single()).isZero();
        review(word,user,input(1,0)).andExpect(status().isOk());
        assertThat(db.sql("SELECT known FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",user).query(Boolean.class).single()).isFalse();assertThat(db.sql("SELECT flagged FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",user).query(Boolean.class).single()).isTrue();
        assertThat(due(user).path("dueCount").asLong()).isZero();
    }
    @Test void checkedWrongAnswerAlsoEnqueuesAndDoesNotResetAnExistingFutureSchedule() throws Exception {
        mvc.perform(post("/api/vocabulary/words/"+word+"/check").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"typing\",\"answer\":\"wrong\"}")).andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false));
        assertThat(due(user).path("dueCount").asLong()).isEqualTo(1);review(word,user,input(4,0)).andExpect(status().isOk());
        mvc.perform(post("/api/vocabulary/words/"+word+"/check").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"typing\",\"answer\":\"wrong\"}")).andExpect(status().isOk());
        assertThat(due(user).path("dueCount").asLong()).isZero();assertThat(db.sql("SELECT reps FROM vocabulary.review_cards WHERE user_id=:u").param("u",user).query(Integer.class).single()).isEqualTo(1);
    }
}
