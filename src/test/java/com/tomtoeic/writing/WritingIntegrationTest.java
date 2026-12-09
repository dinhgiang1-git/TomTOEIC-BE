package com.tomtoeic.writing;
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
import org.springframework.test.web.servlet.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.when;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class WritingIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;@Autowired WritingPromptStore store;
    @MockitoBean(name="learningClock") Clock clock;
    String user,other,admin;Instant now=Instant.parse("2026-12-09T17:00:01Z");
    @BeforeEach void seed() {when(clock.instant()).thenAnswer(i->now);user=account("USER");other=account("USER");admin=account("ADMIN");}
    String account(String role) {String id=AssessmentJson.id();db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Writing test',:role)").param("id",id).param("email",id+"@example.com").param("role",role).update();return id;}
    @AfterEach void cleanup() {for(String u:List.of(user,other,admin)) {db.sql("DELETE FROM writing.jobs WHERE user_id=:u").param("u",u).update();db.sql("DELETE FROM writing.attempts WHERE user_id=:u").param("u",u).update();db.sql("DELETE FROM auth.users WHERE id=:u").param("u",u).update();}db.sql("DELETE FROM writing.prompts WHERE slug LIKE 'writing-qa-%'").update();}
    JsonNode body(MvcResult r) throws Exception {return json.readTree(r.getResponse().getContentAsString());}
    ResultActions send(String method,String path,String as,JsonNode in) throws Exception {var req=switch(method) {case "POST"->post(path);case "PUT"->put(path);case "DELETE"->delete(path);default->get(path);};if(as!=null) req.with(jwt().jwt(j->j.subject(as)));if(in!=null) req.contentType(MediaType.APPLICATION_JSON).content(in.toString());return mvc.perform(req);}
    public static ObjectNode fixture(ObjectMapper json,String slug) {var n=json.createObjectNode().put("slug",slug).put("title","Synthetic writing fixture").put("taskType","EMAIL_REPLY").put("instructions","Reply to this synthetic prompt.").put("minWords",50).put("maxWords",150).put("timeLimitSeconds",60).put("published",true).put("sourceUrl","https://example.com/test-source").put("rightsNote","Synthetic isolated fixture only");n.putArray("rubric").addObject().put("key","meaning").put("label","Meaning").put("weight",100).put("description","Answer the prompt.");return n;}
    ObjectNode input(long rev,String text) {return json.createObjectNode().put("requestId",UUID.randomUUID().toString()).put("expectedRevision",rev).put("text",text).put("locale","vi");}
    JsonNode start(String slug) throws Exception {return body(send("POST","/api/writing/"+slug+"/attempts",user,input(0,"")).andExpect(status().isOk()).andReturn());}
    @Test void catalogEmptyGuestAdminAndCmsValidationAreHonest() throws Exception {
        send("GET","/api/writing",null,null).andExpect(status().isUnauthorized());send("GET","/api/writing",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty()).andExpect(jsonPath("$.gradingAvailable").value(false));send("GET","/api/admin/writing/prompts",user,null).andExpect(status().isForbidden());
        var draft=fixture(json,"writing-qa-cms");((ObjectNode)draft.path("rubric").get(0)).put("weight",99);send("POST","/api/admin/writing/prompts/import",admin,draft).andExpect(status().isBadRequest());assertThat(db.sql("SELECT count(*) FROM writing.prompts").query(Long.class).single()).isZero();((ObjectNode)draft.path("rubric").get(0)).put("weight",100);
        var created=body(send("POST","/api/admin/writing/prompts/import",admin,draft).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("inserted")).andReturn());String id=created.path("prompt").path("id").asText();send("POST","/api/admin/writing/prompts/import",admin,draft).andExpect(status().isOk()).andExpect(jsonPath("$.outcome").value("unchanged"));
        draft.put("title","Changed").put("expectedVersion",0);send("PUT","/api/admin/writing/prompts/"+id,admin,draft).andExpect(status().isOk()).andExpect(jsonPath("$.version").value(1));send("PUT","/api/admin/writing/prompts/"+id,admin,draft).andExpect(status().isConflict());draft.put("taskType","PHOTO_SENTENCE").put("expectedVersion",1);send("PUT","/api/admin/writing/prompts/"+id,admin,draft).andExpect(status().isBadRequest());
    }
    @Test void autosaveSnapshotSubmissionAndPrivateBlockedJobAreIdempotent() throws Exception {
        var prompt=store.create(fixture(json,"writing-qa-submit"));var start=input(0,"");var a=body(send("POST","/api/writing/writing-qa-submit/attempts",user,start).andExpect(status().isOk()).andReturn());String id=a.path("id").asText(),path="/api/writing/attempts/"+id;
        send("POST","/api/writing/writing-qa-submit/attempts",user,start).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(id));send("POST","/api/writing/writing-qa-submit/attempts",user,input(0,"")).andExpect(status().isConflict());send("GET",path,other,null).andExpect(status().isNotFound());
        var save=input(0,"My private draft.");send("PUT",path,user,save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));send("PUT",path,user,save).andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));send("PUT",path,user,input(0,"Stale")).andExpect(status().isConflict());send("PUT",path,user,save.deepCopy().put("text","Changed same UUID")).andExpect(status().isConflict());
        var edit=fixture(json,"writing-qa-submit").put("instructions","Changed prompt").put("expectedVersion",0);store.update(prompt.path("id").asText(),edit);store.archive(prompt.path("id").asText());send("GET",path,user,null).andExpect(status().isOk()).andExpect(jsonPath("$.prompt.instructions").value("Reply to this synthetic prompt."));
        var submit=input(1,"My final answer.");var receipt=body(send("POST",path+"/submit",user,submit).andExpect(status().isAccepted()).andExpect(jsonPath("$.job.status").value("WAITING_PROVIDER")).andExpect(jsonPath("$.job.result").isEmpty()).andReturn());assertThat(body(send("POST",path+"/submit",user,submit).andExpect(status().isAccepted()).andReturn())).isEqualTo(receipt);send("POST",path+"/submit",user,input(1,"Changed")).andExpect(status().isConflict());
        String job=receipt.path("job").path("id").asText();send("GET","/api/writing/jobs/"+job,other,null).andExpect(status().isNotFound());send("GET","/api/writing/jobs/"+job,user,null).andExpect(status().isOk()).andExpect(jsonPath("$.reason").value("PROVIDER_NOT_CONFIGURED"));assertThat(db.sql("SELECT count(*) FROM writing.jobs").query(Long.class).single()).isEqualTo(1);send("GET","/api/writing/history",other,null).andExpect(status().isOk()).andExpect(jsonPath("$.items").isEmpty());send("GET","/api/writing/history",user,null).andExpect(status().isOk()).andExpect(jsonPath("$.items[0].text").value("My final answer."));
        assertThat(db.sql("SELECT count(*) FROM analytics.learning_events WHERE user_id=:u").param("u",user).query(Long.class).single()).isZero();
    }
    @Test void expirationOnlySubmitsPreviouslySavedDraftAndRejectsLateReplacement() throws Exception {
        store.create(fixture(json,"writing-qa-expiry"));var a=start("writing-qa-expiry");String path="/api/writing/attempts/"+a.path("id").asText();send("PUT",path,user,input(0,"Saved before deadline.")).andExpect(status().isOk());now=now.plusSeconds(60);send("PUT",path,user,input(1,"Late edit")).andExpect(status().isConflict());send("GET",path,user,null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("EXPIRED"));send("POST",path+"/submit",user,input(1,"Late new text")).andExpect(status().isAccepted()).andExpect(jsonPath("$.text").value("Saved before deadline."));
    }
    @Test void blankExpiredDraftAndBadInputNeverCreateAJob() throws Exception {
        store.create(fixture(json,"writing-qa-blank"));var a=start("writing-qa-blank");String path="/api/writing/attempts/"+a.path("id").asText();send("POST",path+"/submit",user,input(0,"   ")).andExpect(status().isBadRequest());send("PUT",path,user,input(0,"x".repeat(10001))).andExpect(status().isBadRequest());send("POST",path+"/submit",user,input(0,"text").put("locale","xx")).andExpect(status().isBadRequest());now=now.plusSeconds(60);send("POST",path+"/submit",user,input(0,"Only late text")).andExpect(status().isBadRequest());assertThat(db.sql("SELECT count(*) FROM writing.jobs").query(Long.class).single()).isZero();
    }
}
