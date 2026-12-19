package com.tomtoeic;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class SiteSettingsController {
    private final SiteSettingsService settings;

    public SiteSettingsController(SiteSettingsService settings) {
        this.settings = settings;
    }

    public record SiteEffectsResponse(
        SiteSettingsService.SnowConfig snow,
        boolean devToolsGuardEnabled
    ) {}

    @GetMapping("/api/public/site-effects")
    ResponseEntity<SiteEffectsResponse> publicEffects() {
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(new SiteEffectsResponse(
                settings.snowConfig(),
                settings.guardConfig().enabled()
            ));
    }

    @PutMapping("/api/admin/site-effects/snow")
    ResponseEntity<SiteEffectsResponse> updateSnow(
        @AuthenticationPrincipal Jwt principal,
        @RequestBody SiteSettingsService.SnowConfig input
    ) {
        SiteSettingsService.SnowConfig updated = settings.updateSnowConfig(input, principal.getSubject());
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(new SiteEffectsResponse(updated, settings.guardConfig().enabled()));
    }

    @PutMapping("/api/admin/site-effects/devtools-guard")
    ResponseEntity<SiteEffectsResponse> updateDevToolsGuard(
        @AuthenticationPrincipal Jwt principal,
        @RequestBody SiteSettingsService.GuardConfig input
    ) {
        SiteSettingsService.GuardConfig updated = settings.updateGuardConfig(input, principal.getSubject());
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .body(new SiteEffectsResponse(settings.snowConfig(), updated.enabled()));
    }
}
