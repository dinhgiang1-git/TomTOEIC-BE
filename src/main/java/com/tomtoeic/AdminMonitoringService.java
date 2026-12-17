package com.tomtoeic;

import com.tomtoeic.common.DatabaseDialect;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AdminMonitoringService {
    private static final Logger log = LoggerFactory.getLogger(AdminMonitoringService.class);
    private static final ZoneId MONITOR_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final JdbcClient db;
    private final Clock clock;
    private final DatabaseDialect dialect;

    public AdminMonitoringService(
        JdbcClient db,
        @Qualifier("learningClock") Clock clock,
        DatabaseDialect dialect
    ) {
        this.db = db;
        this.clock = clock;
        this.dialect = dialect;
    }

    public MonitoringSnapshot snapshot(int rawDays) {
        int days = Math.max(1, Math.min(365, rawDays));
        Instant now = clock.instant();
        OffsetDateTime nowTs = now.atOffset(ZoneOffset.UTC);
        LocalDate todayLocal = now.atZone(MONITOR_ZONE).toLocalDate();
        LocalDate startLocal = todayLocal.minusDays(days - 1L);
        OffsetDateTime sinceWindow = startLocal.atStartOfDay(MONITOR_ZONE).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);
        OffsetDateTime sinceWeek = now.minus(Duration.ofDays(7)).atOffset(ZoneOffset.UTC);
        OffsetDateTime sinceToday = todayLocal.atStartOfDay(MONITOR_ZONE).toOffsetDateTime().withOffsetSameInstant(ZoneOffset.UTC);

        AccountSummary accounts = loadAccountSummary(nowTs, sinceWindow, sinceWeek);
        EngagementSummary engagement = loadEngagementSummary(sinceToday, sinceWeek, sinceWindow);
        List<DailyPoint> dailySeries = loadDailySeries(startLocal, days, sinceWindow);
        List<DomainActivity> domainActivity = loadDomainActivity(sinceWindow);
        ContentInventory contentInventory = loadContentInventory();
        List<RecentOrder> recentOrders = loadRecentOrders();
        List<TopLearner> topLearners = loadTopLearners(nowTs, sinceWindow);

        return new MonitoringSnapshot(
            days,
            nowTs,
            accounts,
            engagement,
            dailySeries,
            domainActivity,
            contentInventory,
            recentOrders,
            topLearners
        );
    }

    private String localDayExpr(String column) {
        return dialect.postgres()
            ? "TO_CHAR(" + column + " AT TIME ZONE 'Asia/Ho_Chi_Minh', 'YYYY-MM-DD')"
            : "FORMATDATETIME(" + column + ", 'yyyy-MM-dd', 'en', 'Asia/Ho_Chi_Minh')";
    }

    private AccountSummary loadAccountSummary(OffsetDateTime now, OffsetDateTime sinceWindow, OffsetDateTime sinceWeek) {
        record RawCounts(long total, long newInWindow, long newThisWeek, long googleLinked, long deactivated) {}
        RawCounts raw = db.sql("""
            SELECT COUNT(*) AS total,
                   COUNT(CASE WHEN created_at >= :since_window THEN 1 END) AS new_in_window,
                   COUNT(CASE WHEN created_at >= :since_week THEN 1 END) AS new_this_week,
                   COUNT(CASE WHEN google_subject IS NOT NULL THEN 1 END) AS google_linked,
                   COUNT(CASE WHEN deactivated_at IS NOT NULL THEN 1 END) AS deactivated
            FROM auth.users
            """)
            .param("since_window", sinceWindow)
            .param("since_week", sinceWeek)
            .query(RawCounts.class)
            .single();

        long activeSessions = db.sql("""
            SELECT COUNT(DISTINCT s.user_id)
            FROM auth.sessions s
            JOIN auth.users u ON u.id = s.user_id
            WHERE s.revoked_at IS NULL AND s.expires_at > :now AND u.deactivated_at IS NULL
            """)
            .param("now", now)
            .query(Long.class)
            .single();

        long activePremium = safeLong("active_premium", """
            SELECT COUNT(DISTINCT user_id)
            FROM billing.subscriptions
            WHERE status = 'ACTIVE' AND starts_at <= :now AND ends_at > :now
            """, Map.of("now", now));

        return new AccountSummary(
            raw.total(),
            raw.newInWindow(),
            raw.newThisWeek(),
            raw.googleLinked(),
            raw.deactivated(),
            activeSessions,
            activePremium
        );
    }

    private EngagementSummary loadEngagementSummary(
        OffsetDateTime sinceToday,
        OffsetDateTime sinceWeek,
        OffsetDateTime sinceWindow
    ) {
        long dau = safeLong("dau", """
            SELECT COUNT(DISTINCT user_id)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceToday));

        long wau = safeLong("wau", """
            SELECT COUNT(DISTINCT user_id)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceWeek));

        long activeInWindow = safeLong("active_in_window", """
            SELECT COUNT(DISTINCT user_id)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceWindow));

        long totalEvents = safeLong("total_events", """
            SELECT COUNT(*)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceWindow));

        long examAttempts = safeLong("exam_attempts", """
            SELECT COUNT(*)
            FROM exam.attempts
            WHERE started_at >= :since
            """, Map.of("since", sinceWindow));

        long writingAttempts = safeLong("writing_attempts", """
            SELECT COUNT(*)
            FROM writing.attempts
            WHERE started_at >= :since
            """, Map.of("since", sinceWindow));

        long speakingAttempts = safeLong("speaking_attempts", """
            SELECT COUNT(*)
            FROM speaking.attempts
            WHERE created_at >= :since
            """, Map.of("since", sinceWindow));

        long workplaceSessions = safeLong("workplace_sessions", """
            SELECT COUNT(*)
            FROM workplace.sessions
            WHERE created_at >= :since
            """, Map.of("since", sinceWindow));

        return new EngagementSummary(
            dau,
            wau,
            activeInWindow,
            totalEvents,
            examAttempts,
            writingAttempts,
            speakingAttempts,
            workplaceSessions
        );
    }

    private List<DailyPoint> loadDailySeries(LocalDate startLocal, int days, OffsetDateTime sinceWindow) {
        Map<LocalDate, long[]> buckets = new LinkedHashMap<>();
        // index 0: signups, 1: activeLearners, 2: learningEvents, 3: paidOrders, 4: revenueVnd
        for (int i = 0; i < days; i++) {
            buckets.put(startLocal.plusDays(i), new long[5]);
        }

        // Signups aggregated in SQL by local day
        try {
            String dayExpr = localDayExpr("created_at");
            record SignupBucket(String dayKey, long count) {}
            List<SignupBucket> rows = db.sql(
                "SELECT " + dayExpr + " AS day_key, COUNT(*) AS cnt "
                    + "FROM auth.users WHERE created_at >= :since GROUP BY " + dayExpr
            )
                .param("since", sinceWindow)
                .query((rs, rowNum) -> new SignupBucket(rs.getString("day_key"), rs.getLong("cnt")))
                .list();
            for (SignupBucket row : rows) {
                LocalDate day = parseDayKey(row.dayKey());
                long[] b = day == null ? null : buckets.get(day);
                if (b != null) b[0] = row.count();
            }
        } catch (DataAccessException e) {
            log.warn("Admin monitoring daily signups query failed: {}", e.getMessage());
        }

        // Learning events & daily active learners aggregated in SQL by local day
        try {
            String dayExpr = localDayExpr("occurred_at");
            record EventBucket(String dayKey, long events, long learners) {}
            List<EventBucket> rows = db.sql(
                "SELECT " + dayExpr + " AS day_key, COUNT(*) AS events_cnt, COUNT(DISTINCT user_id) AS learners_cnt "
                    + "FROM analytics.learning_events WHERE occurred_at >= :since GROUP BY " + dayExpr
            )
                .param("since", sinceWindow)
                .query((rs, rowNum) -> new EventBucket(
                    rs.getString("day_key"),
                    rs.getLong("events_cnt"),
                    rs.getLong("learners_cnt")
                ))
                .list();
            for (EventBucket row : rows) {
                LocalDate day = parseDayKey(row.dayKey());
                long[] b = day == null ? null : buckets.get(day);
                if (b != null) {
                    b[1] = row.learners();
                    b[2] = row.events();
                }
            }
        } catch (DataAccessException e) {
            log.warn("Admin monitoring daily learning events query failed: {}", e.getMessage());
        }

        // Paid orders & revenue aggregated in SQL by local day
        try {
            String dayExpr = localDayExpr("paid_at");
            record OrderBucket(String dayKey, long orders, long revenueVnd) {}
            List<OrderBucket> rows = db.sql(
                "SELECT " + dayExpr + " AS day_key, COUNT(*) AS orders_cnt, COALESCE(SUM(amount_vnd), 0) AS revenue_vnd "
                    + "FROM billing.orders WHERE status = 'PAID' AND paid_at >= :since GROUP BY " + dayExpr
            )
                .param("since", sinceWindow)
                .query((rs, rowNum) -> new OrderBucket(
                    rs.getString("day_key"),
                    rs.getLong("orders_cnt"),
                    rs.getLong("revenue_vnd")
                ))
                .list();
            for (OrderBucket row : rows) {
                LocalDate day = parseDayKey(row.dayKey());
                long[] b = day == null ? null : buckets.get(day);
                if (b != null) {
                    b[3] = row.orders();
                    b[4] = row.revenueVnd();
                }
            }
        } catch (DataAccessException e) {
            log.warn("Admin monitoring daily paid orders query failed: {}", e.getMessage());
        }

        List<DailyPoint> series = new ArrayList<>(days);
        for (Map.Entry<LocalDate, long[]> entry : buckets.entrySet()) {
            long[] b = entry.getValue();
            series.add(new DailyPoint(
                entry.getKey().toString(),
                b[0],
                b[1],
                b[2],
                b[3],
                b[4]
            ));
        }
        return series;
    }

    private static LocalDate parseDayKey(String raw) {
        if (raw == null || raw.isBlank()) return null;
        try {
            return LocalDate.parse(raw.trim());
        } catch (Exception ex) {
            return null;
        }
    }

    private List<DomainActivity> loadDomainActivity(OffsetDateTime sinceWindow) {
        try {
            return db.sql("""
                SELECT domain,
                       COUNT(*) AS events,
                       COUNT(DISTINCT user_id) AS learners,
                       COUNT(CASE WHEN is_correct = true THEN 1 END) AS correct_count,
                       COUNT(CASE WHEN is_correct IS NOT NULL THEN 1 END) AS graded_count
                FROM analytics.learning_events
                WHERE occurred_at >= :since
                GROUP BY domain
                ORDER BY events DESC, domain ASC
                """)
                .param("since", sinceWindow)
                .query((rs, i) -> {
                    long graded = rs.getLong("graded_count");
                    long correct = rs.getLong("correct_count");
                    Integer accuracyPct = graded > 0 ? (int) Math.round((correct * 100.0) / graded) : null;
                    return new DomainActivity(
                        rs.getString("domain"),
                        rs.getLong("events"),
                        rs.getLong("learners"),
                        accuracyPct
                    );
                })
                .list();
        } catch (DataAccessException e) {
            log.warn("Admin monitoring domain activity query failed: {}", e.getMessage());
            return List.of();
        }
    }

    private ContentInventory loadContentInventory() {
        return new ContentInventory(
            safeLong("vocab_books", "SELECT COUNT(*) FROM vocabulary.books", Map.of()),
            safeLong("vocab_words", "SELECT COUNT(*) FROM vocabulary.words", Map.of()),
            safeLong("grammar_books", "SELECT COUNT(*) FROM grammar.books", Map.of()),
            safeLong("grammar_patterns", "SELECT COUNT(*) FROM grammar.patterns", Map.of()),
            safeLong("grammar_exercises", "SELECT COUNT(*) FROM grammar.exercises", Map.of()),
            safeLong("grammar_mcq", "SELECT COUNT(*) FROM grammar.mcq_questions WHERE published = true", Map.of()),
            safeLong("listening_videos", "SELECT COUNT(*) FROM listening.videos", Map.of()),
            safeLong("listening_cues", "SELECT COUNT(*) FROM listening.video_cues WHERE active = true", Map.of()),
            safeLong("listening_video_flags", "SELECT COUNT(*) FROM listening.video_cue_flags", Map.of())
                + safeLong("listening_audio_flags", "SELECT COUNT(*) FROM listening.audio_cue_flags", Map.of()),
            safeLong("exam_tests_published", "SELECT COUNT(*) FROM exam.tests WHERE published = true AND archived_at IS NULL", Map.of()),
            safeLong("exam_tests_total", "SELECT COUNT(*) FROM exam.tests WHERE archived_at IS NULL", Map.of()),
            safeLong("exam_questions", "SELECT COUNT(*) FROM exam.questions", Map.of()),
            safeLong("writing_prompts", "SELECT COUNT(*) FROM writing.prompts WHERE published = true AND archived_at IS NULL", Map.of()),
            safeLong("speaking_prompts", "SELECT COUNT(*) FROM speaking.prompts WHERE published = true", Map.of()),
            safeLong("workplace_scenarios", "SELECT COUNT(*) FROM workplace.scenarios WHERE active = true", Map.of()),
            safeLong("diagnostic_questions", "SELECT COUNT(*) FROM assessment.diagnostic_questions WHERE active = true AND archived_at IS NULL", Map.of())
        );
    }

    private List<RecentOrder> loadRecentOrders() {
        try {
            return db.sql("""
                SELECT o.id,
                       o.user_id,
                       u.display_name,
                       u.email,
                       o.plan_code,
                       p.name_vi AS plan_name_vi,
                       o.amount_vnd,
                       o.provider,
                       o.status,
                       o.paid_at,
                       o.created_at
                FROM billing.orders o
                JOIN auth.users u ON u.id = o.user_id
                LEFT JOIN billing.plans p ON p.code = o.plan_code
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT 10
                """)
                .query((rs, i) -> new RecentOrder(
                    rs.getString("id"),
                    rs.getString("user_id"),
                    rs.getString("display_name"),
                    rs.getString("email"),
                    rs.getString("plan_code"),
                    rs.getString("plan_name_vi") != null ? rs.getString("plan_name_vi") : rs.getString("plan_code"),
                    rs.getInt("amount_vnd"),
                    rs.getString("provider"),
                    rs.getString("status"),
                    readOffsetDateTime(rs.getObject("paid_at")),
                    readOffsetDateTime(rs.getObject("created_at"))
                ))
                .list();
        } catch (DataAccessException e) {
            log.warn("Admin monitoring recent orders query failed: {}", e.getMessage());
            return List.of();
        }
    }

    private List<TopLearner> loadTopLearners(OffsetDateTime now, OffsetDateTime sinceWindow) {
        try {
            return db.sql("""
                SELECT u.id AS user_id,
                       u.display_name,
                       u.email,
                       COALESCE((
                           SELECT CASE
                               WHEN MAX(CASE WHEN s.tier = 'INTENSIVE' THEN 2 WHEN s.tier = 'PRO' THEN 1 ELSE 0 END) = 2 THEN 'INTENSIVE'
                               WHEN MAX(CASE WHEN s.tier = 'INTENSIVE' THEN 2 WHEN s.tier = 'PRO' THEN 1 ELSE 0 END) = 1 THEN 'PRO'
                               ELSE 'FREE'
                           END
                           FROM billing.subscriptions s
                           WHERE s.user_id = u.id AND s.status = 'ACTIVE' AND s.starts_at <= :now AND s.ends_at > :now
                       ), 'FREE') AS tier,
                       COUNT(e.id) AS events_count,
                       MAX(e.occurred_at) AS last_active_at
                FROM analytics.learning_events e
                JOIN auth.users u ON u.id = e.user_id
                WHERE e.occurred_at >= :since
                GROUP BY u.id, u.display_name, u.email
                ORDER BY events_count DESC, last_active_at DESC
                LIMIT 6
                """)
                .param("now", now)
                .param("since", sinceWindow)
                .query((rs, i) -> new TopLearner(
                    rs.getString("user_id"),
                    rs.getString("display_name"),
                    rs.getString("email"),
                    rs.getString("tier"),
                    rs.getLong("events_count"),
                    readOffsetDateTime(rs.getObject("last_active_at"))
                ))
                .list();
        } catch (DataAccessException e) {
            log.warn("Admin monitoring top learners query failed: {}", e.getMessage());
            return List.of();
        }
    }

    private long safeLong(String metric, String sql, Map<String, Object> params) {
        try {
            var spec = db.sql(sql);
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                spec = spec.param(entry.getKey(), entry.getValue());
            }
            Long value = spec.query(Long.class).single();
            return value == null ? 0L : value;
        } catch (DataAccessException e) {
            log.warn("Admin monitoring metric '{}' query failed: {}", metric, e.getMessage());
            return 0L;
        }
    }

    static OffsetDateTime readOffsetDateTime(Object raw) {
        if (raw == null) return null;
        if (raw instanceof OffsetDateTime odt) return odt;
        if (raw instanceof Timestamp ts) return ts.toInstant().atOffset(ZoneOffset.UTC);
        if (raw instanceof Instant instant) return instant.atOffset(ZoneOffset.UTC);
        if (raw instanceof java.time.ZonedDateTime zdt) return zdt.toOffsetDateTime();
        if (raw instanceof BigDecimal) return null;
        return OffsetDateTime.parse(raw.toString());
    }

    public record AccountSummary(
        long total,
        long newInWindow,
        long newThisWeek,
        long googleLinked,
        long deactivated,
        long activeSessions,
        long activePremium
    ) {}

    public record EngagementSummary(
        long dau,
        long wau,
        long activeInWindow,
        long totalEvents,
        long examAttempts,
        long writingAttempts,
        long speakingAttempts,
        long workplaceSessions
    ) {}

    public record DailyPoint(
        String date,
        long signups,
        long activeLearners,
        long learningEvents,
        long paidOrders,
        long revenueVnd
    ) {}

    public record DomainActivity(
        String domain,
        long events,
        long learners,
        Integer accuracyPct
    ) {}

    public record ContentInventory(
        long vocabBooks,
        long vocabWords,
        long grammarBooks,
        long grammarPatterns,
        long grammarExercises,
        long grammarMcq,
        long listeningVideos,
        long listeningCues,
        long listeningCueFlags,
        long examTestsPublished,
        long examTestsTotal,
        long examQuestions,
        long writingPromptsPublished,
        long speakingPromptsPublished,
        long workplaceScenariosActive,
        long diagnosticQuestionsActive
    ) {}

    public record RecentOrder(
        String id,
        String userId,
        String displayName,
        String email,
        String planCode,
        String planNameVi,
        int amountVnd,
        String provider,
        String status,
        OffsetDateTime paidAt,
        OffsetDateTime createdAt
    ) {}

    public record TopLearner(
        String userId,
        String displayName,
        String email,
        String tier,
        long eventsCount,
        OffsetDateTime lastActiveAt
    ) {}

    public record MonitoringSnapshot(
        int windowDays,
        OffsetDateTime generatedAt,
        AccountSummary accounts,
        EngagementSummary engagement,
        List<DailyPoint> dailySeries,
        List<DomainActivity> domainActivity,
        ContentInventory contentInventory,
        List<RecentOrder> recentOrders,
        List<TopLearner> topLearners
    ) {}
}
