package com.tomtoeic.billing;

import com.tomtoeic.billing.BillingModels.*;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/billing")
public class BillingController {
    private final BillingService billing;
    private final BillingProperties properties;

    public BillingController(BillingService billing, BillingProperties properties) {
        this.billing = billing;
        this.properties = properties;
    }

    @ModelAttribute
    void noStore(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping("/plans")
    public PlansResponse plans(@AuthenticationPrincipal Jwt jwt) {
        return billing.listPlans(jwt == null ? null : jwt.getSubject());
    }

    @GetMapping("/usage")
    public LearningPolicy.Usage usage(@AuthenticationPrincipal Jwt jwt) {
        return billing.usage(jwt.getSubject());
    }

    @GetMapping("/me")
    public BillingMeResponse me(@AuthenticationPrincipal Jwt jwt) {
        return billing.me(jwt.getSubject());
    }

    @PostMapping("/orders")
    @ResponseStatus(HttpStatus.CREATED)
    public OrderView createOrder(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody CreateOrderRequest request) {
        return billing.createOrder(jwt.getSubject(), request.planCode());
    }

    @GetMapping("/orders/{id}")
    public OrderView getOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return billing.getOrder(jwt.getSubject(), id);
    }

    @PostMapping("/orders/{id}/simulate-pay")
    public OrderView simulatePay(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        if (!properties.isStubModeEnabled()) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Chức năng thanh toán thử chỉ khả dụng ở chế độ stub."
            );
        }
        return billing.simulatePay(jwt.getSubject(), id);
    }

    @PostMapping("/orders/{id}/cancel")
    public OrderView cancelOrder(@AuthenticationPrincipal Jwt jwt, @PathVariable String id) {
        return billing.cancelOrder(jwt.getSubject(), id);
    }

    @PostMapping("/webhooks/payos")
    public WebhookAck payOsWebhook(
        @RequestBody(required = false) String rawBody,
        @RequestHeader(value = "X-Webhook-Signature", required = false) String webhookSignature,
        @RequestHeader(value = "X-PayOS-Signature", required = false) String payOsSignature
    ) {
        String headerSig = (webhookSignature != null && !webhookSignature.isBlank()) ? webhookSignature : payOsSignature;
        return billing.handlePayOsWebhook(rawBody, headerSig);
    }
}
