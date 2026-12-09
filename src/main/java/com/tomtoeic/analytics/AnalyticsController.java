package com.tomtoeic.analytics;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.analytics.LearningEventModels.*;

@RestController
@RequestMapping("/api/analytics/me")
public class AnalyticsController {
    private final AnalyticsSummaryService summary;
    public AnalyticsController(AnalyticsSummaryService summary) {this.summary=summary;}
    @GetMapping("/summary") public Summary summary(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="30") int days,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        try {return summary.summary(jwt.getSubject(),days);}catch(DataAccessException error) {throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Chưa tải được thống kê học tập. Bạn vẫn có thể tiếp tục học.");}
    }
}
