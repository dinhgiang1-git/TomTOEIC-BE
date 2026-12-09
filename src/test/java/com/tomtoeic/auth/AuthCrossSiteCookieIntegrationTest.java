package com.tomtoeic.auth;

import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.http.MediaType;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest(properties={"app.auth.cookie-same-site=None","app.auth.cookie-secure=true"}) @AutoConfigureMockMvc @ActiveProfiles("test")
class AuthCrossSiteCookieIntegrationTest {
    @Autowired MockMvc mvc;@Autowired ObjectMapper json;
    @Autowired org.springframework.boot.autoconfigure.web.ServerProperties server;
    @Test void forwardedHeaderConfigOnlyTrustsExplicitProxyPeers() {
        assertThat(server.getForwardHeadersStrategy()).isEqualTo(org.springframework.boot.autoconfigure.web.ServerProperties.ForwardHeadersStrategy.NATIVE);
        var trusted=java.util.regex.Pattern.compile(server.getTomcat().getRemoteip().getInternalProxies());
        assertThat(trusted.matcher("127.0.0.1").matches()).isTrue();
        assertThat(trusted.matcher("203.0.113.42").matches()).isFalse();
        assertThat(trusted.matcher("10.0.0.42").matches()).isFalse();
    }
    @Test void registerRefreshAndLogoutUseSameSecureCrossSiteCookieScope() throws Exception {
        var registered=mvc.perform(post("/api/auth/register").header("Origin","http://localhost:3000").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("email",UUID.randomUUID()+"@example.com","password","password-123","displayName","Cookie test"))))
            .andExpect(status().isCreated()).andReturn();
        assertThat(registered.getResponse().getHeader("Set-Cookie")).contains("SameSite=None","Secure","HttpOnly","Path=/api/auth");
        var refreshed=mvc.perform(post("/api/auth/refresh").header("Origin","http://localhost:3000").cookie(registered.getResponse().getCookie("tomtoeic_refresh"))).andExpect(status().isOk()).andReturn();
        assertThat(refreshed.getResponse().getHeader("Set-Cookie")).contains("SameSite=None","Secure");
        var loggedOut=mvc.perform(post("/api/auth/logout").header("Origin","http://localhost:3000").cookie(refreshed.getResponse().getCookie("tomtoeic_refresh"))).andExpect(status().isNoContent()).andReturn();
        assertThat(loggedOut.getResponse().getHeader("Set-Cookie")).contains("SameSite=None","Secure","Max-Age=0","Path=/api/auth");
        mvc.perform(post("/api/auth/refresh").header("Origin","https://untrusted.example")).andExpect(status().isForbidden());
    }
}
