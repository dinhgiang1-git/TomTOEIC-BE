package com.tomtoeic.auth;

import java.util.UUID;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.*;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.fasterxml.jackson.databind.ObjectMapper;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
class AuthIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    private static final String ORIGIN="http://localhost:3000";
    private String payload(String email) { return "{\"email\":\""+email+"\",\"password\":\"password-123\",\"displayName\":\"Người học\"}"; }
    private MvcResult register(String email) throws Exception {
        return mvc.perform(post("/api/auth/register").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(email)))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.user.id").value(org.hamcrest.Matchers.matchesPattern("[0-7][0-9A-HJKMNP-TV-Z]{25}")))
            .andExpect(header().string("Cache-Control","no-store")).andReturn();
    }
    private String token(MvcResult result) throws Exception { return json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText(); }
    private Cookie cookie(MvcResult result) { return result.getResponse().getCookie("tomtoeic_refresh"); }

    @Test void registerLoginRefreshLogoutRevokesAccess() throws Exception {
        String email=UUID.randomUUID()+"@example.com";
        MvcResult registration=register(email);
        assertThat(cookie(registration).isHttpOnly()).isTrue();
        assertThat(registration.getResponse().getHeader("Set-Cookie")).contains("SameSite=Lax","Path=/api/auth");
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token(registration))).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
        String stored = db.sql("SELECT password_hash FROM auth.users WHERE email=:email").param("email",email).query(String.class).single();
        assertThat(stored).startsWith("$2a$").doesNotContain("password-123");
        MvcResult rotated=mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie(registration))).andExpect(status().isOk()).andReturn();
        assertThat(cookie(rotated).getValue()).isNotEqualTo(cookie(registration).getValue());
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie(registration))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/logout").header("Origin",ORIGIN).cookie(cookie(rotated))).andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token(rotated))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie(rotated))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(email))).andExpect(status().isOk());
    }
    @Test void invalidCredentialsDuplicateAndValidation() throws Exception {
        String email=UUID.randomUUID()+"@example.com"; register(email);
        mvc.perform(post("/api/auth/register").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(email.toUpperCase()))).andExpect(status().isConflict());
        mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(email).replace("password-123","wrong-pass"))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/register").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload("invalid"))).andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/register").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(UUID.randomUUID()+"@example.com").replace("password-123","ế".repeat(30)))).andExpect(status().isBadRequest());
    }
    @Test void rejectsUntrustedOriginsAndMissingExpiredOrTamperedTokens() throws Exception {
        mvc.perform(post("/api/auth/refresh")).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/refresh").header("Origin","https://evil.example")).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized());
        MvcResult result=register(UUID.randomUUID()+"@example.com");
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token(result)+"tamper")).andExpect(status().isUnauthorized());
        db.sql("UPDATE auth.sessions SET expires_at = CURRENT_TIMESTAMP - INTERVAL '1' DAY").update();
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie(result))).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token(result))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/google").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content("{\"idToken\":\"invalid\"}")).andExpect(status().isUnauthorized());
    }
}
