package com.tomtoeic.auth;

import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.auth.AuthModels.*;

@RestController
@RequestMapping("/api/auth")
public class AuthController {
    private static final String COOKIE="tomtoeic_refresh";
    private final AuthService service;
    private final AuthProperties p;
    public AuthController(AuthService service, AuthProperties p) { this.service=service; this.p=p; }
    @GetMapping("/providers")
    Providers providers(HttpServletResponse res) {
        res.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
        String clientId = p.googleClientId() == null ? "" : p.googleClientId().strip();
        return new Providers(!clientId.isBlank(), clientId);
    }
    @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
    Tokens register(@Valid @RequestBody Register body,HttpServletResponse res) { return respond(service.register(body),res); }
    @PostMapping("/login")
    Tokens login(@Valid @RequestBody Login body,HttpServletResponse res) { return respond(service.login(body),res); }
    @PostMapping("/google")
    Tokens google(@Valid @RequestBody Google body,HttpServletResponse res) { return respond(service.google(body.idToken()),res); }
    @PostMapping("/refresh")
    Tokens refresh(@CookieValue(name=COOKIE,required=false) String token,HttpServletResponse res) { return respond(service.refresh(token),res); }
    @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@CookieValue(name=COOKIE,required=false) String token,@AuthenticationPrincipal Jwt jwt,HttpServletResponse res) {
        service.logout(token,jwt); res.addHeader(HttpHeaders.SET_COOKIE,cookie("",0));
        res.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
    }
    @GetMapping("/me")
    User me(@AuthenticationPrincipal Jwt jwt,HttpServletResponse res) { res.setHeader(HttpHeaders.CACHE_CONTROL,"no-store"); return service.user(jwt.getSubject()); }
    @PostMapping("/password") @ResponseStatus(HttpStatus.NO_CONTENT)
    void password(@Valid @RequestBody Password body,@AuthenticationPrincipal Jwt jwt,HttpServletResponse res) {
        service.setPassword(jwt.getSubject(),body); res.addHeader(HttpHeaders.SET_COOKIE,cookie("",0));
        res.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
    }
    @PostMapping("/deactivate") @ResponseStatus(HttpStatus.NO_CONTENT)
    void deactivate(@AuthenticationPrincipal Jwt jwt,HttpServletResponse res) {
        service.deactivate(jwt.getSubject()); res.addHeader(HttpHeaders.SET_COOKIE,cookie("",0));
        res.setHeader(HttpHeaders.CACHE_CONTROL,"no-store");
    }
    private Tokens respond(Issued issued,HttpServletResponse res) {
        res.addHeader(HttpHeaders.SET_COOKIE,cookie(issued.refreshToken(),p.refreshTtl().toSeconds()));
        res.setHeader(HttpHeaders.CACHE_CONTROL,"no-store"); return issued.body();
    }
    private String cookie(String value,long seconds) {
        return ResponseCookie.from(COOKIE,value).httpOnly(true).secure(p.cookieSecure()).sameSite(p.cookieSameSite()).path("/api/auth").maxAge(seconds).build().toString();
    }
}
