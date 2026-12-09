package com.tomtoeic.grammar;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import com.tomtoeic.leaderboard.*;
import com.tomtoeic.analytics.*;
import static com.tomtoeic.analytics.LearningEventModels.*;
import java.math.BigDecimal;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import static com.tomtoeic.grammar.GrammarGradingModels.*;

@RestController
@RequestMapping("/api/grammar/exercises")
public class GrammarGradingController {
    private final GrammarGradingService grading;
    private final LearningRewards rewards;
    private final LearningEventService events;
    public GrammarGradingController(GrammarGradingService grading,LearningRewards rewards,LearningEventService events) {this.grading=grading;this.rewards=rewards;this.events=events;}
    @PostMapping("/{exerciseId}/grade")
    public Result grade(@PathVariable String exerciseId,@Valid @RequestBody Input input,@AuthenticationPrincipal Jwt jwt,HttpServletRequest request,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        Result result=grading.grade(exerciseId,input,jwt==null ? "ip:"+request.getRemoteAddr() : "user:"+jwt.getSubject(),jwt!=null);
        if (result.verdict().equals("correct")) rewards.verifiedCorrect(jwt==null ? null : jwt.getSubject(),LeaderboardModels.Kind.GRAMMAR,exerciseId);
        Boolean correct=result.verdict().equals("unavailable")?null:result.verdict().equals("correct");
        BigDecimal score=correct==null?null:BigDecimal.valueOf(result.verdict().equals("partial")?50:correct?100:0);
        events.record(new EventInput(jwt==null?null:jwt.getSubject(),Type.GRAMMAR_GRADE,Domain.GRAMMAR,exerciseId,"grammar_translation_"+input.language(),correct,score,input.durationMs(),Map.of("mode",result.source(),"source",result.source(),"verdict",result.verdict())));
        return result;
    }
}
