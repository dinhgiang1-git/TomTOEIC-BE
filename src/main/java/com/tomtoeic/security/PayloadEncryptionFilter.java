package com.tomtoeic.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.ContentCachingResponseWrapper;

/**
 * Transparently encrypts JSON API responses using the caller's ephemeral ECDH+AES-256-GCM session.
 * Binary/media streams, webhooks, health checks, and the handshake endpoint pass through unencrypted.
 */
@Component
public class PayloadEncryptionFilter extends OncePerRequestFilter {
    public static final String HEADER_SESSION = "X-Payload-Session";
    public static final String HEADER_ACCEPT = "X-Payload-Accept";
    public static final String ACCEPT_V1 = "enc-v1";
    public static final String HEADER_ENCRYPTED = "X-Payload-Encrypted";
    public static final String HEADER_SESSION_EXPIRED = "X-Payload-Session-Expired";

    private final PayloadCryptoService crypto;
    private final boolean enabled;
    private final boolean required;

    @Autowired
    public PayloadEncryptionFilter(
        PayloadCryptoService crypto,
        @Value("${app.payload-encryption.enabled:true}") boolean enabled,
        @Value("${app.payload-encryption.required:false}") boolean required
    ) {
        this.crypto = crypto;
        this.enabled = enabled;
        this.required = required;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
        if (!enabled || "OPTIONS".equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(req, res);
            return;
        }

        String path = req.getRequestURI().substring(req.getContextPath().length());
        if (isBypassedPath(path)) {
            chain.doFilter(req, res);
            return;
        }

        String sessionId = req.getHeader(HEADER_SESSION);
        String accept = req.getHeader(HEADER_ACCEPT);
        boolean wantsEncryption = sessionId != null && !sessionId.isBlank() && ACCEPT_V1.equals(accept);

        if (!wantsEncryption) {
            if (required) {
                res.setStatus(HttpStatus.FORBIDDEN.value());
                res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
                res.setCharacterEncoding("UTF-8");
                res.getWriter().write("{\"title\":\"Forbidden\",\"status\":403,\"detail\":\"Yêu cầu phiên mã hóa hợp lệ.\"}");
                return;
            }
            chain.doFilter(req, res);
            return;
        }

        if (!crypto.hasValidSession(sessionId)) {
            res.setStatus(HttpStatus.PRECONDITION_REQUIRED.value());
            res.setHeader(HEADER_SESSION_EXPIRED, "1");
            res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            res.setContentType(MediaType.APPLICATION_JSON_VALUE);
            res.setCharacterEncoding("UTF-8");
            res.getWriter().write("{\"detail\":\"Session key expired\"}");
            return;
        }

        ContentCachingResponseWrapper wrapped = new ContentCachingResponseWrapper(res);
        chain.doFilter(req, wrapped);

        byte[] body = wrapped.getContentAsByteArray();
        String contentType = wrapped.getContentType();
        if (body.length > 0 && isEncryptableContentType(contentType)) {
            byte[] encrypted = crypto.encrypt(sessionId, body);
            if (encrypted != null) {
                wrapped.resetBuffer();
                res.setHeader(HEADER_ENCRYPTED, "1");
                res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                res.setContentType(MediaType.APPLICATION_OCTET_STREAM_VALUE);
                res.setContentLength(encrypted.length);
                res.getOutputStream().write(encrypted);
                res.getOutputStream().flush();
                return;
            }
        }

        wrapped.copyBodyToResponse();
    }

    private static boolean isBypassedPath(String path) {
        if (!path.startsWith("/api/")) {
            return true;
        }
        return path.equals("/api/security/handshake")
            || path.equals("/api/health")
            || path.startsWith("/api/billing/webhooks/");
    }

    private static boolean isEncryptableContentType(String contentType) {
        if (contentType == null) {
            return false;
        }
        String lower = contentType.toLowerCase(Locale.ROOT);
        return lower.contains("application/json") || lower.contains("+json");
    }
}
