package com.tomtoeic.auth;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Clock;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Lightweight bounded in-memory sliding-window rate limiter per client IP for
 * sensitive auth endpoints and public high-cost/enumeration endpoints.
 */
@Component
public class RateLimitFilter extends OncePerRequestFilter {
    private static final Logger log = LoggerFactory.getLogger(RateLimitFilter.class);
    private static final long WINDOW_MILLIS = 60_000L;
    private static final int MAX_BUCKETS = 10_000;
    private static final Set<String> AUTH_PATHS = Set.of(
        "/api/auth/login",
        "/api/auth/register",
        "/api/auth/google",
        "/api/auth/refresh"
    );
    private static final Pattern GROWTH_PREVIEW_PATH = Pattern.compile("^/api/growth/[^/]+/preview$");

    private final boolean enabled;
    private final int authPerMinute;
    private final int publicPerMinute;
    private final Clock clock;
    private final ConcurrentHashMap<String, SlidingWindow> buckets = new ConcurrentHashMap<>();

    @Autowired
    public RateLimitFilter(
        @Value("${app.rate-limit.enabled:true}") boolean enabled,
        @Value("${app.rate-limit.auth-per-minute:20}") int authPerMinute,
        @Value("${app.rate-limit.public-per-minute:60}") int publicPerMinute
    ) {
        this(enabled, authPerMinute, publicPerMinute, Clock.systemUTC());
    }

    RateLimitFilter(boolean enabled, int authPerMinute, int publicPerMinute, Clock clock) {
        this.enabled = enabled;
        this.authPerMinute = Math.max(1, authPerMinute);
        this.publicPerMinute = Math.max(1, publicPerMinute);
        this.clock = clock;
    }

    public void reset() {
        buckets.clear();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
        throws ServletException, IOException {
        if (!enabled || "OPTIONS".equalsIgnoreCase(req.getMethod())) {
            chain.doFilter(req, res);
            return;
        }

        String path = req.getRequestURI().substring(req.getContextPath().length());
        LimitRule rule = matchRule(req.getMethod(), path);
        if (rule == null) {
            chain.doFilter(req, res);
            return;
        }

        String clientIp = req.getRemoteAddr();
        if (clientIp == null || clientIp.isBlank()) {
            clientIp = "unknown";
        }
        String key = rule.bucket() + ":" + clientIp;
        long now = clock.millis();

        if (buckets.size() >= MAX_BUCKETS && !buckets.containsKey(key)) {
            evictExpired(now);
            if (buckets.size() >= MAX_BUCKETS) {
                // Hard cap memory even under IP-flood attack by dropping an arbitrary entry.
                Iterator<String> it = buckets.keySet().iterator();
                if (it.hasNext()) {
                    buckets.remove(it.next());
                }
            }
        }

        SlidingWindow window = buckets.computeIfAbsent(key, k -> new SlidingWindow(now));
        long retryAfterSeconds = window.tryAcquire(now, rule.limit());
        if (retryAfterSeconds > 0) {
            log.warn("rate_limit.exceeded bucket={} path={}", rule.bucket(), path);
            res.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            res.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfterSeconds));
            res.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            res.setCharacterEncoding("UTF-8");
            res.getWriter().write(
                "{\"title\":\"Too Many Requests\",\"status\":429,\"detail\":\"Quá nhiều yêu cầu. Vui lòng thử lại sau.\"}"
            );
            return;
        }

        chain.doFilter(req, res);
    }

    private LimitRule matchRule(String method, String path) {
        if ("POST".equalsIgnoreCase(method) && AUTH_PATHS.contains(path)) {
            return new LimitRule("auth:" + path, authPerMinute);
        }
        if ("POST".equalsIgnoreCase(method) && "/api/security/handshake".equals(path)) {
            return new LimitRule("security:handshake", publicPerMinute);
        }
        if ("GET".equalsIgnoreCase(method)) {
            if ("/api/leaderboard".equals(path)) {
                return new LimitRule("public:leaderboard", publicPerMinute);
            }
            if (GROWTH_PREVIEW_PATH.matcher(path).matches()) {
                return new LimitRule("public:growth-preview", publicPerMinute);
            }
        }
        return null;
    }

    private void evictExpired(long now) {
        for (Map.Entry<String, SlidingWindow> entry : buckets.entrySet()) {
            if (entry.getValue().isExpired(now)) {
                buckets.remove(entry.getKey(), entry.getValue());
            }
        }
    }

    private record LimitRule(String bucket, int limit) {}

    /**
     * Sliding-window counter approximation using current + previous 60s window counts.
     * O(1) memory and time per IP while avoiding fixed-window boundary bursts.
     */
    static final class SlidingWindow {
        private long windowStart;
        private int currentCount;
        private int previousCount;

        SlidingWindow(long now) {
            this.windowStart = now;
        }

        synchronized long tryAcquire(long now, int limit) {
            advance(now);
            long elapsed = now - windowStart;
            double prevWeight = Math.max(0.0, (double) (WINDOW_MILLIS - elapsed) / WINDOW_MILLIS);
            double effective = currentCount + previousCount * prevWeight;
            if (effective >= limit) {
                long remainingMs = Math.max(1_000L, WINDOW_MILLIS - elapsed);
                return Math.max(1L, (remainingMs + 999L) / 1_000L);
            }
            currentCount++;
            return 0L;
        }

        synchronized boolean isExpired(long now) {
            return now - windowStart >= WINDOW_MILLIS * 2;
        }

        private void advance(long now) {
            long elapsed = now - windowStart;
            if (elapsed >= WINDOW_MILLIS * 2) {
                previousCount = 0;
                currentCount = 0;
                windowStart = now;
            } else if (elapsed >= WINDOW_MILLIS) {
                previousCount = currentCount;
                currentCount = 0;
                windowStart += WINDOW_MILLIS;
            }
        }
    }
}
