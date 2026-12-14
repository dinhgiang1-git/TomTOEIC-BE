package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql("/vocabulary-api-test.sql") @Transactional
class VocabularyApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    String collection,book,unit,word,slug;
    static String id() { return UlidCreator.getMonotonicUlid().toString(); }
    @BeforeEach void seed() {
        collection=id();book=id();unit=id();word=id();slug="test-"+UUID.randomUUID();
        db.sql("INSERT INTO vocabulary.collections(id,code,title) VALUES(:id,'TOEIC','TOEIC')").param("id",collection).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,source_unit_count,source_item_count) VALUES(:id,:collection,:slug,'A1','A1',1,2)").param("id",book).param("collection",collection).param("slug",slug).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,source_item_count) VALUES(:id,:book,'people','People',2)").param("id",unit).param("book",book).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,reading) VALUES(:id,'friend','bạn bè','/frend/')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,0)").param("id",id()).param("unit",unit).param("word",word).update();
        db.sql("INSERT INTO vocabulary.word_additional_meanings(id,word_id,meaning_vi,sort_order) VALUES(:id,:word,'người bạn',0)").param("id",id()).param("word",word).update();
        db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:word,'WORD','und','FEMALE','https://example.com/friend.mp3')").param("id",id()).param("word",word).update();
    }
    String login() throws Exception {
        var result=mvc.perform(post("/api/auth/register").header("Origin","http://localhost:3000").contentType(MediaType.APPLICATION_JSON)
            .content("{\"email\":\""+UUID.randomUUID()+"@example.com\",\"password\":\"password-123\",\"displayName\":\"Test\"}"))
            .andExpect(status().isCreated()).andReturn();
        return "Bearer "+json.readTree(result.getResponse().getContentAsString()).path("accessToken").asText();
    }
    JsonNode body(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()); }
    String create(String bearer) throws Exception {
        return body(mvc.perform(post("/api/vocabulary/me/notebooks").header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"My words\"}"))
            .andExpect(status().isCreated()).andReturn()).path("id").asText();
    }
    @Test void servesRealCountsWordsMeaningsAndAudioPublicly() throws Exception {
        mvc.perform(get("/api/vocabulary/collections")).andExpect(status().isOk());
        mvc.perform(get("/api/vocabulary/books/"+slug)).andExpect(status().isOk()).andExpect(jsonPath("$.wordCount").value(1)).andExpect(jsonPath("$.sourceWordCount").value(2));
        mvc.perform(get("/api/vocabulary/books/"+slug+"/units/people/words").param("q","friend").param("size","1"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].id").value(word))
            .andExpect(jsonPath("$.items[0].ipa").value("/frend/")).andExpect(jsonPath("$.items[0].audio[0].locale").value("und"))
            .andExpect(jsonPath("$.items[0].additionalMeanings[0].meaning").value("người bạn"));
        mvc.perform(get("/api/vocabulary/books/"+slug+"/units/people/words").param("q","%"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
    }
    @Test void rejectsInvalidPagingAndUnknownBookUnitCombinations() throws Exception {
        String path="/api/vocabulary/books/"+slug+"/units/people/words";
        mvc.perform(get(path).param("size","201")).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("page","-1")).andExpect(status().isBadRequest());
        mvc.perform(get(path).param("q","x".repeat(121))).andExpect(status().isBadRequest());
        mvc.perform(get("/api/vocabulary/books/missing/units/people/words")).andExpect(status().isNotFound());
        mvc.perform(get("/api/vocabulary/words/"+id())).andExpect(status().isNotFound());
    }
    @Test void requiresJwtAndScopesLearningStateToUserAndMembership() throws Exception {
        String path="/api/vocabulary/me/units/"+unit+"/words/"+word+"/state";
        mvc.perform(put(path).contentType(MediaType.APPLICATION_JSON).content("{\"known\":true,\"flagged\":true}")).andExpect(status().isUnauthorized());
        String a=login(),b=login();
        mvc.perform(put(path).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content("{\"known\":true,\"flagged\":true}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.known").value(true));
        mvc.perform(put(path).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content("{\"known\":false,\"flagged\":true}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.known").value(false));
        mvc.perform(get("/api/vocabulary/me/books/"+slug+"/progress").header("Authorization",a)).andExpect(jsonPath("$[0].flaggedCount").value(1));
        mvc.perform(get("/api/vocabulary/me/units/"+unit+"/states").header("Authorization",b)).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(put(path.replace(word,id())).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content("{\"known\":true,\"flagged\":false}")).andExpect(status().isNotFound());
        mvc.perform(put(path).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content("{\"known\":true}")).andExpect(status().isBadRequest());
    }
    @Test void notebookCrudIsPrivateAndCannotLeakWordsThroughPublicLookup() throws Exception {
        String a=login(),b=login(),notebook=create(a);
        mvc.perform(get("/api/vocabulary/me/notebooks/"+notebook).header("Authorization",b)).andExpect(status().isNotFound());
        mvc.perform(delete("/api/vocabulary/me/notebooks/"+notebook).header("Authorization",b)).andExpect(status().isNotFound());
        String path="/api/vocabulary/me/notebooks/"+notebook+"/words";
        var added=body(mvc.perform(post(path).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content("{\"term\":\"secret\",\"meaning\":\"riêng tư\"}"))
            .andExpect(status().isCreated()).andReturn());
        String personal=added.path("id").asText();
        assertThat(personal).matches("[0-7][0-9A-HJKMNP-TV-Z]{25}");
        mvc.perform(get("/api/vocabulary/words/"+personal)).andExpect(status().isNotFound());
        mvc.perform(get(path).header("Authorization",b)).andExpect(status().isNotFound());
        mvc.perform(put(path+"/"+personal).header("Authorization",b).contentType(MediaType.APPLICATION_JSON).content("{\"term\":\"hacked\",\"meaning\":\"x\"}")).andExpect(status().isNotFound());
        var edited=body(mvc.perform(put(path+"/"+personal).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content("{\"term\":\"updated\",\"meaning\":\"mới\"}"))
            .andExpect(status().isOk()).andReturn());
        mvc.perform(get(path).header("Authorization",a)).andExpect(jsonPath("$.total").value(1)).andExpect(jsonPath("$.items[0].term").value("updated"));
        mvc.perform(delete(path+"/"+edited.path("id").asText()).header("Authorization",a)).andExpect(status().isNoContent());
        mvc.perform(delete("/api/vocabulary/me/notebooks/"+notebook).header("Authorization",a)).andExpect(status().isNoContent());
    }
    @Test void copyingBookWordsDoesNotModifyBookAndPreservesMedia() throws Exception {
        String token=login(),notebook=create(token),path="/api/vocabulary/me/notebooks/"+notebook+"/words";
        var copied=body(mvc.perform(post(path+"/"+word+"/copy").header("Authorization",token)).andExpect(status().isCreated())
            .andExpect(jsonPath("$.audio[0].url").value("https://example.com/friend.mp3")).andExpect(jsonPath("$.additionalMeanings.length()").value(1)).andReturn());
        assertThat(copied.path("id").asText()).isNotEqualTo(word);
        mvc.perform(put(path+"/"+copied.path("id").asText()).header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content("{\"term\":\"changed\",\"meaning\":\"đổi\"}"))
            .andExpect(status().isOk());
        mvc.perform(get("/api/vocabulary/words/"+word)).andExpect(jsonPath("$.term").value("friend"));
    }
    @Test void validatesNotebookPayloadAndAllowsCorsWriteMethods() throws Exception {
        String token=login();
        mvc.perform(post("/api/vocabulary/me/notebooks").header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"   \"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(options("/api/vocabulary/me/notebooks/"+id()).header("Origin","http://localhost:3000").header("Access-Control-Request-Method","DELETE"))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Methods",org.hamcrest.Matchers.containsString("DELETE")));
    }

    @Test void distractorPoolBalancesPosExcludesTargetAndPrivateAndValidatesParents() throws Exception {
        String second=id();db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title) VALUES(:id,:b,'other','Other')").param("id",second).param("b",book).update();
        for(int n=0;n<140;n++) {String w=id();db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,part_of_speech) VALUES(:id,:term,:meaning,:part)").param("id",w).param("term","word"+n).param("meaning","nghĩa"+n).param("part",n<130?"n.":"v.").update();
            db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,0)").param("id",id()).param("unit",second).param("word",w).update();}
        String privateId=id();db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'secret','private')").param("id",privateId).update();
        var data=body(mvc.perform(get("/api/vocabulary/books/"+slug+"/units/people/distractor-pool")).andExpect(status().isOk()).andReturn());
        assertThat(data.size()).isEqualTo(120);int verbs=0;
        for(var item:data) {assertThat(item.path("id").asText()).isNotIn(word,privateId);assertThat(item.has("audio")).isFalse();if(item.path("part").asText().equals("v."))verbs++;}
        assertThat(verbs).isEqualTo(10);
        mvc.perform(get("/api/vocabulary/books/"+slug+"/units/missing/distractor-pool")).andExpect(status().isNotFound());
    }
    String subject(String bearer) throws Exception {
        return json.readTree(java.util.Base64.getUrlDecoder().decode(bearer.substring(7).split("\\.")[1])).path("sub").asText();
    }
    void learningState(String user,String unitId,String wordId,boolean known,boolean flagged) {
        db.sql("INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged) VALUES(:id,:user,:unit,:word,:known,:flagged)")
            .param("id",id()).param("user",user).param("unit",unitId).param("word",wordId).param("known",known).param("flagged",flagged).update();
    }
    @Test void aggregateProgressRequiresJwtReturnsAllBooksAndKeepsEmptyBooksZero() throws Exception {
        String empty=id();db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,source_unit_count,source_item_count) VALUES(:id,:c,'empty-book','Empty','B2',999,999)")
            .param("id",empty).param("c",collection).update();
        mvc.perform(get("/api/vocabulary/me/books/progress")).andExpect(status().isUnauthorized());
        var rows=body(mvc.perform(get("/api/vocabulary/me/books/progress").header("Authorization",login())).andExpect(status().isOk())
            .andExpect(header().string("Cache-Control","no-store")).andReturn());
        assertThat(rows.size()).isEqualTo(2);
        for(var row:rows) {assertThat(row.path("knownCount").asLong()).isZero();assertThat(row.path("flaggedCount").asLong()).isZero();assertThat(row.path("completedTopicCount").asLong()).isZero();}
        var actual=java.util.stream.StreamSupport.stream(rows.spliterator(),false).filter(x->x.path("bookId").asText().equals(empty)).findFirst().orElseThrow();
        assertThat(actual.path("wordCount").asLong()).isZero();assertThat(actual.path("topicCount").asLong()).isZero();
    }
    @Test void aggregateProgressCountsScopedMembershipsAndOnlyNonemptyCompletedTopics() throws Exception {
        String a=login(),b=login(),user=subject(a),other=subject(b),second=id(),empty=id(),otherBook=id(),otherUnit=id(),secondWord=id();
        for(String u:java.util.List.of(second,empty)) db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title) VALUES(:id,:book,:slug,'Topic')").param("id",u).param("book",book).param("slug",u).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'second','Second')").param("id",secondWord).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id) VALUES(:id,:unit,:word)").param("id",id()).param("unit",unit).param("word",secondWord).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id) VALUES(:id,:unit,:word)").param("id",id()).param("unit",second).param("word",word).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code) VALUES(:id,:c,'other-book','Other','B1')").param("id",otherBook).param("c",collection).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title) VALUES(:id,:book,'other','Other')").param("id",otherUnit).param("book",otherBook).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id) VALUES(:id,:unit,:word)").param("id",id()).param("unit",otherUnit).param("word",word).update();
        learningState(user,unit,word,true,true);learningState(user,unit,secondWord,true,false);learningState(user,second,word,false,true);learningState(other,otherUnit,word,true,false);
        // An obsolete state not in the current membership must not inflate counts.
        learningState(user,empty,secondWord,true,true);
        var rows=body(mvc.perform(get("/api/vocabulary/me/books/progress").header("Authorization",a)).andExpect(status().isOk()).andReturn());
        var actual=java.util.stream.StreamSupport.stream(rows.spliterator(),false).filter(x->x.path("bookId").asText().equals(book)).findFirst().orElseThrow();
        assertThat(actual.path("wordCount").asLong()).isEqualTo(3);assertThat(actual.path("knownCount").asLong()).isEqualTo(2);
        assertThat(actual.path("flaggedCount").asLong()).isEqualTo(2);assertThat(actual.path("topicCount").asLong()).isEqualTo(3);assertThat(actual.path("completedTopicCount").asLong()).isEqualTo(1);
        var unitRows=body(mvc.perform(get("/api/vocabulary/me/books/"+slug+"/progress").header("Authorization",a)).andReturn());
        for(String field:java.util.List.of("wordCount","knownCount","flaggedCount")) assertThat(java.util.stream.StreamSupport.stream(unitRows.spliterator(),false).mapToLong(x->x.path(field).asLong()).sum()).isEqualTo(actual.path(field).asLong());
        var otherRows=body(mvc.perform(get("/api/vocabulary/me/books/progress").header("Authorization",b)).andReturn());
        assertThat(java.util.stream.StreamSupport.stream(otherRows.spliterator(),false).filter(x->x.path("bookId").asText().equals(book)).findFirst().orElseThrow().path("knownCount").asLong()).isZero();
        assertThat(java.util.stream.StreamSupport.stream(rows.spliterator(),false).filter(x->x.path("bookId").asText().equals(otherBook)).findFirst().orElseThrow().path("knownCount").asLong()).isZero();
        // Shared word known in a second topic counts that membership independently.
        db.sql("UPDATE vocabulary.word_learning_state SET known=true WHERE user_id=:user AND unit_id=:unit").param("user",user).param("unit",second).update();
        var updated=body(mvc.perform(get("/api/vocabulary/me/books/progress").header("Authorization",a)).andReturn());
        var finished=java.util.stream.StreamSupport.stream(updated.spliterator(),false).filter(x->x.path("bookId").asText().equals(book)).findFirst().orElseThrow();
        assertThat(finished.path("knownCount").asLong()).isEqualTo(3);assertThat(finished.path("completedTopicCount").asLong()).isEqualTo(2);
    }

    @Test void lookupIsExactPublicOnlyAndNeverLeaksPrivateWords()throws Exception{
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'privateword','Private')").param("id",id()).update();mvc.perform(get("/api/vocabulary/lookup").param("term"," FRIEND ")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(word)).andExpect(header().string("Cache-Control","no-store"));
        mvc.perform(get("/api/vocabulary/lookup").param("term","fri")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));mvc.perform(get("/api/vocabulary/lookup").param("term","privateword")).andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(0));mvc.perform(get("/api/vocabulary/lookup").param("term"," ")).andExpect(status().isBadRequest());
    }

}
