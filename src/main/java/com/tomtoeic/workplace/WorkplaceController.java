package com.tomtoeic.workplace;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.workplace.WorkplaceModels.*;

@RestController
@RequestMapping("/api/workplace")
public class WorkplaceController {
    private final WorkplaceService service;

    public WorkplaceController(WorkplaceService service) {
        this.service = service;
    }

    @ModelAttribute
    public void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/scenarios")
    public ScenarioListResponse listScenarios(@RequestParam(required = false) String industry) {
        return service.listScenarios(industry);
    }

    @PostMapping("/sessions")
    @ResponseStatus(HttpStatus.CREATED)
    public SessionDetailResponse startSession(
        @AuthenticationPrincipal Jwt jwt,
        @RequestBody StartSessionRequest request
    ) {
        return service.startSession(jwt.getSubject(), request);
    }

    @PostMapping("/sessions/{sessionId}/respond")
    public RespondResponse respond(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable String sessionId,
        @RequestBody RespondRequest request
    ) {
        return service.respond(jwt.getSubject(), sessionId, request);
    }

    @GetMapping("/sessions/me")
    public SessionHistoryResponse mySessions(
        @AuthenticationPrincipal Jwt jwt,
        @RequestParam(required = false) Integer limit
    ) {
        return service.listMySessions(jwt.getSubject(), limit);
    }

    @GetMapping("/sessions/{sessionId}")
    public SessionDetailResponse getSession(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable String sessionId
    ) {
        return service.getSession(jwt.getSubject(), sessionId);
    }
}
