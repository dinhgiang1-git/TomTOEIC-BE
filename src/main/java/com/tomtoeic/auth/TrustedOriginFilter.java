package com.tomtoeic.auth;

import java.io.IOException;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.web.filter.OncePerRequestFilter;

final class TrustedOriginFilter extends OncePerRequestFilter {
    private final AuthProperties properties;
    TrustedOriginFilter(AuthProperties properties) { this.properties = properties; }
    @Override protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (req.getMethod().equals("POST") && (path.startsWith("/api/auth/") || path.equals("/api/security/handshake"))) {
            String origin = req.getHeader("Origin");
            if (origin == null || !properties.allowedOrigins().contains(origin)) {
                res.sendError(403, "Origin không được phép."); return;
            }
        }
        chain.doFilter(req, res);
    }
}
