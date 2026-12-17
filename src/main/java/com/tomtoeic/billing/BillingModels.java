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
        int aiDailyLimit,
        LearningPolicy.Terms terms,
        boolean dictionaryAvailable,
        boolean studyAvailable,
        String planType,
        int creditAmount,
        int upgradeDiscountVnd,
        int effectivePriceVnd,
        int seatCount,
        int giftPassCount
    ) {}

    public record SprintCreditStatus(
        boolean eligible,
        int discountVnd,
        Instant expiresAt,
        String sourceOrderId
    ) {}

    public record EarlyRenewalStatus(
        boolean eligible,
        Instant expiresAt,
        int quarterlyBonusDays,
        int yearlyBonusDays
    ) {}

    public record LibraryCount(String kind, int premium, int free) {}

    public record PlansResponse(
        List<PlanView> plans,
        List<LibraryCount> library,
        LearningPolicy.Terms freeTerms,
        boolean stubMode,
        SprintCreditStatus sprintCredit,
        boolean sprintOfferEligible,
        EarlyRenewalStatus earlyRenewal
    ) {}

    public record Entitlement(
        String tier,
        Instant activeUntil,
        Instant paidThrough,
        int aiDailyLimit,
        boolean canAccessPremiumExams
    ) {
        public Entitlement(String tier, Instant activeUntil, int aiDailyLimit, boolean canAccessPremiumExams) {
            this(tier, activeUntil, activeUntil, aiDailyLimit, canAccessPremiumExams);
        }

        public static Entitlement free(int freeAiDailyLimit) {
            return new Entitlement("FREE", null, null, freeAiDailyLimit, false);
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
        int discountVnd,
        String planType,
        int creditAmount,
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
        LearningPolicy.Usage usage,
        boolean stubMode,
        ContentAccess.DailyPassStatus dailyPass,
        SprintCreditStatus sprintCredit,
        EarlyRenewalStatus earlyRenewal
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

    public record AdminRevokeWalletResponse(
        String walletId,
        String userId,
        int revokedPoints,
        int remainingTopupPoints
    ) {}

    public record PlanRevenueRow(
        String planCode,
        String planNameVi,
        String planType,
        long paidOrders,
        long grossVnd,
        long discountVnd
    ) {}

    public record FeatureUsageRow(
        String feature,
        long usedCalls,
        long releasedCalls,
        long pointsUsed,
        long estimatedVnd
    ) {}

    public record AdminGrowthAnalytics(
        int windowDays,
        long totalPaidOrders,
        long totalGrossVnd,
        long totalDiscountVnd,
        long activePremiumUsers,
        long sprintBuyers,
        long sprintUpgraders,
        long dailyPassRedemptions,
        long dailyPassLearners,
        long referralsTotal,
        long referralsQualified,
        long referralRewardDays,
        long giftPassesMinted,
        long giftPassesRedeemed,
        long squadSeatsMinted,
        long squadSeatsRedeemed,
        long estimatedAiCostVnd,
        double estimatedGrossMarginPct,
        List<PlanRevenueRow> revenueByPlan,
        List<FeatureUsageRow> aiUsageByFeature
    ) {}

    public record WebhookAck(
        boolean received,
        boolean processed,
        String status,
        String orderId
    ) {}
}
