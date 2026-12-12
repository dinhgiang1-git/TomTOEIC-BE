package com.tomtoeic.speaking;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.speaking.SpeakingModels.*;

@RestController
@RequestMapping("/api/speaking")
public class SpeakingController {
    private final SpeakingService service;

    public SpeakingController(SpeakingService service) {
        this.service = service;
    }

    @ModelAttribute
    public void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/prompts")
    public PromptListResponse listPrompts(@RequestParam(required = false) String taskType) {
        return service.listPrompts(taskType);
    }

    @GetMapping("/prompts/{slug}")
    public PromptDetail getPrompt(@PathVariable String slug) {
        return service.getPrompt(slug);
    }

    @PostMapping("/prompts/{slug}/attempts")
    @ResponseStatus(HttpStatus.CREATED)
    public AttemptResponse submitAttempt(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable String slug,
        @RequestBody SubmitAttemptRequest request
    ) {
        return service.submitAttempt(jwt.getSubject(), slug, request);
    }

    @GetMapping("/attempts/me")
    public AttemptHistoryResponse myAttempts(
        @AuthenticationPrincipal Jwt jwt,
        @RequestParam(required = false) String slug,
        @RequestParam(required = false) Integer limit
    ) {
        return service.listMyAttempts(jwt.getSubject(), slug, limit);
    }
}
