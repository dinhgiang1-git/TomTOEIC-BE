package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import jakarta.servlet.http.*;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.web.servlet.*;
import org.springframework.web.servlet.config.annotation.*;

@RestController
public class ContentAccess implements HandlerInterceptor, WebMvcConfigurer {
    public static final int DAILY_PASS_LIMIT = 1;

    @Value("${billing.content-v2:true}") boolean enabled;
    private final LearningPolicy policy;
    private final EntitlementService entitlements;
    private final JdbcClient db;
    private final Clock clock;
    private final TransactionTemplate tx;

    public ContentAccess(LearningPolicy policy, EntitlementService entitlements, JdbcClient db,
                         @Qualifier("learningClock") Clock clock, PlatformTransactionManager txManager) {
        this.policy = policy;
        this.entitlements = entitlements;
        this.db = db;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    @Autowired private com.tomtoeic.common.DatabaseDialect dialect;

    // Compare the underlying plans, independent of active subscriptions or temporary continuation windows.
    public List<BillingModels.LibraryCount> compareLibrary(boolean cohort) {
        String sql = dialect.postgres() ? """
            WITH library(kind,content_id,paid) AS (
                SELECT 'grammar',id::text,false FROM grammar.lessons WHERE available
                UNION ALL SELECT 'vocabulary',id,false FROM vocabulary.units
                UNION ALL SELECT 'video',id,false FROM listening.videos WHERE catalog_active
                UNION ALL SELECT 'writing',id,false FROM writing.prompts WHERE published AND archived_at IS NULL
                UNION ALL SELECT 'speaking',id,false FROM speaking.prompts WHERE published
                UNION ALL SELECT 'workplace',id,false FROM workplace.scenarios WHERE active
                UNION ALL SELECT 'exam',id,is_premium FROM exam.tests
                    WHERE published AND archived_at IS NULL AND test_type='FULL_TEST'
            )
            SELECT l.kind, count(*), count(*) FILTER (WHERE NOT l.paid AND NOT (:restricted AND coalesce(a.locked,false)))
            FROM library l LEFT JOIN billing.content_access a ON a.kind=l.kind AND a.content_id=l.content_id
            GROUP BY l.kind ORDER BY l.kind
            """ : """
            SELECT kind,count(*),sum(CASE WHEN :restricted AND locked THEN 0 ELSE 1 END)
            FROM billing.content_access GROUP BY kind ORDER BY kind
            """;
        return db.sql(sql).param("restricted", enabled && cohort)
            .query((rs, i) -> new BillingModels.LibraryCount(rs.getString(1), rs.getInt(2), rs.getInt(3))).list();
    }

    public record Rule(String kind, String id, String slug, boolean locked, String freeAlternative) {}
    public record DailyPassStatus(int dailyLimit, int usedToday, int remainingToday, Instant nextResetAt) {}
    public record Catalog(boolean enabled, List<Rule> items, DailyPassStatus passes) {}
    public record UnlockPassRequest(String kind, String contentId) {}
    public record UnlockPassResponse(String kind, String contentId, String slug, Instant unlockedUntil, DailyPassStatus passes) {}

    private static final String RULES = "SELECT kind,content_id,slug,locked,free_alternative FROM billing.content_access";
    private static final org.springframework.jdbc.core.RowMapper<Rule> MAPPER = (rs, i) ->
        new Rule(rs.getString(1), rs.getString(2), rs.getString(3), rs.getBoolean(4), rs.getString(5));

    @Override public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(this).addPathPatterns(
            "/api/grammar/**",
            "/api/vocabulary/books/**",
            "/api/listening/videos/**",
            "/api/speaking/prompts/**",
            "/api/writing/*/attempts"
        );
    }

    private static String user(HttpServletRequest request) {
        return request.getUserPrincipal() instanceof JwtAuthenticationToken token ? token.getToken().getSubject() : null;
    }

    private boolean restricted(String user) {
        return enabled && (user == null || (policy.cohort(user) && !entitlements.of(user).canAccessPremiumExams()));
    }

    public DailyPassStatus dailyPassStatus(String uid) {
        var instant = clock.instant();
        var today = instant.atZone(LearningPolicy.VN).toLocalDate();
        Instant nextReset = today.plusDays(1).atStartOfDay(LearningPolicy.VN).toInstant();
        if (uid == null) {
            return new DailyPassStatus(DAILY_PASS_LIMIT, 0, 0, nextReset);
        }
        int used = db.sql("""
            SELECT count(*) FROM billing.daily_pass_redemptions
            WHERE user_id=:u AND pass_day=:day
            """).param("u", uid).param("day", today).query(Integer.class).single();
        return new DailyPassStatus(DAILY_PASS_LIMIT, used, Math.max(0, DAILY_PASS_LIMIT - used), nextReset);
    }

