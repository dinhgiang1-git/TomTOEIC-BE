package com.tomtoeic.grammar;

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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"app.grammar.import-folder=false","spring.datasource.url=jdbc:h2:mem:grammarstudio;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1"}) @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql({"/grammar-api-test.sql","/grammar-mcq-test.sql","/grammar-studio-test.sql","/mixed-test.sql"}) @Transactional
class GrammarStudioIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;@Autowired GrammarStudioSources sources;@Autowired GrammarStudioStore store;
    String book,lesson,pattern,example,exercise;
    static String id(){return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed(){book=id();lesson=id();pattern=id();example=id();exercise=id();
        db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:slug,'Test','A1',0,false,1)").param("id",book).param("slug",book).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,available,position,source_pattern_count) VALUES(:id,:book,'lesson','Lesson',true,0,1)").param("id",lesson).param("book",book).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,structure,short_meaning,definition,details_loaded,first_example_id) VALUES(:id,:lesson,'pattern',0,'S + be','Meaning','Use be.',true,:example)").param("id",pattern).param("lesson",lesson).param("example",example).update();
        db.sql("INSERT INTO grammar.examples(id,pattern_id,position,example_en,example_vi) VALUES(:id,:pattern,0,'I am here.','Tôi ở đây.')").param("id",example).param("pattern",pattern).update();
        for(int n=0;n<2;n++)db.sql("INSERT INTO grammar.exercises(id,pattern_id,direction,position,sentence_en,sentence_vi) VALUES(:id,:pattern,'vi_to_en',:position,'I am here.','Tôi ở đây.')").param("id",n==0?exercise:id()).param("pattern",pattern).param("position",n).update();
    }
    JsonNode body(MvcResult r)throws Exception{return json.readTree(r.getResponse().getContentAsString());}
    JsonNode getJson(String path)throws Exception{return body(mvc.perform(get(path)).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store")).andReturn());}
    MvcResult postJson(String path,Object body,int status)throws Exception{return mvc.perform(post(path).header("Origin","http://localhost:3000").contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(body))).andExpect(status().is(status)).andReturn();}
    ObjectNode blueprint(){var b=json.createObjectNode();b.putArray("formulaTokens").addObject().put("text","S + be").put("role","aux");b.put("anchorExampleId",example);b.putArray("anchorSpans").addObject().put("start",2).put("end",4).put("role","aux");b.putArray("bulletRules").add("I đi với am.").add("Chia be theo chủ ngữ.");b.putArray("mistakes").addObject().put("wrong","I is here.").put("right","I am here.").put("reasonVi","I đi với am.");b.putObject("exampleHighlights").set(example,b.path("anchorSpans").deepCopy());return b;}
    ObjectNode errorDoc(){var d=json.createObjectNode().put("exampleId",example).put("errorTokenStart",1).put("errorTokenEnd",2).put("correctIndex",0).put("trap","SV_AGREEMENT").put("explanationVi","I đi với am.");d.putArray("tokens").add("I").add("is").add("here.");d.putArray("correctionOptions").add("am").add("are").add("be");return d;}
    GrammarStudioStore.Save input(JsonNode d){return new GrammarStudioStore.Save(null,0,d,true,true,"manual",2,null);}
    String admin()throws Exception{String email=UUID.randomUUID()+"@example.com";var r=postJson("/api/auth/register",Map.of("email",email,"password","password-123","displayName","Studio test"),201);db.sql("UPDATE auth.users SET role='ADMIN' WHERE email=:email").param("email",email).update();return "Bearer "+body(r).path("accessToken").asText();}
    String mcq(boolean exerciseSource){String q=id();var d=json.createObjectNode().put("patternId",pattern).put("blankStart",2).put("blankEnd",4).put("correctIndex",0).put("trap","SV_AGREEMENT");if(exerciseSource)d.put("exerciseId",exercise);else d.put("exampleId",example);d.putArray("options").add("am").add("is").add("are").add("be");d.putArray("explanations").add("I đi với am.").add("is đi với he.").add("are đi với you.").add("be chưa chia.");db.sql("INSERT INTO grammar.mcq_questions(id,pattern_id,example_id,exercise_id,source_sentence,document,published) VALUES(:id,:pattern,:example,:exercise,'I am here.',:doc,true)").param("id",q).param("pattern",pattern).param("example",exerciseSource?null:example,java.sql.Types.VARCHAR).param("exercise",exerciseSource?exercise:null,java.sql.Types.VARCHAR).param("doc",d.toString()).update();return q;}
    @Test void blueprintAdminPublicationCasAndStaleness()throws Exception{
        assertThat(getJson("/api/grammar/patterns/"+pattern+"/studio").path("availability").asText()).isEqualTo("absent");
        String path="/api/admin/grammar/studio/patterns/"+pattern+"/blueprint";postJson(path,input(blueprint()),401);String bearer=admin();var save=mvc.perform(post(path).header("Authorization",bearer).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input(blueprint())))).andExpect(status().isOk()).andReturn();assertThat(body(save).path("revision").asLong()).isZero();
        assertThat(getJson("/api/grammar/patterns/"+pattern+"/studio").path("availability").asText()).isEqualTo("ready");
        var changed=blueprint();changed.putArray("bulletRules").add("Changed rule.").add("Second rule.");store.saveBlueprint(pattern,input(changed));
        assertThatThrownBy(()->store.saveBlueprint(pattern,input(blueprint()))).isInstanceOf(org.springframework.web.server.ResponseStatusException.class).hasMessageContaining("409");
        db.sql("UPDATE grammar.examples SET example_en='I am elsewhere.' WHERE id=:id").param("id",example).update();var stale=getJson("/api/grammar/patterns/"+pattern+"/studio");assertThat(stale.path("availability").asText()).isEqualTo("stale");assertThat(stale.hasNonNull("blueprint")).isFalse();
    }
    @Test void rejectsUnsafeBlueprintAndUnreviewedPublish(){var invalid=blueprint();((ObjectNode)invalid.path("anchorSpans").get(0)).put("end",999);assertThatThrownBy(()->store.saveBlueprint(pattern,input(invalid))).hasMessageContaining("400");var noReview=new GrammarStudioStore.Save(null,0,blueprint(),true,false,"manual",2,null);assertThatThrownBy(()->store.saveBlueprint(pattern,noReview)).hasMessageContaining("verification");}
    @Test void clozeDoesNotExposeAnswerAndChecksSourceAndRevision()throws Exception{String q=mcq(true);var list=getJson("/api/grammar/patterns/"+pattern+"/cloze");assertThat(list.toString()).doesNotContain("correctIndex","options","explanation","sourceSentence");assertThat(body(postJson("/api/grammar/mcq/"+q+"/check-cloze",Map.of("revision",0,"answer"," AM "),200)).path("correct").asBoolean()).isTrue();postJson("/api/grammar/mcq/"+q+"/check-cloze",Map.of("revision",9,"answer","am"),409);db.sql("UPDATE grammar.exercises SET sentence_en='I was here.' WHERE id=:id").param("id",exercise).update();postJson("/api/grammar/mcq/"+q+"/check-cloze",Map.of("revision",0,"answer","am"),409);}
    @Test void errorSpotHidesRepairAndRequiresBothLocationAndCorrection()throws Exception{var saved=store.saveError(pattern,input(errorDoc()));String base="/api/grammar/error-spots/"+saved.id()+"/check";var list=getJson("/api/grammar/patterns/"+pattern+"/error-spots");assertThat(list.toString()).doesNotContain("errorTokenStart","correctIndex","correctedSentence","explanationVi");assertThat(body(postJson(base,Map.of("revision",0,"errorTokenStart",1,"errorTokenEnd",2,"selectedIndex",0),200)).path("correct").asBoolean()).isTrue();assertThat(body(postJson(base,Map.of("revision",0,"errorTokenStart",0,"errorTokenEnd",1,"selectedIndex",0),200)).path("correct").asBoolean()).isFalse();postJson(base,Map.of("revision",0,"errorTokenStart",1,"errorTokenEnd",99,"selectedIndex",0),400);postJson(base,Map.of("revision",1,"errorTokenStart",1,"errorTokenEnd",2,"selectedIndex",0),409);}
    @Test void bossRequiresFullVersionedCoverageAndRejectsDuplicateOrClientScores()throws Exception{var quiz=getJson("/api/grammar/lessons/"+lesson+"/boss-quiz");assertThat(quiz.path("available").asBoolean()).isTrue();assertThat(quiz.path("items").size()).isEqualTo(2);for(JsonNode item:quiz.path("items"))for(JsonNode tile:item.path("question").path("tokens"))assertThat(tile.path("id").asText()).matches("[0-9a-f]{24}");assertThat(quiz.toString()).doesNotContain("correctIndex","canonical");var answers=json.createArrayNode();for(JsonNode item:quiz.path("items"))answers.addObject().put("id",item.path("id").asText()).put("answer","I am here.");String url="/api/grammar/lessons/"+lesson+"/boss-quiz/check";var request=json.createObjectNode().put("version",quiz.path("version").asText());request.set("answers",answers);var result=body(postJson(url,request,200));assertThat(result.path("passed").asBoolean()).isTrue();assertThat(result.path("byPattern").get(0).path("correct").asInt()).isEqualTo(2);((ObjectNode)answers.get(0)).put("correct",true);postJson(url,request,400);((ObjectNode)answers.get(0)).remove("correct");((ObjectNode)answers.get(1)).put("id",answers.get(0).path("id").asText());postJson(url,request,400);}
    @Test void bossShortageCannotAwardCrown()throws Exception{db.sql("DELETE FROM grammar.exercises WHERE pattern_id=:id").param("id",pattern).update();var quiz=getJson("/api/grammar/lessons/"+lesson+"/boss-quiz");assertThat(quiz.path("available").asBoolean()).isFalse();assertThat(quiz.path("items")).isEmpty();postJson("/api/grammar/lessons/"+lesson+"/boss-quiz/check",Map.of("version",quiz.path("version").asText(),"answers",List.of()),409);}
    @Test void contractionsAreClosedAndDoNotInventPositiveParaphrases(){assertThat(GrammarStudioValidator.answer("DON’T")).isEqualTo("do not");assertThat(GrammarStudioValidator.answer("cannot")).isEqualTo("can not");assertThat(GrammarStudioValidator.answer("it's")).isNotEqualTo(GrammarStudioValidator.answer("it has"));}
    @Test void staleBossManifestDoesNotFallBackToAnUnreviewedRound()throws Exception{
        db.sql("INSERT INTO grammar.lesson_boss_blueprints(lesson_id,document,source_sha256) VALUES(:id,'{\"items\":[]}',:sha)").param("id",lesson).param("sha","0".repeat(64)).update();
        var quiz=getJson("/api/grammar/lessons/"+lesson+"/boss-quiz");assertThat(quiz.path("available").asBoolean()).isFalse();assertThat(quiz.path("coverage").path("coveredPatternCount").asInt()).isZero();
    }


    JsonNode signed(String path,String token,JsonNode data,int status)throws Exception{
        var r=data==null?get(path):post(path).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(data));
        return body(mvc.perform(r.header("Authorization",token)).andExpect(status().is(status)).andReturn());
    }
    ObjectNode submission(JsonNode q,String answer){
        var d=json.createObjectNode().put("reviewSessionId",q.path("reviewSessionId").asText()).put("version",q.path("version").asText()).put("requestId",UUID.randomUUID().toString()).put("durationMs",4500);
        var list=d.putArray("answers");
        for(var i:q.path("items"))list.addObject().put("id",i.path("id").asText()).put("answer",answer);
        return d;
    }
    @Test void mixedAccounts()throws Exception{
        String a=admin(),b=admin(),url="/api/grammar/lessons/"+lesson+"/boss-quiz",status="/api/grammar/me/boss-status?book="+book;
        mvc.perform(get(status)).andExpect(status().isUnauthorized());
        var q=getJson(url+"?attemptSeed=abc");
        assertThat(q.path("items").get(0).at("/question/tokens").size()).isGreaterThan(3);
        var d=submission(q,"Wrong");
        var wrong=signed(url+"/check",a,d,200);
        assertThat(wrong.at("/items/0/referenceSentence").asText()).isEqualTo("I am here.");
        assertThat(wrong.at("/items/0/explanationVi").asText()).isNotBlank();
        assertThat(signed(status,a,null,200).path("weakPatternCount").asInt()).isOne();
        assertThat(signed(status,b,null,200).path("lessons").size()).isZero();
        String u="/api/grammar/books/"+book+"/review-quiz";
        var in=json.createObjectNode().put("mode","weak").put("count",10);

        var w=signed(u,a,in,200);
        assertThat(w.path("available").asBoolean()).isTrue();
        assertThat(signed(u,b,in,200).path("available").asBoolean()).isFalse();

        assertThat(signed(u+"/check",a,submission(w,"I am here."),200).path("crownAwarded").asBoolean()).isFalse();
        d=submission(q,"I am here.");
        assertThat(signed(url+"/check",a,d,200).path("pointsAwarded").asInt()).isOne();
        assertThat(signed(url+"/check",a,d,200).path("pointsAwarded").asInt()).isZero();
        assertThat(signed(url+"/check",a,d.put("requestId",UUID.randomUUID().toString()),200).path("pointsAwarded").asInt()).isZero();
        signed(u+"/check",b,submission(w,"I am here."),409);postJson(u,in,401);signed(url+"/check",a,d.put("durationMs",1),409);
        assertThat(db.sql("SELECT count(*) FROM grammar.boss_attempts").query(Integer.class).single()).isEqualTo(4);
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE skill_tag='boss_sentence_order'").query(Integer.class).single()).isEqualTo(9);
        assertThat(signed(status,a,null,200).at("/lessons/"+lesson+"/bestPercent").asInt()).isEqualTo(100);
        assertThat(signed(status,a,null,200).path("weakPatternCount").asInt()).isZero();
    }
    @Test void mixedKinds()throws Exception{
        mcq(true);store.saveError(pattern,input(errorDoc()));
        String url="/api/grammar/lessons/"+lesson+"/boss-quiz";
        Set<String> kinds=new HashSet<>();
        for(int n=0;n<30&&kinds.size()<3;n++){
            var q=getJson(url+"?attemptSeed=case"+n);
            assertThat(q.toString()).doesNotContain("correctIndex","explanationVi","errorTokenStart","referenceSentence","canonical");
            var d=submission(q,"am");
            for(var i:q.path("items")){
                String k=i.path("kind").asText();kinds.add(k);
                var a=(ObjectNode)d.path("answers").get(0);
                for(var v:d.path("answers"))if(v.path("id").equals(i.path("id")))a=(ObjectNode)v;
                if(!k.equals("cloze"))a.put("selectedIndex",0);
                if(k.equals("error_spot"))a.put("errorTokenStart",1).put("errorTokenEnd",2);
            }
            assertThat(body(postJson(url+"/check",d,200)).path("correct").asInt()).isEqualTo(2);
            postJson(url+"/check",d.put("version","stale"),409);
        }
        assertThat(kinds).containsExactlyInAnyOrder("cloze","mcq","error_spot");
        var trap=body(postJson("/api/grammar/books/"+book+"/review-quiz",Map.of("mode","trap","trap","SV_AGREEMENT","count",10),200));
        assertThat(trap.path("items").size()).isEqualTo(2);
        var drill=body(postJson("/api/grammar/lessons/"+lesson+"/weak-drill",Map.of("patternIds",List.of(pattern)),200));
        assertThat(drill.path("mode").asText()).isEqualTo("drill");
        postJson("/api/grammar/lessons/"+lesson+"/weak-drill",Map.of("patternIds",List.of(id())),400);
    }


    @Test void quickAndExampleFallback()throws Exception{
        for(int n=0;n<9;n++){
            String pid=id();
            db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,structure,short_meaning,definition,details_loaded) VALUES(:p,:l,:p,:n,'S + be','Meaning','Rule',true)").param("p",pid).param("l",lesson).param("n",n+1).update();
            for(int j=0;j<2;j++)db.sql("INSERT INTO grammar.examples(id,pattern_id,position,example_en,example_vi) VALUES(:id,:p,:j,:en,'Chào bạn')").param("id",id()).param("p",pid).param("j",j).param("en",j==0?"We are here.":"I am here.").update();
        }
        String u="/api/grammar/lessons/"+lesson+"/boss-quiz";
        var q=getJson(u+"?mode=quick&attemptSeed=demo");
        assertThat(q.path("items").size()).isEqualTo(10);
        assertThat(getJson(u).path("items").size()).isEqualTo(20);
        var a=submission(q,"I am here.");
        for(int i=0;i<q.path("items").size();i++){
            var tokens=q.path("items").get(i).at("/question/tokens");
            for(var token:tokens)if("We".equals(token.path("text").asText()))
                ((ObjectNode)a.path("answers").get(i)).put("answer","We are here.");
        }
        var r=body(postJson(u+"/check",a,200));
        assertThat(r.path("passed").asBoolean()).isTrue();
        assertThat(r.path("crownAwarded").asBoolean()).isFalse();
        postJson(u+"/check",a.put("reviewSessionId",q.path("reviewSessionId").asText()+"a"),409);
        var bookQuiz=body(postJson("/api/grammar/books/"+book+"/review-quiz",Map.of("mode","mixed","count",15),200));
        assertThat(bookQuiz.path("items").size()).isEqualTo(15);
    }

}
