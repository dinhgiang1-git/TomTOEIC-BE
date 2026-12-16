package com.tomtoeic.exam;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import com.tomtoeic.common.DatabaseDialect;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/exams/sample-stats")
public class SampleExamStatsController {
    public record Start(int paper, long start) {}
    private final JdbcTemplate db;
    private final String insert;

    public SampleExamStatsController(JdbcTemplate db, DatabaseDialect dialect) {
        this.db = db;
        String columns = "exam.sample_starts(paper, user_id, started_ms)";
        this.insert = dialect.postgres()
            ? "INSERT INTO " + columns + " VALUES (?, ?, ?) ON CONFLICT DO NOTHING"
            : "MERGE INTO " + columns + " KEY(paper, user_id, started_ms) VALUES (?, ?, ?)";
    }

    @GetMapping
    public ResponseEntity<Map<Integer, Long>> totals() {
        Map<Integer, Long> counts = new TreeMap<>();
        db.query("SELECT paper, COUNT(*) AS total FROM exam.sample_starts GROUP BY paper",
            (org.springframework.jdbc.core.RowCallbackHandler) row -> counts.put(row.getInt("paper"), row.getLong("total")));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(counts);
    }

    @PostMapping
    @Transactional
    public ResponseEntity<Map<Integer, Long>> sync(@AuthenticationPrincipal Jwt user, @RequestBody List<Start> starts) {
        if (starts.size() > 500 || starts.stream().anyMatch(s -> s == null || s.paper() < 1 ||
            s.paper() > 10 || s.start() <= 0 || s.start() > System.currentTimeMillis() + 86400000L)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid sample exam starts");
        }
        if (!starts.isEmpty()) {
            db.batchUpdate(insert, starts, 100, (statement, s) -> {
                statement.setInt(1, s.paper());
                statement.setString(2, user.getSubject());
                statement.setLong(3, s.start());
            });
        }
        return totals();
    }
}
