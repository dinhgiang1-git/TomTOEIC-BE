package com.tomtoeic.leaderboard;

import java.time.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.leaderboard.LeaderboardModels.*;

@Service
@Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class LeaderboardService {
    private static final int TOP_LIMIT = 15;
    private static final int MAX_CACHE_ENTRIES = 8;
    private static final String BASE="""
        WITH ordered_days AS (
            SELECT user_id,activity_date,activity_date-CAST(ROW_NUMBER() OVER(PARTITION BY user_id ORDER BY activity_date) AS integer) AS day_group
            FROM leaderboard.activity_days WHERE activity_date<=:today
        ), chains AS (
            SELECT user_id,max(activity_date) AS last_day,count(*) AS days FROM ordered_days GROUP BY user_id,day_group
        ), streaks AS (
            SELECT user_id,days FROM chains WHERE last_day=:today OR last_day=:yesterday
        ), points AS (
            SELECT user_id,count(*) AS total_points FROM leaderboard.awards GROUP BY user_id
        ), participants AS (
            SELECT u.id AS user_id,u.display_name,u.avatar_url,p.total_points,coalesce(s.days,0) AS current_streak
            FROM auth.users u JOIN points p ON p.user_id=u.id LEFT JOIN streaks s ON s.user_id=u.id WHERE u.deactivated_at IS NULL
        )
        """;

    private final JdbcClient db;
    private final Clock clock;
    private final Duration cacheTtl;
    private final ConcurrentHashMap<String, CachedSnapshot> snapshotCache = new ConcurrentHashMap<>();

    @Autowired
    public LeaderboardService(
        JdbcClient db,
        @Qualifier("leaderboardClock") Clock clock,
        @Value("${app.leaderboard.cache-ttl:30s}") Duration cacheTtl
    ) {
        this.db = db;
        this.clock = clock;
        this.cacheTtl = cacheTtl == null ? Duration.ZERO : cacheTtl;
    }

    public LeaderboardService(JdbcClient db, @Qualifier("leaderboardClock") Clock clock) {
        this(db, clock, Duration.ZERO);
    }

    public void invalidateCache() {
        snapshotCache.clear();
    }

    public Board board(String type, String user) {
        if (!Set.of("points","streak").contains(type)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"type phải là points hoặc streak.");
        }
        Instant now = clock.instant();
        LocalDate today = now.atZone(LearningRewards.STUDY_ZONE).toLocalDate();
        boolean cacheEnabled = !cacheTtl.isZero() && !cacheTtl.isNegative();
        String cacheKey = type + ":" + today;

        if (cacheEnabled) {
            CachedSnapshot cached = snapshotCache.get(cacheKey);
            if (cached != null && now.isBefore(cached.expiresAt())) {
                Entry me = resolveSelfFromCache(type, today, user, cached);
                return new Board(type, LearningRewards.STUDY_ZONE.getId(), today, cached.totalParticipants(), cached.top(), me);
            }
        }

        String order = orderClause(type);
        String ranked = BASE + ", ranked AS (SELECT ROW_NUMBER() OVER(ORDER BY " + order + ") AS rank,user_id,display_name,avatar_url,total_points,current_streak FROM participants) ";
        // Count before filtering: top entries and self (even outside the cutoff) come from one consistent ranking scan.
        var rows = params(ranked + ", counted AS (SELECT ranked.*,COUNT(*) OVER() AS total_participants FROM ranked) SELECT * FROM counted WHERE rank<=:topLimit OR user_id=:user ORDER BY rank", today)
            .param("topLimit", TOP_LIMIT)
            .param("user", user, java.sql.Types.VARCHAR)
            .query(RankedEntry.class)
            .list();
        long total = rows.isEmpty() ? 0 : rows.getFirst().totalParticipants();
        List<Entry> top = rows.stream().filter(r -> r.rank() <= TOP_LIMIT).map(RankedEntry::entry).toList();
        if (cacheEnabled) {
            if (snapshotCache.size() >= MAX_CACHE_ENTRIES) {
                snapshotCache.entrySet().removeIf(e -> !now.isBefore(e.getValue().expiresAt()));
                if (snapshotCache.size() >= MAX_CACHE_ENTRIES) {
                    snapshotCache.clear();
                }
            }
            snapshotCache.put(cacheKey, new CachedSnapshot(now.plus(cacheTtl), total, List.copyOf(top)));
        }

        Entry me = null;
        if (user != null) {
            me = rows.stream().filter(r -> r.userId().equals(user)).map(RankedEntry::entry).findFirst().orElse(null);
            if (me == null) {
                me = zeroEntryForActiveUser(user);
            }
        }
        return new Board(type, LearningRewards.STUDY_ZONE.getId(), today, total, top, me);
    }

    private Entry resolveSelfFromCache(String type, LocalDate today, String user, CachedSnapshot cached) {
        if (user == null) return null;
        for (Entry entry : cached.top()) {
            if (entry.userId().equals(user)) return entry;
        }
        if (cached.totalParticipants() <= TOP_LIMIT) {
            return zeroEntryForActiveUser(user);
        }
        String order = orderClause(type);
        String ranked = BASE + ", ranked AS (SELECT ROW_NUMBER() OVER(ORDER BY " + order + ") AS rank,user_id,display_name,avatar_url,total_points,current_streak FROM participants) ";
        Entry rankedSelf = params(ranked + "SELECT rank,user_id,display_name,avatar_url,total_points,current_streak FROM ranked WHERE user_id=:user", today)
            .param("user", user, java.sql.Types.VARCHAR)
            .query((rs, i) -> new Entry(
                rs.getLong("rank"),
                rs.getString("user_id"),
                rs.getString("display_name"),
                rs.getString("avatar_url"),
                rs.getLong("total_points"),
                rs.getLong("current_streak")
            ))
            .optional()
            .orElse(null);
        return rankedSelf != null ? rankedSelf : zeroEntryForActiveUser(user);
    }

    private Entry zeroEntryForActiveUser(String user) {
        return db.sql("SELECT id AS user_id,display_name,avatar_url FROM auth.users WHERE id=:user AND deactivated_at IS NULL")
            .param("user", user)
            .query((rs, i) -> new Entry(null, rs.getString("user_id"), rs.getString("display_name"), rs.getString("avatar_url"), 0, 0))
            .optional()
            .orElse(null);
    }

    private static String orderClause(String type) {
        return type.equals("points")
            ? "total_points DESC,current_streak DESC,user_id ASC"
            : "current_streak DESC,total_points DESC,user_id ASC";
    }

    private JdbcClient.StatementSpec params(String sql, LocalDate today) {
        return db.sql(sql).param("today", today).param("yesterday", today.minusDays(1));
    }

    private record RankedEntry(long rank, String userId, String displayName, String avatarUrl, long totalPoints, long currentStreak, long totalParticipants) {
        Entry entry() { return new Entry(rank, userId, displayName, avatarUrl, totalPoints, currentStreak); }
    }

    private record CachedSnapshot(Instant expiresAt, long totalParticipants, List<Entry> top) {}
}
