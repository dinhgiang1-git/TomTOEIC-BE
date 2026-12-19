package com.tomtoeic.auth;

import com.tomtoeic.security.PayloadEncryptionFilter;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import javax.crypto.spec.SecretKeySpec;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpMethod;
import org.springframework.security.authorization.AuthorizationDecision;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.core.*;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.*;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.web.cors.*;

@Configuration
public class SecurityConfig {
    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);
    @Bean SecretKeySpec jwtKey(AuthProperties p) {
        byte[] bytes = p.jwtSecret().getBytes(StandardCharsets.UTF_8);
        if (bytes.length < 32) throw new IllegalStateException("JWT_SECRET phải có ít nhất 32 byte.");
        return new SecretKeySpec(bytes, "HmacSHA256");
    }
    @Bean PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(12); }
    @Bean JwtEncoder jwtEncoder(SecretKeySpec key) {
        return new NimbusJwtEncoder(new com.nimbusds.jose.jwk.source.ImmutableSecret<>(key));
    }
    @Bean JwtDecoder jwtDecoder(SecretKeySpec key, AuthProperties p, JdbcClient db) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<Jwt> session = jwt -> {
            String sid = jwt.getClaimAsString("sid");
            boolean active = sid != null && jwt.getSubject() != null && db.sql("SELECT count(*) FROM auth.sessions WHERE id=:id AND user_id=:uid AND revoked_at IS NULL AND expires_at > :now")
                .param("id", sid).param("uid", jwt.getSubject()).param("now", Instant.now().atOffset(java.time.ZoneOffset.UTC)).query(Long.class).single() == 1;
            return active ? OAuth2TokenValidatorResult.success() : OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Phiên đã kết thúc.", null));
        };
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(JwtValidators.createDefaultWithIssuer(p.issuer()), session));
        return decoder;
    }
    @Bean CorsConfigurationSource cors(AuthProperties p) {
        CorsConfiguration c = new CorsConfiguration();
        c.setAllowedOrigins(p.allowedOrigins()); c.setAllowCredentials(true);
        c.setAllowedMethods(List.of("GET", "POST", "PUT", "DELETE", "OPTIONS"));
        c.setAllowedHeaders(List.of("Authorization", "Content-Type", PayloadEncryptionFilter.HEADER_SESSION, PayloadEncryptionFilter.HEADER_ACCEPT));
        c.setExposedHeaders(List.of(PayloadEncryptionFilter.HEADER_ENCRYPTED, PayloadEncryptionFilter.HEADER_SESSION_EXPIRED));
        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", c); return source;
    }
    private boolean staffAccess(JdbcClient db, JwtAuthenticationToken jwt, String areaRole) {
        boolean allowed = db.sql("""
            SELECT COUNT(*) FROM auth.users WHERE id=:id AND deactivated_at IS NULL
            AND role IN ('ADMIN', :areaRole)
            """).param("id", jwt.getToken().getSubject()).param("areaRole", areaRole)
            .query(Long.class).single() == 1;
        if (!allowed) {
            log.warn("auth.role.denied userId={} requiredRole={}", jwt.getToken().getSubject(), areaRole);
        }
        return allowed;
    }

    @Bean FilterRegistrationBean<RateLimitFilter> rateLimitFilterRegistration(RateLimitFilter filter) {
        FilterRegistrationBean<RateLimitFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }

    @Bean FilterRegistrationBean<PayloadEncryptionFilter> payloadEncryptionFilterRegistration(PayloadEncryptionFilter filter) {
        FilterRegistrationBean<PayloadEncryptionFilter> reg = new FilterRegistrationBean<>(filter);
        reg.setEnabled(false);
        return reg;
    }

    @Bean SecurityFilterChain security(HttpSecurity http, AuthProperties p, JdbcClient db, RateLimitFilter rateLimitFilter, PayloadEncryptionFilter payloadEncryptionFilter, @Qualifier("cors") CorsConfigurationSource corsSource) throws Exception {
        return http.cors(c -> c.configurationSource(corsSource)).csrf(c -> c.disable())
            .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
            .requestCache(c -> c.disable())
            .addFilterBefore(rateLimitFilter, LogoutFilter.class)
            .addFilterAfter(payloadEncryptionFilter, RateLimitFilter.class)
            // All cookie-changing requests must originate from the configured frontend.
            // This also blocks login CSRF; CORS alone does not reject simple cross-origin POSTs.
            .addFilterBefore(new TrustedOriginFilter(p), AuthorizationFilter.class)
            .authorizeHttpRequests(a -> a
                .requestMatchers(HttpMethod.GET,"/api/assessment/diagnostic/availability").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/leaderboard").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/dictionary/lookup").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/dictionary/translate").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/grammar/exercises/*/grade").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/listening/videos","/api/listening/videos/*").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/listening/videos/*/transcript","/api/listening/lessons/*/transcript","/api/vocabulary/lookup").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/listening/videos/*/cues/*/hint","/api/listening/lessons/*/segments/*/hint").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/listening/videos/*/cues/*/check","/api/listening/videos/*/cues/*/reveal").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/listening/channels","/api/listening/lessons","/api/listening/lessons/*").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/listening/lessons/*/segments/*/check","/api/listening/lessons/*/segments/*/reveal").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/grammar/books","/api/grammar/books/**","/api/grammar/patterns/*/mcq").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/grammar/mcq/*/check").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/grammar/patterns/*/studio","/api/grammar/patterns/*/cloze","/api/grammar/patterns/*/error-spots","/api/grammar/lessons/*/boss-quiz").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/grammar/mcq/*/check-cloze","/api/grammar/error-spots/*/check","/api/grammar/lessons/*/boss-quiz/check","/api/grammar/lessons/*/weak-drill","/api/grammar/books/*/review-quiz","/api/grammar/books/*/review-quiz/check").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/vocabulary/collections","/api/vocabulary/books/**","/api/vocabulary/words/*").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/billing/plans","/api/billing/access").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/growth/referrals/preview","/api/growth/gifts/preview").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/billing/webhooks/payos").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/speaking/prompts","/api/speaking/prompts/*").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/workplace/scenarios").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/exams/samples/*").permitAll()
                .requestMatchers(HttpMethod.GET,"/api/public/site-effects").permitAll()
                .requestMatchers(HttpMethod.POST,"/api/security/handshake").permitAll()
                .requestMatchers("/api/auth/providers", "/api/auth/register", "/api/auth/login", "/api/auth/google", "/api/auth/refresh", "/api/auth/logout", "/api/health", "/actuator/health", "/error").permitAll()
                .requestMatchers("/actuator/**").access((authentication, request) -> new AuthorizationDecision(
                    authentication.get() instanceof JwtAuthenticationToken jwt && staffAccess(db, jwt, "ADMIN")))
                .requestMatchers("/api/admin/support/**").access((authentication, request) -> new AuthorizationDecision(
                    authentication.get() instanceof JwtAuthenticationToken jwt && staffAccess(db, jwt, "SUPPORT")))
                .requestMatchers("/api/admin/assessment/questions/**", "/api/admin/exams/**",
                    "/api/admin/writing/prompts/**", "/api/admin/grammar/**")
                    .access((authentication, request) -> new AuthorizationDecision(
                        authentication.get() instanceof JwtAuthenticationToken jwt && staffAccess(db, jwt, "EDITOR")))
                .requestMatchers("/api/admin", "/api/admin/**").access((authentication, request) -> new AuthorizationDecision(
                    authentication.get() instanceof JwtAuthenticationToken jwt && staffAccess(db, jwt, "ADMIN")))
                .anyRequest().authenticated())
            .oauth2ResourceServer(o -> o.jwt(j -> {}))
            .build();
    }
}
