package com.tomtoeic.support;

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
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class SupportApiIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;@Autowired JdbcClient db;
    String user,other,admin;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed() {user=account("USER");other=account("USER");admin=account("ADMIN");}
    String account(String role) {String id=id();db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Support test',:role)").param("id",id).param("email",id+"@example.com").param("role",role).update();return id;}
    ObjectNode input(String body) {return json.createObjectNode().put("body",body).put("requestId",UUID.randomUUID().toString());}
    JsonNode body(MvcResult result) throws Exception {return json.readTree(result.getResponse().getContentAsString());}
    JsonNode send(String as,ObjectNode input) throws Exception {return body(mvc.perform(post("/api/support/messages").with(jwt().jwt(j -> j.subject(as))).contentType(MediaType.APPLICATION_JSON).content(input.toString())).andExpect(status().isCreated()).andExpect(header().string("Cache-Control","no-store")).andReturn());}
    @Test void guestCannotReadSendOrOpenAdminInbox() throws Exception {
        mvc.perform(get("/api/support/messages")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/support/messages").contentType(MediaType.APPLICATION_JSON).content(input("Hi").toString())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/support/messages").param("userId",user)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/support/messages").param("userId",other).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isForbidden());
        mvc.perform(post("/api/admin/support/messages").param("userId",other).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input("Fake reply").toString())).andExpect(status().isForbidden());
    }
    @Test void senderAndOwnerComeFromServerAndConversationIsPrivate() throws Exception {
        JsonNode message=send(user,input("  Hello  ").put("sender","support").put("userId",other));
        assertThat(message.path("sender").asText()).isEqualTo("learner");assertThat(message.path("body").asText()).isEqualTo("Hello");
        assertThat(message.has("userId")).isFalse();assertThat(message.path("id").asText()).matches("[0-7][0-9A-HJKMNP-TV-Z]{25}");
        mvc.perform(get("/api/support/messages").with(jwt().jwt(j -> j.subject(other)))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get("/api/support/messages").param("before",message.path("id").asText()).with(jwt().jwt(j -> j.subject(other)))).andExpect(status().isNotFound());
    }
    @Test void adminCanReadAndReplyOnlyWhileDatabaseRoleIsAdmin() throws Exception {
        send(user,input("Need help"));
        mvc.perform(post("/api/admin/support/messages").param("userId",user).with(jwt().jwt(j -> j.subject(admin))).contentType(MediaType.APPLICATION_JSON).content(input("We can help").toString()))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.sender").value("support"));
        mvc.perform(get("/api/support/messages").with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2)).andExpect(jsonPath("$.items[1].sender").value("support"));
        mvc.perform(get("/api/admin/support/messages").param("userId",user).with(jwt().jwt(j -> j.subject(admin)))).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(2));
        db.sql("UPDATE auth.users SET role='USER' WHERE id=:id").param("id",admin).update();
        mvc.perform(get("/api/admin/support/messages").param("userId",user).with(jwt().jwt(j -> j.subject(admin)))).andExpect(status().isForbidden());
    }
    @Test void retrySamePayloadIsIdempotentAndDifferentPayloadConflicts() throws Exception {
        var in=input("Question");var first=send(user,in);assertThat(send(user,in).path("id")).isEqualTo(first.path("id"));
        mvc.perform(post("/api/support/messages").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.put("body","Changed").toString())).andExpect(status().isConflict());
        assertThat(db.sql("SELECT count(*) FROM support.messages WHERE user_id=:id").param("id",user).query(Long.class).single()).isEqualTo(1);
    }
    @Test void cursorPaginationKeepsChronologyWithoutDuplicatingMessages() throws Exception {
        List<String> ids=new ArrayList<>();for(int i=0;i<5;i++) ids.add(send(user,input("Message "+i)).path("id").asText());
        var page=body(mvc.perform(get("/api/support/messages").param("limit","2").with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andReturn());
        assertThat(page.path("items").get(0).path("id").asText()).isEqualTo(ids.get(3));assertThat(page.path("hasMore").asBoolean()).isTrue();
        var older=body(mvc.perform(get("/api/support/messages").param("limit","2").param("before",page.path("nextBefore").asText()).with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andReturn());
        assertThat(older.path("items").get(0).path("id").asText()).isEqualTo(ids.get(1));
        mvc.perform(get("/api/support/messages").param("before",older.path("nextBefore").asText()).with(jwt().jwt(j -> j.subject(user))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.hasMore").value(false));
        mvc.perform(get("/api/support/messages").param("limit","31").with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isBadRequest());
    }
    @Test void validatesTextAndImageTypeSizeAndDecoding() throws Exception {
        for(ObjectNode in:List.of(input(" "),input("x".repeat(2001)),input("ok").put("requestId","invalid"),input("ok").put("image","https://example.com/x.png"),input("ok").put("image","data:image/svg+xml;base64,PHN2Zz4="),input("ok").put("image","data:image/png;base64,%%%"),input("ok").put("image","data:image/png;base64,SGVsbG8="),input("ok").put("image","data:image/png;base64,"+Base64.getEncoder().encodeToString(new byte[1048577]))))
            mvc.perform(post("/api/support/messages").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(in.toString())).andExpect(status().isBadRequest());
        String png="data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+/l8sAAAAASUVORK5CYII=";
        var valid=send(user,input("").put("image",png));assertThat(valid.path("image").asText()).isEqualTo(png);
        mvc.perform(post("/api/support/messages").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(input("ok").put("image",png.replace("image/png","image/jpeg")).toString())).andExpect(status().isBadRequest());
    }
}
