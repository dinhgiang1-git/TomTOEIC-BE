package com.tomtoeic.analytics;

import com.tomtoeic.leaderboard.LearningRewards;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.analytics.LearningEventModels.*;

@Service
@Transactional(readOnly=true,isolation=Isolation.REPEATABLE_READ)
public class AnalyticsSummaryService {
    private final JdbcClient db;private final Clock clock;
    public AnalyticsSummaryService(JdbcClient db,@Qualifier("learningClock") Clock clock) {this.db=db;this.clock=clock;}
    private record Counts(String domain,long eventCount,long gradedCount,long correctCount,long trackedDurationMs,long timedEventCount) {}
    private record SkillCounts(String domain,String skillTag,long gradedCount,long correctCount) {}
    private static final String FILTER=" WHERE user_id=:user AND occurred_at>=:from AND occurred_at<=:until ";
    public Summary summary(String user,int days) {
        if(days<1 || days>365) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"days phải từ1 đến365.");
        Instant now=clock.instant();LocalDate today=now.atZone(LearningRewards.STUDY_ZONE).toLocalDate(),from=today.minusDays(days-1L);
        var domainRows=params("SELECT domain,count(*) AS event_count,count(is_correct) AS graded_count,sum(CASE WHEN is_correct=true THEN 1 ELSE 0 END) AS correct_count,coalesce(sum(CAST(duration_ms AS bigint)),0) AS tracked_duration_ms,count(duration_ms) AS timed_event_count FROM analytics.learning_events"+FILTER+"GROUP BY domain",user,from,now).query(Counts.class).list();
        Map<String,Counts> byDomain=new HashMap<>();domainRows.forEach(row -> byDomain.put(row.domain(),row));List<DomainStats> domains=new ArrayList<>();
        for(var domain:Domain.values()) {var row=byDomain.getOrDefault(domain.name(),new Counts(domain.name(),0,0,0,0,0));domains.add(new DomainStats(domain.name(),row.eventCount(),row.gradedCount(),row.correctCount(),percent(row.correctCount(),row.gradedCount()),row.trackedDurationMs(),row.timedEventCount()));}
        var skills=params("SELECT domain,skill_tag,count(is_correct) AS graded_count,sum(CASE WHEN is_correct=true THEN 1 ELSE 0 END) AS correct_count FROM analytics.learning_events"+FILTER+"AND skill_tag IS NOT NULL GROUP BY domain,skill_tag HAVING count(is_correct)>=3 AND sum(CASE WHEN is_correct=true THEN 1 ELSE 0 END)<count(is_correct) ORDER BY CAST(sum(CASE WHEN is_correct=true THEN 1 ELSE 0 END) AS double precision)/count(is_correct),count(is_correct) DESC,skill_tag,domain LIMIT 5",user,from,now).query(SkillCounts.class).list();
        long events=domains.stream().mapToLong(DomainStats::eventCount).sum(),graded=domains.stream().mapToLong(DomainStats::gradedCount).sum(),correct=domains.stream().mapToLong(DomainStats::correctCount).sum(),duration=domains.stream().mapToLong(DomainStats::trackedDurationMs).sum(),timed=domains.stream().mapToLong(DomainStats::timedEventCount).sum();
        return new Summary(days,LearningRewards.STUDY_ZONE.getId(),from,today,now,events,graded,correct,percent(correct,graded),duration,timed,Math.round(duration/600.0)/100.0,events==0?0:percent(timed,events),List.copyOf(domains),3,skills.stream().map(s -> new WeakSkill(s.domain(),s.skillTag(),s.gradedCount(),s.correctCount(),percent(s.correctCount(),s.gradedCount()))).toList());
    }
    private JdbcClient.StatementSpec params(String sql,String user,LocalDate from,Instant until) {return db.sql(sql).param("user",user).param("from",from.atStartOfDay(LearningRewards.STUDY_ZONE).toOffsetDateTime()).param("until",until.atOffset(ZoneOffset.UTC));}
    private static Double percent(long numerator,long denominator) {return denominator==0?null:Math.round(10000.0*numerator/denominator)/100.0;}
}
