package com.tomtoeic.auth;

import java.util.UUID;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties={"spring.datasource.url=jdbc:h2:mem:googlelogin;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1", "app.auth.google-client-id="})
@AutoConfigureMockMvc @ActiveProfiles("test")
class GoogleLoginIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    @MockitoBean GoogleIdentity google;
    private static final String ORIGIN="http://localhost:3000";

    @Test void verifiedGoogleIdentityReceivesOwnerRoleOnFirstSignIn() throws Exception {
        when(google.verify("verified-admin")).thenReturn(new GoogleIdentity.Identity(UUID.randomUUID().toString(),
            "tomtoeic.work@gmail.com", "TOEIC Tom"));
        var result = mvc.perform(post("/api/auth/google").header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"idToken\":\"verified-admin\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("OWNER")).andReturn();
        String token = json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
        String owner = "Bearer " + token;
        mvc.perform(get("/api/admin/overview").header("Authorization", owner)).andExpect(status().isOk())
            .andExpect(jsonPath("$.recent[0].role").value("OWNER"));
        mvc.perform(get("/api/auth/me").header("Authorization", owner)).andExpect(jsonPath("$.role").value("OWNER"));
        mvc.perform(get("/api/admin/overview?page=1").header("Authorization", owner))
            .andExpect(status().isOk()).andExpect(jsonPath("$.recent").isEmpty());
        String email = UUID.randomUUID()+"@example.com";
        var learner = mvc.perform(post("/api/auth/register").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new AuthModels.Register(email,"password-123","Staff")))).andReturn();
        var body = json.readTree(learner.getResponse().getContentAsString());
        String bearer = "Bearer " + body.get("accessToken").asText();
        String url = "/api/admin/accounts/" + body.at("/user/id").asText() + "/role";
        for (String[] step : new String[][]{{"USER","EDITOR"},{"EDITOR","SUPPORT"},{"SUPPORT","USER"}}) {
            mvc.perform(put(url).header("Authorization", owner).header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content(json.writeValueAsString(java.util.Map.of("previous",step[0],"role",step[1])))).andExpect(status().isNoContent());
            mvc.perform(get("/api/auth/me").header("Authorization", bearer)).andExpect(jsonPath("$.role").value(step[1]));
            mvc.perform(get("/api/admin/overview").header("Authorization", bearer)).andExpect(status().isForbidden());
            mvc.perform(get("/api/admin/support/summary").header("Authorization", bearer))
                .andExpect(status().is(step[1].equals("SUPPORT") ? 200 : 403));
            mvc.perform(get("/api/admin/assessment/questions").header("Authorization", bearer))
                .andExpect(status().is(step[1].equals("EDITOR") ? 200 : 403));
        }
        db.sql("UPDATE auth.users SET role='ADMIN' WHERE email=:email").param("email",email).update();
        mvc.perform(put(url).header("Authorization",bearer).header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(java.util.Map.of("previous","USER","role","EDITOR")))).andExpect(status().isForbidden());
    }

    @Test void googleCredentialCreatesAccountReturnsUsableJwtAndRestoresSession() throws Exception {
        String email=UUID.randomUUID()+"@gmail.com", subject=UUID.randomUUID().toString();
        String avatar="https://lh3.googleusercontent.com/test-avatar";
        when(google.verify("verified-credential")).thenReturn(new GoogleIdentity.Identity(subject,email,"Google learner",avatar));
        var result=mvc.perform(post("/api/auth/google").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content("{\"idToken\":\"verified-credential\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.user.email").value(email)).andExpect(jsonPath("$.user.avatarUrl").value(avatar))
            .andExpect(jsonPath("$.tokenType").value("Bearer")).andReturn();
        var body=json.readTree(result.getResponse().getContentAsString());
        String token=body.get("accessToken").asText(), userId=body.get("user").get("id").asText();
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(userId)).andExpect(jsonPath("$.avatarUrl").value(avatar));
        var cookie=result.getResponse().getCookie("tomtoeic_refresh");
        assertThat(cookie).isNotNull(); assertThat(cookie.isHttpOnly()).isTrue();
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie)).andExpect(status().isOk()).andExpect(jsonPath("$.user.id").value(userId));
        mvc.perform(post("/api/auth/google").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content("{\"idToken\":\"verified-credential\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.user.id").value(userId));
        assertThat(db.sql("SELECT count(*) FROM auth.users WHERE google_subject=:sub").param("sub",subject).query(Long.class).single()).isEqualTo(1L);
        String nextAvatar="https://lh3.googleusercontent.com/updated-avatar";
        when(google.verify("verified-credential")).thenReturn(new GoogleIdentity.Identity(subject,email,"Google learner",nextAvatar));
        mvc.perform(post("/api/auth/google").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content("{\"idToken\":\"verified-credential\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.user.id").value(userId)).andExpect(jsonPath("$.user.avatarUrl").value(nextAvatar));
    }
    @Test void doesNotLinkGoogleToExistingPasswordAccountByEmail() throws Exception {
        String email=UUID.randomUUID()+"@example.com";
        mvc.perform(post("/api/auth/register").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new AuthModels.Register(email,"password-123","Learner")))).andExpect(status().isCreated());
        when(google.verify("duplicate-email")).thenReturn(new GoogleIdentity.Identity(UUID.randomUUID().toString(),email,"Google learner"));
        mvc.perform(post("/api/auth/google").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content("{\"idToken\":\"duplicate-email\"}"))
            .andExpect(status().isConflict());
    }
    @Test void disablesGoogleWhenClientIdIsMissing() throws Exception {
        mvc.perform(get("/api/auth/providers")).andExpect(status().isOk())
            .andExpect(jsonPath("$.googleEnabled").value(false)).andExpect(jsonPath("$.googleClientId").value(""));
    }
}
