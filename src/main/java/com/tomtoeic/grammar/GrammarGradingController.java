package com.tomtoeic.grammar;

import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import static com.tomtoeic.grammar.GrammarGradingModels.*;

@RestController
@RequestMapping("/api/grammar/exercises")
public class GrammarGradingController {
    private final GrammarGradingService grading;
    public GrammarGradingController(GrammarGradingService grading) {this.grading=grading;}
    @PostMapping("/{exerciseId}/grade")
    public Result grade(@PathVariable String exerciseId,@Valid @RequestBody Input input,@AuthenticationPrincipal Jwt jwt,HttpServletRequest request,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        return grading.grade(exerciseId,input,jwt==null ? "ip:"+request.getRemoteAddr() : "user:"+jwt.getSubject(),jwt!=null);
    }
}
