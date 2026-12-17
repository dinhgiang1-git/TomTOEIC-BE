package com.tomtoeic.billing;

import com.tomtoeic.billing.BillingModels.Entitlement;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class EntitlementService {
    private final JdbcClient db;
    private final Clock clock;
    private final BillingProperties properties;

    public EntitlementService(
        JdbcClient db,
        @Qualifier("learningClock") Clock clock,
        BillingProperties properties
    ) {
        this.db = db;
        this.clock = clock;
        this.properties = properties;
    }

    private record SubRow(String tier, int aiDailyLimit, Instant startsAt, Instant endsAt) {}

    public Entitlement of(String userId) {
        if (userId == null || userId.isBlank()) {
            return Entitlement.free(properties.freeAiDailyLimit());
        }
        Instant instant = clock.instant();
        OffsetDateTime now = instant.atOffset(ZoneOffset.UTC);
        List<SubRow> allUnexpired = db.sql("""
                SELECT tier, ai_daily_limit, starts_at, ends_at
                FROM billing.subscriptions
                WHERE user_id = :userId AND status = 'ACTIVE' AND ends_at > :now
                ORDER BY ends_at DESC
                """)
            .param("userId", userId)
            .param("now", now)
            .query((rs, rowNum) -> new SubRow(
                rs.getString("tier"),
                rs.getInt("ai_daily_limit"),
                rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                rs.getObject("ends_at", OffsetDateTime.class).toInstant()
            ))
            .list();

        List<SubRow> activeNow = allUnexpired.stream()
            .filter(r -> !r.startsAt().isAfter(instant))
            .toList();

        if (activeNow.isEmpty()) {
            return Entitlement.free(properties.freeAiDailyLimit());
        }

        String bestTier = "PRO";
        int maxAiDailyLimit = properties.freeAiDailyLimit();
        Instant maxActiveEndsAt = activeNow.getFirst().endsAt();
        for (SubRow row : activeNow) {
            if (tierRank(row.tier()) > tierRank(bestTier)) {
                bestTier = row.tier();
            }
            if (row.aiDailyLimit() > maxAiDailyLimit) {
                maxAiDailyLimit = row.aiDailyLimit();
            }
            if (row.endsAt().isAfter(maxActiveEndsAt)) {
                maxActiveEndsAt = row.endsAt();
            }
        }
        Instant paidThrough = allUnexpired.stream()
            .map(SubRow::endsAt)
            .max(Instant::compareTo)
            .orElse(maxActiveEndsAt);
        return new Entitlement(bestTier, maxActiveEndsAt, paidThrough, maxAiDailyLimit, true);
    }

    private static int tierRank(String tier) {
        if ("INTENSIVE".equals(tier)) return 2;
        if ("PRO".equals(tier)) return 1;
        return 0;
    }
}
