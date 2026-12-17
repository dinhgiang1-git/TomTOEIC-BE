package com.tomtoeic.billing;

import com.tomtoeic.billing.GrowthService.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/growth")
public class GrowthController {
    private final GrowthService growth;

    public GrowthController(GrowthService growth) {
        this.growth = growth;
    }

    @ModelAttribute
    void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    public record CodeRequest(String code) {}

    @GetMapping("/summary")
    public GrowthSummary summary(@AuthenticationPrincipal Jwt jwt) {
        return growth.summary(jwt.getSubject());
    }

    @GetMapping("/referrals/preview")
    public ReferralPreview previewReferral(@RequestParam String code) {
        return growth.previewReferral(code);
    }

    @PostMapping("/referrals/apply")
    public ReferralActionResponse applyReferral(@AuthenticationPrincipal Jwt jwt, @RequestBody CodeRequest body) {
        return growth.applyReferral(jwt.getSubject(), body == null ? null : body.code());
    }

    @PostMapping("/referrals/qualify")
    public ReferralActionResponse qualifyReferral(@AuthenticationPrincipal Jwt jwt) {
        return growth.qualifyReferral(jwt.getSubject());
    }

    @GetMapping("/gifts/preview")
    public GiftPreview previewGift(@RequestParam String code) {
        return growth.previewGift(code);
    }

    @PostMapping("/gifts/redeem")
    public RedeemGiftResponse redeemGift(@AuthenticationPrincipal Jwt jwt, @RequestBody CodeRequest body) {
        return growth.redeemGift(jwt.getSubject(), body == null ? null : body.code());
    }
}
