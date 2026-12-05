package com.tomtoeic.auth;

import org.springframework.stereotype.Component;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Component
public class GoogleIdentity {
    private final AuthProperties p;
    private final JwtDecoder decoder;
    public record Identity(String subject, String email, String name, String avatarUrl) {
        public Identity(String subject, String email, String name) { this(subject, email, name, null); }
    }
    @Autowired public GoogleIdentity(AuthProperties p) {
        this.p = p;
        NimbusJwtDecoder google = NimbusJwtDecoder.withJwkSetUri("https://www.googleapis.com/oauth2/v3/certs").build();
        google.setJwtValidator(JwtValidators.createDefault());
        this.decoder = google;
    }
    GoogleIdentity(AuthProperties p, JwtDecoder decoder) { this.p = p; this.decoder = decoder; }
    public Identity verify(String token) {
        if (p.googleClientId() == null || p.googleClientId().isBlank()) throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Đăng nhập Google chưa được cấu hình.");
        try {
            Jwt jwt = decoder.decode(token);
            String issuer = jwt.getClaimAsString("iss");
            String email = jwt.getClaimAsString("email");
            if (!("https://accounts.google.com".equals(issuer) || "accounts.google.com".equals(issuer))
                || !jwt.getAudience().contains(p.googleClientId()) || jwt.getExpiresAt() == null
                || !Boolean.TRUE.equals(jwt.getClaimAsBoolean("email_verified"))
                || jwt.getSubject() == null || jwt.getSubject().isBlank() || email == null || email.length() > 254)
                throw new IllegalArgumentException();
            String azp = jwt.getClaimAsString("azp");
            if ((jwt.getAudience().size() > 1 && azp == null) || (azp != null && !azp.equals(p.googleClientId()))) throw new IllegalArgumentException();
            String name = jwt.getClaimAsString("name");
            if (name == null || name.isBlank()) name = email;
            return new Identity(jwt.getSubject(), email, name.substring(0, Math.min(100, name.length())), avatarUrl(jwt.getClaimAsString("picture")));
        } catch (JwtException | IllegalArgumentException ex) {
            throw new ResponseStatusException(UNAUTHORIZED, "Thông tin đăng nhập Google không hợp lệ.");
        }
    }
    private static String avatarUrl(String value) {
        if (value == null || value.length() > 2048) return null;
        try {
            var uri = java.net.URI.create(value);
            String host = uri.getHost();
            return "https".equals(uri.getScheme()) && host != null && (host.equals("googleusercontent.com") || host.endsWith(".googleusercontent.com")) && uri.getUserInfo() == null ? value : null;
        } catch (IllegalArgumentException ex) { return null; }
    }
}
