package com.tomtoeic.support;

import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.support.SupportModels.*;

@RestController
public class SupportController {
    private final SupportService service;
    public SupportController(SupportService service) {this.service=service;}
    @ModelAttribute public void noCache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping("/api/support/messages") public Page messages(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="30") int limit,@RequestParam(required=false) String before) {return service.messages(jwt.getSubject(),limit,before);}
    @PostMapping("/api/support/messages") @ResponseStatus(HttpStatus.CREATED) public Message send(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Input input) {return service.send(jwt.getSubject(),"learner",input);}
    @GetMapping("/api/admin/support/messages") public Page adminMessages(@RequestParam String userId,@RequestParam(defaultValue="30") int limit,@RequestParam(required=false) String before) {return service.messages(userId,limit,before);}
    @PostMapping("/api/admin/support/messages") @ResponseStatus(HttpStatus.CREATED) public Message reply(@RequestParam String userId,@Valid @RequestBody Input input) {return service.send(userId,"support",input);}
}
