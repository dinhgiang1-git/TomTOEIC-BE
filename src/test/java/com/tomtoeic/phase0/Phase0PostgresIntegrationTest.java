package com.tomtoeic.phase0;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.vocabulary.*;
import com.tomtoeic.support.*;
import com.tomtoeic.leaderboard.*;
import java.sql.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import javax.sql.DataSource;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationVersion;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import static org.assertj.core.api.Assertions.*;

/** Opt-in tests create their own disposable DBs; never migrate or seed the configured application DB. No web server. */
@EnabledIfEnvironmentVariable(named="TEST_POSTGRES_URL",matches=".+")
class Phase0PostgresIntegrationTest {
    static final String URL=System.getenv("TEST_POSTGRES_URL"),USER=System.getenv("TEST_POSTGRES_USER"),PASSWORD=System.getenv("TEST_POSTGRES_PASSWORD");
    final Set<String> created=new HashSet<>();
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    DataSource database() throws Exception {
        String name="tomtoeic_phase0_"+id().toLowerCase(Locale.ROOT);
        try(var conn=DriverManager.getConnection(URL,USER,PASSWORD);var sql=conn.createStatement()) {sql.execute("CREATE DATABASE "+name);created.add(name);}
        if(URL.contains("?")) throw new IllegalArgumentException("TEST_POSTGRES_URL must not contain query parameters");
        return new DriverManagerDataSource(URL.substring(0,URL.lastIndexOf('/')+1)+name,USER,PASSWORD);
    }
    Flyway flyway(DataSource ds,String target) {var config=Flyway.configure().dataSource(ds).schemas("auth").defaultSchema("auth");if(target!=null) config.target(MigrationVersion.fromVersion(target));return config.load();}
    @org.springframework.context.annotation.Configuration(proxyBeanMethods=false)
    @org.springframework.transaction.annotation.EnableTransactionManagement
    static class TransactionConfiguration {}
    @AfterEach void cleanupOnlyCreatedDatabases() throws Exception {
        try(var conn=DriverManager.getConnection(URL,USER,PASSWORD);var sql=conn.createStatement()) {
            for(String name:created) {if(!name.matches("tomtoeic_phase0_[0-9a-z]{26}")) throw new IllegalStateException("Unexpected test DB name");sql.execute("DROP DATABASE "+name+" WITH (FORCE)");}
        }
    }
    @Test void migrationsWorkFromEmptyAndUpgradeFromV11() throws Exception {
        var fresh=database();flyway(fresh,null).migrate();assertThat(flyway(fresh,null).info().pending()).isEmpty();
        var upgrade=database();flyway(upgrade,"11").migrate();assertThat(flyway(upgrade,"11").info().current().getVersion().toString()).isEqualTo("11");
        flyway(upgrade,null).migrate();assertThat(flyway(upgrade,null).info().current().getVersion()).isEqualTo(flyway(fresh,null).info().current().getVersion());
        for(var ds:List.of(fresh,upgrade)) {
            var db=JdbcClient.create(ds);assertThat(db.sql("SELECT count(*) FROM support.messages").query(Long.class).single()).isZero();
            assertThat(db.sql("SELECT count(*) FROM auth.users").query(Long.class).single()).isZero();
        }
    }
    @Test void postgresSharedLockAtomicUpsertsSupportRetryAndLeaderboardAreCorrect() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        String a=id(),b=id(),c=id(),book=id(),unit=id(),word=id(),membership=id();
        for(String user:List.of(a,b)) db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Postgres test','test-only')").param("id",user).param("email",user.toLowerCase(Locale.ROOT)+"@example.com").update();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','TOEIC',0)").param("id",c).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,'test-a1','Test A1','A1',0)").param("id",book).param("c",c).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'test','Test',0)").param("id",unit).param("b",book).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'friend','bạn')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",membership).param("u",unit).param("w",word).update();
        var service=new VocabularyLearningService(db,new DatabaseDialect(ds),org.mockito.Mockito.mock(com.tomtoeic.analytics.LearningEventService.class),org.mockito.Mockito.mock(VocabularyReviewQueue.class));
        try(var pool=Executors.newFixedThreadPool(8);var locked=ds.getConnection()) {
            locked.setAutoCommit(false);
            try(var statement=locked.prepareStatement("SELECT id FROM vocabulary.unit_words WHERE id=? FOR SHARE")) {statement.setString(1,membership);statement.executeQuery().close();}
            // If production accidentally uses FOR UPDATE, this learner blocks behind the held shared catalog lock.
            try {pool.submit(() -> tx.execute(status -> service.state(b,unit,word,new VocabularyModels.State(true,false)))).get(5,TimeUnit.SECONDS);}finally {locked.rollback();}
            List<Future<?>> updates=new ArrayList<>();for(int i=0;i<8;i++) {boolean known=i%2==0;updates.add(pool.submit(() -> tx.execute(status -> service.state(a,unit,word,new VocabularyModels.State(known,true)))));}
            for(var result:updates) result.get(10,TimeUnit.SECONDS);
            assertThat(db.sql("SELECT count(*) FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",a).query(Long.class).single()).isEqualTo(1);
            String stable=db.sql("SELECT id FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",a).query(String.class).single();
            tx.execute(status -> service.state(a,unit,word,new VocabularyModels.State(true,false)));
            assertThat(db.sql("SELECT id FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",a).query(String.class).single()).isEqualTo(stable);
            var support=new SupportService(db);var input=new SupportModels.Input("Idempotent question",null,UUID.randomUUID().toString());
            List<Future<String>> sends=new ArrayList<>();for(int i=0;i<4;i++) sends.add(pool.submit(() -> tx.execute(status -> support.send(a,"learner",input).id())));
            Set<String> sent=new HashSet<>();for(var result:sends) sent.add(result.get(10,TimeUnit.SECONDS));assertThat(sent).hasSize(1);
        }
        assertThat(db.sql("SELECT count(*) FROM support.messages").query(Long.class).single()).isEqualTo(1);
        Instant now=Instant.parse("2026-12-09T01:00:00Z");var rewards=new LearningRewards(db,Clock.fixed(now,ZoneOffset.UTC));
        tx.execute(status -> rewards.verifiedCorrect(a,LeaderboardModels.Kind.VOCABULARY,word));
        var board=new LeaderboardService(db,Clock.fixed(now,ZoneOffset.UTC)).board("points",a);
        assertThat(board.totalParticipants()).isEqualTo(1);assertThat(board.me().rank()).isEqualTo(1);assertThat(board.me().totalPoints()).isEqualTo(1);assertThat(board.top()).hasSize(1);
        // A real PostgreSQL statement failure aborts its subtransaction; savepoint rollback must restore the outer one.
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);
            context.registerBean(DataSource.class,() -> ds);context.registerBean(JdbcClient.class,() -> db);
            context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,() -> new DataSourceTransactionManager(ds));
            context.registerBean("learningClock",Clock.class,() -> Clock.fixed(now,ZoneOffset.UTC));
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,() -> new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));
            context.registerBean(DatabaseDialect.class);context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);
            context.registerBean(com.tomtoeic.analytics.LearningEventService.class);context.registerBean(VocabularyReviewQueue.class);context.registerBean(VocabularyQueryService.class);context.registerBean(VocabularyReviewService.class);context.registerBean(VocabularyLearningService.class);context.refresh();
            var real=context.getBean(VocabularyLearningService.class);real.state(a,unit,word,new VocabularyModels.State(true,false));
            assertThat(db.sql("SELECT count(*) FROM analytics.learning_events").query(Long.class).single()).isEqualTo(1);
            db.sql("ALTER TABLE analytics.learning_events RENAME TO learning_events_offline").update();
            try {
                real.state(a,unit,word,new VocabularyModels.State(false,true));
                assertThat(db.sql("SELECT flagged FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",a).query(Boolean.class).single()).isTrue();
                assertThat(context.getBean(com.tomtoeic.analytics.LearningEventService.class).failureCount()).isEqualTo(1);
            } finally {db.sql("ALTER TABLE analytics.learning_events_offline RENAME TO learning_events").update();}
            assertThat(db.sql("SELECT count(*) FROM analytics.learning_events").query(Long.class).single()).isEqualTo(1);
            var reviews=context.getBean(VocabularyReviewService.class);assertThat(reviews.due(a,20).dueCount()).isEqualTo(1);
            var input=new VocabularyReviewModels.Input(3,1200,UUID.randomUUID().toString(),0L);
            try(var pool=Executors.newFixedThreadPool(4)) {
                List<Future<VocabularyReviewModels.Result>> results=new ArrayList<>();for(int i=0;i<4;i++) results.add(pool.submit(() -> reviews.review(a,word,input)));
                for(var result:results) assertThat(result.get(10,TimeUnit.SECONDS).card().revision()).isEqualTo(1);
            }
            assertThat(db.sql("SELECT count(*) FROM vocabulary.review_logs WHERE user_id=:u").param("u",a).query(Long.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND payload->>'mode'='fsrs' AND is_correct IS NULL").param("u",a).query(Long.class).single()).isEqualTo(1);
            assertThat(reviews.due(a,20).dueCount()).isZero();
            assertThatThrownBy(() -> reviews.review(a,word,new VocabularyReviewModels.Input(4,1000,UUID.randomUUID().toString(),0L))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:u").param("u",a).query(Long.class).single()).isEqualTo(1);
        }

    }
    @Test void telemetryJsonbInsertAndSummaryWorkOnRealPostgres() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);String user=id(),other=id();
        for(String u:List.of(user,other)) db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Telemetry test','test-only')").param("id",u).param("email",u.toLowerCase(Locale.ROOT)+"@example.com").update();
        var clock=Clock.fixed(Instant.parse("2026-12-09T17:00:01Z"),ZoneOffset.UTC);
        var writer=new com.tomtoeic.analytics.LearningEventWriter(db,new DatabaseDialect(ds),new com.fasterxml.jackson.databind.ObjectMapper(),clock);
        writer.write(com.tomtoeic.analytics.LearningEventModels.EventInput.graded(user,com.tomtoeic.analytics.LearningEventModels.Type.VOCAB_REVIEW,com.tomtoeic.analytics.LearningEventModels.Domain.VOCABULARY,id(),"vocab_typing",true,1200,Map.of("mode","typing")));
        writer.write(com.tomtoeic.analytics.LearningEventModels.EventInput.graded(user,com.tomtoeic.analytics.LearningEventModels.Type.VOCAB_REVIEW,com.tomtoeic.analytics.LearningEventModels.Domain.VOCABULARY,id(),"vocab_typing",false,null,Map.of("mode","typing")));
        writer.write(new com.tomtoeic.analytics.LearningEventModels.EventInput(user,com.tomtoeic.analytics.LearningEventModels.Type.GRAMMAR_GRADE,com.tomtoeic.analytics.LearningEventModels.Domain.GRAMMAR,id(),"grammar_translation_vi",null,null,800,Map.of("source","unavailable","verdict","unavailable")));
        writer.write(com.tomtoeic.analytics.LearningEventModels.EventInput.graded(other,com.tomtoeic.analytics.LearningEventModels.Type.VOCAB_REVIEW,com.tomtoeic.analytics.LearningEventModels.Domain.VOCABULARY,id(),"vocab_typing",true,60000,Map.of("mode","typing")));
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE payload->>'mode'='typing'").query(Long.class).single()).isEqualTo(3);
        var result=new com.tomtoeic.analytics.AnalyticsSummaryService(db,clock).summary(user,1);
        assertThat(result.eventCount()).isEqualTo(3);assertThat(result.gradedCount()).isEqualTo(2);assertThat(result.correctCount()).isEqualTo(1);assertThat(result.accuracyPercent()).isEqualTo(50.0);
        assertThat(result.trackedDurationMs()).isEqualTo(2000);assertThat(result.durationCoveragePercent()).isEqualTo(66.67);assertThat(result.fromDate()).isEqualTo(LocalDate.parse("2026-12-10"));
    }

    @Test void diagnosticJsonbSnapshotsConcurrentSubmitAndAtomicImportWorkOnPostgres() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);String user=id();
        db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Diagnostic test','test-only')").param("id",user).param("email",user.toLowerCase(Locale.ROOT)+"@example.com").update();
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);context.registerBean(DataSource.class,() -> ds);context.registerBean(JdbcClient.class,() -> db);
            context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,() -> new DataSourceTransactionManager(ds));
            context.registerBean("learningClock",Clock.class,() -> Clock.fixed(Instant.parse("2026-12-09T17:00:01Z"),ZoneOffset.UTC));
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,() -> new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());
            context.registerBean(DatabaseDialect.class);context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);context.registerBean(com.tomtoeic.analytics.LearningEventService.class);
            context.registerBean(VocabularyReviewQueue.class);context.registerBean(com.tomtoeic.assessment.AssessmentJson.class);context.registerBean(com.tomtoeic.assessment.DiagnosticQuestionStore.class);context.registerBean(com.tomtoeic.assessment.RoadmapService.class);context.registerBean(com.tomtoeic.assessment.DiagnosticService.class);context.refresh();
            var json=context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);var bank=context.getBean(com.tomtoeic.assessment.DiagnosticQuestionStore.class);var engine=context.getBean(com.tomtoeic.assessment.DiagnosticService.class);
            var bundle=json.createObjectNode();var qs=bundle.putArray("questions");
            for(int i=0;i<35;i++) {
                int part=1+i%7;var q=qs.addObject().put("sourceKey","pg_"+i).put("part",part).put("skillTag","part_"+part).put("difficulty",i%3-1).put("prompt","Isolated synthetic fixture").put("correctKey","A").put("explanationVi","Fixture only").put("active",true).put("mediaReviewed",true).put("audioUrl","https://example.com/test.mp3").put("imageUrl","https://example.com/test.png").put("passage","Fixture only").put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic isolated test");
                var options=q.putArray("options");for(String key:part==2?List.of("A","B","C"):List.of("A","B","C","D")) options.addObject().put("key",key).put("text",key);
            }
            assertThat(bank.importQuestions(bundle).path("inserted").asInt()).isEqualTo(35);assertThat(bank.importQuestions(bundle).path("unchanged").asInt()).isEqualTo(35);
            ((com.fasterxml.jackson.databind.node.ObjectNode)qs.get(0)).put("prompt","Changed").put("expectedVersion",0);((com.fasterxml.jackson.databind.node.ObjectNode)qs.get(1)).put("prompt","Changed").put("expectedVersion",999);
            assertThatThrownBy(() -> bank.importQuestions(bundle)).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            assertThat(db.sql("SELECT version FROM assessment.diagnostic_questions WHERE source_key='pg_0'").query(Long.class).single()).isZero();
            var settings=json.createObjectNode().put("targetScore",650).put("targetDays",90).put("dailyMinutes",30).put("requestId",UUID.randomUUID().toString());var attempt=engine.start(user,settings);String attemptId=attempt.path("id").asText();
            assertThat(attempt.toString()).doesNotContain("correctKey","explanationVi");
            var save=json.createObjectNode().put("expectedRevision",0).put("requestId",UUID.randomUUID().toString());save.putArray("answers").addObject().put("questionId",attempt.path("questions").get(0).path("id").asText()).put("selectedKey","A").put("durationMs",500);
            assertThat(engine.save(user,attemptId,save).path("revision").asLong()).isEqualTo(1);assertThat(engine.save(user,attemptId,save).path("revision").asLong()).isEqualTo(1);
            var submit=json.createObjectNode().put("expectedRevision",1).put("requestId",UUID.randomUUID().toString());submit.putArray("answers");
            try(var pool=Executors.newFixedThreadPool(4)) {
                List<Future<com.fasterxml.jackson.databind.node.ObjectNode>> results=new ArrayList<>();for(int i=0;i<4;i++) results.add(pool.submit(() -> engine.submit(user,attemptId,submit)));
                for(var result:results) {var receipt=result.get(10,TimeUnit.SECONDS);assertThat(receipt.path("correctCount").asInt()).isEqualTo(1);assertThat(receipt.path("planActivated").asBoolean()).isTrue();}
            }
            assertThat(db.sql("SELECT count(*) FROM assessment.diagnostic_answers").query(Long.class).single()).isEqualTo(20);
            assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE event_type='DIAGNOSTIC_ANSWER'").query(Long.class).single()).isEqualTo(20);
            assertThat(db.sql("SELECT count(*) FROM assessment.study_plans WHERE active=true").query(Long.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT count(*) FROM assessment.daily_tasks").query(Long.class).single()).isZero();
            assertThat(context.getBean(com.tomtoeic.analytics.LearningEventService.class).failureCount()).isZero();
        }
    }

    @Test void examJsonbVersionedContentConcurrentSubmitRewardsAndHistoryWorkOnPostgres() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);String user=id();
        db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Exam test','test-only')").param("id",user).param("email",user.toLowerCase(Locale.ROOT)+"@example.com").update();
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);context.registerBean(DataSource.class,()->ds);context.registerBean(JdbcClient.class,()->db);
            context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->new DataSourceTransactionManager(ds));
            var clock=Clock.fixed(Instant.parse("2026-12-09T17:00:01Z"),ZoneOffset.UTC);context.registerBean("learningClock",Clock.class,()->clock);context.registerBean("leaderboardClock",Clock.class,()->clock);
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,()->new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());context.registerBean(DatabaseDialect.class);context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);context.registerBean(com.tomtoeic.analytics.LearningEventService.class);context.registerBean(VocabularyReviewQueue.class);context.registerBean(LearningRewards.class);context.registerBean(com.tomtoeic.assessment.AssessmentJson.class);context.registerBean(com.tomtoeic.exam.ExamStore.class);context.registerBean(com.tomtoeic.exam.ExamService.class);context.refresh();
            var json=context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);var store=context.getBean(com.tomtoeic.exam.ExamStore.class);var engine=context.getBean(com.tomtoeic.exam.ExamService.class);
            var test=json.createObjectNode().put("slug","pg-exam").put("title","Synthetic isolated test").put("testType","PART_DRILL").put("durationMinutes",5).put("isPremium",false).put("published",true).put("mediaReviewed",false).put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic test only");
            var group=test.putArray("groups").addObject().put("sourceKey","reading").put("part",5).put("position",0);var q=group.putArray("questions").addObject().put("questionNumber",1).put("skillTag","part5_tense").put("prompt","Synthetic").put("correctKey","A").put("explanationVi","Synthetic explanation");var options=q.putArray("options");for(String k:List.of("A","B","C","D")) options.addObject().put("key",k).put("text",k);
            var created=store.create(test);assertThat(store.imports(test).path("outcome").asText()).isEqualTo("unchanged");String testId=created.path("id").asText();
            var start=json.createObjectNode().put("requestId",UUID.randomUUID().toString());var attempt=engine.start(user,"pg-exam",start);String attemptId=attempt.path("id").asText();assertThat(attempt.toString()).doesNotContain("correctKey","explanationVi");
            String question=attempt.path("groups").get(0).path("questions").get(0).path("id").asText();var save=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",0);save.putArray("answers").addObject().put("questionId",question).put("selectedKey","A").put("flagged",true).put("durationMs",700);assertThat(engine.save(user,attemptId,save).path("revision").asLong()).isEqualTo(1);
            test.put("expectedVersion",0);q.put("correctKey","B");store.update(testId,test);assertThat(db.sql("SELECT count(*) FROM exam.questions").query(Long.class).single()).isEqualTo(2);
            var submit=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",1);submit.putArray("answers");
            try(var pool=Executors.newFixedThreadPool(4)) {
                List<Future<com.fasterxml.jackson.databind.node.ObjectNode>> results=new ArrayList<>();for(int i=0;i<4;i++) results.add(pool.submit(()->engine.submit(user,attemptId,submit)));
                for(var result:results) {var receipt=result.get(10,TimeUnit.SECONDS);assertThat(receipt.path("correctCount").asInt()).isEqualTo(1);assertThat(receipt.path("pointsAwarded").asInt()).isEqualTo(1);assertThat(receipt.path("estimatedTotal").isNull()).isTrue();}
            }
            assertThat(db.sql("SELECT count(*) FROM exam.answers").query(Long.class).single()).isEqualTo(1);assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE domain='EXAM'").query(Long.class).single()).isEqualTo(2);assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE kind='EXAM'").query(Long.class).single()).isEqualTo(1);
            assertThat(engine.review(user,attemptId,true).path("review").isEmpty()).isTrue();assertThat(engine.history(user).path("items").size()).isEqualTo(1);assertThat(engine.catalog(user).path("items").size()).isEqualTo(1);assertThat(context.getBean(com.tomtoeic.analytics.LearningEventService.class).failureCount()).isZero();
        }
    }

    @Test void writingJsonbAutosaveAndConcurrentSubmissionCreateOneBlockedJob() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);String user=id();db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Writing test','test-only')").param("id",user).param("email",user.toLowerCase(Locale.ROOT)+"@example.com").update();
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);context.registerBean(DataSource.class,()->ds);context.registerBean(JdbcClient.class,()->db);context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->new DataSourceTransactionManager(ds));context.registerBean("learningClock",Clock.class,()->Clock.fixed(Instant.parse("2026-12-09T17:00:01Z"),ZoneOffset.UTC));context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,()->new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());context.registerBean(DatabaseDialect.class);context.registerBean(VocabularyReviewQueue.class);context.registerBean(com.tomtoeic.assessment.AssessmentJson.class);context.registerBean(com.tomtoeic.writing.WritingPromptStore.class);context.registerBean(com.tomtoeic.writing.WritingService.class);context.refresh();
            var json=context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);var store=context.getBean(com.tomtoeic.writing.WritingPromptStore.class);var engine=context.getBean(com.tomtoeic.writing.WritingService.class);
            var prompt=json.createObjectNode().put("slug","isolated-writing").put("title","Synthetic fixture").put("taskType","OPINION").put("instructions","Synthetic test instructions").put("minWords",50).put("maxWords",150).put("timeLimitSeconds",60).put("published",true).put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic isolated test only");prompt.putArray("rubric").addObject().put("key","meaning").put("label","Meaning").put("weight",100).put("description","Fixture rubric");var created=store.create(prompt);assertThat(store.imports(prompt).path("outcome").asText()).isEqualTo("unchanged");
            var a=engine.start(user,"isolated-writing",json.createObjectNode().put("requestId",UUID.randomUUID().toString()));String attempt=a.path("id").asText();var save=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",0).put("text","A private draft.");assertThat(engine.save(user,attempt,save).path("revision").asLong()).isEqualTo(1);assertThat(engine.save(user,attempt,save).path("revision").asLong()).isEqualTo(1);
            prompt.put("expectedVersion",0).put("instructions","Changed");store.update(created.path("id").asText(),prompt);assertThat(engine.get(user,attempt).path("prompt").path("instructions").asText()).isEqualTo("Synthetic test instructions");
            var submit=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",1).put("text","My submitted text.").put("locale","en");Set<String> jobs=new HashSet<>();
            try(var pool=Executors.newFixedThreadPool(4)) {List<Future<com.fasterxml.jackson.databind.node.ObjectNode>> results=new ArrayList<>();for(int i=0;i<4;i++) results.add(pool.submit(()->engine.submit(user,attempt,submit)));for(var result:results) {var receipt=result.get(10,TimeUnit.SECONDS);jobs.add(receipt.path("job").path("id").asText());assertThat(receipt.path("job").path("status").asText()).isEqualTo("WAITING_PROVIDER");assertThat(receipt.path("job").path("result").isNull()).isTrue();}}
            assertThat(jobs).hasSize(1);assertThat(db.sql("SELECT count(*) FROM writing.jobs").query(Long.class).single()).isEqualTo(1);assertThat(db.sql("SELECT count(*) FROM analytics.learning_events").query(Long.class).single()).isZero();assertThat(db.sql("SELECT count(*) FROM leaderboard.awards").query(Long.class).single()).isZero();assertThat(engine.history(user).path("items").size()).isEqualTo(1);
        }
    }

}
