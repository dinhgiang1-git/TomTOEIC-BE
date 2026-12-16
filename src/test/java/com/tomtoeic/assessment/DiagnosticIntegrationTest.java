package com.tomtoeic.assessment;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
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

@SpringBootTest(properties="app.analytics.strict=true") @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql({"/grammar-api-test.sql","/listening-video-test.sql","/leaderboard-test.sql"})
class DiagnosticIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;@Autowired DiagnosticQuestionStore bank;
    @MockitoBean(name="learningClock") Clock clock;
    String user,other,admin,fixtureCollection,fixtureWord,fixtureGrammarBook,fixtureGrammarLesson,fixtureExam;Instant now=Instant.parse("2026-12-09T16:59:00Z");
    static final String BASE="/api/assessment/diagnostic/",CMS="/api/admin/assessment/questions";
    @BeforeEach void seed() {when(clock.instant()).thenAnswer(i -> now);user=account("USER");other=account("USER");admin=account("ADMIN");}
    String account(String role) {String id=AssessmentJson.id();db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Diagnostic test',:role)").param("id",id).param("email",id+"@example.com").param("role",role).update();return id;}
    @AfterEach void cleanup() {
        for(String u:List.of(user,other,admin)) {
            db.sql("DELETE FROM assessment.daily_tasks WHERE user_id=:u").param("u",u).update();
            db.sql("DELETE FROM assessment.study_plans WHERE user_id=:u").param("u",u).update();
            db.sql("DELETE FROM assessment.diagnostic_attempts WHERE user_id=:u").param("u",u).update();
            db.sql("DELETE FROM analytics.learning_events WHERE user_id=:u").param("u",u).update();
            db.sql("DELETE FROM auth.users WHERE id=:u").param("u",u).update();
        }
        db.sql("DELETE FROM assessment.diagnostic_questions WHERE source_key IN ('first','second','cms') OR source_key LIKE 'test_%'").update();
        if(fixtureExam!=null) {
            db.sql("DELETE FROM exam.questions WHERE group_id IN (SELECT id FROM exam.question_groups WHERE test_id=:id)").param("id",fixtureExam).update();
            db.sql("DELETE FROM exam.question_groups WHERE test_id=:id").param("id",fixtureExam).update();
            db.sql("DELETE FROM exam.tests WHERE id=:id").param("id",fixtureExam).update();
        }
        if(fixtureGrammarBook!=null) {
            db.sql("DELETE FROM grammar.patterns WHERE lesson_id=:id").param("id",fixtureGrammarLesson).update();
            db.sql("DELETE FROM grammar.lessons WHERE id=:id").param("id",fixtureGrammarLesson).update();
            db.sql("DELETE FROM grammar.books WHERE id=:id").param("id",fixtureGrammarBook).update();
        }
        if(fixtureCollection!=null) {
            db.sql("DELETE FROM vocabulary.unit_words WHERE word_id=:w").param("w",fixtureWord).update();
            db.sql("DELETE FROM vocabulary.units WHERE book_id IN (SELECT id FROM vocabulary.books WHERE collection_id=:c)").param("c",fixtureCollection).update();
            db.sql("DELETE FROM vocabulary.books WHERE collection_id=:c").param("c",fixtureCollection).update();
            db.sql("DELETE FROM vocabulary.collections WHERE id=:c").param("c",fixtureCollection).update();
            db.sql("DELETE FROM vocabulary.words WHERE id=:w").param("w",fixtureWord).update();
        }
    }
    JsonNode body(MvcResult r) throws Exception {return json.readTree(r.getResponse().getContentAsString());}
    ResultActions send(String method,String path,String as,JsonNode input) throws Exception {
        var req=switch(method) {case "POST" -> post(path);case "PUT" -> put(path);case "DELETE" -> delete(path);default -> get(path);};
        if(as!=null) req.with(jwt().jwt(j -> j.subject(as)));if(input!=null) req.contentType(MediaType.APPLICATION_JSON).content(input.toString());return mvc.perform(req);
    }
    ObjectNode question(String source,int part,int i) {
        var q=json.createObjectNode().put("sourceKey",source).put("part",part).put("skillTag","part_"+part).put("difficulty",i%3-1).put("prompt","Synthetic test fixture only")
            .put("correctKey","A").put("explanationVi","Test-only explanation").put("active",true).put("mediaReviewed",true).put("sourceUrl","https://example.com/test-source").put("rightsNote","Synthetic fixture; never seeded to production")
            .put("audioUrl","https://example.com/test.mp3").put("imageUrl","https://example.com/test.png").put("passage","Test-only passage");
        var options=q.putArray("options");for(String key:part==2?List.of("A","B","C"):List.of("A","B","C","D")) options.addObject().put("key",key).put("text",key);return q;
    }
    void readyBank() {for(int i=0;i<35;i++) bank.create(question("test_"+i,1+i%7,i));}
    ObjectNode settings() {return json.createObjectNode().put("targetScore",650).put("targetDays",90).put("dailyMinutes",30).put("requestId",UUID.randomUUID().toString());}
    JsonNode start() throws Exception {return body(send("POST",BASE+"start",user,settings()).andExpect(status().isOk()).andReturn());}
    ObjectNode answers(long revision) {var n=json.createObjectNode().put("expectedRevision",revision).put("requestId",UUID.randomUUID().toString());n.putArray("answers");return n;}
    void answer(ObjectNode n,String question,String key) {((ArrayNode)n.path("answers")).addObject().put("questionId",question).put("selectedKey",key).put("durationMs",1000);}
    long count(String table) {return db.sql("SELECT count(*) FROM "+table).query(Long.class).single();}
    @Test void emptyBankAndPrivateEndpointsNeverInventAnAttemptOrPlan() throws Exception {
        send("GET",BASE+"availability",null,null).andExpect(status().isOk()).andExpect(jsonPath("$.ready").value(false));
        send("POST",BASE+"start",null,settings()).andExpect(status().isUnauthorized());
        send("GET",CMS,null,null).andExpect(status().isUnauthorized());send("GET",CMS,user,null).andExpect(status().isForbidden());
        send("POST",BASE+"start",user,settings()).andExpect(status().isServiceUnavailable());assertThat(count("assessment.diagnostic_attempts")).isZero();
        send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.plan").isEmpty()).andExpect(jsonPath("$.tasks").isEmpty());
        send("GET",BASE+"current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.attempt").isEmpty());
    }
    @Test void cmsValidatesMediaAndCasAndSoftArchivesWithoutExposingAdminToLearner() throws Exception {
        var q=question("cms",1,0);q.remove("audioUrl");send("POST",CMS,admin,q).andExpect(status().isBadRequest());q.put("active",false);
        var created=body(send("POST",CMS,admin,q).andExpect(status().isCreated()).andReturn());String id=created.path("id").asText();
        q.put("expectedVersion",0).put("prompt","Updated");send("PUT",CMS+"/"+id,admin,q).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));
        send("PUT",CMS+"/"+id,admin,q).andExpect(status().isConflict());
        send("GET",CMS+"?q=cms&part=1",admin,null).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1));
        send("DELETE",CMS+"/"+id,admin,null).andExpect(status().isNoContent());send("GET",CMS+"/"+id,admin,null).andExpect(status().isNotFound());assertThat(count("assessment.diagnostic_questions")).isEqualTo(1);
    }
    @Test void importIsAtomicAndCanonicalReimportDoesNotDuplicateOrIncrementVersion() throws Exception {
        var in=json.createObjectNode();var qs=in.putArray("questions");qs.add(question("first",5,0));qs.add(question("second",5,1).put("correctKey","X"));
        send("POST",CMS+"/import",admin,in).andExpect(status().isBadRequest());assertThat(count("assessment.diagnostic_questions")).isZero();
        qs.set(1,question("second",5,1));send("POST",CMS+"/import",admin,in).andExpect(status().isOk()).andExpect(jsonPath("$.inserted").value(2));
        send("POST",CMS+"/import",admin,in).andExpect(status().isOk()).andExpect(jsonPath("$.unchanged").value(2));
        ((ObjectNode)qs.get(0)).put("prompt","Changed").put("expectedVersion",0);((ObjectNode)qs.get(1)).put("prompt","Changed").put("expectedVersion",999);
        send("POST",CMS+"/import",admin,in).andExpect(status().isConflict());assertThat(db.sql("SELECT version FROM assessment.diagnostic_questions WHERE source_key='first'").query(Long.class).single()).isZero();
    }
    @Test void immutableTwentyQuestionSnapshotAndSparseAutosaveHonorOwnershipRetriesAndCas() throws Exception {
        readyBank();var config=settings();var attempt=body(send("POST",BASE+"start",user,config).andExpect(status().isOk()).andReturn());String id=attempt.path("id").asText();
        assertThat(attempt.path("questions").size()).isEqualTo(20);assertThat(attempt.toString()).doesNotContain("correctKey","explanationVi","rightsNote");
        send("POST",BASE+"start",user,config).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));send("POST",BASE+"start",user,settings()).andExpect(status().isConflict());
        send("GET",BASE+id,other,null).andExpect(status().isNotFound());send("GET",BASE+"current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.attempt.id").value(id));
        String first=attempt.path("questions").get(0).path("id").asText(),second=attempt.path("questions").get(1).path("id").asText();var save=answers(0);answer(save,first,"A");
        send("PUT",BASE+id+"/answers",user,save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));send("PUT",BASE+id+"/answers",user,save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        var changed=save.deepCopy();((ObjectNode)changed.path("answers").get(0)).put("selectedKey","B");send("PUT",BASE+id+"/answers",user,changed).andExpect(status().isConflict());
        send("PUT",BASE+id+"/answers",user,answers(0)).andExpect(status().isConflict());var add=answers(1);answer(add,second,"B");send("PUT",BASE+id+"/answers",user,add).andExpect(status().isOk()).andExpect(jsonPath("$.answers.length()").value(2));
        var clear=answers(2);answer(clear,first,null);send("PUT",BASE+id+"/answers",user,clear).andExpect(status().isOk()).andExpect(jsonPath("$.answers[0].selectedKey").isEmpty());
        var invalid=answers(3);answer(invalid,AssessmentJson.id(),"A");send("PUT",BASE+id+"/answers",user,invalid).andExpect(status().isBadRequest());
        var edit=bank.get(first);edit.put("correctKey","B").put("expectedVersion",edit.path("version").asLong());bank.update(first,edit);
        var submit=answers(3);answer(submit,first,"A");var result=body(send("POST",BASE+id+"/submit",user,submit).andExpect(status().isOk()).andReturn());
        assertThat(result.path("review").get(0).path("correctKey").asText()).isEqualTo("A");assertThat(result.path("correctCount").asInt()).isEqualTo(1);
        assertThat(result.path("review").get(0).path("prompt").asText()).isEqualTo("Synthetic test fixture only");
        assertThat(result.path("review").get(0).path("passage").asText()).isEqualTo("Test-only passage");
        assertThat(result.path("review").get(0).path("options").isArray()).isTrue();
        assertThat(result.path("review").get(0).path("options").size()).isGreaterThanOrEqualTo(3);
        var fetched=body(send("GET",BASE+id,user,null).andExpect(status().isOk()).andReturn());
        assertThat(fetched.path("result").path("review").get(0).path("prompt").asText()).isEqualTo("Synthetic test fixture only");
        assertThat(fetched.path("result").path("review").get(0).path("options").isArray()).isTrue();
        assertThat(result.path("officialScore").asBoolean()).isFalse();assertThat(result.path("estimatedTotal").asInt()).isBetween(10,990);
        assertThat(body(send("POST",BASE+id+"/submit",user,submit).andExpect(status().isOk()).andReturn())).isEqualTo(result);
        send("POST",BASE+id+"/submit",user,answers(3)).andExpect(status().isConflict());assertThat(count("assessment.diagnostic_answers")).isEqualTo(20);assertThat(count("analytics.learning_events")).isEqualTo(20);assertThat(count("leaderboard.awards")).isZero();
    }
    @Test void deadlineRejectsAutosaveAndSubmitOnlyGradesPreviouslySavedAnswers() throws Exception {
        readyBank();var attempt=start();String id=attempt.path("id").asText();var save=answers(0);answer(save,attempt.path("questions").get(0).path("id").asText(),"A");send("PUT",BASE+id+"/answers",user,save).andExpect(status().isOk());
        now=now.plusSeconds(600);send("PUT",BASE+id+"/answers",user,answers(1)).andExpect(status().isConflict());
        send("GET",BASE+id,user,null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));
        var late=answers(1);for(var q:attempt.path("questions")) answer(late,q.path("id").asText(),"A");
        send("POST",BASE+id+"/submit",user,late).andExpect(status().isOk()).andExpect(jsonPath("$.timedOut").value(true)).andExpect(jsonPath("$.correctCount").value(1)).andExpect(jsonPath("$.answeredCount").value(1));
    }
    @Test void roadmapUsesOnlyRealRoutesVnDaysAndIdempotentChecklistWithoutRewards() throws Exception {
        String collection=AssessmentJson.id(),book=AssessmentJson.id(),unit=AssessmentJson.id(),word=AssessmentJson.id();
        fixtureCollection=collection;fixtureWord=word;
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','Test',0)").param("id",collection).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,'toeic-a1','Test','A1',0)").param("id",book).param("c",collection).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'test-unit','Test',0)").param("id",unit).param("b",book).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'test','test')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",AssessmentJson.id()).param("u",unit).param("w",word).update();
        readyBank();var attempt=start();send("POST",BASE+attempt.path("id").asText()+"/submit",user,answers(0)).andExpect(status().isOk());
        var plan=body(send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andReturn());assertThat(plan.path("contentReady").asBoolean()).isFalse();assertThat(plan.path("tasks").size()).isEqualTo(1);var task=plan.path("tasks").get(0);
        assertThat(task.path("targetRef").asText()).isEqualTo("/tu-vung/a1/?unit=test-unit");assertThat(task.path("estimatedMinutes").asInt()).isEqualTo(30);assertThat(task.path("taskDate").asText()).isEqualTo("2026-12-09");
        String retired=AssessmentJson.id();
        db.sql("INSERT INTO assessment.daily_tasks(id,plan_id,user_id,task_date,position,task_type,title,target_ref,estimated_minutes) VALUES(:id,:plan,:user,DATE '2026-12-09',2,'VOCAB_FSRS','Review','/on-tap/',10)")
            .param("id",retired).param("plan",plan.path("plan").path("id").asText()).param("user",user).update();
        send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.tasks.length()").value(1)).andExpect(jsonPath("$.weeklyProgress.total").value(1));
        send("POST","/api/roadmap/tasks/"+retired+"/complete",user,null).andExpect(status().isNotFound());
        String route="/api/roadmap/tasks/"+task.path("id").asText()+"/complete";send("POST",route,other,null).andExpect(status().isNotFound());var completed=body(send("POST",route,user,null).andExpect(status().isOk()).andReturn());now=now.plusSeconds(1);
        assertThat(body(send("POST",route,user,null).andExpect(status().isOk()).andReturn()).path("completedAt")).isEqualTo(completed.path("completedAt"));assertThat(count("leaderboard.awards")).isZero();
        now=now.plusSeconds(60);send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.tasks[0].taskDate").value("2026-12-10")).andExpect(jsonPath("$.weeklyProgress.total").value(2)).andExpect(jsonPath("$.weeklyProgress.completed").value(1));
    }
    @Test void lateOldAttemptDoesNotReplaceAPlanFromANewerAttempt() throws Exception {
        readyBank();var old=start();now=now.plusSeconds(601);var newer=start();
        send("POST",BASE+newer.path("id").asText()+"/submit",user,answers(0)).andExpect(status().isOk()).andExpect(jsonPath("$.planActivated").value(true));
        send("POST",BASE+old.path("id").asText()+"/submit",user,answers(0)).andExpect(status().isOk()).andExpect(jsonPath("$.planActivated").value(false));
        send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.plan.diagnosticAttemptId").value(newer.path("id").asText()));assertThat(count("assessment.study_plans")).isEqualTo(1);
    }
    @Test void advancedGrammarRouteKeepsActualBookSlugAndUsesExistingC1C2Page() throws Exception {
        fixtureGrammarBook=AssessmentJson.id();fixtureGrammarLesson=AssessmentJson.id();String pattern=AssessmentJson.id();
        db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position) VALUES(:id,'advanced-grammar','Advanced','C2',0)").param("id",fixtureGrammarBook).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,position,available) VALUES(:id,:book,'test-advanced','Advanced',0,true)").param("id",fixtureGrammarLesson).param("book",fixtureGrammarBook).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,details_loaded) VALUES(:id,:lesson,'pattern',0,true)").param("id",pattern).param("lesson",fixtureGrammarLesson).update();
        readyBank();var attempt=start();var submit=answers(0);for(var question:attempt.path("questions")) answer(submit,question.path("id").asText(),"A");send("POST",BASE+attempt.path("id").asText()+"/submit",user,submit).andExpect(status().isOk());
        send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.tasks[0].targetRef").value("/ngu-phap/c1-c2/?book=advanced-grammar&lesson=test-advanced"));
    }

    @Test void roadmapOnlySuggestsVideosStillInTheCatalogue() throws Exception {
        String retired=AssessmentJson.id(), published=AssessmentJson.id();
        try {
            String insert="INSERT INTO listening.videos(id,youtube_id,slug,title,channel,level,metadata,content_version,catalog_active) VALUES(:id,:youtube,:slug,'Test video','test','A1','{}','v1',:active)";
            db.sql(insert).param("id",retired).param("youtube","rmapHidden1").param("slug","a-hidden").param("active",false).update();
            db.sql(insert).param("id",published).param("youtube","rmapPublic1").param("slug","b-visible").param("active",true).update();
            readyBank();
            var attempt=start();
            send("POST",BASE+attempt.path("id").asText()+"/submit",user,answers(0)).andExpect(status().isOk());
            send("GET","/api/roadmap/current",user,null).andExpect(status().isOk())
                .andExpect(jsonPath("$.tasks[0].targetRef").value("/luyen-nghe/?video="+published));
        } finally {
            db.sql("DELETE FROM listening.videos WHERE id IN (:retired,:published)").param("retired",retired).param("published",published).update();
        }
    }

    @Test void miniTestRoadmapTaskExistsOnlyForPublishedFreeRealContent() throws Exception {
        var exam=json.createObjectNode().put("slug","diagnostic-mini-fixture").put("title","Isolated mini").put("testType","MINI_TEST").put("durationMinutes",5).put("isPremium",false).put("published",true).put("mediaReviewed",false).put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic isolated test only");
        var g=exam.putArray("groups").addObject().put("sourceKey","test").put("part",5).put("position",0);var q=g.putArray("questions").addObject().put("questionNumber",1).put("skillTag","part5_tense").put("prompt","Synthetic").put("correctKey","A").put("explanationVi","Synthetic");var options=q.putArray("options");for(String key:List.of("A","B","C","D")) options.addObject().put("key",key).put("text",key);
        var store=new com.tomtoeic.exam.ExamStore(db,new AssessmentJson(json),org.mockito.Mockito.mock(com.tomtoeic.common.DatabaseDialect.class));fixtureExam=store.create(exam).path("id").asText();
        readyBank();var attempt=start();send("POST",BASE+attempt.path("id").asText()+"/submit",user,answers(0)).andExpect(status().isOk());
        send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.tasks[0].taskType").value("MINI_TEST")).andExpect(jsonPath("$.tasks[0].targetRef").value("/thi-thu/?test=diagnostic-mini-fixture"));
    }

    @Test void roadmapRotatesRecentlyAssignedTasksAndMapsC2VocabRoute() throws Exception {
        String collection=AssessmentJson.id(),book=AssessmentJson.id(),u1=AssessmentJson.id(),u2=AssessmentJson.id(),w=AssessmentJson.id();
        fixtureCollection=collection;fixtureWord=w;
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','Test',0)").param("id",collection).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,'toeic-c2','Test C2','C2',0)").param("id",book).param("c",collection).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'unit-alpha','Alpha',0)").param("id",u1).param("b",book).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'unit-beta','Beta',1)").param("id",u2).param("b",book).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'executive','điều hành')").param("id",w).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",AssessmentJson.id()).param("u",u1).param("w",w).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",AssessmentJson.id()).param("u",u2).param("w",w).update();
        readyBank();var attempt=start();send("POST",BASE+attempt.path("id").asText()+"/submit",user,answers(0)).andExpect(status().isOk());
        var day1=body(send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andReturn());
        String ref1=day1.path("tasks").get(0).path("targetRef").asText();
        assertThat(ref1).startsWith("/tu-vung/c1-c2/?unit=");
        now=now.plusSeconds(86400);
        var day2=body(send("GET","/api/roadmap/current",user,null).andExpect(status().isOk()).andReturn());
        String ref2=day2.path("tasks").get(0).path("targetRef").asText();
        assertThat(ref2).startsWith("/tu-vung/c1-c2/?unit=").isNotEqualTo(ref1);
    }

    @Test void v25Phase1SeedSqlHasValidUlidsAndPassesDiagnosticAndExamValidators() throws Exception {
        String sql=java.nio.file.Files.readString(java.nio.file.Path.of("src/main/resources/db/migration/V25__phase1_seed_content.sql"));
        // Verify every seeded ULID matches strict Crockford Base32 pattern (no I, L, O, U)
        var matcher=java.util.regex.Pattern.compile("'(01J[A-Z0-9]{23})'").matcher(sql);
        int ulidCount=0;
        while(matcher.find()) {
            ulidCount++;
            assertThat(matcher.group(1)).matches("^[0-7][0-9A-HJKMNP-TV-Z]{25}$");
        }
        assertThat(ulidCount).isGreaterThanOrEqualTo(78);

        // Execute V25 seed statements against H2 (converting Postgres-only CAST(... AS jsonb), md5, and $$ quoting)
        String h2Sql=sql
            .replace("CAST(seed.options AS jsonb)","seed.options")
            .replace("md5(seed.source_key || ':v25a') || md5(seed.source_key || ':v25b')","'0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef'");
        // Replace PostgreSQL dollar-quoted strings $$...$$ with SQL standard single-quoted strings
        var dq=java.util.regex.Pattern.compile("\\$\\$(.*?)\\$\\$",java.util.regex.Pattern.DOTALL).matcher(h2Sql);
        StringBuilder converted=new StringBuilder();
        while(dq.find()) {
            String inner=dq.group(1).replace("'","''");
            dq.appendReplacement(converted,java.util.regex.Matcher.quoteReplacement("'"+inner+"'"));
        }
        dq.appendTail(converted);

        try {
            for(String stmt:converted.toString().split(";\\r?\\n")) {
                String trimmed=stmt.trim();
                if(!trimmed.isEmpty() && !trimmed.startsWith("--") || trimmed.contains("INSERT INTO")) {
                    db.sql(trimmed).update();
                }
            }
            var avail=bank.availability();
            assertThat(avail.path("ready").asBoolean()).isTrue();
            assertThat(avail.path("mode").asText()).isEqualTo("reading_only");
            assertThat(avail.path("activeQuestions").asInt()).isEqualTo(30);
            // Verify reading-only diagnostic starts (20 Reading questions, zero audioUrl) and submits cleanly
            var attempt=start();
            assertThat(attempt.path("questions").size()).isEqualTo(20);
            for(var q:attempt.path("questions")) {
                assertThat(q.path("part").asInt()).isBetween(5,7);
                assertThat(q.path("audioUrl").isMissingNode() || q.path("audioUrl").isNull()).isTrue();
            }
            var sub=answers(0);answer(sub,attempt.path("questions").get(0).path("id").asText(),"A");
            var res=body(send("POST",BASE+attempt.path("id").asText()+"/submit",user,sub).andExpect(status().isOk()).andReturn());
            assertThat(res.path("estimatedListening").asInt()).isZero();
            assertThat(res.path("estimatedReading").asInt()).isBetween(5,495);
            assertThat(res.path("parts").size()).isEqualTo(3);

            var examStore=new com.tomtoeic.exam.ExamStore(db,new AssessmentJson(json),org.mockito.Mockito.mock(com.tomtoeic.common.DatabaseDialect.class));
            for(String slug:List.of("toeic-mini-1","toeic-mini-2")) {
                var exam=examStore.published(slug);
                var normalized=examStore.normalize(exam);
                assertThat(normalized.path("published").asBoolean()).isTrue();
                assertThat(normalized.path("isPremium").asBoolean()).isFalse();
                int qCount=0;for(var g:normalized.path("groups")) qCount+=g.path("questions").size();
                assertThat(qCount).isEqualTo(15);
            }
        } finally {
            db.sql("DELETE FROM assessment.daily_tasks WHERE user_id=:u").param("u",user).update();
            db.sql("DELETE FROM assessment.study_plans WHERE user_id=:u").param("u",user).update();
            db.sql("DELETE FROM assessment.diagnostic_attempts WHERE user_id=:u").param("u",user).update();
            db.sql("DELETE FROM analytics.learning_events WHERE user_id=:u").param("u",user).update();
            db.sql("DELETE FROM exam.questions WHERE id LIKE '01JEXQ%'").update();
            db.sql("DELETE FROM exam.question_groups WHERE id LIKE '01JEXG%'").update();
            db.sql("DELETE FROM exam.tests WHERE id LIKE '01JEXM%'").update();
            db.sql("DELETE FROM assessment.diagnostic_questions WHERE id LIKE '01JDAG%'").update();
        }
    }

}