    @GetMapping("/api/billing/passes")
    public DailyPassStatus passes(@AuthenticationPrincipal Jwt jwt, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        return dailyPassStatus(jwt.getSubject());
    }

    @PostMapping("/api/billing/passes/unlock")
    public UnlockPassResponse unlockWithPass(@AuthenticationPrincipal Jwt jwt, @RequestBody UnlockPassRequest request) {
        if (request == null || request.kind() == null || request.kind().isBlank()
                || request.contentId() == null || request.contentId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Thiếu loại nội dung hoặc mã bài học.");
        }
        return tx.execute(txStatus -> doUnlockWithPass(jwt.getSubject(), request));
    }

    private UnlockPassResponse doUnlockWithPass(String uid, UnlockPassRequest request) {
        String kind = request.kind().trim().toLowerCase(Locale.ROOT);
        String key = request.contentId().trim();

        db.sql("SELECT id FROM auth.users WHERE id=:u FOR UPDATE").param("u", uid).query(String.class).single();

        var rule = db.sql(RULES + " WHERE kind=:k AND (content_id=:id OR slug=:id)")
            .param("k", kind).param("id", key).query(MAPPER).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy nội dung cần mở khóa."));

        Instant instant = clock.instant();
        Instant until = instant.plus(Duration.ofHours(24));

        if (!rule.locked() || entitlements.of(uid).canAccessPremiumExams()) {
            return new UnlockPassResponse(rule.kind(), rule.id(), rule.slug(), until, dailyPassStatus(uid));
        }

        Optional<Instant> existing = db.sql("""
            SELECT until_at FROM billing.learning_sessions
            WHERE user_id=:u AND kind=:k AND content_id=:id AND until_at>:now
            """).param("u", uid).param("k", rule.kind()).param("id", rule.id()).param("now", now())
            .query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).optional();
        if (existing.isPresent()) {
            return new UnlockPassResponse(rule.kind(), rule.id(), rule.slug(), existing.get(), dailyPassStatus(uid));
        }

