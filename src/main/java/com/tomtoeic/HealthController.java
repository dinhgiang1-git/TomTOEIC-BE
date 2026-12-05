package com.tomtoeic;

import java.util.Map;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.*;

@RestController
public class HealthController {
    private final JdbcClient db;
    public HealthController(JdbcClient db) { this.db=db; }
    @GetMapping("/api/health") Map<String,String> health() { db.sql("SELECT 1").query(Integer.class).single(); return Map.of("status","UP"); }
}
