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

    @Test void eightCharacterMinimumForRegistrationAndPasswordChange() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        mvc.perform(post("/api/auth/register").header("Origin", ORIGIN)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new AuthModels.Register(email, "1234567", "Demo"))))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.detail").value(org.hamcrest.Matchers.containsString("8 ký tự")));

        MvcResult created = mvc.perform(post("/api/auth/register").header("Origin", ORIGIN)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new AuthModels.Register(email, "12345678", "Demo"))))
            .andExpect(status().isCreated()).andReturn();
        String bearer = "Bearer " + token(created);

        mvc.perform(post("/api/auth/password").header("Origin", ORIGIN).header("Authorization", bearer)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new AuthModels.Password("7654321", "12345678"))))
            .andExpect(status().isBadRequest());

        mvc.perform(post("/api/auth/password").header("Origin", ORIGIN).header("Authorization", bearer)
            .contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(new AuthModels.Password("87654321", "12345678"))))
            .andExpect(status().isNoContent());

        // Session must be revoked immediately on password change.
        mvc.perform(get("/api/auth/me").header("Authorization", bearer)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("Origin", ORIGIN).cookie(cookie(created))).andExpect(status().isUnauthorized());
    }

    @Test void adminOverviewRequiresCurrentDatabaseRole() throws Exception {
        String email = "tomtoeic.work@gmail.com";
        MvcResult account = register(email);
        String bearer = "Bearer " + token(account);
        assertThat(json.readTree(account.getResponse().getContentAsString()).at("/user/role").asText()).isEqualTo("USER");
        mvc.perform(get("/api/admin/overview")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/overview").header("Authorization", bearer)).andExpect(status().isForbidden());

        db.sql("UPDATE auth.users SET role='ADMIN' WHERE email=:email").param("email", email).update();
        mvc.perform(get("/api/auth/me").header("Authorization", bearer)).andExpect(jsonPath("$.role").value("ADMIN"));
        mvc.perform(get("/api/admin/overview").header("Authorization", bearer))
            .andExpect(status().isOk()).andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.accounts.total").isNumber())
            .andExpect(jsonPath("$.recent[0].email").value(email));

        db.sql("UPDATE auth.users SET role='USER' WHERE email=:email").param("email", email).update();
        mvc.perform(get("/api/admin/overview").header("Authorization", bearer)).andExpect(status().isForbidden());
    }

    @Test void exposesOnlyPublicProviderConfigurationToFrontend() throws Exception {
        mvc.perform(get("/api/auth/providers").header("Origin",ORIGIN))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",ORIGIN))
            .andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.googleEnabled").value(true))
            .andExpect(jsonPath("$.googleClientId").value("test-client-id"))
            .andExpect(jsonPath("$.jwtSecret").doesNotExist());
        mvc.perform(options("/api/auth/google").header("Origin",ORIGIN)
                .header("Access-Control-Request-Method","POST").header("Access-Control-Request-Headers","content-type"))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",ORIGIN))
            .andExpect(header().string("Access-Control-Allow-Credentials","true"));
    }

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
    @Test void passwordChangeRequiresCurrentPasswordAndAcceptsNewLogin() throws Exception {
        String email=UUID.randomUUID()+"@example.com";
        MvcResult account=register(email);
        mvc.perform(post("/api/auth/password").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content("{\"password\":\"new-password-123\"}")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/password").header("Origin",ORIGIN).header("Authorization","Bearer "+token(account))
            .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"new-password-123\",\"currentPassword\":\"wrong\"}"))
            .andExpect(status().isBadRequest());
        mvc.perform(post("/api/auth/password").header("Origin",ORIGIN).header("Authorization","Bearer "+token(account))
            .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"new-password-123\",\"currentPassword\":\"password-123\"}"))
            .andExpect(status().isNoContent());
        mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token(account))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie(account))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(email))).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content(payload(email).replace("password-123","new-password-123"))).andExpect(status().isOk());
    }
    @Test void refreshTokenReuseRevokesActiveSession() throws Exception {
        String email = UUID.randomUUID() + "@example.com";
        MvcResult first = register(email);
        MvcResult second = mvc.perform(post("/api/auth/refresh").header("Origin", ORIGIN).cookie(cookie(first)))
            .andExpect(status().isOk()).andReturn();
        // Replaying the already-rotated first refresh token must revoke the active session.
        mvc.perform(post("/api/auth/refresh").header("Origin", ORIGIN).cookie(cookie(first)))
            .andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").header("Authorization", "Bearer " + token(second)))
            .andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/refresh").header("Origin", ORIGIN).cookie(cookie(second)))
            .andExpect(status().isUnauthorized());
    }
    @Test void actuatorHealthIsPublicAndMetricsRequireAdmin() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/metrics")).andExpect(status().isUnauthorized());
        String email = "act-" + UUID.randomUUID() + "@example.com";
        String bearer = "Bearer " + token(register(email));
        mvc.perform(get("/actuator/metrics").header("Authorization", bearer)).andExpect(status().isForbidden());
        db.sql("UPDATE auth.users SET role='ADMIN' WHERE email=:email").param("email", email).update();
        mvc.perform(get("/actuator/metrics").header("Authorization", bearer)).andExpect(status().isOk());
    }
    @Test void globalApiErrorsDoesNotLeakAuthMessagesToOtherDomains() throws Exception {
        var result = mvc.perform(post("/api/dictionary/translate")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"text\":\"\",\"direction\":\"invalid\"}"))
            .andExpect(status().isBadRequest())
            .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("mật khẩu", "email");
    }
    @Test void googleAccountCanSetItsFirstPassword() throws Exception {
        String email=UUID.randomUUID()+"@example.com";
        MvcResult account=register(email);
        db.sql("UPDATE auth.users SET password_hash=NULL,google_subject=:sub WHERE email=:email")
            .param("sub",UUID.randomUUID().toString()).param("email",email).update();
        mvc.perform(post("/api/auth/password").header("Origin",ORIGIN).header("Authorization","Bearer "+token(account))
            .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"google-password-123\"}"))
            .andExpect(status().isNoContent());
        mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content(payload(email).replace("password-123","google-password-123"))).andExpect(status().isOk());
    }
    @Test void deactivationRevokesAllSessionsAndLoginRestoresAccount() throws Exception {
        String email=UUID.randomUUID()+"@example.com";
        MvcResult first=register(email);
        MvcResult second=mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON)
            .content(payload(email))).andExpect(status().isOk()).andReturn();
        mvc.perform(post("/api/auth/deactivate").header("Origin",ORIGIN)).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/auth/deactivate").header("Origin",ORIGIN).header("Authorization","Bearer "+token(first)))
            .andExpect(status().isNoContent()).andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie().maxAge("tomtoeic_refresh",0));
        assertThat(db.sql("SELECT count(*) FROM auth.users WHERE email=:email AND deactivated_at IS NOT NULL").param("email",email).query(Long.class).single()).isEqualTo(1);
        for (MvcResult session : new MvcResult[]{first,second}) {
            mvc.perform(get("/api/auth/me").header("Authorization","Bearer "+token(session))).andExpect(status().isUnauthorized());
            mvc.perform(post("/api/auth/refresh").header("Origin",ORIGIN).cookie(cookie(session))).andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/auth/login").header("Origin",ORIGIN).contentType(MediaType.APPLICATION_JSON).content(payload(email))).andExpect(status().isOk());
        assertThat(db.sql("SELECT count(*) FROM auth.users WHERE email=:email AND deactivated_at IS NULL").param("email",email).query(Long.class).single()).isEqualTo(1);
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
