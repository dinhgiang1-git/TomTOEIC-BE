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
    private final SupportMail mail;
    public SupportController(SupportService service,SupportMail mail) {this.service=service;this.mail=mail;}
    @ModelAttribute public void noCache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping("/api/support/messages") public Page messages(@AuthenticationPrincipal Jwt jwt,@RequestParam(defaultValue="30") int limit,@RequestParam(required=false) String before) {return service.messages(jwt.getSubject(),limit,before);}
    @PostMapping("/api/support/messages") @ResponseStatus(HttpStatus.CREATED) public Message send(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody Input input) {return service.send(jwt.getSubject(),"learner",input);}
    @GetMapping("/api/admin/support/messages") public Page adminMessages(@RequestParam String userId,@RequestParam(defaultValue="30") int limit,@RequestParam(required=false) String before) {return service.messages(userId,limit,before);}
    @PostMapping("/api/admin/support/messages") @ResponseStatus(HttpStatus.CREATED) public Message reply(@RequestParam String userId,@Valid @RequestBody Input input) {return service.send(userId,"support",input);}
    @GetMapping("/api/admin/support/conversations") public Inbox inbox(@RequestParam(defaultValue="") String search,@RequestParam(defaultValue="false") boolean unread,@RequestParam(defaultValue="0") int page) {return service.inbox(search,unread,page);}
    @GetMapping("/api/admin/support/summary") public Summary summary() {return new Summary(service.unreadCount(true,""),service.conversations(),mail.configured(),mail.recipient(),mail.pending());}
    @PostMapping("/api/admin/support/read") @ResponseStatus(HttpStatus.NO_CONTENT) public void adminRead(@RequestParam String userId,@Valid @RequestBody ReadInput input) {service.read(userId,true,input.throughId());}
    @GetMapping("/api/support/unread") public java.util.Map<String,Long> unread(@AuthenticationPrincipal Jwt jwt) {return java.util.Map.of("unreadCount",service.unreadCount(false,jwt.getSubject()));}
    @PostMapping("/api/support/read") @ResponseStatus(HttpStatus.NO_CONTENT) public void read(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody ReadInput input) {service.read(jwt.getSubject(),false,input.throughId());}
}
