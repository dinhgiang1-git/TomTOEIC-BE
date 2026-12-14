package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.tomtoeic.leaderboard.*;
import com.tomtoeic.analytics.*;
import static com.tomtoeic.analytics.LearningEventModels.*;
import java.util.Map;
import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

@RestController
@RequestMapping("/api/listening")
public class VideoController {
    private final VideoContentService content;private final VideoProgressService progress;private final LearningRewards rewards;private final LearningEventService events;
    public VideoController(VideoContentService content,VideoProgressService progress,LearningRewards rewards,LearningEventService events) {this.content=content;this.progress=progress;this.rewards=rewards;this.events=events;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping("/videos") public ListeningModels.Page<ObjectNode> videos(@RequestParam(required=false) String channel,@RequestParam(required=false) String level,@RequestParam(defaultValue="") String q,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="20") int size) {return content.catalog(channel,level,q,page,size);}
    @GetMapping("/videos/{video}") public ObjectNode detail(@PathVariable String video) {return content.detail(video);}
    @PostMapping("/videos/{video}/cues/{cue}/reveal") public ListeningModels.Reveal reveal(@PathVariable String video,@PathVariable String cue,@Valid @RequestBody ListeningModels.RevealInput input) {return content.reveal(video,cue,input.contentVersion());}
    @PostMapping("/videos/{video}/cues/{cue}/check") public ListeningModels.Check check(@PathVariable String video,@PathVariable String cue,@Valid @RequestBody ListeningModels.CheckInput input,@AuthenticationPrincipal Jwt jwt) {
        var result=content.check(video,cue,input);if(result.correct()) rewards.verifiedCorrect(jwt==null?null:jwt.getSubject(),LeaderboardModels.Kind.VIDEO,cue);
        events.record(EventInput.graded(jwt==null?null:jwt.getSubject(),Type.LISTENING_CHECK,Domain.LISTENING,cue,"video_dictation",result.correct(),input.durationMs(),Map.of("mode","dictation","videoId",video)));return result;
    }
    @GetMapping("/me/videos/progress") public Map<String,Object> batch(@RequestParam(required=false)String ids,@AuthenticationPrincipal Jwt jwt){return Map.of("items",progress.batch(jwt.getSubject(),ids));}
    @GetMapping("/me/videos/{video}/progress") public VideoModels.Progress get(@PathVariable String video,@AuthenticationPrincipal Jwt jwt) {return progress.get(jwt.getSubject(),video);}
    @PutMapping("/me/videos/{video}/progress") public VideoModels.Progress put(@PathVariable String video,@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody VideoModels.Input input) {return progress.put(jwt.getSubject(),video,input);}
}
