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

    @Test void verifiedGoogleIdentityReceivesAdminRoleOnFirstSignIn() throws Exception {
        when(google.verify("verified-admin")).thenReturn(new GoogleIdentity.Identity(UUID.randomUUID().toString(),
            "tomtoeic.work@gmail.com", "TOEIC Tom"));
        var result = mvc.perform(post("/api/auth/google").header("Origin", ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content("{\"idToken\":\"verified-admin\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.user.role").value("ADMIN")).andReturn();
        String token = json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
        mvc.perform(get("/api/admin/overview").header("Authorization", "Bearer " + token)).andExpect(status().isOk());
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
