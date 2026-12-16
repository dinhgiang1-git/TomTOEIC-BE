package com.tomtoeic;

import com.tomtoeic.auth.AuthService;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;

@RestController
@RequestMapping("/api/admin")
public class AdminController {
    private final JdbcClient db;

    private final AuthService auth;
    public AdminController(JdbcClient db, AuthService auth) { this.db = db; this.auth = auth; }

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

    @GetMapping("/overview")
    ResponseEntity<Overview> overview(@RequestParam(defaultValue="0") int page) {
        if (page < 0) throw new ResponseStatusException(BAD_REQUEST);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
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
        List<RecentAccount> recent = db.sql("""
            SELECT id, display_name, email, """ + AuthService.EFFECTIVE_ROLE + """
                   , created_at,
                   CASE WHEN deactivated_at IS NULL THEN 'ACTIVE' ELSE 'DEACTIVATED' END AS status
            FROM auth.users ORDER BY created_at DESC, id DESC LIMIT 8 OFFSET :offset
            """).param("ownerEmail", auth.ownerEmail()).param("offset", 8L * page).query(RecentAccount.class).list();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Overview(accounts, signedIn, recent));
    }

    public record AccountCounts(long total, long newThisWeek, long google, long deactivated) {}
    public record RecentAccount(String id, String displayName, String email, String role, OffsetDateTime createdAt, String status) {}
    public record Overview(AccountCounts accounts, long signedIn, List<RecentAccount> recent) {}
}
