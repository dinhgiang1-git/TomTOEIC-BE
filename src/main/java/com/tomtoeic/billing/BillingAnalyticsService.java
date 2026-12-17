package com.tomtoeic.billing;

import com.tomtoeic.billing.BillingModels.AdminGrowthAnalytics;
import com.tomtoeic.billing.BillingModels.FeatureUsageRow;
import com.tomtoeic.billing.BillingModels.PlanRevenueRow;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
class BillingAnalyticsService {
    private static final String SPRINT_PLAN_CODE = "PREMIUM_SPRINT_7D";

    private final JdbcClient db;
    private final Clock clock;

    BillingAnalyticsService(JdbcClient db, @Qualifier("learningClock") Clock clock) {
        this.db = db;
        this.clock = clock;
    }

    AdminGrowthAnalytics adminGrowthAnalytics(int rawDays) {
        int days = Math.max(1, Math.min(365, rawDays));
        Instant now = clock.instant();
        OffsetDateTime since = now.minus(Duration.ofDays(days)).atOffset(ZoneOffset.UTC);
        OffsetDateTime nowTs = now.atOffset(ZoneOffset.UTC);

        List<PlanRevenueRow> revenueByPlan = db.sql("""
                SELECT o.plan_code, p.name_vi, p.plan_type,
                       COUNT(*) AS paid_orders,
                       COALESCE(SUM(o.amount_vnd), 0) AS gross_vnd,
                       COALESCE(SUM(o.discount_vnd), 0) AS discount_vnd
                FROM billing.orders o
                JOIN billing.plans p ON p.code = o.plan_code
                WHERE o.status = 'PAID' AND o.paid_at >= :since
                GROUP BY o.plan_code, p.name_vi, p.plan_type
                ORDER BY gross_vnd DESC, paid_orders DESC
                """)
            .param("since", since)
            .query((rs, i) -> new PlanRevenueRow(
                rs.getString("plan_code"),
                rs.getString("name_vi"),
                rs.getString("plan_type"),
                rs.getLong("paid_orders"),
                rs.getLong("gross_vnd"),
                rs.getLong("discount_vnd")
            ))
            .list();

        long totalPaidOrders = revenueByPlan.stream().mapToLong(PlanRevenueRow::paidOrders).sum();
        long totalGrossVnd = revenueByPlan.stream().mapToLong(PlanRevenueRow::grossVnd).sum();
        long totalDiscountVnd = revenueByPlan.stream().mapToLong(PlanRevenueRow::discountVnd).sum();

        long activePremiumUsers = db.sql("""
                SELECT COUNT(DISTINCT user_id)
                FROM billing.subscriptions
                WHERE status = 'ACTIVE' AND starts_at <= :now AND ends_at > :now
                """).param("now", nowTs).query(Long.class).single();

        long sprintBuyers = db.sql("""
                SELECT COUNT(DISTINCT user_id)
                FROM billing.orders
                WHERE status = 'PAID' AND plan_code = :code AND paid_at >= :since
                """).param("code", SPRINT_PLAN_CODE).param("since", since).query(Long.class).single();

        long sprintUpgraders = db.sql("""
                SELECT COUNT(DISTINCT user_id)
                FROM billing.orders
                WHERE status = 'PAID' AND credit_from_order_id IS NOT NULL AND paid_at >= :since
                """).param("since", since).query(Long.class).single();

        record PassStats(long total, long learners) {}
        PassStats passStats = db.sql("""
                SELECT COUNT(*) AS total, COUNT(DISTINCT user_id) AS learners
                FROM billing.daily_pass_redemptions
                WHERE created_at >= :since
                """).param("since", since)
            .query((rs, i) -> new PassStats(rs.getLong("total"), rs.getLong("learners")))
            .single();

        record RefAgg(long total, long qualified, long rewardDays) {}
        RefAgg refAgg = db.sql("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(CASE WHEN status = 'QUALIFIED' THEN 1 ELSE 0 END), 0) AS qualified,
                       COALESCE(SUM(CASE WHEN status = 'QUALIFIED' THEN referrer_reward_days + referee_reward_days ELSE 0 END), 0) AS reward_days
                FROM billing.referrals
                WHERE created_at >= :since
                """).param("since", since)
            .query((rs, i) -> new RefAgg(rs.getLong("total"), rs.getLong("qualified"), rs.getLong("reward_days")))
            .single();

        record GiftAgg(long friendMinted, long friendRedeemed, long squadMinted, long squadRedeemed) {}
        GiftAgg giftAgg = db.sql("""
                SELECT
                    COALESCE(SUM(CASE WHEN pass_type = 'FRIEND_GIFT_7D' THEN 1 ELSE 0 END), 0) AS fm,
                    COALESCE(SUM(CASE WHEN pass_type = 'FRIEND_GIFT_7D' AND status = 'REDEEMED' THEN 1 ELSE 0 END), 0) AS fr,
                    COALESCE(SUM(CASE WHEN pass_type = 'SQUAD_SEAT' THEN 1 ELSE 0 END), 0) AS sm,
                    COALESCE(SUM(CASE WHEN pass_type = 'SQUAD_SEAT' AND status = 'REDEEMED' THEN 1 ELSE 0 END), 0) AS sr
                FROM billing.gift_passes
                WHERE created_at >= :since
                """).param("since", since)
            .query((rs, i) -> new GiftAgg(rs.getLong("fm"), rs.getLong("fr"), rs.getLong("sm"), rs.getLong("sr")))
            .single();

        List<FeatureUsageRow> aiUsage = db.sql("""
                SELECT feature,
                       COALESCE(SUM(CASE WHEN state = 'USED' THEN 1 ELSE 0 END), 0) AS used_calls,
                       COALESCE(SUM(CASE WHEN state = 'RELEASED' THEN 1 ELSE 0 END), 0) AS released_calls,
                       COALESCE(SUM(CASE WHEN state = 'USED' THEN points ELSE 0 END), 0) AS points_used
                FROM billing.ai_usage
                WHERE started_at >= :since
                GROUP BY feature
                ORDER BY points_used DESC, used_calls DESC
                """).param("since", since)
            .query((rs, i) -> {
                String feature = rs.getString("feature");
                long used = rs.getLong("used_calls");
                long released = rs.getLong("released_calls");
                long pts = rs.getLong("points_used");
                long estVnd = Math.round(used * estimatedUnitVnd(feature));
                return new FeatureUsageRow(feature, used, released, pts, estVnd);
            })
            .list();

        long estimatedAiCostVnd = aiUsage.stream().mapToLong(FeatureUsageRow::estimatedVnd).sum();
        double marginPct = totalGrossVnd > 0
            ? Math.round(((totalGrossVnd - estimatedAiCostVnd) * 1000.0) / totalGrossVnd) / 10.0
            : 0.0;

        return new AdminGrowthAnalytics(
            days,
            totalPaidOrders,
            totalGrossVnd,
            totalDiscountVnd,
            activePremiumUsers,
            sprintBuyers,
            sprintUpgraders,
            passStats.total(),
            passStats.learners(),
            refAgg.total(),
            refAgg.qualified(),
            refAgg.rewardDays(),
            giftAgg.friendMinted(),
            giftAgg.friendRedeemed(),
            giftAgg.squadMinted(),
            giftAgg.squadRedeemed(),
            estimatedAiCostVnd,
            marginPct,
            revenueByPlan,
            aiUsage
        );
    }

    private static double estimatedUnitVnd(String feature) {
        if (feature == null) return 3.0;
        return switch (feature.toUpperCase(Locale.ROOT)) {
            case "GRAMMAR", "VOCAB_SENTENCE" -> 2.72;
            case "TRANSLATE" -> 5.72;
            case "TUTOR" -> 10.01;
            case "SPEAKING" -> 10.30;
            case "TOMWORK" -> 11.44;
            case "WRITING" -> 14.30;
            default -> 5.0;
        };
    }
}
