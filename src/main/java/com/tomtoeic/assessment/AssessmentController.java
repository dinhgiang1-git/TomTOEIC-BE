package com.tomtoeic.assessment;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;

@RestController
public class AssessmentController {
    private final DiagnosticService diagnostic;private final DiagnosticQuestionStore questions;private final RoadmapService roadmap;
    public AssessmentController(DiagnosticService diagnostic,DiagnosticQuestionStore questions,RoadmapService roadmap) {this.diagnostic=diagnostic;this.questions=questions;this.roadmap=roadmap;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping("/api/assessment/diagnostic/availability") public ObjectNode availability() {return questions.availability();}
    @PostMapping("/api/assessment/diagnostic/start") public ObjectNode start(@AuthenticationPrincipal Jwt jwt,@RequestBody JsonNode input) {return diagnostic.start(jwt.getSubject(),input);}
    @GetMapping("/api/assessment/diagnostic/current") public ObjectNode current(@AuthenticationPrincipal Jwt jwt) {return diagnostic.current(jwt.getSubject());}
    @GetMapping("/api/assessment/diagnostic/{id}") public ObjectNode get(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {return diagnostic.get(jwt.getSubject(),id);}
    @PutMapping("/api/assessment/diagnostic/{id}/answers") public ObjectNode save(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestBody JsonNode input) {return diagnostic.save(jwt.getSubject(),id,input);}
    @PostMapping("/api/assessment/diagnostic/{id}/submit") public ObjectNode submit(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestBody JsonNode input) {return diagnostic.submit(jwt.getSubject(),id,input);}
    @GetMapping("/api/roadmap/current") public ObjectNode roadmap(@AuthenticationPrincipal Jwt jwt) {return roadmap.current(jwt.getSubject());}
    @PostMapping("/api/roadmap/tasks/{id}/complete") public ObjectNode complete(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {return roadmap.complete(jwt.getSubject(),id);}
}