        DailyPassStatus status = dailyPassStatus(uid);
        if (status.remainingToday() <= 0) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Bạn đã dùng hết Chìa khóa ngày hôm nay. Quay lại lúc 00:00 hoặc nâng cấp từ 19.000đ."
            );
        }

        LocalDate today = instant.atZone(LearningPolicy.VN).toLocalDate();
        db.sql("""
            INSERT INTO billing.daily_pass_redemptions(id,user_id,pass_day,kind,content_id,unlocked_until,created_at)
            VALUES(:id,:u,:day,:k,:cid,:until,:at)
            """)
            .param("id", UlidCreator.getMonotonicUlid().toString())
            .param("u", uid)
            .param("day", today)
            .param("k", rule.kind())
            .param("cid", rule.id())
            .param("until", until.atOffset(ZoneOffset.UTC))
            .param("at", instant.atOffset(ZoneOffset.UTC))
            .update();

        grantLearningSession(uid, rule.kind(), rule.id(), until.atOffset(ZoneOffset.UTC));
        return new UnlockPassResponse(rule.kind(), rule.id(), rule.slug(), until, dailyPassStatus(uid));
    }

    @GetMapping("/api/billing/access")
    public Catalog catalog(HttpServletRequest request, HttpServletResponse response) {
        response.setHeader("Cache-Control", "private, no-store");
        String uid = user(request);
        DailyPassStatus passStatus = dailyPassStatus(uid);
        if (!restricted(uid)) return new Catalog(false, List.of(), passStatus);
        Set<String> continuing = uid == null ? Set.of() : new HashSet<>(db.sql("""
            SELECT kind,content_id FROM billing.learning_sessions WHERE user_id=:u AND until_at>:now
            """).param("u", uid).param("now", now()).query((rs, i) -> rs.getString(1) + "/" + rs.getString(2)).list());
        var items = db.sql(RULES + " ORDER BY kind,slug").query(MAPPER).list().stream()
            .map(r -> continuing.contains(r.kind() + "/" + r.id()) ? new Rule(r.kind(), r.id(), r.slug(), false, null) : r)
            .toList();
        return new Catalog(true, items, passStatus);
    }

    private OffsetDateTime now() { return clock.instant().atOffset(ZoneOffset.UTC); }

    private void grantLearningSession(String uid, String kind, String contentId, OffsetDateTime until) {
        db.sql(dialect.postgres() ? """
            INSERT INTO billing.learning_sessions(user_id,kind,content_id,until_at)
            VALUES(:u,:k,:id,:until)
            ON CONFLICT(user_id,kind,content_id) DO UPDATE SET until_at=excluded.until_at
            """ : """
            MERGE INTO billing.learning_sessions(user_id,kind,content_id,until_at)
            KEY(user_id,kind,content_id) VALUES(:u,:k,:id,:until)
            """).param("u", uid).param("k", kind).param("id", contentId).param("until", until).update();
    }

    public Set<String> locked(String uid, String kind) {
        if (!restricted(uid)) return Set.of();
        return new HashSet<>(db.sql("""
            SELECT a.content_id FROM billing.content_access a WHERE a.locked AND a.kind=:k
            AND NOT EXISTS (SELECT 1 FROM billing.learning_sessions s WHERE s.user_id=:user
                AND s.kind=a.kind AND s.content_id=a.content_id AND s.until_at>:now)
            """).param("k", kind).param("user", uid).param("now", now()).query(String.class).list());
    }

    public void check(String uid, String kind, String key, boolean open) {
        if (!enabled || key == null || (uid != null && !policy.cohort(uid))) return;
        var rule = db.sql(RULES + " WHERE kind=:k AND (content_id=:id OR slug=:id) AND locked")
            .param("k", kind).param("id", key).query(MAPPER).optional();
        if (rule.isEmpty()) return;
        var r = rule.get();
        if (uid != null && entitlements.of(uid).canAccessPremiumExams()) {
            if (open) {
                // Only a real lesson detail request starts a continuation window.
                grantLearningSession(uid, kind, r.id(), now().plusHours(24));
            }
            return;
        }
        if (uid != null && db.sql("""
            SELECT count(*) FROM billing.learning_sessions WHERE user_id=:u AND kind=:k AND content_id=:id AND until_at>:now
            """).param("u", uid).param("k", kind).param("id", r.id()).param("now", now()).query(Integer.class).single() > 0) {
            return;
        }
        throw new ResponseStatusException(
            HttpStatus.FORBIDDEN,
            "Nội dung Premium. Bạn có thể mở khóa 24h bằng Chìa khóa ngày hoặc nâng cấp từ 19.000đ."
        );
    }

    @Override public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        if (!enabled || "OPTIONS".equals(request.getMethod())) return true;
        String path = String.valueOf(request.getAttribute(HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE));
        @SuppressWarnings("unchecked")
        var v = (Map<String, String>) request.getAttribute(HandlerMapping.URI_TEMPLATE_VARIABLES_ATTRIBUTE);
        if (v == null || v.isEmpty()) return true;
        String uid = user(request);
        boolean get = "GET".equals(request.getMethod());
        if (path.startsWith("/api/writing/")) check(uid, "writing", v.get("slug"), false);
        else if (path.startsWith("/api/speaking/")) check(uid, "speaking", v.get("slug"), get);
        else if (path.startsWith("/api/listening/videos/")) check(uid, "video", v.getOrDefault("video", v.get("id")), get);
        else if (v.containsKey("unit")) check(uid, "vocabulary", v.get("book") + "/" + v.get("unit"), get);
        else if (v.containsKey("lesson")) check(uid, "grammar", v.containsKey("book")
            ? v.get("book") + "/" + v.get("lesson") : v.get("lesson"), get);
        else if (path.startsWith("/api/grammar/")) {
            String sql = null, key = null;
            if (v.containsKey("pattern")) {
                sql = "SELECT lesson_id FROM grammar.patterns WHERE id=:id";
                key = v.get("pattern");
            } else {
                String table = path.contains("/mcq/") ? "mcq_questions"
                    : path.contains("/error-spots/") ? "error_spot_questions"
                    : v.containsKey("exerciseId") ? "exercises" : null;
                if (table != null) {
                    sql = "SELECT p.lesson_id FROM grammar." + table + " q JOIN grammar.patterns p ON p.id=q.pattern_id WHERE q.id=:id";
                    key = v.getOrDefault("exerciseId", v.get("id"));
                }
            }
            if (sql != null && key != null) {
                check(uid, "grammar", db.sql(sql).param("id", key).query(String.class).optional().orElse(null), false);
            }
        }
        return true;
    }
}
