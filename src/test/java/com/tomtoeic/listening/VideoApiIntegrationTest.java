package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql({"/leaderboard-test.sql","/listening-video-test.sql","/listening-studio-test.sql"}) @Transactional
class VideoApiIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcClient db;@Autowired VideoImporter importer;
    ArrayNode bundle;String video,user;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed() throws Exception {
        bundle=(ArrayNode)json.readTree(getClass().getResourceAsStream("/listening/voa-videos.json"));
        importer.importBundle(bundle);video=db.sql("SELECT id FROM listening.videos WHERE youtube_id='WR9_nsLyaEY'").query(String.class).single();
        user=id();db.sql("INSERT INTO auth.users(id,email,display_name) VALUES(:id,:email,'Video test')").param("id",user).param("email",user+"@example.com").update();
    }
    JsonNode body(MvcResult result) throws Exception {return json.readTree(result.getResponse().getContentAsString());}
    JsonNode detail() throws Exception {return body(mvc.perform(get("/api/listening/videos/"+video)).andExpect(status().isOk()).andReturn());}
    String progress() {return "/api/listening/me/videos/"+video+"/progress";}
    ObjectNode checkpoint(long revision,String version) {return json.createObjectNode().put("contentVersion",version).put("expectedRevision",revision).put("requestId",UUID.randomUUID().toString()).put("positionMs",12000).put("mode","shadow").put("completed",true);}
    String timed() throws Exception {
        ObjectNode n=(ObjectNode)bundle.get(0);n.putObject("captions").put("youtubeId","WR9_nsLyaEY").put("timingVerified",true).put("sourceUrl","https://www.youtube.com/watch?v=WR9_nsLyaEY")
            .put("provenance","editor_manual").put("reviewer","TEST FIXTURE ONLY").put("reviewedOn","2026-01-01").put("evidence","Synthetic timing only in isolated test database; never published.");
        n.putArray("cues").addObject().put("key","fixture-first").put("startMs",1000).put("endMs",2500).put("textEn","My friend is here.").put("textVi","Bạn tôi ở đây.");
        importer.importBundle(bundle);return detail().path("cues").get(0).path("id").asText();
    }
    @Test void catalogHasRealMetadataNoInventedTranscriptAndStableReimport() throws Exception {
        mvc.perform(get("/api/listening/videos")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(4)).andExpect(jsonPath("$.items[0].media.youtubeId").value("WR9_nsLyaEY"))
            .andExpect(jsonPath("$.items[0].capabilities.dictation").value(false)).andExpect(jsonPath("$.items[0].captions.status").value("not_available"));
        JsonNode before=detail();assertThat(before.path("cues").isEmpty()).isTrue();assertThat(before.has("durationMs")).isFalse();
        importer.importBundle(bundle);assertThat(detail()).isEqualTo(before);
        assertThat(db.sql("SELECT count(*) FROM listening.video_sources").query(Long.class).single()).isEqualTo(4);
        mvc.perform(get("/api/listening/videos").param("size","101")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/listening/videos").param("q","%")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/listening/videos").param("level","A1").param("q","Anna")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        mvc.perform(get("/api/listening/videos/not-ulid")).andExpect(status().isNotFound());
    }
    @Test void progressRequiresAuthAndRejectsUnknownFieldsTimingAndDictationWithoutCues() throws Exception {
        mvc.perform(get(progress())).andExpect(status().isUnauthorized());
        var in=checkpoint(0,detail().path("contentVersion").asText());
        mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        in.put("mode","dictation");mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isBadRequest());
        in.put("mode","listen").put("positionMs",86400001);mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isBadRequest());
        in.put("positionMs",1).remove("expectedRevision");mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isBadRequest());
        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u").param("u",user).query(Long.class).single()).isZero();
        assertThat(db.sql("SELECT count(*) FROM leaderboard.activity_days WHERE user_id=:u").param("u",user).query(Long.class).single()).isZero();
    }
    @Test void checkpointsArePrivateIdempotentAndDetectStaleRevisionAndContent() throws Exception {
        var in=checkpoint(0,detail().path("contentVersion").asText());
        for(int i=0;i<2;i++) mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        in.put("positionMs",13000);mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isConflict());
        in.put("requestId",UUID.randomUUID().toString());mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isConflict());
        mvc.perform(get(progress()).with(jwt().jwt(j -> j.subject(id())))).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(0));
        ((ObjectNode)bundle.get(0)).put("description","Updated description");importer.importBundle(bundle);
        mvc.perform(get(progress()).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.contentChanged").value(true));
        mvc.perform(put(progress()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.put("expectedRevision",1).toString())).andExpect(status().isConflict());
    }
    @Test void reviewedCuesHideAnswersCheckAndRewardOnceWithoutAwardingGuestOrWrongAnswer() throws Exception {
        String cue=timed(),version=detail().path("contentVersion").asText(),path="/api/listening/videos/"+video+"/cues/"+cue;
        assertThat(detail().toString()).doesNotContain("My friend is here.","Synthetic timing");
        ObjectNode input=json.createObjectNode().put("contentVersion",version).put("answer","Wrong");
        mvc.perform(post(path+"/check").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false));
        input.put("answer","MY FRIEND is here!");mvc.perform(post(path+"/check").contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));
        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u").param("u",user).query(Long.class).single()).isZero();
        for(int i=0;i<2;i++) mvc.perform(post(path+"/check").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(true));
        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u AND kind='VIDEO'").param("u",user).query(Long.class).single()).isEqualTo(1);
        mvc.perform(post(path+"/reveal").contentType(MediaType.APPLICATION_JSON).content(json.createObjectNode().put("contentVersion",version).toString())).andExpect(status().isOk()).andExpect(jsonPath("$.translation").value("Bạn tôi ở đây."));
        importer.importBundle(bundle);assertThat(detail().path("cues").get(0).path("id").asText()).isEqualTo(cue);
        ((ObjectNode)bundle.get(0)).putArray("cues");importer.importBundle(bundle);
        mvc.perform(post(path+"/check").contentType(MediaType.APPLICATION_JSON).content(input.put("contentVersion",detail().path("contentVersion").asText()).toString())).andExpect(status().isNotFound());
        assertThat(db.sql("SELECT active FROM listening.video_cues WHERE id=:id").param("id",cue).query(Boolean.class).single()).isFalse();
    }
    @Test void importerRejectsUnreviewedMismatchedAndOverlappingCuesAtomically() throws Exception {
        timed();ObjectNode n=(ObjectNode)bundle.get(0);String version=detail().path("contentVersion").asText();
        ((ObjectNode)n.path("captions")).put("timingVerified",false);assertThatThrownBy(() -> importer.importBundle(bundle)).isInstanceOf(IllegalArgumentException.class);
        ((ObjectNode)n.path("captions")).put("timingVerified",true).put("youtubeId","abcdefghijk");assertThatThrownBy(() -> importer.importBundle(bundle)).isInstanceOf(IllegalArgumentException.class);
        ((ObjectNode)n.path("captions")).put("youtubeId","WR9_nsLyaEY");((ObjectNode)n.path("cues").get(0)).put("endMs",1);assertThatThrownBy(() -> importer.importBundle(bundle)).isInstanceOf(IllegalArgumentException.class);
        ((ObjectNode)n.path("cues").get(0)).put("endMs",2500).put("textEn","!!!");assertThatThrownBy(() -> importer.importBundle(bundle)).isInstanceOf(IllegalArgumentException.class);
        assertThat(detail().path("contentVersion").asText()).isEqualTo(version);
    }
    @Test void studioTranscriptIsExplicitAndFlagsArePrivateIdempotentAndMembershipChecked()throws Exception{
        mvc.perform(get("/api/listening/videos/"+video+"/transcript")).andExpect(status().isUnprocessableEntity());String cue=timed();
        ((ObjectNode)bundle.get(0)).put("durationMs",5000);var w=((ObjectNode)bundle.get(0).path("cues").get(0)).putArray("words");w.addObject().put("text","My").put("ipa","maɪ");w.addObject().put("text","friend");w.addObject().put("text","is");w.addObject().put("text","here.");importer.importBundle(bundle);
        var d=detail();String version=d.path("contentVersion").asText();assertThat(d.toString()).doesNotContain("maɪ","words","My friend");
        mvc.perform(get("/api/listening/videos/"+video+"/transcript")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.durationMs").value(5000)).andExpect(jsonPath("$.cues[0].words[0].ipa").value("maɪ"));
        mvc.perform(post("/api/listening/videos/"+video+"/cues/"+cue+"/reveal").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("contentVersion",version)))).andExpect(status().isOk()).andExpect(jsonPath("$.words[0].text").value("My"));
        String flags="/api/listening/me/videos/"+video+"/flags";mvc.perform(get(flags)).andExpect(status().isUnauthorized());var input=json.createObjectNode().put("contentVersion",version).put("cueId",cue);
        for(int n=0;n<2;n++)mvc.perform(put(flags).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(1));
        mvc.perform(get(flags).with(jwt().jwt(j->j.subject(id())))).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(0));input.put("cueId",id());mvc.perform(put(flags).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isNotFound());input.put("cueId",cue).put("contentVersion","0".repeat(64));mvc.perform(put(flags).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isConflict());input.put("contentVersion",version);
        for(int n=0;n<2;n++)mvc.perform(delete(flags).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(0));
        assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:id").param("id",user).query(Long.class).single()).isZero();
        w.get(0).deepCopy();((ObjectNode)w.get(0)).put("ipa","changed");importer.importBundle(bundle);assertThat(detail().path("contentVersion").asText()).isNotEqualTo(version);
    }
    @Test void importerRejectsWordTextAndUnverifiedOrOutOfCueTiming()throws Exception{timed();var cue=(ObjectNode)bundle.get(0).path("cues").get(0);cue.putArray("words").addObject().put("text","wrong");assertThatThrownBy(()->importer.importBundle(bundle)).hasMessageContaining("reproduce");cue.remove("words");((ObjectNode)bundle.get(0)).put("durationMs",1200);assertThatThrownBy(()->importer.importBundle(bundle)).hasMessageContaining("duration");}

    @Test void videoHintDisclosesOneTokenAndRetiredFlagsDisappear()throws Exception{String cue=timed(),version=detail().path("contentVersion").asText(),url="/api/listening/videos/"+video+"/cues/"+cue+"/hint";var request=json.createObjectNode().put("contentVersion",version).put("answer","My");mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isOk()).andExpect(jsonPath("$.nextWord").value("friend")).andExpect(jsonPath("$.referenceText").doesNotExist()).andExpect(jsonPath("$.words").doesNotExist());
        var flag=json.createObjectNode().put("contentVersion",version).put("cueId",cue);String flags="/api/listening/me/videos/"+video+"/flags";mvc.perform(put(flags).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(flag.toString())).andExpect(status().isOk());((ObjectNode)bundle.get(0)).putArray("cues");importer.importBundle(bundle);mvc.perform(get(flags).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.cueIds.length()").value(0));mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content(request.toString())).andExpect(status().isConflict());}

    @Test void catalogCheckpointBatchIsPrivateBoundedAndMarksStaleContent()throws Exception{
        String url="/api/listening/me/videos/progress";mvc.perform(get(url).param("ids",video)).andExpect(status().isUnauthorized());mvc.perform(get(url).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andExpect(jsonPath("$.items.length()").value(0));
        var checkpoint=checkpoint(0,detail().path("contentVersion").asText());mvc.perform(put(progress()).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(checkpoint.toString())).andExpect(status().isOk());
        mvc.perform(get(url).param("ids",video+","+id()).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].positionMs").value(12000)).andExpect(jsonPath("$.items[0].contentChanged").value(false));
        mvc.perform(get(url).param("ids",video).with(jwt().jwt(j->j.subject(id())))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        ((ObjectNode)bundle.get(0)).put("description","Changed content");importer.importBundle(bundle);mvc.perform(get(url).param("ids",video).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].contentChanged").value(true));
        mvc.perform(get(url).param("ids","invalid").with(jwt().jwt(j->j.subject(user)))).andExpect(status().isBadRequest());mvc.perform(get(url).param("ids",String.join(",",Collections.nCopies(51,video))).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isBadRequest());mvc.perform(get(url).param("ids",String.join(",",Collections.nCopies(50,video))).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
    }

    @Test void curatedMultiChannelBundleReplacesLegacyVoaCatalogCleanly() throws Exception {
        var curated = json.readTree(getClass().getResourceAsStream("/listening/curated-videos.json"));
        int imported = importer.importBundle(curated, true);
        assertThat(imported).isEqualTo(23);
        mvc.perform(get("/api/listening/videos").param("size", "50"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(23))
            .andExpect(jsonPath("$.items[0].media.youtubeId").value("m2UD0-IC7iY"))
            .andExpect(jsonPath("$.items[0].channel.code").value("workplace-office"));
        mvc.perform(get("/api/listening/videos").param("channel", "voa-learning-english"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/listening/videos").param("channel", "workplace-office"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(5));
        mvc.perform(get("/api/listening/videos").param("channel", "everyday-conversations"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(3));
        mvc.perform(get("/api/listening/videos").param("channel", "elia-english-podcast"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(5));
        mvc.perform(get("/api/listening/videos").param("channel", "thirty-minute-everyday"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(5));
        mvc.perform(get("/api/listening/videos").param("channel", "twenty-five-minute-everyday"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(5));
        mvc.perform(get("/api/listening/videos").param("channel", "bbc-6-minute-english"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0));
        mvc.perform(get("/api/listening/videos").param("channel", "ted-ed-ideas"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(0));
    }

    @Test void retiringCatalogEntryPreservesVideoIdentityCueAndOwnerProgress() throws Exception {
        String cue=timed();String version=detail().path("contentVersion").asText();mvc.perform(put(progress()).with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(checkpoint(0,version).toString())).andExpect(status().isOk());
        ((ObjectNode)bundle.get(0)).put("catalogActive",false).putArray("cues");importer.importBundle(bundle,false);
        mvc.perform(get("/api/listening/videos")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(3));
        assertThat(db.sql("SELECT id FROM listening.videos WHERE youtube_id='WR9_nsLyaEY'").query(String.class).single()).isEqualTo(video);assertThat(db.sql("SELECT id FROM listening.video_cues WHERE video_id=:v AND active=true").param("v",video).query(String.class).single()).isEqualTo(cue);
        mvc.perform(get(progress()).with(jwt().jwt(j->j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.positionMs").value(12000)).andExpect(jsonPath("$.contentChanged").value(false));
        assertThat(detail().path("media").path("youtubeId").asText()).isEqualTo("WR9_nsLyaEY");
    }

}
