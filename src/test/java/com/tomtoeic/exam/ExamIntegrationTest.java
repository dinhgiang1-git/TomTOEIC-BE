package com.tomtoeic.exam;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.assessment.AssessmentJson;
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
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest(properties="app.analytics.strict=true") @AutoConfigureMockMvc @ActiveProfiles("test") @Sql("/leaderboard-test.sql")
class ExamIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;@Autowired ExamStore store;
    @MockitoBean(name="learningClock") Clock clock;@MockitoBean(name="leaderboardClock") Clock leaderboardClock;
    String user,other,admin;Instant now=Instant.parse("2026-12-09T17:00:01Z");
    @BeforeEach void seed() {when(clock.instant()).thenAnswer(i->now);when(leaderboardClock.instant()).thenAnswer(i->now);user=account("USER");other=account("USER");admin=account("ADMIN");}
    String account(String role) {String id=AssessmentJson.id();db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Exam test',:role)").param("id",id).param("email",id+"@example.com").param("role",role).update();return id;}
    @AfterEach void cleanup() {
        for(String u:List.of(user,other,admin)) {db.sql("DELETE FROM exam.attempts WHERE user_id=:u").param("u",u).update();db.sql("DELETE FROM analytics.learning_events WHERE user_id=:u").param("u",u).update();db.sql("DELETE FROM leaderboard.awards WHERE user_id=:u").param("u",u).update();db.sql("DELETE FROM leaderboard.activity_days WHERE user_id=:u").param("u",u).update();db.sql("DELETE FROM auth.users WHERE id=:u").param("u",u).update();}
        db.sql("DELETE FROM exam.questions WHERE group_id IN (SELECT g.id FROM exam.question_groups g JOIN exam.tests t ON t.id=g.test_id WHERE t.slug LIKE 'qa-%')").update();db.sql("DELETE FROM exam.question_groups WHERE test_id IN (SELECT id FROM exam.tests WHERE slug LIKE 'qa-%')").update();db.sql("DELETE FROM exam.tests WHERE slug LIKE 'qa-%'").update();
    }
    JsonNode body(MvcResult r) throws Exception {return json.readTree(r.getResponse().getContentAsString());}
    ResultActions send(String method,String path,String as,JsonNode input) throws Exception {var req=switch(method) {case "POST"->post(path);case "PUT"->put(path);case "DELETE"->delete(path);default->get(path);};if(as!=null) req.with(jwt().jwt(j->j.subject(as)));if(input!=null) req.contentType(MediaType.APPLICATION_JSON).content(input.toString());return mvc.perform(req);}
    ObjectNode fixture(String slug) {
        var test=json.createObjectNode().put("slug",slug).put("title","Synthetic test fixture").put("testType","MINI_TEST").put("durationMinutes",5).put("isPremium",false).put("published",true).put("mediaReviewed",true).put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic tests only, never production");var groups=test.putArray("groups");
        for(int i=0;i<2;i++) {var group=groups.addObject().put("sourceKey","group_"+i).put("part",i==0?2:5).put("position",0).put("instructions","Fixture instructions").put("audioUrl","https://example.com/test.mp3").put("transcript","Private test transcript");var q=group.putArray("questions").addObject().put("questionNumber",i+1).put("skillTag",i==0?"part2_question":"part5_tense").put("prompt","Test-only question").put("correctKey","A").put("explanationVi","Private explanation");var options=q.putArray("options");for(String key:i==0?List.of("A","B","C"):List.of("A","B","C","D")) options.addObject().put("key",key).put("text",key);}
        return test;
    }
    ObjectNode input(long rev) {var n=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",rev);n.putArray("answers");return n;}
    void answer(ObjectNode in,String id,String key,boolean flagged) {((ArrayNode)in.path("answers")).addObject().put("questionId",id).put("selectedKey",key).put("flagged",flagged).put("durationMs",500);}
    JsonNode start(String slug) throws Exception {return body(send("POST","/api/exams/"+slug+"/attempts",user,json.createObjectNode().put("requestId",UUID.randomUUID().toString())).andExpect(status().isOk()).andReturn());}
    long count(String table) {return db.sql("SELECT count(*) FROM "+table).query(Long.class).single();}
    @Test void emptyCatalogAuthenticationAdminRolesAndPremiumLockAreReal() throws Exception {
        send("GET","/api/exams",null,null).andExpect(status().isUnauthorized());send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());send("GET","/api/admin/exams",user,null).andExpect(status().isForbidden());
        var premium=fixture("qa-premium").put("isPremium",true);store.create(premium);send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].locked").value(true));
        send("POST","/api/exams/qa-premium/attempts",user,input(0)).andExpect(status().isForbidden());assertThat(count("exam.attempts")).isZero();
        store.create(fixture("qa-draft").put("published",false));send("POST","/api/exams/qa-draft/attempts",user,input(0)).andExpect(status().isNotFound());
    }
    @Test void cmsImportCasPublishingStructureAndAtomicValidationAreEnforced() throws Exception {
        var q=fixture("qa-import");var created=body(send("POST","/api/admin/exams/import",admin,q).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("inserted")).andReturn());String id=created.path("exam").path("id").asText();
        send("POST","/api/admin/exams/import",admin,q).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("unchanged"));
        q.put("title","Updated").put("expectedVersion",0);send("PUT","/api/admin/exams/"+id,admin,q).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));send("PUT","/api/admin/exams/"+id,admin,q).andExpect(status().isConflict());
        q.put("testType","FULL_TEST").put("expectedVersion",1);send("PUT","/api/admin/exams/"+id,admin,q).andExpect(status().isBadRequest());assertThat(store.get(id).path("version").asLong()).isEqualTo(1);
        q=fixture("qa-invalid");((ObjectNode)q.path("groups").get(1).path("questions").get(0)).put("correctKey","Z");send("POST","/api/admin/exams/import",admin,q).andExpect(status().isBadRequest());assertThat(count("exam.tests")).isEqualTo(1);
        send("DELETE","/api/admin/exams/"+id,admin,null).andExpect(status().isNoContent());send("GET","/api/admin/exams/"+id,admin,null).andExpect(status().isNotFound());assertThat(count("exam.tests")).isEqualTo(1);
    }
    @Test void safeSnapshotsAutosaveFlagsAndSubmissionHaveExactlyOnceEffects() throws Exception {
        var adminTest=store.create(fixture("qa-snapshot"));var config=json.createObjectNode().put("requestId",UUID.randomUUID().toString());var attempt=body(send("POST","/api/exams/qa-snapshot/attempts",user,config).andExpect(status().isOk()).andReturn());String id=attempt.path("id").asText(),base="/api/exams/attempts/"+id;
        assertThat(attempt.toString()).doesNotContain("correctKey","explanationVi","transcript","rightsNote");send("POST","/api/exams/qa-snapshot/attempts",user,config).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));send("POST","/api/exams/qa-snapshot/attempts",user,input(0)).andExpect(status().isConflict());send("GET",base,other,null).andExpect(status().isNotFound());send("GET",base+"/review",user,null).andExpect(status().isConflict());
        String first=attempt.path("groups").get(0).path("questions").get(0).path("id").asText(),second=attempt.path("groups").get(1).path("questions").get(0).path("id").asText();
        var save=input(0);answer(save,first,"A",true);send("PUT",base+"/answers",user,save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));send("PUT",base+"/answers",user,save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));send("PUT",base+"/answers",user,input(0)).andExpect(status().isConflict());
        var preserve=input(1);answer(preserve,first,null,true);((ObjectNode)preserve.path("answers").get(0)).remove("flagged");send("PUT",base+"/answers",user,preserve).andExpect(status().isOk()).andExpect(jsonPath("$.answers[0].flagged").value(true));
        var edit=fixture("qa-snapshot").put("expectedVersion",0);for(var g:edit.path("groups")) ((ObjectNode)g.path("questions").get(0)).put("correctKey","B");store.update(adminTest.path("id").asText(),edit);store.archive(adminTest.path("id").asText());
        var submit=input(2);answer(submit,first,"A",true);answer(submit,second,"B",false);var result=body(send("POST",base+"/submit",user,submit).andExpect(status().isOk()).andReturn());assertThat(result.path("correctCount").asInt()).isEqualTo(1);assertThat(result.path("pointsAwarded").asInt()).isEqualTo(1);assertThat(result.path("officialScore").asBoolean()).isFalse();assertThat(result.path("groups").get(0).path("transcript").asText()).isEqualTo("Private test transcript");
        assertThat(body(send("POST",base+"/submit",user,submit).andExpect(status().isOk()).andReturn())).isEqualTo(result);send("POST",base+"/submit",user,input(2)).andExpect(status().isConflict());assertThat(count("exam.answers")).isEqualTo(2);assertThat(count("analytics.learning_events")).isEqualTo(3);assertThat(count("leaderboard.awards")).isEqualTo(1);
        assertThat(db.sql("SELECT score_value FROM analytics.learning_events WHERE user_id=:u AND event_type='EXAM_COMPLETE'").param("u",user).query(java.math.BigDecimal.class).single()).isEqualByComparingTo(java.math.BigDecimal.valueOf(result.path("estimatedTotal").asInt()));
        assertThat(db.sql("SELECT duration_ms FROM analytics.learning_events WHERE user_id=:u AND event_type='EXAM_COMPLETE'").param("u",user).query(Integer.class).single()).isNotNull();
        send("GET",base+"/review?incorrectOnly=true",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.review.length()").value(1)).andExpect(jsonPath("$.groups.length()").value(1)).andExpect(jsonPath("$.questionCount").value(2));send("GET","/api/exams/history",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1));
    }
    @Test void expiredSubmissionIgnoresNewAnswersAndDoesNotRewardZeroCorrect() throws Exception {
        store.create(fixture("qa-expired"));var attempt=start("qa-expired");String base="/api/exams/attempts/"+attempt.path("id").asText();var saved=input(0);answer(saved,attempt.path("groups").get(0).path("questions").get(0).path("id").asText(),"B",false);send("PUT",base+"/answers",user,saved).andExpect(status().isOk());now=now.plusSeconds(300);
        send("GET","/api/exams/history",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].status").value("EXPIRED"));
        send("PUT",base+"/answers",user,input(1)).andExpect(status().isConflict());send("GET",base,user,null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));var late=input(1);for(var g:attempt.path("groups")) for(var q:g.path("questions")) answer(late,q.path("id").asText(),"A",false);
        send("POST",base+"/submit",user,late).andExpect(status().isOk()).andExpect(jsonPath("$.timedOut").value(true)).andExpect(jsonPath("$.correctCount").value(0)).andExpect(jsonPath("$.answeredCount").value(1)).andExpect(jsonPath("$.pointsAwarded").value(0));assertThat(count("leaderboard.awards")).isZero();assertThat(count("leaderboard.activity_days")).isZero();
    }
    @Test void partDrillMissingSectionScoresStayNullAndRepeatAttemptsCannotFarmPoints() throws Exception {
        var test=fixture("qa-drill").put("testType","PART_DRILL");((ArrayNode)test.path("groups")).remove(1);store.create(test);
        for(int i=0;i<2;i++) {var attempt=start("qa-drill");var submit=input(0);answer(submit,attempt.path("groups").get(0).path("questions").get(0).path("id").asText(),"A",false);send("POST","/api/exams/attempts/"+attempt.path("id").asText()+"/submit",user,submit).andExpect(status().isOk()).andExpect(jsonPath("$.estimatedReading").isEmpty()).andExpect(jsonPath("$.estimatedTotal").isEmpty()).andExpect(jsonPath("$.estimatedListening").value(495)).andExpect(jsonPath("$.pointsAwarded").value(i==0?1:0));now=now.plusSeconds(1);}
        assertThat(count("leaderboard.awards")).isEqualTo(1);send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].bestEstimatedTotal").isEmpty()).andExpect(jsonPath("$.items[0].questionCount").value(1));
    }
    @Test void adminListSupportsPaginationAndAggregateCatalogHandlesMultipleAttempts() throws Exception {
        store.create(fixture("qa-page-1"));store.create(fixture("qa-page-2"));
        send("GET","/api/admin/exams?page=0&size=1",admin,null).andExpect(status().isOk())
            .andExpect(jsonPath("$.page").value(0)).andExpect(jsonPath("$.size").value(1))
            .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items.length()").value(1))
            .andExpect(jsonPath("$.items[0].questionCount").value(2));
        for(int i=0;i<2;i++) {
            var attempt=start("qa-page-1");var submit=input(0);
            answer(submit,attempt.path("groups").get(0).path("questions").get(0).path("id").asText(),"A",false);
            answer(submit,attempt.path("groups").get(1).path("questions").get(0).path("id").asText(),i==1?"A":"B",false);
            send("POST","/api/exams/attempts/"+attempt.path("id").asText()+"/submit",user,submit).andExpect(status().isOk());
            now=now.plusSeconds(10);
        }
        var cat=body(send("GET","/api/exams",user,null).andExpect(status().isOk()).andReturn());
        var item=java.util.stream.StreamSupport.stream(cat.path("items").spliterator(),false).filter(n->n.path("slug").asText().equals("qa-page-1")).findFirst().orElseThrow();
        assertThat(item.path("questionCount").asInt()).isEqualTo(2);
        assertThat(item.path("parts").size()).isEqualTo(2);
        assertThat(item.path("bestEstimatedTotal").asInt()).isEqualTo(990);
    }
    @Test void unknownDuplicateInvalidKeysAndMalformedNumbersCannotBeSaved() throws Exception {
        store.create(fixture("qa-validate"));var attempt=start("qa-validate");String base="/api/exams/attempts/"+attempt.path("id").asText(),question=attempt.path("groups").get(0).path("questions").get(0).path("id").asText();
        var in=input(0);answer(in,question,"D",false);send("PUT",base+"/answers",user,in).andExpect(status().isBadRequest());in=input(0);answer(in,question,"A",false);answer(in,question,"A",false);send("PUT",base+"/answers",user,in).andExpect(status().isBadRequest());
        in=input(0);answer(in,AssessmentJson.id(),"A",false);send("PUT",base+"/answers",user,in).andExpect(status().isBadRequest());in=input(0).put("expectedRevision",0.5);send("PUT",base+"/answers",user,in).andExpect(status().isBadRequest());assertThat(count("exam.answers")).isZero();
    }
    @Test void fullTestRequiresExactTwoHundredQuestionDistributionAndReviewedMedia() throws Exception {
        var full=fixture("qa-full").put("testType","FULL_TEST").put("durationMinutes",120);var groups=(ArrayNode)full.path("groups");groups.removeAll();int number=0;int[] counts={0,6,25,39,30,30,16,54};
        for(int part=1;part<=7;part++) {int perGroup=part==3||part==4||part==7?3:part==6?4:1;for(int position=0;position<counts[part]/perGroup;position++) {
            var g=groups.addObject().put("sourceKey","part_"+part+"_"+position).put("part",part).put("position",position).put("audioUrl","https://example.com/audio.mp3").put("imageUrl","https://example.com/image.png").put("passage","Synthetic passage");var qs=g.putArray("questions");
            for(int i=0;i<perGroup;i++) {var q=qs.addObject().put("questionNumber",++number).put("skillTag","part_"+part).put("prompt","Test-only question").put("correctKey","A").put("explanationVi","Test-only explanation");var options=q.putArray("options");for(String k:part==2?List.of("A","B","C"):List.of("A","B","C","D")) options.addObject().put("key",k).put("text",k);}
        }}assertThat(number).isEqualTo(200);assertThat(store.normalize(full).path("published").asBoolean()).isTrue();
        store.create(full);var active=start("qa-full");assertThat(active.toString()).doesNotContain("correctKey","explanationVi","transcript");var completed=input(0);
        for(var g:active.path("groups"))for(var item:g.path("questions"))answer(completed,item.path("id").asText(),"A",false);
        send("POST","/api/exams/attempts/"+active.path("id").asText()+"/submit",user,completed).andExpect(status().isOk()).andExpect(jsonPath("$.correctCount").value(200)).andExpect(jsonPath("$.estimatedTotal").value(990));

        var reordered=full.deepCopy();((ObjectNode)reordered.path("groups").get(0).path("questions").get(0)).put("questionNumber",7);((ObjectNode)reordered.path("groups").get(6).path("questions").get(0)).put("questionNumber",1);assertThatThrownBy(()->store.normalize(reordered)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        full.put("durationMinutes",119);assertThatThrownBy(()->store.normalize(full)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);full.put("durationMinutes",120).put("mediaReviewed",false);assertThatThrownBy(()->store.normalize(full)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

    @Test void catalogResumeIsOwnerScopedVersionAwareAndReadOnlyOnExpiry() throws Exception {
        var created=store.create(fixture("qa-resume"));
        send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].attemptCount").value(0)).andExpect(jsonPath("$.items[0].latestAttempt").doesNotExist());
        var active=start("qa-resume");String id=active.path("id").asText();
        send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(header().string("Cache-Control",org.hamcrest.Matchers.containsString("no-store"))).andExpect(jsonPath("$.items[0].attemptCount").value(1)).andExpect(jsonPath("$.items[0].latestAttempt.id").value(id)).andExpect(jsonPath("$.items[0].latestAttempt.status").value("IN_PROGRESS")).andExpect(jsonPath("$.items[0].latestAttempt.contentChanged").value(false));
        send("GET","/api/exams",other,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].attemptCount").value(0)).andExpect(jsonPath("$.items[0].latestAttempt").doesNotExist());
        var edited=fixture("qa-resume").put("expectedVersion",0).put("title","Changed title");store.update(created.path("id").asText(),edited);
        var catalog=body(send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].latestAttempt.contentChanged").value(true)).andReturn());
        assertThat(catalog.toString()).doesNotContain("correctKey","transcript","explanationVi","answers","Private test");
        now=now.plusSeconds(301);send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].latestAttempt.status").value("EXPIRED"));
        assertThat(db.sql("SELECT status FROM exam.attempts WHERE id=:id").param("id",id).query(String.class).single()).isEqualTo("IN_PROGRESS");
        send("POST","/api/exams/attempts/"+id+"/submit",user,input(0)).andExpect(status().isOk());
        send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].latestAttempt.status").value("SUBMITTED"));
    }

    @Test void originalPilotImportsOnlyAsUnpublishedDraftWithStableIdsAndRollback() throws Exception {
        var draft=(ObjectNode)json.readTree(java.nio.file.Path.of("content/exams/toeic-full-test-01/exam.draft.json").toFile());draft.put("slug","qa-original-pilot");
        assertThat(draft.path("published").asBoolean()).isFalse();assertThat(draft.path("mediaReviewed").asBoolean()).isFalse();
        var first=store.imports(draft);assertThat(first.path("outcome").asText()).isEqualTo("inserted");assertThat(store.imports(draft).path("outcome").asText()).isEqualTo("unchanged");
        assertThat(count("exam.questions")).isEqualTo(200);send("GET","/api/exams",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        var invalid=draft.deepCopy().put("expectedVersion",0);((ObjectNode)invalid.path("groups").get(0).path("questions").get(0)).put("correctKey","Z");assertThatThrownBy(()->store.imports(invalid)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);assertThat(count("exam.questions")).isEqualTo(200);
        var attemptPublish=draft.deepCopy().put("published",true);assertThatThrownBy(()->store.normalize(attemptPublish)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
    }

}
