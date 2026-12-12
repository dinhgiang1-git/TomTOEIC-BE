package com.tomtoeic.analytics;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.listening.VideoImporter;
import com.tomtoeic.vocabulary.*;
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
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;
import static com.tomtoeic.analytics.LearningEventModels.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql({"/vocabulary-api-test.sql","/grammar-api-test.sql","/listening-api-test.sql","/listening-video-test.sql","/leaderboard-test.sql"})
class AnalyticsIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;@Autowired VideoImporter importer;
    @Autowired LearningEventService events;@Autowired LearningEventWriter writer;@Autowired VocabularyLearningService learning;@Autowired PlatformTransactionManager transactions;
    @MockitoBean(name="learningClock") Clock clock;
    @MockitoBean com.tomtoeic.grammar.GrammarTranslationAi ai;
    String user,other,collection,book,unit,word,grammarBook,lesson,pattern,exercise,video,cue;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    static final Instant NOW=Instant.parse("2026-12-09T17:00:01Z");
    @BeforeEach void seed() throws Exception {
        when(clock.instant()).thenReturn(NOW);when(ai.available()).thenReturn(false);user=id();other=id();
        for(String u:List.of(user,other)) db.sql("INSERT INTO auth.users(id,email,display_name) VALUES(:id,:email,'Analytics test')").param("id",u).param("email",u+"@example.com").update();
        collection=id();book=id();unit=id();word=id();grammarBook=id();lesson=id();pattern=id();exercise=id();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','TOEIC',0)").param("id",collection).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,:slug,'A1','A1',0)").param("id",book).param("c",collection).param("slug",book).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'people','People',0)").param("id",unit).param("b",book).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en,example_vi) VALUES(:id,'friend','bạn','My friend is here.','Bạn tôi ở đây.')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",id()).param("u",unit).param("w",word).update();
        db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:w,'EXAMPLE','und','UNKNOWN','https://example.com/sentence.mp3')").param("id",id()).param("w",word).update();
        db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:slug,'A1','A1',1,false,1)").param("id",grammarBook).param("slug",grammarBook).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,position,source_pattern_count) VALUES(:id,:b,'be','Be',1,1)").param("id",lesson).param("b",grammarBook).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,structure,details_loaded) VALUES(:id,:l,'be',1,'S + be',true)").param("id",pattern).param("l",lesson).update();
        db.sql("INSERT INTO grammar.exercises(id,pattern_id,direction,position,sentence_en,sentence_vi) VALUES(:id,:p,'en_to_vi',1,'My friend is here.','Bạn tôi ở đây.')").param("id",exercise).param("p",pattern).update();
        String yt=id().substring(0,11);var bundle=json.createArrayNode();var n=bundle.addObject();
        n.put("youtubeId",yt).put("slug","test-"+id().toLowerCase(Locale.ROOT)).put("title","Isolated H2 fixture").put("description","Synthetic timing used only by this isolated test, never published")
            .put("channel","voa-learning-english").put("level","A1").put("sourceUrl","https://example.com/test-fixture").put("verificationUrl","https://www.youtube.com/watch?v="+yt).put("verifiedOn","2026-01-01").put("attribution","TEST ONLY");
        n.putObject("license").put("label","TEST ONLY").put("sourceUrl","https://example.com/test-fixture");
        n.putObject("captions").put("youtubeId",yt).put("timingVerified",true).put("sourceUrl","https://example.com/test-fixture").put("provenance","editor_manual").put("reviewer","TEST ONLY").put("reviewedOn","2026-01-01").put("evidence","Synthetic fixture, not real media");
        n.putArray("cues").addObject().put("key","fixture").put("startMs",1000).put("endMs",2000).put("textEn","My friend is here.");
        importer.importBundle(bundle);video=db.sql("SELECT id FROM listening.videos WHERE youtube_id=:yt").param("yt",yt).query(String.class).single();
        cue=db.sql("SELECT id FROM listening.video_cues WHERE video_id=:v").param("v",video).query(String.class).single();
    }
    @AfterEach void cleanup() {
        for(String u:List.of(user,other)) {
            for(String table:List.of("vocabulary.review_logs","vocabulary.review_cards","analytics.learning_events","leaderboard.awards","leaderboard.activity_days","vocabulary.word_learning_state")) db.sql("DELETE FROM "+table+" WHERE user_id=:u").param("u",u).update();
            db.sql("DELETE FROM auth.users WHERE id=:u").param("u",u).update();
        }
        db.sql("DELETE FROM listening.video_sources WHERE video_id=:v").param("v",video).update();db.sql("DELETE FROM listening.video_cues WHERE video_id=:v").param("v",video).update();db.sql("DELETE FROM listening.videos WHERE id=:v").param("v",video).update();
        db.sql("DELETE FROM vocabulary.word_audio WHERE word_id=:w").param("w",word).update();db.sql("DELETE FROM vocabulary.unit_words WHERE word_id=:w").param("w",word).update();
        db.sql("DELETE FROM vocabulary.words WHERE id=:w").param("w",word).update();db.sql("DELETE FROM vocabulary.units WHERE id=:u").param("u",unit).update();db.sql("DELETE FROM vocabulary.books WHERE id=:b").param("b",book).update();db.sql("DELETE FROM vocabulary.collections WHERE id=:c").param("c",collection).update();
        db.sql("DELETE FROM grammar.exercises WHERE id=:e").param("e",exercise).update();db.sql("DELETE FROM grammar.patterns WHERE id=:p").param("p",pattern).update();db.sql("DELETE FROM grammar.lessons WHERE id=:l").param("l",lesson).update();db.sql("DELETE FROM grammar.books WHERE id=:b").param("b",grammarBook).update();
    }
    JsonNode body(MvcResult result) throws Exception {return json.readTree(result.getResponse().getContentAsString());}
    ResultActions postAnswer(String path,ObjectNode input,boolean signedIn) throws Exception {
        var request=post(path).contentType(MediaType.APPLICATION_JSON).content(input.toString());if(signedIn) request.with(jwt().jwt(j -> j.subject(user)));return mvc.perform(request);
    }
    JsonNode summary(int days) throws Exception {return body(mvc.perform(get("/api/analytics/me/summary").param("days",Integer.toString(days)).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn());}
    @Test void everyGradingRouteRecordsRightWrongAndUnavailableWithoutLoggingGuestOrAnswers() throws Exception {
        String vocab="/api/vocabulary/words/"+word+"/check",grammar="/api/grammar/exercises/"+exercise+"/grade";
        postAnswer(vocab,json.createObjectNode().put("mode","typing").put("answer","wrong").put("durationMs",1000),true).andExpect(status().isOk());
        postAnswer(vocab,json.createObjectNode().put("mode","typing").put("answer","friend").put("durationMs",2000),true).andExpect(status().isOk());
        postAnswer(grammar,json.createObjectNode().put("language","vi").put("answer","Bạn tôi ở đây."),true).andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("correct"));
        postAnswer(grammar,json.createObjectNode().put("language","vi").put("answer","Private submission must not be logged").put("durationMs",4000),true).andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("unavailable"));
        postAnswer(grammar,json.createObjectNode().put("language","vi").put("answer","Bạn tôi ở đây."),false).andExpect(status().isOk());
        var nativeLesson=body(mvc.perform(get("/api/listening/lessons/"+unit)).andExpect(status().isOk()).andReturn());
        for(String answer:List.of("My friend is here.","wrong")) postAnswer("/api/listening/lessons/"+unit+"/segments/"+word+"/check",json.createObjectNode().put("contentVersion",nativeLesson.path("contentVersion").asText()).put("answer",answer).put("durationMs",1500),true).andExpect(status().isOk());
        var videoDetail=body(mvc.perform(get("/api/listening/videos/"+video)).andExpect(status().isOk()).andReturn());
        int duration=1200;for(String answer:List.of("My friend is here.","wrong")) postAnswer("/api/listening/videos/"+video+"/cues/"+cue+"/check",json.createObjectNode().put("contentVersion",videoDetail.path("contentVersion").asText()).put("answer",answer).put("durationMs",duration),true).andExpect(status().isOk());
        var result=summary(30);assertThat(result.path("eventCount").asInt()).isEqualTo(8);assertThat(result.path("gradedCount").asInt()).isEqualTo(7);assertThat(result.path("correctCount").asInt()).isEqualTo(4);
        assertThat(result.path("trackedDurationMs").asLong()).isEqualTo(12400);assertThat(result.path("timedEventCount").asInt()).isEqualTo(7);assertThat(result.path("durationCoveragePercent").asDouble()).isEqualTo(87.5);
        String payload=String.join(" ",db.sql("SELECT payload FROM analytics.learning_events WHERE user_id=:u").param("u",user).query(String.class).list());
        assertThat(payload).doesNotContain("Private submission","referenceTranslation","answer","email","token");
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND is_correct IS NULL").param("u",user).query(Long.class).single()).isEqualTo(1);
    }
    @Test void summaryIsPrivateValidatesDaysAndNeverInventsMissingDuration() throws Exception {
        mvc.perform(get("/api/analytics/me/summary")).andExpect(status().isUnauthorized());
        for(String days:List.of("0","366","bad")) mvc.perform(get("/api/analytics/me/summary").param("days",days).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isBadRequest());
        events.record(EventInput.graded(other,Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_typing",true,60000,Map.of("mode","typing")));
        var empty=summary(30);assertThat(empty.path("eventCount").asLong()).isZero();assertThat(empty.path("domains").size()).isEqualTo(7);assertThat(empty.path("accuracyPercent").isMissingNode() || empty.path("accuracyPercent").isNull()).isTrue();
        events.record(EventInput.graded(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_typing",false,null,Map.of("mode","typing")));
        var result=summary(30);assertThat(result.path("eventCount").asLong()).isEqualTo(1);assertThat(result.path("trackedDurationMs").asLong()).isZero();assertThat(result.path("studyMinutes").asDouble()).isZero();assertThat(result.path("durationCoveragePercent").asDouble()).isZero();
        for(int duration:List.of(-1,3600001)) postAnswer("/api/vocabulary/words/"+word+"/check",json.createObjectNode().put("mode","typing").put("answer","friend").put("durationMs",duration),true).andExpect(status().isBadRequest());
        assertThat(summary(30).path("eventCount").asInt()).isEqualTo(1);
    }
    @Test void summaryUsesVietnamCalendarBoundaryExcludesFutureAndRanksOnlyWeakSkillsWithEnoughSamples() throws Exception {
        for(int i=0;i<4;i++) events.record(EventInput.graded(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_typing",i==0,1000,Map.of("mode","typing")));
        for(int i=0;i<2;i++) events.record(EventInput.graded(user,Type.GRAMMAR_GRADE,Domain.GRAMMAR,exercise,"grammar_translation_vi",false,null,Map.of("mode","exact")));
        for(int i=0;i<3;i++) events.record(EventInput.graded(user,Type.LISTENING_CHECK,Domain.LISTENING,word,"listening_dictation",true,null,Map.of("mode","dictation")));
        events.record(EventInput.graded(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,"old","vocab_typing",false,null,Map.of("mode","typing")));
        events.record(EventInput.graded(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,"future","vocab_typing",false,null,Map.of("mode","typing")));
        db.sql("UPDATE analytics.learning_events SET occurred_at=:time WHERE content_id='old' AND user_id=:u").param("time",Instant.parse("2026-12-09T16:59:59Z").atOffset(ZoneOffset.UTC)).param("u",user).update();
        db.sql("UPDATE analytics.learning_events SET occurred_at=:time WHERE content_id='future' AND user_id=:u").param("time",NOW.plusSeconds(1).atOffset(ZoneOffset.UTC)).param("u",user).update();
        var result=summary(1);assertThat(result.path("fromDate").asText()).isEqualTo("2026-12-10");assertThat(result.path("eventCount").asInt()).isEqualTo(9);
        assertThat(result.path("weakSkills").size()).isEqualTo(1);assertThat(result.path("weakSkills").get(0).path("accuracyPercent").asDouble()).isEqualTo(25);
        assertThat(summary(2).path("eventCount").asInt()).isEqualTo(10);
    }
    @Test void aiPartialAndIncorrectAreObservedWithoutTurningUncertaintyIntoCorrectAnswers() throws Exception {
        when(ai.available()).thenReturn(true);
        when(ai.grade(org.mockito.ArgumentMatchers.any(),org.mockito.ArgumentMatchers.anyString(),org.mockito.ArgumentMatchers.eq("vi")))
            .thenReturn(Optional.of(new com.tomtoeic.grammar.GrammarGradingModels.Decision("partial","Thiếu một ý.")))
            .thenReturn(Optional.of(new com.tomtoeic.grammar.GrammarGradingModels.Decision("incorrect","Chưa đúng ý.")));
        String path="/api/grammar/exercises/"+exercise+"/grade";
        postAnswer(path,json.createObjectNode().put("language","vi").put("answer","Bản dịch một phần"),true).andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("partial"));
        postAnswer(path,json.createObjectNode().put("language","vi").put("answer","Bản dịch không đúng"),true).andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("incorrect"));
        var result=summary(30);assertThat(result.path("gradedCount").asInt()).isEqualTo(2);assertThat(result.path("correctCount").asInt()).isZero();
        assertThat(db.sql("SELECT score_value FROM analytics.learning_events WHERE user_id=:u ORDER BY score_value").param("u",user).query(java.math.BigDecimal.class).list()).containsExactly(new java.math.BigDecimal("0.00"),new java.math.BigDecimal("50.00"));
    }
    @Test void selfReportsAreUnscoredRecordedAfterCommitAndDiscardedOnRollback() throws Exception {
        String path="/api/vocabulary/me/units/"+unit+"/words/"+word+"/state";
        mvc.perform(put(path).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content("{\"known\":true,\"flagged\":true}")).andExpect(status().isOk());
        assertThat(summary(30).path("eventCount").asInt()).isEqualTo(1);assertThat(summary(30).path("gradedCount").asInt()).isZero();
        new TransactionTemplate(transactions).executeWithoutResult(status -> {learning.state(user,unit,word,new VocabularyModels.State(false,false));status.setRollbackOnly();});
        assertThat(summary(30).path("eventCount").asInt()).isEqualTo(1);assertThat(db.sql("SELECT known FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",user).query(Boolean.class).single()).isTrue();
    }
    @Test void failingAnalyticsInsertCannotRollbackOrFailMainLearningWriteAndStrictModeDoesReportErrors() throws Exception {
        long failures=events.failureCount();db.sql("ALTER TABLE analytics.learning_events RENAME TO learning_events_offline").update();
        try {
            mvc.perform(put("/api/vocabulary/me/units/"+unit+"/words/"+word+"/state").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content("{\"known\":true,\"flagged\":true}")).andExpect(status().isOk());
            assertThat(db.sql("SELECT known FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",user).query(Boolean.class).single()).isTrue();
            assertThat(events.failureCount()).isEqualTo(failures+1);
            mvc.perform(get("/api/analytics/me/summary").with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isServiceUnavailable());
        } finally {db.sql("ALTER TABLE analytics.learning_events_offline RENAME TO learning_events").update();}
        var invalid=new EventInput(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_typing",true,null,null,Map.of("answer","must not persist"));
        assertThatCode(() -> events.record(invalid)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new LearningEventService(writer,true).record(invalid)).isInstanceOf(IllegalArgumentException.class);
    }
    @Test void recordBatchPersistsMultipleEventsUnderSingleSavepointAndIsolatesFailures() {
        events.recordBatch(List.of(
            EventInput.graded(user,Type.EXAM_ANSWER,Domain.EXAM,"q1","part5_tense",true,500,Map.of("mode","exam","source","server")),
            EventInput.graded(user,Type.EXAM_ANSWER,Domain.EXAM,"q2","part5_tense",false,800,Map.of("mode","exam","source","server")),
            new EventInput(user,Type.EXAM_COMPLETE,Domain.EXAM,"test1",null,null,java.math.BigDecimal.valueOf(650),12000,Map.of("mode","exam","source","server"))
        ));
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND domain='EXAM'").param("u",user).query(Long.class).single()).isEqualTo(3);
        var badBatch=List.of(new EventInput(user,Type.EXAM_ANSWER,Domain.EXAM,"q3","part5_tense",true,null,null,Map.of("answer","forbidden")));
        assertThatCode(() -> events.recordBatch(badBatch)).doesNotThrowAnyException();
        assertThatThrownBy(() -> new LearningEventService(writer,true).recordBatch(badBatch)).isInstanceOf(IllegalArgumentException.class);
    }
}
