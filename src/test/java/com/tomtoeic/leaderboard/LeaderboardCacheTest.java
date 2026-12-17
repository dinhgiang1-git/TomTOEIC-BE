package com.tomtoeic.leaderboard;

import com.github.f4b6a3.ulid.UlidCreator;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.annotation.Transactional;
import static org.assertj.core.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
@Sql({"/leaderboard-test.sql"})
@Transactional
class LeaderboardCacheTest {
    @Autowired JdbcClient db;

    private static String id() { return UlidCreator.getMonotonicUlid().toString(); }

    private static Clock mutableClock(AtomicReference<Instant> now) {
        return new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return now.get(); }
        };
    }

    @Test
    void cachesTopSnapshotWithinTtlAndSupportsExplicitInvalidation() {
        AtomicReference<Instant> now = new AtomicReference<>(Instant.parse("2026-12-17T08:00:00Z"));
        Clock clock = mutableClock(now);
        LeaderboardService service = new LeaderboardService(db, clock, Duration.ofSeconds(30));

        String user1 = id();
        String user2 = id();
        db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'User One','hash')")
            .param("id", user1).param("email", UUID.randomUUID() + "@example.com").update();
        db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'User Two','hash')")
            .param("id", user2).param("email", UUID.randomUUID() + "@example.com").update();
        db.sql("INSERT INTO leaderboard.awards(id,user_id,kind,content_id,earned_at,earned_on) VALUES(:id,:u,'GRAMMAR',:c,:at,:on)")
            .param("id", id()).param("u", user1).param("c", id())
            .param("at", now.get().atOffset(ZoneOffset.UTC)).param("on", now.get().atZone(LearningRewards.STUDY_ZONE).toLocalDate()).update();

        var initial = service.board("points", user1);
        assertThat(initial.totalParticipants()).isEqualTo(1);
        assertThat(initial.me().totalPoints()).isEqualTo(1);

        // Insert a second participant directly in DB; within 30s TTL the cached snapshot is served.
        db.sql("INSERT INTO leaderboard.awards(id,user_id,kind,content_id,earned_at,earned_on) VALUES(:id,:u,'GRAMMAR',:c,:at,:on)")
            .param("id", id()).param("u", user2).param("c", id())
            .param("at", now.get().atOffset(ZoneOffset.UTC)).param("on", now.get().atZone(LearningRewards.STUDY_ZONE).toLocalDate()).update();
        assertThat(service.board("points", null).totalParticipants()).isEqualTo(1);

        // Explicit invalidation refreshes immediately.
        service.invalidateCache();
        assertThat(service.board("points", null).totalParticipants()).isEqualTo(2);

        // Insert a third participant and verify TTL expiration refreshes automatically.
        String user3 = id();
        db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,'User Three','hash')")
            .param("id", user3).param("email", UUID.randomUUID() + "@example.com").update();
        db.sql("INSERT INTO leaderboard.awards(id,user_id,kind,content_id,earned_at,earned_on) VALUES(:id,:u,'GRAMMAR',:c,:at,:on)")
            .param("id", id()).param("u", user3).param("c", id())
            .param("at", now.get().atOffset(ZoneOffset.UTC)).param("on", now.get().atZone(LearningRewards.STUDY_ZONE).toLocalDate()).update();
        now.set(now.get().plusSeconds(31));
        assertThat(service.board("points", user3).totalParticipants()).isEqualTo(3);
        assertThat(service.board("points", user3).me().totalPoints()).isEqualTo(1);
    }
}
