package com.tomtoeic.auth;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.auth")
public record AuthProperties(String issuer, String jwtSecret, Duration accessTtl, Duration refreshTtl,
                             List<String> allowedOrigins, boolean cookieSecure, String googleClientId, String adminGoogleEmail) {}
