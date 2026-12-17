package com.tomtoeic.auth;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import static org.assertj.core.api.Assertions.*;

class RateLimitFilterTest {

    private static Clock mutableClock(AtomicReference<Instant> now) {
        return new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
    }

    @Test
    void limitsAuthEndpointsPerIpAndRecoversAfterWindow() throws Exception {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-17T08:00:00Z"));
        RateLimitFilter filter = new RateLimitFilter(true, 2, 5, mutableClock(now));

        for (int i = 0; i < 2; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }

        // 3rd request from same IP hits 429 with Retry-After
        MockHttpServletRequest blockedReq = new MockHttpServletRequest("POST", "/api/auth/login");
        blockedReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse blockedRes = new MockHttpServletResponse();
        filter.doFilter(blockedReq, blockedRes, new MockFilterChain());
        assertThat(blockedRes.getStatus()).isEqualTo(429);
        assertThat(blockedRes.getHeader("Retry-After")).isNotBlank();
        assertThat(Long.parseLong(blockedRes.getHeader("Retry-After"))).isGreaterThanOrEqualTo(1L);

        // Different IP is unaffected
        MockHttpServletRequest otherIpReq = new MockHttpServletRequest("POST", "/api/auth/login");
        otherIpReq.setRemoteAddr("10.0.0.2");
        MockHttpServletResponse otherIpRes = new MockHttpServletResponse();
        filter.doFilter(otherIpReq, otherIpRes, new MockFilterChain());
        assertThat(otherIpRes.getStatus()).isEqualTo(200);

        // Advance past sliding window (120s) -> original IP recovers
        now.set(now.get().plusSeconds(125));
        MockHttpServletRequest recoveredReq = new MockHttpServletRequest("POST", "/api/auth/login");
        recoveredReq.setRemoteAddr("10.0.0.1");
        MockHttpServletResponse recoveredRes = new MockHttpServletResponse();
        filter.doFilter(recoveredReq, recoveredRes, new MockFilterChain());
        assertThat(recoveredRes.getStatus()).isEqualTo(200);
    }

    @Test
    void limitsPublicLeaderboardAndGrowthPreviewAndSkipsOptionsAndUnlistedPaths() throws Exception {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-17T08:00:00Z"));
        RateLimitFilter filter = new RateLimitFilter(true, 1, 2, mutableClock(now));

        for (String path : new String[]{"/api/leaderboard", "/api/growth/referrals/preview"}) {
            for (int i = 0; i < 2; i++) {
                MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
                req.setRemoteAddr("192.168.1.5");
                MockHttpServletResponse res = new MockHttpServletResponse();
                filter.doFilter(req, res, new MockFilterChain());
                assertThat(res.getStatus()).isEqualTo(200);
            }
            MockHttpServletRequest req = new MockHttpServletRequest("GET", path);
            req.setRemoteAddr("192.168.1.5");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(429);
        }

        // OPTIONS and non-protected endpoints are never blocked
        MockHttpServletRequest preflight = new MockHttpServletRequest("OPTIONS", "/api/auth/login");
        preflight.setRemoteAddr("192.168.1.5");
        MockHttpServletResponse preflightRes = new MockHttpServletResponse();
        filter.doFilter(preflight, preflightRes, new MockFilterChain());
        assertThat(preflightRes.getStatus()).isEqualTo(200);

        MockHttpServletRequest health = new MockHttpServletRequest("GET", "/api/health");
        health.setRemoteAddr("192.168.1.5");
        MockHttpServletResponse healthRes = new MockHttpServletResponse();
        filter.doFilter(health, healthRes, new MockFilterChain());
        assertThat(healthRes.getStatus()).isEqualTo(200);
    }

    @Test
    void disabledFilterAllowsUnlimitedRequests() throws Exception {
        RateLimitFilter filter = new RateLimitFilter(false, 1, 1, Clock.systemUTC());
        for (int i = 0; i < 5; i++) {
            MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/auth/login");
            req.setRemoteAddr("10.0.0.1");
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(req, res, new MockFilterChain());
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }
}
