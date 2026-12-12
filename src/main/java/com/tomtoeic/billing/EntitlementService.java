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

    private record ActiveSubRow(String tier, int aiDailyLimit, Instant endsAt) {}

    public Entitlement of(String userId) {
        if (userId == null || userId.isBlank()) {
            return Entitlement.free(properties.freeAiDailyLimit());
        }
        OffsetDateTime now = clock.instant().atOffset(ZoneOffset.UTC);
        List<ActiveSubRow> rows = db.sql("""
                SELECT tier, ai_daily_limit, ends_at
                FROM billing.subscriptions
                WHERE user_id = :userId AND status = 'ACTIVE' AND starts_at <= :now AND ends_at > :now
                ORDER BY ends_at DESC
                """)
            .param("userId", userId)
            .param("now", now)
            .query((rs, rowNum) -> new ActiveSubRow(
                rs.getString("tier"),
                rs.getInt("ai_daily_limit"),
                rs.getObject("ends_at", OffsetDateTime.class).toInstant()
            ))
            .list();

        if (rows.isEmpty()) {
            return Entitlement.free(properties.freeAiDailyLimit());
        }

        String bestTier = "PRO";
        int maxAiDailyLimit = properties.freeAiDailyLimit();
        Instant maxEndsAt = rows.getFirst().endsAt();
        for (ActiveSubRow row : rows) {
            if (tierRank(row.tier()) > tierRank(bestTier)) {
                bestTier = row.tier();
            }
            if (row.aiDailyLimit() > maxAiDailyLimit) {
                maxAiDailyLimit = row.aiDailyLimit();
            }
            if (row.endsAt().isAfter(maxEndsAt)) {
                maxEndsAt = row.endsAt();
            }
        }
        return new Entitlement(bestTier, maxEndsAt, maxAiDailyLimit, true);
    }

    private static int tierRank(String tier) {
        if ("INTENSIVE".equals(tier)) return 2;
        if ("PRO".equals(tier)) return 1;
        return 0;
    }
}
