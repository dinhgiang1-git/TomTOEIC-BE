package com.tomtoeic.auth;

import java.time.*;
import java.util.*;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.server.ResponseStatusException;
import static org.assertj.core.api.Assertions.*;

class GoogleIdentityTest {
    private final AuthProperties properties = new AuthProperties("tomtoeic", "secret", Duration.ofMinutes(15), Duration.ofDays(30), List.of("http://localhost:3000"), false, "client-id", "", "Lax");
    private Jwt token(Consumer<Jwt.Builder> change) {
        var builder = Jwt.withTokenValue("test").header("alg","RS256").issuer("https://accounts.google.com")
            .subject("google-subject-123").audience(List.of("client-id")).issuedAt(Instant.now()).expiresAt(Instant.now().plusSeconds(300))
            .claim("email","learner@gmail.com").claim("email_verified",true).claim("name","Tên học viên");
        change.accept(builder); return builder.build();
    }
    @Test void acceptsVerifiedGoogleIdentityAndUsesSubject() {
        var identity = new GoogleIdentity(properties, value -> token(b -> {})).verify("test");
        assertThat(identity.subject()).isEqualTo("google-subject-123");
        assertThat(identity.email()).isEqualTo("learner@gmail.com");
    }
    @Test void rejectsWrongIssuerAudienceUnverifiedEmailAndAuthorizedParty() {
        List<Consumer<Jwt.Builder>> invalid = List.of(
            b -> b.issuer("https://attacker.example"),
            b -> b.audience(List.of("other-client")),
            b -> b.claim("email_verified",false),
            b -> b.claim("azp","other-client"),
            b -> b.audience(List.of("client-id","other-client")),
            b -> b.claims(c -> c.remove("exp")),
            b -> b.subject("")
        );
        for (var change : invalid) {
            assertThatThrownBy(() -> new GoogleIdentity(properties, value -> token(change)).verify("test"))
                .isInstanceOf(ResponseStatusException.class).hasMessageContaining("401");
        }
    }
    @Test void rejectsSignatureFailures() {
        assertThatThrownBy(() -> new GoogleIdentity(properties, value -> { throw new BadJwtException("signature mismatch"); }).verify("test"))
            .isInstanceOf(ResponseStatusException.class).hasMessageContaining("401");
    }
    @Test void acceptsGoogleAvatarAndIgnoresUnsafePictureUrls() {
        var identity=new GoogleIdentity(properties,value -> token(b -> b.claim("picture","https://lh3.googleusercontent.com/avatar"))).verify("test");
        assertThat(identity.avatarUrl()).isEqualTo("https://lh3.googleusercontent.com/avatar");
        for (String unsafe : List.of("http://lh3.googleusercontent.com/avatar","https://attacker.example/avatar","https://googleusercontent.com.attacker.example/avatar","javascript:alert(1)")) {
            assertThat(new GoogleIdentity(properties,value -> token(b -> b.claim("picture",unsafe))).verify("test").avatarUrl()).isNull();
        }
    }
}
