package com.tomtoeic;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class AdminMonitoringIntegrationTest {
    private static final String ORIGIN = "http://localhost:3000";

    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;

    private String registerAndGetToken(String email, String displayName) throws Exception {
        MvcResult result = mvc.perform(post("/api/auth/register")
                .header("Origin", ORIGIN)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"email\":\"" + email + "\",\"password\":\"password-123\",\"displayName\":\"" + displayName + "\"}"))
            .andExpect(status().isCreated())
            .andReturn();
        return json.readTree(result.getResponse().getContentAsString()).get("accessToken").asText();
    }

    @Test
    void monitoringEndpointRequiresAdminAndReturnsStructuredSnapshot() throws Exception {
        String email = "monitor-" + UUID.randomUUID() + "@example.com";
        String bearer = "Bearer " + registerAndGetToken(email, "Monitor Admin");

        mvc.perform(get("/api/admin/monitoring?days=7").header("Authorization", bearer))
            .andExpect(status().isForbidden());

        db.sql("UPDATE auth.users SET role = 'ADMIN' WHERE email = :email")
            .param("email", email)
            .update();

        mvc.perform(get("/api/admin/monitoring?days=7").header("Authorization", bearer))
            .andExpect(status().isOk())
            .andExpect(header().string("Cache-Control", "no-store"))
            .andExpect(jsonPath("$.windowDays").value(7))
            .andExpect(jsonPath("$.accounts.total").isNumber())
            .andExpect(jsonPath("$.accounts.activeSessions").isNumber())
            .andExpect(jsonPath("$.engagement.totalEvents").isNumber())
            .andExpect(jsonPath("$.dailySeries.length()").value(7))
            .andExpect(jsonPath("$.contentInventory.speakingPromptsPublished").isNumber())
            .andExpect(jsonPath("$.recentOrders").isArray())
            .andExpect(jsonPath("$.topLearners").isArray());
    }

    @Test
    void overviewSupportsSearchAndFilters() throws Exception {
        String adminEmail = "filter-admin-" + UUID.randomUUID() + "@example.com";
        String learnerEmail = "searchable-learner-" + UUID.randomUUID() + "@example.com";
        String bearer = "Bearer " + registerAndGetToken(adminEmail, "Admin Filter");
        registerAndGetToken(learnerEmail, "Searchable Learner");

        db.sql("UPDATE auth.users SET role = 'ADMIN' WHERE email = :email")
            .param("email", adminEmail)
            .update();

        mvc.perform(get("/api/admin/overview")
                .param("q", "searchable-learner")
                .param("role", "USER")
                .param("status", "ACTIVE")
                .param("tier", "FREE")
                .header("Authorization", bearer))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.totalFiltered").value(1))
            .andExpect(jsonPath("$.recent[0].email").value(learnerEmail))
            .andExpect(jsonPath("$.recent[0].tier").value("FREE"))
            .andExpect(jsonPath("$.recent[0].events30d").isNumber());
    }
}
