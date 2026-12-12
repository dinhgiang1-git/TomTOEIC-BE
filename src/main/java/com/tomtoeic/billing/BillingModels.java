package com.tomtoeic.billing;

import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;

public final class BillingModels {
    private BillingModels() {}

    public record PlanView(
        String code,
        String nameVi,
        String nameEn,
        String descriptionVi,
        String descriptionEn,
        int priceVnd,
        int durationDays,
        String tier,
        int aiDailyLimit
    ) {}

    public record PlansResponse(
        List<PlanView> plans,
        boolean stubMode
    ) {}

    public record Entitlement(
        String tier,
        Instant activeUntil,
        int aiDailyLimit,
        boolean canAccessPremiumExams
    ) {
        public static Entitlement free(int freeAiDailyLimit) {
            return new Entitlement("FREE", null, freeAiDailyLimit, false);
        }
    }

    public record OrderView(
        String id,
        String planCode,
        String planNameVi,
        String planNameEn,
        String tier,
        int durationDays,
        int amountVnd,
        String provider,
        String providerOrderCode,
        String checkoutUrl,
        String qrCode,
        String status,
        boolean stubMode,
        Instant paidAt,
        Instant createdAt,
        Instant expiresAt
    ) {}

    public record SubscriptionView(
        String id,
        String orderId,
        String tier,
        int aiDailyLimit,
        Instant startsAt,
        Instant endsAt,
        String status,
        Instant createdAt
    ) {}

    public record BillingMeResponse(
        Entitlement entitlement,
        List<SubscriptionView> subscriptions,
        List<OrderView> orders,
        boolean stubMode
    ) {}

    public record CreateOrderRequest(
        @NotBlank String planCode
    ) {}

    public record AdminGrantRequest(
        @NotBlank String userId,
        String planCode,
        String tier,
        Integer durationDays,
        Integer aiDailyLimit
    ) {}

    public record AdminGrantResponse(
        SubscriptionView subscription,
        Entitlement entitlement
    ) {}

    public record WebhookAck(
        boolean received,
        boolean processed,
        String status,
        String orderId
    ) {}
}
