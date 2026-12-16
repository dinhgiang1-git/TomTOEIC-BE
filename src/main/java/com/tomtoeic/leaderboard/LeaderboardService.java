package com.tomtoeic.leaderboard;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.leaderboard.LeaderboardModels.*;

@Service
@Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class LeaderboardService {
    private final JdbcClient db;private final Clock clock;
    public LeaderboardService(JdbcClient db,@Qualifier("leaderboardClock") Clock clock) {this.db=db;this.clock=clock;}
    private static final int TOP_LIMIT = 15;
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
    public Board board(String type,String user) {
        if (!Set.of("points","streak").contains(type)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"type phải là points hoặc streak.");
        LocalDate today=clock.instant().atZone(LearningRewards.STUDY_ZONE).toLocalDate();
        String order=type.equals("points") ? "total_points DESC,current_streak DESC,user_id ASC" : "current_streak DESC,total_points DESC,user_id ASC";
        String ranked=BASE+", ranked AS (SELECT ROW_NUMBER() OVER(ORDER BY "+order+") AS rank,user_id,display_name,avatar_url,total_points,current_streak FROM participants) ";
        // Count before filtering: top entries and self (even outside the cutoff) come from one consistent ranking scan.
        record RankedEntry(long rank,String userId,String displayName,String avatarUrl,long totalPoints,long currentStreak,long totalParticipants) {
            Entry entry() {return new Entry(rank,userId,displayName,avatarUrl,totalPoints,currentStreak);}
        }
        var rows=params(ranked+", counted AS (SELECT ranked.*,COUNT(*) OVER() AS total_participants FROM ranked) SELECT * FROM counted WHERE rank<=:topLimit OR user_id=:user ORDER BY rank",today)
            .param("topLimit",TOP_LIMIT).param("user",user,java.sql.Types.VARCHAR).query(RankedEntry.class).list();
        long total=rows.isEmpty()?0:rows.getFirst().totalParticipants();
        List<Entry> top=rows.stream().filter(r -> r.rank()<=TOP_LIMIT).map(RankedEntry::entry).toList();
        Entry me=null;
        if (user!=null) {
            me=rows.stream().filter(r -> r.userId().equals(user)).map(RankedEntry::entry).findFirst().orElse(null);
            if (me==null) me=db.sql("SELECT id AS user_id,display_name,avatar_url FROM auth.users WHERE id=:user AND deactivated_at IS NULL")
                .param("user",user).query((rs,i) -> new Entry(null,rs.getString("user_id"),rs.getString("display_name"),rs.getString("avatar_url"),0,0)).optional().orElse(null);
        }
        return new Board(type,LearningRewards.STUDY_ZONE.getId(),today,total,top,me);
    }
    private JdbcClient.StatementSpec params(String sql,LocalDate today) {return db.sql(sql).param("today",today).param("yesterday",today.minusDays(1));}
}
