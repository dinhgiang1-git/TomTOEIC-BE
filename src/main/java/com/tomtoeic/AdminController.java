package com.tomtoeic;

import com.tomtoeic.auth.AuthService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final JdbcClient db;
    private final AuthService auth;
    private final AdminMonitoringService monitoring;

    public AdminController(JdbcClient db, AuthService auth, AdminMonitoringService monitoring) {
        this.db = db;
        this.auth = auth;
        this.monitoring = monitoring;
    }

    public enum TeamRole { USER, EDITOR, SUPPORT }
    public record RoleChange(TeamRole previous, TeamRole role) {}

    @PutMapping("/accounts/{id}/role")
    @ResponseStatus(NO_CONTENT)
    void changeRole(@AuthenticationPrincipal Jwt principal, @PathVariable String id, @RequestBody RoleChange change) {
        if (!"OWNER".equals(auth.user(principal.getSubject()).role())) throw new ResponseStatusException(FORBIDDEN);
        if (change.role() == null || change.previous() == null) throw new ResponseStatusException(BAD_REQUEST);
        int updated = db.sql("""
            UPDATE auth.users SET role=:next WHERE id=:id AND role=:previous AND deactivated_at IS NULL
            """).param("next", change.role().name()).param("previous", change.previous().name()).param("id", id).update();
        if (updated != 1) throw new ResponseStatusException(CONFLICT);
    }

    @GetMapping("/monitoring")
    ResponseEntity<AdminMonitoringService.MonitoringSnapshot> monitoring(
        @RequestParam(defaultValue = "30") int days
    ) {
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(monitoring.snapshot(days));
    }

    @GetMapping("/overview")
    ResponseEntity<Overview> overview(
        @RequestParam(defaultValue = "0") int page,
        @RequestParam(defaultValue = "12") int size,
        @RequestParam(required = false) String q,
        @RequestParam(required = false) String role,
        @RequestParam(required = false) String status,
        @RequestParam(required = false) String tier
    ) {
        if (page < 0 || size < 1 || size > 50) throw new ResponseStatusException(BAD_REQUEST);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        OffsetDateTime since30d = now.minusDays(30);

        AccountCounts accounts = db.sql("""
            SELECT COUNT(*) AS total,
                   COUNT(CASE WHEN created_at >= :week_ago THEN 1 END) AS new_this_week,
                   COUNT(CASE WHEN google_subject IS NOT NULL THEN 1 END) AS google,
                   COUNT(CASE WHEN deactivated_at IS NOT NULL THEN 1 END) AS deactivated
            FROM auth.users
            """).param("week_ago", now.minusDays(7)).query(AccountCounts.class).single();

        long signedIn = db.sql("""
            SELECT COUNT(DISTINCT sessions.user_id)
            FROM auth.sessions sessions JOIN auth.users users ON users.id = sessions.user_id
            WHERE sessions.revoked_at IS NULL AND sessions.expires_at > :now AND users.deactivated_at IS NULL
            """).param("now", now).query(Long.class).single();

        StringBuilder where = new StringBuilder(" WHERE 1=1 ");
        Map<String, Object> params = new HashMap<>();
        params.put("ownerEmail", auth.ownerEmail());
        params.put("now", now);
        params.put("since30d", since30d);

        if (q != null && !q.isBlank()) {
            where.append(" AND (LOWER(u.display_name) LIKE :q OR LOWER(u.email) LIKE :q) ");
            params.put("q", "%" + q.trim().toLowerCase(Locale.ROOT) + "%");
        }
        if (status != null && !status.isBlank()) {
            String normalizedStatus = status.trim().toUpperCase(Locale.ROOT);
            if ("ACTIVE".equals(normalizedStatus)) {
                where.append(" AND u.deactivated_at IS NULL ");
            } else if ("DEACTIVATED".equals(normalizedStatus)) {
                where.append(" AND u.deactivated_at IS NOT NULL ");
            }
        }
        if (role != null && !role.isBlank()) {
            String normalizedRole = role.trim().toUpperCase(Locale.ROOT);
            if ("OWNER".equals(normalizedRole)) {
                where.append(" AND u.role = 'ADMIN' AND u.google_subject IS NOT NULL AND u.email = :ownerEmail ");
            } else if ("ADMIN".equals(normalizedRole)) {
                where.append(" AND u.role = 'ADMIN' AND NOT (u.google_subject IS NOT NULL AND u.email = :ownerEmail) ");
            } else if (List.of("USER", "EDITOR", "SUPPORT").contains(normalizedRole)) {
                where.append(" AND u.role = :roleFilter ");
                params.put("roleFilter", normalizedRole);
            }
        }
        if (tier != null && !tier.isBlank()) {
            String normalizedTier = tier.trim().toUpperCase(Locale.ROOT);
            if ("PAID".equals(normalizedTier)) {
                where.append("""
                     AND EXISTS (
                         SELECT 1 FROM billing.subscriptions s
                         WHERE s.user_id = u.id AND s.status = 'ACTIVE' AND s.starts_at <= :now AND s.ends_at > :now
                     )
                    """);
            } else if ("FREE".equals(normalizedTier)) {
                where.append("""
                     AND NOT EXISTS (
                         SELECT 1 FROM billing.subscriptions s
                         WHERE s.user_id = u.id AND s.status = 'ACTIVE' AND s.starts_at <= :now AND s.ends_at > :now
                     )
                    """);
            }
        }

        String countSql = "SELECT COUNT(*) FROM auth.users u " + where;
        var countSpec = db.sql(countSql);
        for (Map.Entry<String, Object> entry : params.entrySet()) {
            countSpec = countSpec.param(entry.getKey(), entry.getValue());
        }
        long totalFiltered = countSpec.query(Long.class).single();

        String selectSql = """
            SELECT u.id,
                   u.display_name,
                   u.email,
                   """ + AuthService.EFFECTIVE_ROLE + """
                   , u.created_at,
                   CASE WHEN u.deactivated_at IS NULL THEN 'ACTIVE' ELSE 'DEACTIVATED' END AS status,
                   (u.google_subject IS NOT NULL) AS google_linked,
                   COALESCE((
                       SELECT CASE
                           WHEN MAX(CASE WHEN s.tier = 'INTENSIVE' THEN 2 WHEN s.tier = 'PRO' THEN 1 ELSE 0 END) = 2 THEN 'INTENSIVE'
                           WHEN MAX(CASE WHEN s.tier = 'INTENSIVE' THEN 2 WHEN s.tier = 'PRO' THEN 1 ELSE 0 END) = 1 THEN 'PRO'
                           ELSE 'FREE'
                       END
                       FROM billing.subscriptions s
                       WHERE s.user_id = u.id AND s.status = 'ACTIVE' AND s.starts_at <= :now AND s.ends_at > :now
                   ), 'FREE') AS tier,
                   COALESCE((
                       SELECT COUNT(*) FROM analytics.learning_events e
                       WHERE e.user_id = u.id AND e.occurred_at >= :since30d
                   ), 0) AS events_30d,
                   (
                       SELECT MAX(e.occurred_at) FROM analytics.learning_events e
                       WHERE e.user_id = u.id
                   ) AS last_active_at
            FROM auth.users u
            """ + where + """
            ORDER BY u.created_at DESC, u.id DESC
            LIMIT :limit OFFSET :offset
            """;

        params.put("limit", size);
        params.put("offset", (long) size * page);

        List<RecentAccount> recent;
        try {
            var listSpec = db.sql(selectSql);
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                listSpec = listSpec.param(entry.getKey(), entry.getValue());
            }
            recent = listSpec.query((rs, rowNum) -> new RecentAccount(
                rs.getString("id"),
                rs.getString("display_name"),
                rs.getString("email"),
                rs.getString("role"),
                AdminMonitoringService.readOffsetDateTime(rs.getObject("created_at")),
                rs.getString("status"),
                rs.getBoolean("google_linked"),
                rs.getString("tier"),
                rs.getLong("events_30d"),
                AdminMonitoringService.readOffsetDateTime(rs.getObject("last_active_at"))
            )).list();
        } catch (DataAccessException fallback) {
            // Minimal fallback if auxiliary schemas are not present
            recent = db.sql("""
                SELECT id, display_name, email, """ + AuthService.EFFECTIVE_ROLE + """
                       , created_at,
                       CASE WHEN deactivated_at IS NULL THEN 'ACTIVE' ELSE 'DEACTIVATED' END AS status,
                       (google_subject IS NOT NULL) AS google_linked
                FROM auth.users ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset
                """)
                .param("ownerEmail", auth.ownerEmail())
                .param("limit", size)
                .param("offset", (long) size * page)
                .query((rs, rowNum) -> new RecentAccount(
                    rs.getString("id"),
                    rs.getString("display_name"),
                    rs.getString("email"),
                    rs.getString("role"),
                    AdminMonitoringService.readOffsetDateTime(rs.getObject("created_at")),
                    rs.getString("status"),
                    rs.getBoolean("google_linked"),
                    "FREE",
                    0L,
                    null
                ))
                .list();
        }

        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(new Overview(accounts, signedIn, recent, totalFiltered, page, size));
    }

    public record AccountCounts(long total, long newThisWeek, long google, long deactivated) {}
    public record RecentAccount(
        String id,
        String displayName,
        String email,
        String role,
        OffsetDateTime createdAt,
        String status,
        boolean googleLinked,
        String tier,
        long events30d,
        OffsetDateTime lastActiveAt
    ) {}
    public record Overview(
        AccountCounts accounts,
        long signedIn,
        List<RecentAccount> recent,
        long totalFiltered,
        int page,
        int pageSize
    ) {}
}
