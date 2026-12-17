package com.tomtoeic.auth;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest(properties = {
    "app.rate-limit.enabled=true",
    "app.rate-limit.auth-per-minute=2",
    "app.rate-limit.public-per-minute=2"
})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class RateLimitIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired RateLimitFilter rateLimitFilter;

    @BeforeEach
    void resetLimiter() {
        rateLimitFilter.reset();
    }

    @Test
    void enforcesRateLimitOnLeaderboardWithRetryAfterHeader() throws Exception {
        mvc.perform(get("/api/leaderboard")).andExpect(status().isOk());
        mvc.perform(get("/api/leaderboard")).andExpect(status().isOk());
        mvc.perform(get("/api/leaderboard"))
            .andExpect(status().isTooManyRequests())
            .andExpect(header().exists("Retry-After"))
            .andExpect(jsonPath("$.status").value(429));
    }
}
