package com.tomtoeic.auth;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class AuthCookieConfigurationTest {
    private AuthProperties properties(boolean secure,String sameSite) {return new AuthProperties("tomtoeic","secret",Duration.ofMinutes(15),Duration.ofDays(30),List.of("http://localhost:3000"),secure,"","",sameSite);}
    @Test void normalizesValuesAndKeepsLaxDefault() {
        assertThat(properties(false,null).cookieSameSite()).isEqualTo("Lax");
        assertThat(properties(false,"sTrIcT").cookieSameSite()).isEqualTo("Strict");
        assertThat(properties(true,"none").cookieSameSite()).isEqualTo("None");
    }
    @Test void rejectsInsecureCrossSiteCookieAndInvalidSettingAtStartup() {
        assertThatThrownBy(() -> properties(false,"None")).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("COOKIE_SECURE");
        assertThatThrownBy(() -> properties(true,"unknown")).isInstanceOf(IllegalArgumentException.class);
    }
}
