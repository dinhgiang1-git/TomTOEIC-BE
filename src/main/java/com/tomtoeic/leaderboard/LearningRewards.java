package com.tomtoeic.leaderboard;

import com.github.f4b6a3.ulid.UlidCreator;
import java.time.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.leaderboard.LeaderboardModels.Kind;

@Service
public class LearningRewards {
    public static final ZoneId STUDY_ZONE=ZoneId.of("Asia/Ho_Chi_Minh");
    private final JdbcClient db;
    private final Clock clock;
    public LearningRewards(JdbcClient db,@Qualifier("leaderboardClock") Clock clock) {this.db=db;this.clock=clock;}
    // Only called after server grading returns correct; never exposed as a score-writing endpoint.
    @Transactional
    public int verifiedCorrect(String user,Kind kind,String contentId) {
        if (user==null) return 0;
        // Serialize concurrent correct answers/retries for this user, including initial inserts.
        if (db.sql("SELECT id FROM auth.users WHERE id=:id AND deactivated_at IS NULL FOR UPDATE").param("id",user).query(String.class).optional().isEmpty()) return 0;
        Instant now=clock.instant();LocalDate today=now.atZone(STUDY_ZONE).toLocalDate();
        int awarded=0;
        if (db.sql("SELECT count(*) FROM leaderboard.awards WHERE user_id=:user AND kind=:kind AND content_id=:content")
            .param("user",user).param("kind",kind.name()).param("content",contentId).query(Long.class).single()==0) {
            db.sql("INSERT INTO leaderboard.awards(id,user_id,kind,content_id,earned_at,earned_on) VALUES(:id,:user,:kind,:content,:now,:today)")
                .param("id",id()).param("user",user).param("kind",kind.name()).param("content",contentId)
                .param("now",now.atOffset(ZoneOffset.UTC)).param("today",today).update();awarded=1;
        }
        if (db.sql("SELECT count(*) FROM leaderboard.activity_days WHERE user_id=:user AND activity_date=:day").param("user",user).param("day",today).query(Long.class).single()==0)
            db.sql("INSERT INTO leaderboard.activity_days(id,user_id,activity_date,first_verified_at) VALUES(:id,:user,:day,:now)")
                .param("id",id()).param("user",user).param("day",today).param("now",now.atOffset(ZoneOffset.UTC)).update();
        return awarded;
    }
    private static String id() {return UlidCreator.getMonotonicUlid().toString();}
}
