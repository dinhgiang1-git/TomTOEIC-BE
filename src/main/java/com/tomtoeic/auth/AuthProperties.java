package com.tomtoeic.auth;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.auth")
public record AuthProperties(String issuer, String jwtSecret, Duration accessTtl, Duration refreshTtl,
                             List<String> allowedOrigins, boolean cookieSecure, String googleClientId, String adminGoogleEmail,String cookieSameSite) {
    public AuthProperties {
        // Expand only this explicitly supported LAN shorthand. Both CORS and login CSRF
        // retain exact-origin matching (no arbitrary wildcard hosts or ports).
        var origins=new java.util.LinkedHashSet<String>();
        for(String origin:allowedOrigins==null?List.<String>of():allowedOrigins) {
            if(origin.equals("http://192.168.1.*:3000")) {
                for(int host=1;host<=254;host++) origins.add("http://192.168.1."+host+":3000");
            } else origins.add(origin);
        }
        allowedOrigins=List.copyOf(origins);
        if(cookieSameSite==null || cookieSameSite.isBlank()) cookieSameSite="Lax";
        cookieSameSite=switch(cookieSameSite.toLowerCase(java.util.Locale.ROOT)) {case "lax" -> "Lax";case "strict" -> "Strict";case "none" -> "None";default -> throw new IllegalArgumentException("COOKIE_SAME_SITE must be Lax, Strict or None");};
        if(cookieSameSite.equals("None") && !cookieSecure) throw new IllegalArgumentException("COOKIE_SAME_SITE=None requires COOKIE_SECURE=true");
    }
}
