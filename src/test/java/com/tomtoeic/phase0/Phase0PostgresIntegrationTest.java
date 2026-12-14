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
    @Test void listeningStudioMigrationWordsFlagsAndAudioPreparationWorkOnPostgres()throws Exception{
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);var json=new com.fasterxml.jackson.databind.ObjectMapper();var audio=new com.tomtoeic.listening.ListeningContentService(db,json);var video=new com.tomtoeic.listening.VideoContentService(db,json,audio);var importer=new com.tomtoeic.listening.VideoImporter(db,json,video);
        var bundle=(com.fasterxml.jackson.databind.node.ArrayNode)json.readTree(getClass().getResourceAsStream("/listening/voa-videos.json"));var n=(com.fasterxml.jackson.databind.node.ObjectNode)bundle.get(0);n.put("durationMs",4000);n.putObject("captions").put("youtubeId","WR9_nsLyaEY").put("timingVerified",true).put("sourceUrl","https://www.youtube.com/watch?v=WR9_nsLyaEY").put("provenance","editor_manual").put("reviewer","ISOLATED TEST ONLY").put("reviewedOn","2026-01-01").put("evidence","Synthetic isolated fixture, never a real published video timing.");var cue=n.putArray("cues").addObject().put("key","test").put("startMs",100).put("endMs",900).put("textEn","My friend.");var words=cue.putArray("words");words.addObject().put("text","My").put("ipa","maɪ").put("startMs",100).put("endMs",400);words.addObject().put("text","friend.").put("ipa","frend").put("startMs",400).put("endMs",900);
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));tx.execute(status->importer.importBundle(bundle));String vid=db.sql("SELECT id FROM listening.videos WHERE youtube_id='WR9_nsLyaEY'").query(String.class).single();var content=video.content(vid);String cid=content.cues().getFirst().id(),version=content.row().contentVersion();assertThat(video.detail(vid).toString()).doesNotContain("frend","words","textEn");assertThat(video.reveal(vid,cid,version).words().getFirst().ipa()).isEqualTo("maɪ");
        tx.execute(status->importer.importBundle(bundle));assertThat(video.content(vid).cues().getFirst().id()).isEqualTo(cid);assertThat(video.content(vid).row().contentVersion()).isEqualTo(version);
        String beforeRetirement=video.content(vid).row().contentVersion();n.put("catalogActive",false);tx.execute(status->importer.importBundle(bundle,false));assertThat(video.content(vid).row().contentVersion()).isEqualTo(beforeRetirement);assertThat(video.catalog(null,null,"",0,100).total()).isEqualTo(3);assertThat(video.content(vid).cues().getFirst().id()).isEqualTo(cid);assertThat(db.sql("SELECT id FROM listening.videos WHERE youtube_id='WR9_nsLyaEY'").query(String.class).single()).isEqualTo(vid);n.put("catalogActive",true);tx.execute(status->importer.importBundle(bundle,false));
        String user=id(),c=id(),b=id(),unit=id(),word=id();db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Studio test','test-only')").param("id",user).param("email",user.toLowerCase(Locale.ROOT)+"@example.com").update();
        db.sql("INSERT INTO listening.video_cue_flags(user_id,video_id,cue_id) VALUES(:user,:video,:cue)").param("user",user).param("video",vid).param("cue",cid).update();String otherVideo=db.sql("SELECT id FROM listening.videos WHERE id<>:id LIMIT 1").param("id",vid).query(String.class).single();assertThatThrownBy(()->db.sql("INSERT INTO listening.video_cue_flags(user_id,video_id,cue_id) VALUES(:user,:video,:cue)").param("user",user).param("video",otherVideo).param("cue",id()).update()).isInstanceOf(org.springframework.dao.DataIntegrityViolationException.class);
        ((com.fasterxml.jackson.databind.node.ObjectNode)words.get(0)).put("ipa","new-ipa");tx.execute(status->importer.importBundle(bundle));assertThat(video.content(vid).row().contentVersion()).isNotEqualTo(version);assertThat(video.content(vid).cues().getFirst().id()).isEqualTo(cid);
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'STUDIO','Studio',0)").param("id",c).update();db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,'studio','Studio','A1',0)").param("id",b).param("c",c).update();db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,'unit','Unit',0)").param("id",unit).param("b",b).update();db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en) VALUES(:id,'friend','Friend','My friend.')").param("id",word).update();db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",id()).param("u",unit).param("w",word).update();db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:word,'EXAMPLE','und','UNKNOWN','https://example.com/test.mp3')").param("id",id()).param("word",word).update();String old=audio.content(unit).version();
        db.sql("INSERT INTO listening.audio_segment_words(word_id,source_text,words_json,provenance) VALUES(:id,'My friend.',CAST(:words AS jsonb),CAST(:provenance AS jsonb))").param("id",word).param("words","[{\"text\":\"My\"},{\"text\":\"friend.\",\"ipa\":\"frend\"}]").param("provenance","{\"source\":\"isolated-test\"}").update();assertThat(audio.content(unit).version()).isNotEqualTo(old);assertThat(audio.reveal(unit,word,audio.content(unit).version()).words().get(1).ipa()).isEqualTo("frend");
        db.sql("INSERT INTO listening.audio_cue_flags(user_id,lesson_id,cue_id) VALUES(:user,:lesson,:cue)").param("user",user).param("lesson",unit).param("cue",word).update();db.sql("DELETE FROM vocabulary.unit_words WHERE unit_id=:id").param("id",unit).update();assertThat(db.sql("SELECT count(*) FROM listening.audio_cue_flags WHERE user_id=:id").param("id",user).query(Long.class).single()).isZero();
    }
    @Test void grammarStudioPacksValidateAllGuardsAndImportAtomicallyWithoutDuplicates() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);var json=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String source=id(),book=id(),lesson=id(),pattern=id(),example=id(),exercise=id();
        db.sql("INSERT INTO grammar.import_sources(id,source_name) VALUES(:id,'studio-test')").param("id",source).update();
        db.sql("INSERT INTO grammar.books(id,import_source_id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:source,'studio-book','Studio','A1',0,false,1)").param("id",book).param("source",source).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,available,position,source_pattern_count) VALUES(:id,:book,'studio-lesson','Lesson',true,0,1)").param("id",lesson).param("book",book).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,source_id,slug,position,structure,short_meaning,definition,details_loaded) VALUES(:id,:lesson,'1','be',0,'S + be','Meaning','I uses am.',true)").param("id",pattern).param("lesson",lesson).update();
        db.sql("INSERT INTO grammar.examples(id,pattern_id,source_id,position,example_en,example_vi) VALUES(:id,:pattern,'1',0,'I am here.','Tôi ở đây.')").param("id",example).param("pattern",pattern).update();
        db.sql("UPDATE grammar.patterns SET first_example_id=:example WHERE id=:id").param("example",example).param("id",pattern).update();
        db.sql("INSERT INTO grammar.exercises(id,pattern_id,source_id,direction,position,sentence_en,sentence_vi) VALUES(:id,:pattern,'1','vi_to_en',0,'I am here.','Tôi ở đây.')").param("id",exercise).param("pattern",pattern).update();
        var dialect=new DatabaseDialect(ds);var engine=new com.tomtoeic.grammar.GrammarStudioPacks(db,json,dialect);var exported=engine.export("studio-book","studio-lesson");
        var pack=json.createObjectNode().put("schemaVersion",1).put("bookSlug","studio-book").put("lessonSlug","studio-lesson").put("lessonId",lesson).put("sourceSha256",exported.path("sourceSha256").asText()).put("verified",true).put("published",true);
        var row=pack.putArray("patterns").addObject().put("patternId",pattern);var bp=row.putObject("blueprint").put("anchorExampleId",example);bp.putArray("formulaTokens").addObject().put("text","be").put("role","aux");bp.putArray("anchorSpans").addObject().put("start",2).put("end",4).put("role","aux");bp.putArray("bulletRules").add("I đi với am.").add("Chia be theo chủ ngữ.");bp.putArray("mistakes");bp.putObject("exampleHighlights").set(example,bp.path("anchorSpans").deepCopy());
        var q=row.putArray("mcq").addObject().put("sourceKey","lesson:p1:mcq:01").put("exerciseId",exercise).put("blankStart",2).put("blankEnd",4).put("correctIndex",0).put("trap","SV_AGREEMENT");q.putArray("options").add("am").add("is").add("are").add("be");q.putArray("explanations").add("I đi với am.").add("is đi với he.").add("are đi với you.").add("be chưa chia.");
        var e=row.putArray("errorSpots").addObject().put("sourceKey","lesson:p1:error:01").put("exampleId",example).put("errorTokenStart",1).put("errorTokenEnd",2).put("correctIndex",0).put("trap","SV_AGREEMENT").put("explanationVi","I đi với am.");e.putArray("tokens").add("I").add("is").add("here.");e.putArray("correctionOptions").add("am").add("are").add("be");
        var boss=pack.putObject("bossQuiz").putArray("items");boss.addObject().put("patternId",pattern).put("kind","mcq").put("sourceKey","lesson:p1:mcq:01");boss.addObject().put("patternId",pattern).put("kind","error_spot").put("sourceKey","lesson:p1:error:01");
        engine.validate(pack);
        var bad=pack.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)bad.path("patterns").get(0).path("mcq").get(0)).put("exerciseId",id());assertThatThrownBy(()->engine.validate(bad)).hasMessageContaining("Source ID");
        var cut=pack.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)cut.path("patterns").get(0).path("mcq").get(0)).put("blankEnd",3);assertThatThrownBy(()->engine.validate(cut)).hasMessageContaining("word");
        var duplicate=pack.deepCopy();((com.fasterxml.jackson.databind.node.ArrayNode)duplicate.path("patterns").get(0).path("mcq").get(0).path("options")).set(1,json.getNodeFactory().textNode("ＡＭ"));assertThatThrownBy(()->engine.validate(duplicate)).hasMessageContaining("Duplicate normalized");
        var missing=pack.deepCopy();((com.fasterxml.jackson.databind.node.ArrayNode)missing.path("patterns").get(0).path("mcq").get(0).path("explanations")).set(1,json.getNodeFactory().textNode(""));assertThatThrownBy(()->engine.validate(missing)).hasMessageContaining("explanation");
        var wrong=pack.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)wrong.path("patterns").get(0).path("errorSpots").get(0)).put("correctIndex",1);assertThatThrownBy(()->engine.validate(wrong)).hasMessageContaining("reconstruct");
        var spans=pack.deepCopy();((com.fasterxml.jackson.databind.node.ObjectNode)spans.path("patterns").get(0).path("blueprint").path("anchorSpans").get(0)).put("end",999);assertThatThrownBy(()->engine.validate(spans)).hasMessageContaining("end");
        var keys=pack.deepCopy();((com.fasterxml.jackson.databind.node.ArrayNode)keys.path("patterns").get(0).path("mcq")).add(q.deepCopy());assertThatThrownBy(()->engine.validate(keys)).hasMessageContaining("sourceKey");
        var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        assertThatThrownBy(()->tx.execute(status->{engine.importPack(pack);throw new IllegalStateException("Rollback after all writes");})).hasMessageContaining("Rollback");
        assertThat(db.sql("SELECT count(*) FROM grammar.mcq_questions WHERE pattern_id=:id").param("id",pattern).query(Long.class).single()).isZero();assertThat(db.sql("SELECT count(*) FROM grammar.pattern_blueprints WHERE pattern_id=:id").param("id",pattern).query(Long.class).single()).isZero();
        tx.execute(status->engine.importPack(pack));var ids=db.sql("SELECT id,revision,document FROM grammar.mcq_questions UNION ALL SELECT id,revision,document FROM grammar.error_spot_questions ORDER BY id").query().listOfRows();tx.execute(status->engine.importPack(pack));assertThat(db.sql("SELECT id,revision,document FROM grammar.mcq_questions UNION ALL SELECT id,revision,document FROM grammar.error_spot_questions ORDER BY id").query().listOfRows()).isEqualTo(ids);
        var sources=new com.tomtoeic.grammar.GrammarStudioSources(db,json,new com.tomtoeic.grammar.GrammarQueryService(db));var store=new com.tomtoeic.grammar.GrammarStudioStore(db,json,sources,dialect);var controller=new com.tomtoeic.grammar.GrammarStudioController(store,sources,db,json);assertThat(controller.studio(pattern).availability()).isEqualTo("ready");assertThat(controller.cloze(pattern)).hasSize(1);assertThat(controller.errors(pattern)).hasSize(1);
        var bossController=new com.tomtoeic.grammar.GrammarBossController(db,json,controller,sources);var quiz=bossController.quiz(lesson);assertThat(quiz.available()).isTrue();assertThat(quiz.items()).hasSize(2);assertThat(quiz.items()).noneMatch(item->item.kind().equals("tiles"));
        String mid=db.sql("SELECT id FROM grammar.mcq_questions WHERE pattern_id=:id").param("id",pattern).query(String.class).single();assertThat(controller.checkCloze(mid,new com.tomtoeic.grammar.GrammarStudioController.ClozeInput(0,"AM")).correct()).isTrue();
        db.sql("UPDATE grammar.exercises SET sentence_en='I was here.' WHERE id=:id").param("id",exercise).update();assertThatThrownBy(()->controller.checkCloze(mid,new com.tomtoeic.grammar.GrammarStudioController.ClozeInput(0,"am"))).hasMessageContaining("409");assertThatThrownBy(()->engine.validate(pack)).hasMessageContaining("snapshot changed");
    }
    @Test void bookShelfProgressCountsMembershipsAndBatchesGrammarMetadata() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=org.mockito.Mockito.spy(JdbcClient.create(ds));
        String user=id(),other=id(),c=id(),book=id(),emptyBook=id(),unit=id(),second=id(),emptyUnit=id(),word=id();
        for(String who:List.of(user,other)) db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Shelf test','test-only')")
            .param("id",who).param("email",who.toLowerCase(Locale.ROOT)+"@example.com").update();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'SHELF','Shelf',0)").param("id",c).update();
        for(String b:List.of(book,emptyBook))db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,:slug,'Shelf','A1',0)")
            .param("id",b).param("c",c).param("slug",b).update();
        for(String u:List.of(unit,second,emptyUnit))db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:book,:slug,'Topic',0)").param("id",u).param("book",book).param("slug",u).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'friend','Friend')").param("id",word).update();
        for(String u:List.of(unit,second))db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,0)").param("id",id()).param("unit",u).param("word",word).update();
        db.sql("INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged) VALUES(:id,:user,:unit,:word,true,true)")
            .param("id",id()).param("user",user).param("unit",unit).param("word",word).update();
        var learning=new VocabularyLearningService(db,null,null,null);
        org.mockito.Mockito.clearInvocations(db);var rows=learning.booksProgress(user);org.mockito.Mockito.verify(db,org.mockito.Mockito.times(1)).sql(org.mockito.ArgumentMatchers.anyString());
        var progress=rows.stream().filter(b->b.bookId().equals(book)).findFirst().orElseThrow();
        assertThat(progress.wordCount()).isEqualTo(2);assertThat(progress.knownCount()).isEqualTo(1);assertThat(progress.flaggedCount()).isEqualTo(1);assertThat(progress.topicCount()).isEqualTo(3);assertThat(progress.completedTopicCount()).isEqualTo(1);
        var empty=rows.stream().filter(b->b.bookId().equals(emptyBook)).findFirst().orElseThrow();assertThat(empty.wordCount()).isZero();assertThat(empty.knownCount()).isZero();assertThat(empty.topicCount()).isZero();assertThat(empty.completedTopicCount()).isZero();
        assertThat(learning.booksProgress(other)).allMatch(b->b.knownCount()==0 && b.flaggedCount()==0 && b.completedTopicCount()==0);
        db.sql("INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged) VALUES(:id,:user,:unit,:word,true,false)").param("id",id()).param("user",user).param("unit",second).param("word",word).update();
        var complete=learning.booksProgress(user).stream().filter(b->b.bookId().equals(book)).findFirst().orElseThrow();assertThat(complete.knownCount()).isEqualTo(2);assertThat(complete.completedTopicCount()).isEqualTo(2);
        String source=id(),gbook=id(),gempty=id(),lesson=id(),gpattern=id();
        db.sql("INSERT INTO grammar.import_sources(id,source_name) VALUES(:id,'shelf-fixture')").param("id",source).update();
        for(String b:List.of(gbook,gempty)) db.sql("INSERT INTO grammar.books(id,import_source_id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:source,:slug,'Grammar','B2',0,false,99)").param("id",b).param("source",source).param("slug",b).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,available,position,source_pattern_count) VALUES(:id,:book,'lesson','Lesson',true,0,99)").param("id",lesson).param("book",gbook).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,source_id,slug,position,structure,short_meaning,definition,details_loaded) VALUES(:id,:lesson,'1','pattern',0,'S + V','Meaning','Definition',false)").param("id",gpattern).param("lesson",lesson).update();
        var grammar=new com.tomtoeic.grammar.GrammarQueryService(db);org.mockito.Mockito.clearInvocations(db);var books=grammar.books();org.mockito.Mockito.verify(db,org.mockito.Mockito.times(2)).sql(org.mockito.ArgumentMatchers.anyString());
        var current=books.stream().filter(b->b.id().equals(gbook)).findFirst().orElseThrow();assertThat(current.progressLessons()).containsExactly(new com.tomtoeic.grammar.GrammarModels.ProgressLesson(lesson,1));
        assertThat(books.stream().filter(b->b.id().equals(gempty)).findFirst().orElseThrow().progressLessons()).isEmpty();
        assertThat(grammar.book(gbook).progressLessons()).isEqualTo(current.progressLessons());
    }
    @Test void vocabularyCheckPersistsScopedKnownWithConcurrentRetriesAndRollback() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);
        String user=id(),other=id(),rollbackUser=id(),c=id(),book=id(),unit=id(),second=id(),word=id();
        for(String who:List.of(user,other,rollbackUser)) db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Check progress test','test-only')")
            .param("id",who).param("email",who.toLowerCase(Locale.ROOT)+"@example.com").update();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','TOEIC',0)").param("id",c).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,'progress-a1','A1','A1',0)").param("id",book).param("c",c).update();
        for(String u:List.of(unit,second)) db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:b,:slug,'People',0)").param("id",u).param("b",book).param("slug",u.toLowerCase(Locale.ROOT)).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en) VALUES(:id,'friend','bạn bè','My friend is here.')").param("id",word).update();
        for(String u:List.of(unit,second)) db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:u,:w,0)").param("id",id()).param("u",u).param("w",word).update();
        db.sql("INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged) VALUES(:id,:user,:unit,:word,false,true)")
            .param("id",id()).param("user",user).param("unit",unit).param("word",word).update();
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            context.register(TransactionConfiguration.class);
            context.registerBean(DataSource.class,() -> ds);context.registerBean(JdbcClient.class,() -> db);
            context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,() -> new DataSourceTransactionManager(ds));
            Instant now=Instant.parse("2026-12-10T01:00:00Z");
            context.registerBean("learningClock",Clock.class,() -> Clock.fixed(now,ZoneOffset.UTC));
            context.registerBean("leaderboardClock",Clock.class,() -> Clock.fixed(now,ZoneOffset.UTC));
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,() -> new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());
            context.registerBean(DatabaseDialect.class);context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);
            context.registerBean(com.tomtoeic.analytics.LearningEventService.class);context.registerBean(LearningRewards.class);
            context.registerBean(VocabularyReviewQueue.class);context.registerBean(VocabularyLearningService.class);context.registerBean(VocabularyCheckController.class);context.refresh();
            var controller=context.getBean(VocabularyCheckController.class);
            var jwt=org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test-only").header("alg","HS256").subject(user).build();
            var input=new VocabularyCheckController.Input("typing","friend",1000,unit);
            assertThatThrownBy(() -> controller.check(word,new VocabularyCheckController.Input("typing","friend",1000,null),jwt,new org.springframework.mock.web.MockHttpServletResponse()))
                .isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
            try(var pool=Executors.newFixedThreadPool(4);var locked=ds.getConnection()) {
                locked.setAutoCommit(false);
                try(var statement=locked.prepareStatement("SELECT id FROM vocabulary.unit_words WHERE unit_id=? AND word_id=? FOR SHARE")) {
                    statement.setString(1,unit);statement.setString(2,word);statement.executeQuery().close();
                }
                List<Future<VocabularyCheckController.Result>> calls=new ArrayList<>();
                for(int i=0;i<8;i++) calls.add(pool.submit(() -> controller.check(word,input,jwt,new org.springframework.mock.web.MockHttpServletResponse())));
                int points=0;
                try {
                    for(var call:calls) {
                        var result=call.get(10,TimeUnit.SECONDS);points+=result.pointsAwarded();
                        assertThat(result.correct()).isTrue();assertThat(result.state().known()).isTrue();assertThat(result.state().flagged()).isTrue();
                        assertThat(result.progress().knownCount()).isEqualTo(1);
                    }
                } finally {locked.rollback();}
                assertThat(points).isEqualTo(1);
            }
            assertThat(db.sql("SELECT count(*) FROM vocabulary.word_learning_state WHERE user_id=:u").param("u",user).query(Long.class).single()).isEqualTo(1);
            var wrong=controller.check(word,new VocabularyCheckController.Input("typing","wrong",1000,unit),jwt,new org.springframework.mock.web.MockHttpServletResponse());
            assertThat(wrong.state().known()).isTrue();assertThat(wrong.state().flagged()).isTrue();
            var secondWrong=controller.check(word,new VocabularyCheckController.Input("typing","wrong",1000,second),jwt,new org.springframework.mock.web.MockHttpServletResponse());
            assertThat(secondWrong.state()).isNull();assertThat(secondWrong.progress().knownCount()).isZero();
            var secondCorrect=controller.check(word,new VocabularyCheckController.Input("choice","bạn bè",1000,second),jwt,new org.springframework.mock.web.MockHttpServletResponse());
            assertThat(secondCorrect.pointsAwarded()).isZero();assertThat(secondCorrect.state().flagged()).isFalse();
            assertThat(context.getBean(VocabularyLearningService.class).progress(other,"progress-a1")).allMatch(p -> p.knownCount()==0);
            var tx=new TransactionTemplate(context.getBean(org.springframework.transaction.PlatformTransactionManager.class));
            var rollbackJwt=org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test-only").header("alg","HS256").subject(rollbackUser).build();
            assertThatThrownBy(() -> tx.execute(status -> {
                controller.check(word,input,rollbackJwt,new org.springframework.mock.web.MockHttpServletResponse());
                throw new IllegalStateException("rollback test");
            })).isInstanceOf(IllegalStateException.class);
            for(String table:List.of("vocabulary.word_learning_state","leaderboard.awards","vocabulary.review_cards","analytics.learning_events"))
                assertThat(db.sql("SELECT count(*) FROM "+table+" WHERE user_id=:u").param("u",rollbackUser).query(Long.class).single()).isZero();
            assertThat(context.getBean(com.tomtoeic.analytics.LearningEventService.class).failureCount()).isZero();
        }
    }
    @Test void smartDistractorPoolAndReviewedMcqWorkOnPostgres() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);
        String c=id(),book=id(),unit=id(),other=id(),word=id();
        db.sql("INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,'TOEIC','TOEIC',0)").param("id",c).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code,sort_order) VALUES(:id,:c,'sde-a1','A1','A1',0)").param("id",book).param("c",c).update();
        for(String u:List.of(unit,other)) db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title,sort_order) VALUES(:id,:book,:slug,'Unit',0)").param("id",u).param("book",book).param("slug",u.toLowerCase(Locale.ROOT)).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,part_of_speech) VALUES(:id,'teacher','giáo viên','n.')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,0)").param("id",id()).param("unit",other).param("word",word).update();
        db.sql("INSERT INTO vocabulary.word_additional_meanings(id,word_id,meaning_vi,sort_order) VALUES(:id,:word,'người dạy',0)").param("id",id()).param("word",word).update();
        var pool=new DistractorPoolController.Pool(db,new VocabularyQueryService(db));
        assertThat(pool.candidates("sde-a1",unit.toLowerCase(Locale.ROOT))).singleElement().satisfies(w -> {assertThat(w.id()).isEqualTo(word);assertThat(w.additionalMeanings()).hasSize(1);});
        String gb=id(),lesson=id(),pattern=id(),example=id(),source=id();
        db.sql("INSERT INTO grammar.import_sources(id,source_name) VALUES(:id,'sde-test')").param("id",source).update();
        db.sql("INSERT INTO grammar.books(id,import_source_id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:source,'sde-grammar','A1','A1',1,false,1)").param("id",gb).param("source",source).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,available,position,source_pattern_count) VALUES(:id,:book,'be','Be',true,1,1)").param("id",lesson).param("book",gb).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,source_id,slug,position,structure,short_meaning,definition,details_loaded) VALUES(:id,:lesson,'be','be',1,'S+be','be','be',true)").param("id",pattern).param("lesson",lesson).update();
        db.sql("INSERT INTO grammar.examples(id,pattern_id,source_id,position,example_en,example_vi) VALUES(:id,:pattern,'be-example',1,'I am here.','Tôi ở đây.')").param("id",example).param("pattern",pattern).update();
        var controller=new com.tomtoeic.grammar.GrammarMcqController(db,new com.fasterxml.jackson.databind.ObjectMapper());
        var draft=controller.suggestions(pattern).getFirst();assertThat(draft.reviewed()).isFalse();assertThat(controller.list(pattern)).isEmpty();
        var publish=new com.tomtoeic.grammar.GrammarMcqController.Input(null,0,pattern,example,draft.blankStart(),draft.blankEnd(),draft.options(),draft.correctIndex(),draft.explanations(),draft.trap(),true,true);
        var jwt=org.springframework.security.oauth2.jwt.Jwt.withTokenValue("test-only").header("alg","HS256").subject(id()).build();
        var saved=controller.save(publish,jwt);assertThat(controller.list(pattern)).hasSize(1);
        assertThat(controller.check(saved.id(),new com.tomtoeic.grammar.GrammarMcqController.Check(0,0)).correct()).isTrue();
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
            context.registerBean("leaderboardClock",Clock.class,() -> Clock.fixed(now,ZoneOffset.UTC));
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,() -> new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules().disable(com.fasterxml.jackson.databind.SerializationFeature.WRITE_DATES_AS_TIMESTAMPS));
            context.registerBean(DatabaseDialect.class);context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);
            context.registerBean(com.tomtoeic.analytics.LearningEventService.class);context.registerBean(LearningRewards.class);context.registerBean(VocabularyReviewQueue.class);context.registerBean(VocabularyQueryService.class);context.registerBean(VocabularyReviewService.class);context.registerBean(VocabularyLearningService.class);context.refresh();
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
            assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u AND payload->>'mode'='fsrs' AND is_correct=true AND score_value=3").param("u",a).query(Long.class).single()).isEqualTo(1);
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
            assertThat(db.sql("SELECT count(*) FROM assessment.daily_tasks").query(Long.class).single()).isEqualTo(1);
            assertThat(db.sql("SELECT task_type FROM assessment.daily_tasks").query(String.class).single()).isEqualTo("MINI_TEST");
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
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,()->new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules());context.registerBean(DatabaseDialect.class);context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);context.registerBean(com.tomtoeic.analytics.LearningEventService.class);context.registerBean(VocabularyReviewQueue.class);context.registerBean(LearningRewards.class);context.registerBean(com.tomtoeic.billing.BillingProperties.class,()->new com.tomtoeic.billing.BillingProperties(null,null,null,null,null,true,null,null,30,5));context.registerBean(com.tomtoeic.billing.EntitlementService.class);context.registerBean(com.tomtoeic.assessment.AssessmentJson.class);context.registerBean(com.tomtoeic.exam.ExamStore.class);context.registerBean(com.tomtoeic.exam.ExamService.class);context.refresh();
            var json=context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);var store=context.getBean(com.tomtoeic.exam.ExamStore.class);var engine=context.getBean(com.tomtoeic.exam.ExamService.class);
            var test=json.createObjectNode().put("slug","pg-exam").put("title","Synthetic isolated test").put("testType","PART_DRILL").put("durationMinutes",5).put("isPremium",false).put("published",true).put("mediaReviewed",false).put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic test only");
            var group=test.putArray("groups").addObject().put("sourceKey","reading").put("part",5).put("position",0);var q=group.putArray("questions").addObject().put("questionNumber",1).put("skillTag","part5_tense").put("prompt","Synthetic").put("correctKey","A").put("explanationVi","Synthetic explanation");var options=q.putArray("options");for(String k:List.of("A","B","C","D")) options.addObject().put("key",k).put("text",k);
            var created=store.create(test);assertThat(store.imports(test).path("outcome").asText()).isEqualTo("unchanged");String testId=created.path("id").asText();
            var start=json.createObjectNode().put("requestId",UUID.randomUUID().toString());var attempt=engine.start(user,"pg-exam",start);String attemptId=attempt.path("id").asText();assertThat(attempt.toString()).doesNotContain("correctKey","explanationVi");
            String question=attempt.path("groups").get(0).path("questions").get(0).path("id").asText();var save=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",0);save.putArray("answers").addObject().put("questionId",question).put("selectedKey","A").put("flagged",true).put("durationMs",700);assertThat(engine.save(user,attemptId,save).path("revision").asLong()).isEqualTo(1);
            test.put("expectedVersion",0);q.put("correctKey","B");store.update(testId,test);assertThat(db.sql("SELECT count(*) FROM exam.questions WHERE group_id IN (SELECT id FROM exam.question_groups WHERE test_id=:t)").param("t",testId).query(Long.class).single()).isEqualTo(2);
            var submit=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",1);submit.putArray("answers");
            try(var pool=Executors.newFixedThreadPool(4)) {
                List<Future<com.fasterxml.jackson.databind.node.ObjectNode>> results=new ArrayList<>();for(int i=0;i<4;i++) results.add(pool.submit(()->engine.submit(user,attemptId,submit)));
                for(var result:results) {var receipt=result.get(10,TimeUnit.SECONDS);assertThat(receipt.path("correctCount").asInt()).isEqualTo(1);assertThat(receipt.path("pointsAwarded").asInt()).isEqualTo(1);assertThat(receipt.path("estimatedTotal").isNull()).isTrue();}
            }
            assertThat(db.sql("SELECT count(*) FROM exam.answers").query(Long.class).single()).isEqualTo(1);assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE domain='EXAM'").query(Long.class).single()).isEqualTo(2);assertThat(db.sql("SELECT count(*) FROM leaderboard.awards WHERE kind='EXAM'").query(Long.class).single()).isEqualTo(1);
            var summary=java.util.stream.StreamSupport.stream(engine.catalog(user).path("items").spliterator(),false).filter(x->x.path("slug").asText().equals("pg-exam")).findFirst().orElseThrow();assertThat(summary.path("attemptCount").asInt()).isEqualTo(1);assertThat(summary.path("latestAttempt").path("id").asText()).isEqualTo(attemptId);assertThat(summary.path("latestAttempt").path("status").asText()).isEqualTo("SUBMITTED");assertThat(summary.path("latestAttempt").path("contentChanged").asBoolean()).isTrue();assertThat(summary.toString()).doesNotContain("correctKey","explanationVi","transcript");
            assertThat(engine.review(user,attemptId,true).path("review").isEmpty()).isTrue();assertThat(engine.history(user).path("items").size()).isEqualTo(1);assertThat(engine.catalog(user).path("items").size()).isEqualTo(3);assertThat(context.getBean(com.tomtoeic.analytics.LearningEventService.class).failureCount()).isZero();
        }
    }

    @Test void writingJsonbAutosaveAndConcurrentSubmissionCreateOneGradedJob() throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);String user=id();db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'Writing test','test-only')").param("id",user).param("email",user.toLowerCase(Locale.ROOT)+"@example.com").update();
        try(var context=new org.springframework.context.annotation.AnnotationConfigApplicationContext()) {
            var txManager=new DataSourceTransactionManager(ds);
            var clock=Clock.fixed(Instant.parse("2026-12-09T17:00:01Z"),ZoneOffset.UTC);
            var mapper=new com.fasterxml.jackson.databind.ObjectMapper().findAndRegisterModules();
            context.register(TransactionConfiguration.class);context.registerBean(DataSource.class,()->ds);context.registerBean(JdbcClient.class,()->db);
            context.registerBean("transactionManager",org.springframework.transaction.PlatformTransactionManager.class,()->txManager);
            context.registerBean(TransactionTemplate.class,()->new TransactionTemplate(txManager));
            context.registerBean("learningClock",Clock.class,()->clock);context.registerBean("leaderboardClock",Clock.class,()->clock);
            context.registerBean(com.fasterxml.jackson.databind.ObjectMapper.class,()->mapper);context.registerBean(DatabaseDialect.class);
            context.registerBean(com.tomtoeic.analytics.LearningEventWriter.class);context.registerBean(com.tomtoeic.analytics.LearningEventService.class);
            context.registerBean(LearningRewards.class);context.registerBean(VocabularyReviewQueue.class);
            context.registerBean(com.tomtoeic.billing.BillingProperties.class,()->new com.tomtoeic.billing.BillingProperties(null,null,null,null,null,true,null,null,30,5));
            context.registerBean(com.tomtoeic.billing.EntitlementService.class);context.registerBean(com.tomtoeic.grammar.GrammarAiBudget.class);
            context.registerBean(com.tomtoeic.writing.WritingAiGrader.class,()->new com.tomtoeic.writing.WritingAiGrader(mapper,false,"openai","","",""));
            context.registerBean(com.tomtoeic.assessment.AssessmentJson.class);context.registerBean(com.tomtoeic.writing.WritingPromptStore.class);context.registerBean(com.tomtoeic.writing.WritingService.class);context.refresh();
            var json=context.getBean(com.fasterxml.jackson.databind.ObjectMapper.class);var store=context.getBean(com.tomtoeic.writing.WritingPromptStore.class);var engine=context.getBean(com.tomtoeic.writing.WritingService.class);
            var prompt=json.createObjectNode().put("slug","isolated-writing").put("title","Synthetic fixture").put("taskType","OPINION").put("instructions","Synthetic test instructions").put("minWords",50).put("maxWords",150).put("timeLimitSeconds",60).put("published",true).put("sourceUrl","https://example.com/source").put("rightsNote","Synthetic isolated test only");prompt.putArray("rubric").addObject().put("key","meaning").put("label","Meaning").put("weight",100).put("description","Fixture rubric");var created=store.create(prompt);assertThat(store.imports(prompt).path("outcome").asText()).isEqualTo("unchanged");
            var a=engine.start(user,"isolated-writing",json.createObjectNode().put("requestId",UUID.randomUUID().toString()));String attempt=a.path("id").asText();var save=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",0).put("text","A private draft.");assertThat(engine.save(user,attempt,save).path("revision").asLong()).isEqualTo(1);assertThat(engine.save(user,attempt,save).path("revision").asLong()).isEqualTo(1);
            prompt.put("expectedVersion",0).put("instructions","Changed");store.update(created.path("id").asText(),prompt);assertThat(engine.get(user,attempt).path("prompt").path("instructions").asText()).isEqualTo("Synthetic test instructions");
            var submit=json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",1).put("text","In my opinion, remote work improves employee productivity because workers save commuting time and can focus deeply on important project deliverables every morning.").put("locale","en");Set<String> jobs=new HashSet<>();
            try(var pool=Executors.newFixedThreadPool(4)) {List<Future<com.fasterxml.jackson.databind.node.ObjectNode>> results=new ArrayList<>();for(int i=0;i<4;i++) results.add(pool.submit(()->engine.submit(user,attempt,submit)));for(var result:results) {var receipt=result.get(10,TimeUnit.SECONDS);jobs.add(receipt.path("job").path("id").asText());assertThat(receipt.path("job").path("status").asText()).isEqualTo("COMPLETED");assertThat(receipt.path("job").path("result").isObject()).isTrue();}}
            assertThat(jobs).hasSize(1);assertThat(db.sql("SELECT count(*) FROM writing.jobs").query(Long.class).single()).isEqualTo(1);assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE domain='WRITING'").query(Long.class).single()).isEqualTo(1);assertThat(engine.history(user).path("items").size()).isEqualTo(1);
        }
    }

    @Test void vocabularyA2ImportIsScopedIdempotentAndPagedWithMedia(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));var json=new com.fasterxml.jackson.databind.ObjectMapper();var catalogParser=new VocabularyCatalogParser();var bookParser=new VocabularyBookParser(catalogParser);
        var catalog=json.createArrayNode();Map<String,java.nio.file.Path> files=new HashMap<>();
        for(String level:List.of("A1","A2")) {
            String slug="toeic-"+level.toLowerCase(Locale.ROOT);var root=json.createArrayNode();var header=json.createObjectNode().put("id",slug).put("type","vocab_book");var a=header.putObject("attributes").put("slug",slug).put("title",level).put("level",level).put("position",0).put("premium",false).put("units_count",1).put("items_count",2).put("free_unit_slug","people");a.putArray("units").addObject().put("id",17).put("slug","people").put("title","People").put("position",1).put("items_count",2);
            var envelope=root.addObject().put("success",true).put("code",200);envelope.putObject("data").putObject("resource").set("data",header);
            var catalogEnvelope=catalog.addObject().put("success",true).put("code",200);catalogEnvelope.putObject("data").putObject("resource").putArray("data").add(header.deepCopy());
            var unit=json.createObjectNode().put("id","17").put("type","vocab_book_unit");var attributes=unit.putObject("attributes").put("id",17).put("slug","people").put("title","People").put("position",1).put("items_count",2);attributes.putObject("book").put("slug",slug).put("level",level);var items=attributes.putArray("items");
            for(String term:List.of("stress","partner")) {var word=items.addObject().put("word",term).put("pos","n.").put("meaning",level+" meaning").put("reading","/test/").put("example","Test example.").put("example_meaning","Test translation.").put("image","https://example.com/image.webp");word.putArray("extra_meanings").addObject().put("pos","v.").put("meaning","Extra");for(String field:List.of("audio","audio_female","audio_example","audio_example_female")) word.put(field,"https://example.com/"+field+".mp3");for(String field:List.of("audio_waveform","audio_waveform_female","audio_example_waveform","audio_example_waveform_female")) word.putArray(field).add(0).add(.5).add(1);}
            root.addObject().put("success",true).put("code",200).putObject("data").putObject("resource").set("data",unit);var file=folder.resolve(slug+".json");json.writeValue(file.toFile(),root);files.put(slug,file);
        }
        var catalogFile=folder.resolve("catalog.json");json.writeValue(catalogFile.toFile(),catalog);var catalogs=new VocabularyCatalogImporter(db,json,catalogParser);tx.execute(status->{try{return catalogs.importFile(catalogFile,"isolated-a2-test");}catch(Exception e){throw new RuntimeException(e);}});
        var importer=new VocabularyBookImporter(db,json,bookParser);for(String slug:List.of("toeic-a1","toeic-a2")) tx.execute(status->{try{return importer.importFile(files.get(slug));}catch(Exception e){throw new RuntimeException(e);}});
        var queries=new VocabularyQueryService(db);assertThat(queries.book("toeic-a2").wordCount()).isEqualTo(2);var first=queries.words("toeic-a2","people",0,1,"");assertThat(first.total()).isEqualTo(2);assertThat(first.items()).hasSize(1);var word=first.items().getFirst();assertThat(word.audio()).hasSize(4);assertThat(word.additionalMeanings()).hasSize(1);assertThat(word.ipa()).isEqualTo("/test/");assertThat(word.meaning()).isEqualTo("A2 meaning");assertThat(queries.words("toeic-a2","people",1,1,"").items().getFirst().term()).isEqualTo("partner");assertThat(queries.words("toeic-a2","people",0,200,"partner").total()).isEqualTo(1);
        String a1=queries.words("toeic-a1","people",0,200,"").items().getFirst().id(),a2=word.id();assertThat(a2).isNotEqualTo(a1);
        try(var pool=Executors.newFixedThreadPool(2)) {List<Future<?>> imports=new ArrayList<>();for(int i=0;i<2;i++) imports.add(pool.submit(()->tx.execute(status->{try{return importer.importFile(files.get("toeic-a2"));}catch(Exception e){throw new RuntimeException(e);}})));for(var result:imports) result.get(20,TimeUnit.SECONDS);}
        assertThat(queries.words("toeic-a2","people",0,200,"").items().getFirst().id()).isEqualTo(a2);assertThat(queries.words("toeic-a1","people",0,200,"").items().getFirst().id()).isEqualTo(a1);assertThat(queries.words("toeic-a1","people",0,200,"").items().getFirst().meaning()).isEqualTo("A1 meaning");assertThat(db.sql("SELECT count(*) FROM vocabulary.words").query(Long.class).single()).isEqualTo(4);assertThat(db.sql("SELECT count(*) FROM vocabulary.word_audio").query(Long.class).single()).isEqualTo(16);
    }

    @Test void grammarStandaloneImportKeepsA1A2SeparateExamplesExercisesAndIds(@org.junit.jupiter.api.io.TempDir java.nio.file.Path folder) throws Exception {
        var ds=database();flyway(ds,null).migrate();var db=JdbcClient.create(ds);var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));var json=new com.fasterxml.jackson.databind.ObjectMapper();var parser=new com.tomtoeic.grammar.GrammarFolderParser(json);var importer=new com.tomtoeic.grammar.GrammarFolderImporter(db,parser);
        var catalog=json.createArrayNode();var metas=catalog.addObject().put("success",true).put("code",200).putObject("data").putArray("resources");Map<String,java.nio.file.Path> files=new HashMap<>();
        for(String level:List.of("A1","A2")) {
            String slug=level.toLowerCase(Locale.ROOT);metas.addObject().put("slug",slug).put("title","Ngữ pháp "+level).put("level",level).put("position",level.equals("A1")?1:2).put("premium",false).put("lessonCount",1);
            var input=json.createArrayNode();var lesson=json.createObjectNode().put("slug",slug+"-fixture").put("position",1).put("titleVi","Test-only "+level).put("titleEn","Test-only").put("topicVi","Fixture").put("available",true).put("patternCount",1);
            var pattern=json.createObjectNode().put("id",7).put("slug","fixture-pattern").put("position",1).put("structure","S + test").put("shortMeaning","Fixture").put("definition",level+" definition");var example=json.createObjectNode().put("id",11).put("position",1).put("examEn",level+" example.").put("examVi","Test translation").put("audioUrl","https://example.com/a.mp3").put("audioUrlFemale","https://example.com/f.mp3");pattern.set("firstExample",example);lesson.putArray("patterns").add(pattern.deepCopy());input.addObject().put("success",true).put("code",200).putObject("data").set("resource",lesson);
            var detail=pattern.deepCopy().put("scope","Test scope").put("note","Test note");detail.putArray("examples").add(example).add(example.deepCopy().put("id",12).put("position",2).put("examEn","Second example."));var exercises=detail.putObject("exercises");for(String group:List.of("enToVi","viToEn")) {var items=exercises.putArray(group);for(int i=1;i<=2;i++)items.addObject().put("id",(group.equals("enToVi")?100:200)+i).put("position",i).put("direction",group.equals("enToVi")?"en_to_vi":"vi_to_en").put("exeEn","Test sentence "+i).put("exeVi","Bản dịch "+i).put("hint","Test hint");}input.addObject().put("success",true).put("code",200).putObject("data").set("resource",detail);
            var file=folder.resolve(level+".json");json.writeValue(file.toFile(),input);files.put(slug,file);
        }
        var catalogFile=folder.resolve("catalog.json");json.writeValue(catalogFile.toFile(),catalog);
        for(String slug:List.of("a1","a2")){var content=parser.readBookFile(files.get(slug),catalogFile,slug);tx.execute(status->importer.importContent(content));}
        var q=new com.tomtoeic.grammar.GrammarQueryService(db);assertThat(q.book("a2").patternCount()).isEqualTo(1);assertThat(q.examples("a2","a2-fixture","fixture-pattern")).hasSize(2);assertThat(q.exercises("a2","a2-fixture","fixture-pattern",0,1,"en_to_vi").total()).isEqualTo(2);assertThat(q.exercises("a2","a2-fixture","fixture-pattern",0,200,null).total()).isEqualTo(4);
        String a1=q.pattern("a1","a1-fixture","fixture-pattern").id(),a2=q.pattern("a2","a2-fixture","fixture-pattern").id();var examples=q.examples("a2","a2-fixture","fixture-pattern");var exercises=q.exercises("a2","a2-fixture","fixture-pattern",0,200,null).items();assertThat(a1).isNotEqualTo(a2);assertThat(examples.getFirst().audioUrlFemale()).isEqualTo("https://example.com/f.mp3");assertThat(q.pattern("a2","a2-fixture","fixture-pattern").firstExample().id()).isEqualTo(examples.getFirst().id());
        var content=parser.readBookFile(files.get("a2"),catalogFile,"a2");try(var pool=Executors.newFixedThreadPool(2)){List<Future<?>> results=new ArrayList<>();for(int i=0;i<2;i++)results.add(pool.submit(()->tx.execute(status->importer.importContent(content))));for(var r:results)r.get(20,TimeUnit.SECONDS);}
        assertThat(q.pattern("a2","a2-fixture","fixture-pattern").id()).isEqualTo(a2);assertThat(q.examples("a2","a2-fixture","fixture-pattern")).isEqualTo(examples);assertThat(q.exercises("a2","a2-fixture","fixture-pattern",0,200,null).items()).isEqualTo(exercises);assertThat(q.pattern("a1","a1-fixture","fixture-pattern").id()).isEqualTo(a1);assertThat(q.pattern("a1","a1-fixture","fixture-pattern").definition()).isEqualTo("A1 definition");
        assertThatThrownBy(()->q.pattern("a1","a2-fixture","fixture-pattern")).isInstanceOf(org.springframework.web.server.ResponseStatusException.class);
        assertThat(db.sql("SELECT count(*) FROM grammar.exercises").query(Long.class).single()).isEqualTo(8);
    }

}
