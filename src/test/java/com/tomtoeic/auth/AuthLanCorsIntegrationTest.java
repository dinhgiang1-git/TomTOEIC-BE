package com.tomtoeic.auth;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"app.auth.allowed-origins=http://localhost:3000,http://127.0.0.1:3000,http://192.168.1.*:3000,https://dinhgiang1.xyz","app.auth.cookie-same-site=Lax","app.auth.cookie-secure=false"})
@AutoConfigureMockMvc @ActiveProfiles("test") @Transactional
class AuthLanCorsIntegrationTest {
    private static final String LAN="http://192.168.1.27:3000";
    @Autowired MockMvc mvc;
    @Test void explicitLanAndLoopbackOriginsCanReadButUnknownOriginsAreRejected() throws Exception {
        for(String origin:new String[]{"https://dinhgiang1.xyz",LAN,"http://192.168.1.1:3000","http://192.168.1.254:3000","http://192.168.1.32:3000","http://192.168.1.31:3000","http://localhost:3000","http://127.0.0.1:3000"}) mvc.perform(get("/api/auth/providers").header("Origin",origin))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",origin)).andExpect(header().string("Access-Control-Allow-Credentials","true"));
        for(String origin:new String[]{"https://untrusted.example","https://dinhgiang1.xyz.evil.example","http://dinhgiang1.xyz","http://192.168.2.32:3000","http://192.168.1.31:9999","http://192.168.1.256:3000","http://192.168.1.31.evil.example:3000","https://192.168.1.31:3000"}) mvc.perform(get("/api/auth/providers").header("Origin",origin)).andExpect(status().isForbidden()).andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }
    @Test void lanPreflightAllowsJsonAndBearerHeaderWithoutWildcard() throws Exception {
        mvc.perform(options("/api/auth/login").header("Origin",LAN).header("Access-Control-Request-Method","POST").header("Access-Control-Request-Headers","content-type"))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",LAN)).andExpect(header().string("Access-Control-Allow-Credentials","true"));
        mvc.perform(options("/api/vocabulary/collections").header("Origin",LAN).header("Access-Control-Request-Method","GET").header("Access-Control-Request-Headers","authorization,content-type"))
            .andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin",LAN));
    }
    @Test void lanAuthUsesTrustedOriginAndHostOnlyHttpCookieWithoutWeakeningCsrfCheck() throws Exception {
        String body="{\"email\":\""+UUID.randomUUID()+"@example.com\",\"password\":\"password-123\",\"displayName\":\"LAN test\"}";
        var registered=mvc.perform(post("/api/auth/register").header("Origin",LAN).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isCreated()).andReturn();
        String cookie=registered.getResponse().getHeader("Set-Cookie");assertThat(cookie).contains("HttpOnly","SameSite=Lax","Path=/api/auth").doesNotContain("Secure","Domain=");
        mvc.perform(post("/api/auth/refresh").header("Origin",LAN).cookie(registered.getResponse().getCookie("tomtoeic_refresh"))).andExpect(status().isOk());
        mvc.perform(post("/api/auth/refresh").header("Origin","https://untrusted.example").cookie(registered.getResponse().getCookie("tomtoeic_refresh"))).andExpect(status().isForbidden());
        mvc.perform(post("/api/auth/refresh").cookie(registered.getResponse().getCookie("tomtoeic_refresh"))).andExpect(status().isForbidden());
    }
}
