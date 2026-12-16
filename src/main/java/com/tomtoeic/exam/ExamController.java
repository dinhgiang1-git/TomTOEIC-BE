package com.tomtoeic.exam;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
@RestController @RequestMapping("/api/exams")
public class ExamController {
    private final ExamService service;
    public ExamController(ExamService service) {this.service=service;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping public ObjectNode catalog(@AuthenticationPrincipal Jwt jwt) {return service.catalog(jwt.getSubject());}
    @GetMapping("/{slug}/setup") public ObjectNode setup(@AuthenticationPrincipal Jwt jwt,@PathVariable String slug) {return service.setup(jwt.getSubject(),slug);}
    @GetMapping("/history") public ObjectNode history(@AuthenticationPrincipal Jwt jwt) {return service.history(jwt.getSubject());}
    @GetMapping("/current") public ObjectNode current(@AuthenticationPrincipal Jwt jwt,@RequestParam String slug) {return service.current(jwt.getSubject(),slug);}
    @PostMapping("/{slug}/attempts") public ObjectNode start(@AuthenticationPrincipal Jwt jwt,@PathVariable String slug,@RequestBody JsonNode input) {return service.start(jwt.getSubject(),slug,input);}
    @GetMapping("/attempts/{id}") public ObjectNode get(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {return service.get(jwt.getSubject(),id);}
    @PutMapping("/attempts/{id}/answers") public ObjectNode save(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestBody JsonNode input) {return service.save(jwt.getSubject(),id,input);}
    @PostMapping("/attempts/{id}/submit") public ObjectNode submit(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestBody JsonNode input) {return service.submit(jwt.getSubject(),id,input);}
    @GetMapping("/attempts/{id}/review") public ObjectNode review(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestParam(defaultValue="false") boolean incorrectOnly) {return service.review(jwt.getSubject(),id,incorrectOnly);}
}
