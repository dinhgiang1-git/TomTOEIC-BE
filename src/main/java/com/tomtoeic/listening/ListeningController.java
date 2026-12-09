package com.tomtoeic.listening;

import jakarta.validation.Valid;
import com.tomtoeic.leaderboard.*;
import com.tomtoeic.analytics.*;
import static com.tomtoeic.analytics.LearningEventModels.*;
import java.util.Map;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import static com.tomtoeic.listening.ListeningModels.*;

@RestController
@RequestMapping("/api/listening")
public class ListeningController {
    private final ListeningContentService content;
    private final ListeningProgressService progress;
    private final LearningRewards rewards;
    private final LearningEventService events;
    public ListeningController(ListeningContentService content,ListeningProgressService progress,LearningRewards rewards,LearningEventService events) {this.content=content;this.progress=progress;this.rewards=rewards;this.events=events;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping("/channels") public List<Channel> channels() {return content.channels();}
    @GetMapping("/lessons") public Page<Lesson> lessons(@RequestParam(required=false) String channel,@RequestParam(required=false) String level,
        @RequestParam(defaultValue="") String q,@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return content.lessons(channel,level,q,page,size);}
    @GetMapping("/lessons/{lesson}") public Detail detail(@PathVariable String lesson) {return content.detail(lesson);}
    @PostMapping("/lessons/{lesson}/segments/{segment}/check") public Check check(@PathVariable String lesson,@PathVariable String segment,@Valid @RequestBody CheckInput input,@AuthenticationPrincipal Jwt jwt) {
        Check result=content.check(lesson,segment,input);
        if (result.correct()) rewards.verifiedCorrect(jwt==null ? null : jwt.getSubject(),LeaderboardModels.Kind.VOCABULARY,segment);
        events.record(EventInput.graded(jwt==null?null:jwt.getSubject(),Type.LISTENING_CHECK,Domain.LISTENING,segment,"listening_dictation",result.correct(),input.durationMs(),Map.of("mode","dictation","lessonId",lesson)));
        return result;
    }
    @PostMapping("/lessons/{lesson}/segments/{segment}/reveal") public Reveal reveal(@PathVariable String lesson,@PathVariable String segment,@Valid @RequestBody RevealInput input) {return content.reveal(lesson,segment,input.contentVersion());}
    @GetMapping("/me/lessons/{lesson}/progress") public Progress get(@AuthenticationPrincipal Jwt jwt,@PathVariable String lesson) {return progress.get(jwt.getSubject(),lesson);}
    @PutMapping("/me/lessons/{lesson}/progress") public Progress put(@AuthenticationPrincipal Jwt jwt,@PathVariable String lesson,@Valid @RequestBody ProgressInput input) {return progress.put(jwt.getSubject(),lesson,input);}
}
