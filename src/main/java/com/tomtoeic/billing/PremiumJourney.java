package com.tomtoeic.billing;

import com.tomtoeic.analytics.AnalyticsSummaryService;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/billing")
public class PremiumJourney {
    public enum Source { grammar, vocabulary, exam, video, writing, speaking, workplace, coach, direct }
    public record Offer(String variant, Integer target, String domain, Long correct, Long attempts) {}
    private static final String EXPERIMENT="benefits-v1";
    private final JdbcClient db;
    private final Clock clock;
    private final EntitlementService access;
    private final PaymentGateway gateway;
    private final AnalyticsSummaryService analytics;
    private final StudyCoach coach;


    public PremiumJourney(JdbcClient db,@Qualifier("learningClock") Clock clock,EntitlementService access,
            PaymentGateway gateway,AnalyticsSummaryService analytics,StudyCoach coach) {
        this.db=db;
        this.clock=clock;
        this.access=access;
        this.gateway=gateway;
        this.analytics=analytics;
        this.coach=coach;

    }

    private Integer target(String user) {
        return db.sql("SELECT target_score FROM assessment.study_plans WHERE user_id=:u AND active=true")
            .param("u",user).query(Integer.class).optional().orElse(null);
    }

    @PostMapping("/visit")
    @Transactional
    public Offer visit(@AuthenticationPrincipal Jwt jwt,@RequestParam Source source) {
        String user=jwt.getSubject();
        String role=db.sql("SELECT role FROM auth.users WHERE id=:u FOR UPDATE")
            .param("u",user).query(String.class).single();
        if(!"USER".equals(role) || access.of(user).canAccessPremiumExams())
            return new Offer("A",null,null,null,null);
        boolean stub=gateway.isStubMode();
        String variant=AiUsage.digest(EXPERIMENT+"|"+user).charAt(0)<'8' ? "A":"B";
        db.sql("""
            INSERT INTO billing.premium_visits(user_id,experiment,variant,source,stub,visited_at)
            SELECT :u,:exp,:variant,:source,:stub,:at WHERE NOT EXISTS (
                SELECT 1 FROM billing.premium_visits WHERE user_id=:u AND experiment=:exp AND stub=:stub)
            """).param("u",user).param("exp",EXPERIMENT).param("variant",variant)
            .param("source",source.name()).param("stub",stub).param("at",clock.instant().atOffset(ZoneOffset.UTC)).update();
        if(variant.equals("A")) return new Offer(variant,null,null,null,null);
        var skill=analytics.summary(user,30).weakSkills().stream().findFirst().orElse(null);
        return new Offer(variant,target(user),skill==null?null:skill.domain(),
            skill==null?null:skill.correctCount(),skill==null?null:skill.gradedCount());
    }

    @GetMapping("/coach")
    public StudyCoach.Advice analyse(@AuthenticationPrincipal Jwt jwt) {
        String user=jwt.getSubject();
        if(!access.of(user).canAccessPremiumExams()) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        var skills=analytics.summary(user,30).weakSkills();
        if(skills.isEmpty()) throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_ENTITY);
        return coach.analyse(skills,target(user));
    }
}
