package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.github.f4b6a3.ulid.UlidCreator;
import java.util.*;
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
@Sql({"/vocabulary-api-test.sql","/listening-api-test.sql","/listening-studio-test.sql"}) @Transactional
class ListeningApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    String unit,word,otherUnit;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed() {
        String c=id(),b=id();unit=id();word=id();otherUnit=id();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','TOEIC',0)").param("id",c).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,:slug,'A1','A1',0)").param("id",b).param("c",c).param("slug","test-"+UUID.randomUUID()).update();
        for (String u : List.of(unit,otherUnit)) db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,:slug,'People',0)").param("id",u).param("b",b).param("slug",u).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en,example_vi) VALUES(:id,'friend','bạn','My friend is here.','Bạn tôi ở đây.')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",id()).param("u",unit).param("w",word).update();
        db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:w,'EXAMPLE','und','UNKNOWN','https://example.com/sentence.mp3')").param("id",id()).param("w",word).update();
    }
    JsonNode body(MvcResult result) throws Exception {return json.readTree(result.getResponse().getContentAsString());}
    String version() throws Exception {return body(mvc.perform(get("/api/listening/lessons/"+unit)).andExpect(status().isOk()).andReturn()).path("contentVersion").asText();}
    String segmentPath() {return "/api/listening/lessons/"+unit+"/segments/"+word;}
    String progressPath() {return "/api/listening/me/lessons/"+unit+"/progress";}
    String login() throws Exception {
        var result=mvc.perform(post("/api/auth/register").header("Origin","http://localhost:3000").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email",UUID.randomUUID()+"@example.com","password","password-123","displayName","Test"))))
            .andExpect(status().isCreated()).andReturn();
        return "Bearer "+body(result).path("accessToken").asText();
    }
    ObjectNode update(String version,int revision) {
        return json.createObjectNode().put("contentVersion",version).put("expectedRevision",revision).put("requestId",UUID.randomUUID().toString())
            .put("segmentId",word).put("mode","dictation").put("completed",false);
    }
    @Test void catalogUsesActualAudioAndDoesNotRevealTranscript() throws Exception {
        mvc.perform(get("/api/listening/channels")).andExpect(status().isOk()).andExpect(jsonPath("$[0].lessonCount").value(1));
        mvc.perform(get("/api/listening/lessons").param("channel","TOEIC").param("level","A1")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].id").value(unit)).andExpect(jsonPath("$.items[0].media.kind").value("audio_sentence"));
        mvc.perform(get("/api/listening/lessons/"+unit)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.segments[0].id").value(word)).andExpect(jsonPath("$.segments[0].audio[0].url").value("https://example.com/sentence.mp3"))
            .andExpect(jsonPath("$.segments[0].textEn").doesNotExist()).andExpect(jsonPath("$.segments[0].startMs").doesNotExist())
            .andExpect(jsonPath("$.capabilities.timedTranscript").value(false));
        mvc.perform(get("/api/listening/lessons/"+otherUnit)).andExpect(status().isNotFound());
    }
    @Test void checksAndRevealsOnlyAfterExplicitRequestAndDoesNotPersistScores() throws Exception {
        String version=version();
        for (int i=0;i<2;i++) mvc.perform(post(segmentPath()+"/check").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version,"answer","MY friend is here!"))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true)).andExpect(jsonPath("$.referenceText").value("My friend is here."));
        mvc.perform(post(segmentPath()+"/check").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version,"answer",""))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false)).andExpect(jsonPath("$.tokens[0].operation").value("delete"));
        mvc.perform(post(segmentPath()+"/reveal").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.translation").value("Bạn tôi ở đây."));
        assertThat(db.sql("SELECT count(*) FROM listening.progress").query(Long.class).single()).isZero();
        mvc.perform(post(segmentPath().replace(word,id())+"/reveal").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version))))
            .andExpect(status().isNotFound());
    }
    @Test void validatesLimitsAndRejectsStaleContent() throws Exception {
        mvc.perform(get("/api/listening/lessons").param("size","101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/listening/lessons").param("level","fake")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/listening/lessons").param("channel","fake")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/listening/lessons").param("q","%" )).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        String version=version();
        mvc.perform(post(segmentPath()+"/check").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version,"answer","x".repeat(2001)))))
            .andExpect(status().isBadRequest());
        db.sql("UPDATE vocabulary.words SET example_en='Changed content.' WHERE id=:id").param("id",word).update();
        assertThat(version()).isNotEqualTo(version);
        mvc.perform(post(segmentPath()+"/reveal").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version))))
            .andExpect(status().isConflict());
    }
    @Test void progressIsPrivateIdempotentAndUsesOptimisticRevision() throws Exception {
        mvc.perform(get(progressPath())).andExpect(status().isUnauthorized());
        String a=login(),b=login(),version=version();
        mvc.perform(get(progressPath()).header("Authorization",a)).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(0));
        var input=update(version,0);
        for (int i=0;i<2;i++) mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(input.toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        mvc.perform(get(progressPath()).header("Authorization",b)).andExpect(jsonPath("$.revision").value(0));
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(version,0).toString())).andExpect(status().isConflict());
        input.put("mode","shadow");
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isConflict());
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(version,1).put("mode","shadow").toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(2));
        assertThat(db.sql("SELECT count(*) FROM listening.progress").query(Long.class).single()).isEqualTo(1);
    }
    @Test void changedContentRequiresExplicitResumeReset() throws Exception {
        String a=login(),old=version();
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(old,0).toString())).andExpect(status().isOk());
        db.sql("UPDATE vocabulary.words SET example_en='A different sentence.' WHERE id=:id").param("id",word).update();
        mvc.perform(get(progressPath()).header("Authorization",a)).andExpect(jsonPath("$.contentChanged").value(true)).andExpect(jsonPath("$.contentVersion").value(old));
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(old,1).toString())).andExpect(status().isConflict());
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(version(),1).toString()))
            .andExpect(status().isOk()).andExpect(jsonPath("$.contentChanged").value(false)).andExpect(jsonPath("$.revision").value(2));
    }
    @Test void validatesProgressMembershipAndPayloadAndKeepsCors() throws Exception {
        String a=login(),version=version();
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(version,0).put("segmentId",id()).toString())).andExpect(status().isNotFound());
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(version,0).put("mode","ai").toString())).andExpect(status().isBadRequest());
        mvc.perform(put(progressPath()).header("Authorization",a).contentType(MediaType.APPLICATION_JSON).content(update(version,0).put("requestId","bad").toString())).andExpect(status().isBadRequest());
        mvc.perform(options(segmentPath()+"/check").header("Origin","http://localhost:3000").header("Access-Control-Request-Method","POST"))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","http://localhost:3000"));
    }
    @Test void audioStudioTranscriptHasNoFakeTimelineAndPreparedWordsInvalidateVersion()throws Exception{
        String initial=version();var transcript=body(mvc.perform(get("/api/listening/lessons/"+unit+"/transcript")).andExpect(status().isOk()).andReturn());assertThat(transcript.path("cues").get(0).path("words").size()).isEqualTo(4);assertThat(transcript.toString()).doesNotContain("startMs","endMs","durationMs");
        db.sql("INSERT INTO listening.audio_segment_words(word_id,source_text,words_json,provenance) VALUES(:id,'My friend is here.',:words,'local exact dictionary')").param("id",word).param("words","[{\"text\":\"My\"},{\"text\":\"friend\",\"ipa\":\"frend\"},{\"text\":\"is\"},{\"text\":\"here.\"}]").update();String next=version();assertThat(next).isNotEqualTo(initial);
        mvc.perform(get("/api/listening/lessons/"+unit)).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("frend"))));
        mvc.perform(get("/api/listening/lessons/"+unit+"/transcript")).andExpect(status().isOk()).andExpect(jsonPath("$.cues[0].words[1].ipa").value("frend"));
        mvc.perform(post(segmentPath()+"/reveal").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",initial)))).andExpect(status().isConflict());
        db.sql("UPDATE vocabulary.words SET example_en='My friend was here.' WHERE id=:id").param("id",word).update();mvc.perform(get("/api/listening/lessons/"+unit+"/transcript")).andExpect(status().isOk()).andExpect(content().string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("frend"))));
    }
    @Test void audioFlagsAreUserScopedAndRejectForeignSegments()throws Exception{
        String token=login(),url="/api/listening/me/lessons/"+unit+"/flags";var in=json.createObjectNode().put("contentVersion",version()).put("cueId",word);mvc.perform(get(url)).andExpect(status().isUnauthorized());
        for(int n=0;n<2;n++)mvc.perform(put(url).header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(1));
        mvc.perform(get(url).header("Authorization",login())).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(0));in.put("cueId",id());mvc.perform(put(url).header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isNotFound());in.put("cueId",word);
        mvc.perform(delete(url).header("Authorization",token).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(0));
    }

    @Test void hintIsOneWordNoReferenceAndValidatesContentVersionMembership()throws Exception{String v=version();var request=json.createObjectNode().put("contentVersion",v).put("answer","My wrong");String url=segmentPath()+"/hint";var hint=body(mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isOk()).andReturn());assertThat(hint.path("position").asInt()).isEqualTo(1);assertThat(hint.path("nextWord").asText()).isEqualTo("friend");assertThat(hint.toString()).doesNotContain("referenceText","translation","words","My friend is here");request.put("answer","My friend is here.");mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.nextWord").doesNotExist());request.put("contentVersion","0".repeat(64));mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isConflict());request.put("contentVersion",v);mvc.perform(post("/api/listening/lessons/"+otherUnit+"/segments/"+word+"/hint").contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isNotFound());}

    @Test void batchLessonsPageMatchesDetailContentVersionsExactly() throws Exception {
        String word2 = id();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en,example_vi) VALUES(:id,'team','nhóm','Our team met today.','Nhóm chúng tôi đã họp hôm nay.')")
            .param("id", word2).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)")
            .param("id", id()).param("u", otherUnit).param("w", word2).update();
        db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:w,'EXAMPLE','und','UNKNOWN','https://example.com/team.mp3')")
            .param("id", id()).param("w", word2).update();
        db.sql("INSERT INTO listening.audio_segment_words(word_id,source_text,words_json,provenance) VALUES(:id,'Our team met today.','[{\"text\":\"Our\"}]','qa')")
            .param("id", word2).update();

        JsonNode page = body(mvc.perform(get("/api/listening/lessons").param("channel", "TOEIC").param("level", "A1"))
            .andExpect(status().isOk()).andReturn());
        assertThat(page.path("total").asInt()).isEqualTo(2);
        for (JsonNode item : page.path("items")) {
            String lessonId = item.path("id").asText();
            JsonNode detail = body(mvc.perform(get("/api/listening/lessons/" + lessonId)).andExpect(status().isOk()).andReturn());
            assertThat(item.path("contentVersion").asText()).isEqualTo(detail.path("contentVersion").asText());
            assertThat(item.path("segmentCount").asInt()).isEqualTo(detail.path("segmentCount").asInt());
        }
    }

}
