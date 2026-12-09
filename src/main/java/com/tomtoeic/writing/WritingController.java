package com.tomtoeic.writing;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
@RestController @RequestMapping("/api/writing")
public class WritingController {
    private final WritingService service;
    public WritingController(WritingService service) {this.service=service;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping public ObjectNode catalog() {return service.catalog();}
    @GetMapping("/current") public ObjectNode current(@AuthenticationPrincipal Jwt jwt,@RequestParam String slug) {return service.current(jwt.getSubject(),slug);}
    @GetMapping("/history") public ObjectNode history(@AuthenticationPrincipal Jwt jwt) {return service.history(jwt.getSubject());}
    @PostMapping("/{slug}/attempts") public ObjectNode start(@AuthenticationPrincipal Jwt jwt,@PathVariable String slug,@RequestBody JsonNode input) {return service.start(jwt.getSubject(),slug,input);}
    @GetMapping("/attempts/{id}") public ObjectNode get(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {return service.get(jwt.getSubject(),id);}
    @PutMapping("/attempts/{id}") public ObjectNode save(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestBody JsonNode input) {return service.save(jwt.getSubject(),id,input);}
    @PostMapping("/attempts/{id}/submit") @ResponseStatus(HttpStatus.ACCEPTED) public ObjectNode submit(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@RequestBody JsonNode input) {return service.submit(jwt.getSubject(),id,input);}
    @GetMapping("/jobs/{id}") public ObjectNode job(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) {return service.job(jwt.getSubject(),id);}
}
