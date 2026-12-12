package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.*;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql({"/vocabulary-api-test.sql","/leaderboard-test.sql"}) @Transactional
class VocabularyCheckProgressIntegrationTest {
    @Autowired MockMvc mvc; @Autowired JdbcClient db; @Autowired ObjectMapper json;
    @Autowired PlatformTransactionManager transactions;
    String user,other,collection,book,unit,word,slug;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed() {
        user=id();other=id();collection=id();book=id();unit=id();word=id();slug="progress-"+id();
        for(String u:List.of(user,other)) db.sql("INSERT INTO auth.users(id,email,display_name) VALUES(:id,:email,'Progress test')").param("id",u).param("email",u+"@example.com").update();
        db.sql("INSERT INTO vocabulary.collections(id,code,title) VALUES(:id,'TOEIC','TOEIC')").param("id",collection).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code) VALUES(:id,:c,:slug,'A1','A1')").param("id",book).param("c",collection).param("slug",slug).update();
        addUnit(unit,"first");
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en) VALUES(:id,'friend','bạn bè','My friend is here.')").param("id",word).update();
        member(unit);
    }
    void addUnit(String value,String unitSlug) {
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title) VALUES(:id,:b,:slug,'People')").param("id",value).param("b",book).param("slug",unitSlug).update();
    }
    void member(String value) {
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,0)").param("id",id()).param("unit",value).param("word",word).update();
    }
    ResultActions check(String who,String mode,String answer,String selected) throws Exception {
        var input=json.createObjectNode().put("mode",mode).put("answer",answer);
        if(selected!=null) input.put("unitId",selected);
        return mvc.perform(post("/api/vocabulary/words/"+word+"/check").with(jwt().jwt(j -> j.subject(who)))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input)));
    }
    long count(String table) {return db.sql("SELECT count(*) FROM "+table+" WHERE user_id=:user").param("user",user).query(Long.class).single();}
    @ParameterizedTest @CsvSource({"typing,FRIEND","choice,bạn bè","fill,friend","dictation,My friend is here!"})
    void correctModesPersistKnownAndProgress(String mode,String answer) throws Exception {
        check(user,mode,answer,unit).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.correct").value(true)).andExpect(jsonPath("$.state.unitId").value(unit))
            .andExpect(jsonPath("$.state.wordId").value(word)).andExpect(jsonPath("$.state.known").value(true))
            .andExpect(jsonPath("$.state.flagged").value(false)).andExpect(jsonPath("$.progress.knownCount").value(1))
            .andExpect(jsonPath("$.progress.wordCount").value(1)).andExpect(jsonPath("$.pointsAwarded").value(1));
        mvc.perform(get("/api/vocabulary/me/books/"+slug+"/progress").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(jsonPath("$[0].knownCount").value(1));
        mvc.perform(get("/api/vocabulary/me/units/"+unit+"/states").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(jsonPath("$[0].known").value(true));
        assertThat(count("vocabulary.review_cards")).isEqualTo(1);
        assertThat(count("analytics.learning_events")).isEqualTo(1);
    }
    @Test void fullUnitProgressReachesAllWordsAndWrongAnswerDoesNotReduceIt() throws Exception {
        String secondWord=id();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'teacher','giáo viên')").param("id",secondWord).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,1)")
            .param("id",id()).param("unit",unit).param("word",secondWord).update();
        check(user,"typing","friend",unit).andExpect(jsonPath("$.progress.wordCount").value(2)).andExpect(jsonPath("$.progress.knownCount").value(1));
        mvc.perform(get("/api/vocabulary/me/books/"+slug+"/progress").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(jsonPath("$[0].wordCount").value(2)).andExpect(jsonPath("$[0].knownCount").value(1));
        mvc.perform(post("/api/vocabulary/words/"+secondWord+"/check").with(jwt().jwt(j -> j.subject(user)))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("mode","typing","answer","teacher","unitId",unit))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.progress.wordCount").value(2)).andExpect(jsonPath("$.progress.knownCount").value(2));
        check(user,"typing","wrong",unit).andExpect(jsonPath("$.correct").value(false)).andExpect(jsonPath("$.progress.knownCount").value(2));
        mvc.perform(get("/api/vocabulary/me/books/"+slug+"/progress").with(jwt().jwt(j -> j.subject(user))))
            .andExpect(jsonPath("$[0].wordCount").value(2)).andExpect(jsonPath("$[0].knownCount").value(2));
    }
    @Test void wrongKeepsPreviousKnownAndFlaggedWithoutInventingKnown() throws Exception {
        check(user,"typing","wrong",unit).andExpect(status().isOk()).andExpect(jsonPath("$.state").doesNotExist())
            .andExpect(jsonPath("$.progress.knownCount").value(0)).andExpect(jsonPath("$.pointsAwarded").value(0));
        assertThat(count("vocabulary.word_learning_state")).isZero();
        mvc.perform(put("/api/vocabulary/me/units/"+unit+"/words/"+word+"/state").with(jwt().jwt(j -> j.subject(user)))
            .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("known",false,"flagged",true)))).andExpect(status().isOk());
        check(user,"typing","friend",unit).andExpect(jsonPath("$.state.known").value(true)).andExpect(jsonPath("$.state.flagged").value(true));
        check(user,"typing","wrong",unit).andExpect(jsonPath("$.correct").value(false)).andExpect(jsonPath("$.state.known").value(true))
            .andExpect(jsonPath("$.state.flagged").value(true)).andExpect(jsonPath("$.progress.knownCount").value(1)).andExpect(jsonPath("$.progress.flaggedCount").value(1));
    }
    @Test void repeatCorrectAndOtherUserDoNotDuplicateOrLeakState() throws Exception {
        var first=json.readTree(check(user,"typing","friend",unit).andReturn().getResponse().getContentAsString());
        var again=json.readTree(check(user,"choice","bạn bè",unit).andExpect(jsonPath("$.pointsAwarded").value(0)).andReturn().getResponse().getContentAsString());
        assertThat(again.path("state")).isEqualTo(first.path("state"));
        assertThat(count("vocabulary.word_learning_state")).isEqualTo(1);assertThat(count("leaderboard.awards")).isEqualTo(1);
        check(other,"typing","wrong",unit).andExpect(jsonPath("$.state").doesNotExist()).andExpect(jsonPath("$.progress.knownCount").value(0));
        mvc.perform(get("/api/vocabulary/me/books/"+slug+"/progress").with(jwt().jwt(j -> j.subject(other))))
            .andExpect(jsonPath("$[0].knownCount").value(0));
    }
    @Test void uniqueUnitCanBeInferredButAmbiguousWordsNeedExplicitUnit() throws Exception {
        check(user,"typing","friend",null).andExpect(status().isOk()).andExpect(jsonPath("$.state.unitId").value(unit));
        String second=id();addUnit(second,"second");member(second);
        check(user,"typing","friend",null).andExpect(status().isBadRequest());
        assertThat(count("vocabulary.word_learning_state")).isEqualTo(1);
        check(user,"typing","wrong",second).andExpect(jsonPath("$.progress.knownCount").value(0));
        check(user,"typing","friend",second).andExpect(jsonPath("$.state.unitId").value(second)).andExpect(jsonPath("$.progress.knownCount").value(1)).andExpect(jsonPath("$.pointsAwarded").value(0));
        assertThat(count("vocabulary.word_learning_state")).isEqualTo(2);assertThat(count("leaderboard.awards")).isEqualTo(1);
    }
    @Test void rejectsMissingAuthWrongUnitAndInvalidPayloadWithoutWrites() throws Exception {
        mvc.perform(post("/api/vocabulary/words/"+word+"/check").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("mode","typing","answer","friend","unitId",unit))))
            .andExpect(status().isUnauthorized());
        check(user,"typing","friend",id()).andExpect(status().isNotFound());
        check(user,"typing","friend","not-an-id").andExpect(status().isBadRequest());
        check(user,"flash","friend",unit).andExpect(status().isBadRequest());
        check(user,"typing"," ",unit).andExpect(status().isBadRequest());
        assertThat(count("vocabulary.word_learning_state")).isZero();assertThat(count("leaderboard.awards")).isZero();
        assertThat(count("vocabulary.review_cards")).isZero();assertThat(count("analytics.learning_events")).isZero();
    }
    @Test void transactionRollbackRemovesKnownRewardQueueAndEventTogether() {
        var tx=new TransactionTemplate(transactions);tx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
        assertThatThrownBy(() -> tx.execute(status -> {
            try {check(user,"typing","friend",unit).andExpect(status().isOk());} catch(Exception error) {throw new RuntimeException(error);}
            throw new IllegalStateException("rollback test");
        })).isInstanceOf(IllegalStateException.class);
        for(String table:List.of("vocabulary.word_learning_state","leaderboard.awards","vocabulary.review_cards","analytics.learning_events")) assertThat(count(table)).isZero();
    }

    @Test void confusionTelemetryRequiresMatchingPublicOptionAndIsPrivate() throws Exception {
        String distractor=id();db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'teacher','giáo viên')").param("id",distractor).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,1)").param("id",id()).param("unit",unit).param("word",distractor).update();
        String path="/api/vocabulary/words/"+word+"/check";
        for(String answer:List.of("giáo viên","unrelated")) mvc.perform(post(path).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("mode","choice","answer",answer,"unitId",unit,"selectedOptionId",distractor))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false));
        String history="/api/vocabulary/me/units/"+unit+"/confusions";
        mvc.perform(get(history)).andExpect(status().isUnauthorized());
        mvc.perform(get(history).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(1))
            .andExpect(jsonPath("$[0].wordId").value(word)).andExpect(jsonPath("$[0].confusedWordId").value(distractor)).andExpect(jsonPath("$[0].count").value(1));
        mvc.perform(get(history).with(jwt().jwt(j -> j.subject(other)))).andExpect(jsonPath("$.length()").value(0));
    }
}
