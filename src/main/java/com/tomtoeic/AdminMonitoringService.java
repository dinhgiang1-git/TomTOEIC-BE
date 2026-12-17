package com.tomtoeic;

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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AdminMonitoringService {
    private static final ZoneId MONITOR_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");

    private final JdbcClient db;
    private final Clock clock;

    public AdminMonitoringService(JdbcClient db, @Qualifier("learningClock") Clock clock) {
        this.db = db;
        this.clock = clock;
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

        long activePremium = safeLong("""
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
        long dau = safeLong("""
            SELECT COUNT(DISTINCT user_id)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceToday));

        long wau = safeLong("""
            SELECT COUNT(DISTINCT user_id)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceWeek));

        long activeInWindow = safeLong("""
            SELECT COUNT(DISTINCT user_id)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceWindow));

        long totalEvents = safeLong("""
            SELECT COUNT(*)
            FROM analytics.learning_events
            WHERE occurred_at >= :since
            """, Map.of("since", sinceWindow));

        long examAttempts = safeLong("""
            SELECT COUNT(*)
            FROM exam.attempts
            WHERE started_at >= :since
            """, Map.of("since", sinceWindow));

        long writingAttempts = safeLong("""
            SELECT COUNT(*)
            FROM writing.attempts
            WHERE started_at >= :since
            """, Map.of("since", sinceWindow));

        long speakingAttempts = safeLong("""
            SELECT COUNT(*)
            FROM speaking.attempts
            WHERE created_at >= :since
            """, Map.of("since", sinceWindow));

        long workplaceSessions = safeLong("""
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
        // index 0: signups, 1: learningEvents, 2: paidOrders, 3: revenueVnd
        Map<LocalDate, java.util.Set<String>> activeUsersByDay = new HashMap<>();
        for (int i = 0; i < days; i++) {
            LocalDate day = startLocal.plusDays(i);
            buckets.put(day, new long[4]);
            activeUsersByDay.put(day, new java.util.HashSet<>());
        }

        // Signups
        try {
            List<OffsetDateTime> signupTimes = db.sql("""
                SELECT created_at FROM auth.users WHERE created_at >= :since
                """)
                .param("since", sinceWindow)
                .query((rs, rowNum) -> readOffsetDateTime(rs.getObject("created_at")))
                .list();
            for (OffsetDateTime ts : signupTimes) {
                if (ts == null) continue;
                LocalDate day = ts.atZoneSameInstant(MONITOR_ZONE).toLocalDate();
                long[] b = buckets.get(day);
                if (b != null) b[0]++;
            }
        } catch (DataAccessException ignored) {}

        // Learning events & daily active learners
        try {
            record EventRow(String userId, OffsetDateTime occurredAt) {}
            List<EventRow> events = db.sql("""
                SELECT user_id, occurred_at FROM analytics.learning_events WHERE occurred_at >= :since
                """)
                .param("since", sinceWindow)
                .query((rs, rowNum) -> new EventRow(rs.getString("user_id"), readOffsetDateTime(rs.getObject("occurred_at"))))
                .list();
            for (EventRow ev : events) {
                if (ev.occurredAt() == null) continue;
                LocalDate day = ev.occurredAt().atZoneSameInstant(MONITOR_ZONE).toLocalDate();
                long[] b = buckets.get(day);
                if (b != null) {
                    b[1]++;
                    activeUsersByDay.get(day).add(ev.userId());
                }
            }
        } catch (DataAccessException ignored) {}

        // Paid orders & revenue
        try {
            record OrderRow(OffsetDateTime paidAt, long amountVnd) {}
            List<OrderRow> orders = db.sql("""
                SELECT paid_at, amount_vnd
                FROM billing.orders
                WHERE status = 'PAID' AND paid_at >= :since
                """)
                .param("since", sinceWindow)
                .query((rs, rowNum) -> new OrderRow(readOffsetDateTime(rs.getObject("paid_at")), rs.getLong("amount_vnd")))
                .list();
            for (OrderRow o : orders) {
                if (o.paidAt() == null) continue;
                LocalDate day = o.paidAt().atZoneSameInstant(MONITOR_ZONE).toLocalDate();
                long[] b = buckets.get(day);
                if (b != null) {
                    b[2]++;
                    b[3] += o.amountVnd();
                }
            }
        } catch (DataAccessException ignored) {}

        List<DailyPoint> series = new ArrayList<>(days);
        for (Map.Entry<LocalDate, long[]> entry : buckets.entrySet()) {
            LocalDate day = entry.getKey();
            long[] b = entry.getValue();
            series.add(new DailyPoint(
                day.toString(),
                b[0],
                activeUsersByDay.get(day).size(),
                b[1],
                b[2],
                b[3]
            ));
        }
        return series;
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
            return List.of();
        }
    }

    private ContentInventory loadContentInventory() {
        return new ContentInventory(
            safeLong("SELECT COUNT(*) FROM vocabulary.books", Map.of()),
            safeLong("SELECT COUNT(*) FROM vocabulary.words", Map.of()),
            safeLong("SELECT COUNT(*) FROM grammar.books", Map.of()),
            safeLong("SELECT COUNT(*) FROM grammar.patterns", Map.of()),
            safeLong("SELECT COUNT(*) FROM grammar.exercises", Map.of()),
            safeLong("SELECT COUNT(*) FROM grammar.mcq_questions WHERE published = true", Map.of()),
            safeLong("SELECT COUNT(*) FROM listening.videos", Map.of()),
            safeLong("SELECT COUNT(*) FROM listening.video_cues WHERE active = true", Map.of()),
            safeLong("SELECT COUNT(*) FROM listening.video_cue_flags", Map.of())
                + safeLong("SELECT COUNT(*) FROM listening.audio_cue_flags", Map.of()),
            safeLong("SELECT COUNT(*) FROM exam.tests WHERE published = true AND archived_at IS NULL", Map.of()),
            safeLong("SELECT COUNT(*) FROM exam.tests WHERE archived_at IS NULL", Map.of()),
            safeLong("SELECT COUNT(*) FROM exam.questions", Map.of()),
            safeLong("SELECT COUNT(*) FROM writing.prompts WHERE published = true AND archived_at IS NULL", Map.of()),
            safeLong("SELECT COUNT(*) FROM speaking.prompts WHERE published = true", Map.of()),
            safeLong("SELECT COUNT(*) FROM workplace.scenarios WHERE active = true", Map.of()),
            safeLong("SELECT COUNT(*) FROM assessment.diagnostic_questions WHERE active = true AND archived_at IS NULL", Map.of())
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
            return List.of();
        }
    }

    private long safeLong(String sql, Map<String, Object> params) {
        try {
            var spec = db.sql(sql);
            for (Map.Entry<String, Object> entry : params.entrySet()) {
                spec = spec.param(entry.getKey(), entry.getValue());
            }
            Long value = spec.query(Long.class).single();
            return value == null ? 0L : value;
        } catch (DataAccessException e) {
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
