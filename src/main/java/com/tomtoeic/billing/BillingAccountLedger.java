package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.billing.BillingModels.SubscriptionView;
import com.tomtoeic.common.DatabaseDialect;
import java.sql.Types;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Optional;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

@Component
class BillingAccountLedger {
    private final JdbcClient db;
    private final DatabaseDialect dialect;

    BillingAccountLedger(JdbcClient db, DatabaseDialect dialect) {
        this.db = db;
        this.dialect = dialect;
    }

    record PlanRow(
        String code,
        String nameVi,
        String nameEn,
        String descriptionVi,
        String descriptionEn,
        int priceVnd,
        int durationDays,
        String tier,
        int aiDailyLimit,
        boolean active,
        String planType,
        int creditAmount,
        int seatCount,
        int giftPassCount
    ) {}

    long nextOrderCode() {
        String sql = dialect.postgres()
            ? "SELECT nextval('billing.order_code_seq')"
            : "SELECT NEXT VALUE FOR billing.order_code_seq";
        return db.sql(sql).query(Long.class).single();
    }

    Optional<PlanRow> findPlan(String code) {
        return db.sql("""
                SELECT code, name_vi, name_en, description_vi, description_en,
                       price_vnd, duration_days, tier, ai_daily_limit, active,
                       plan_type, credit_amount, seat_count, gift_pass_count
                FROM billing.plans
                WHERE code = :code
                """)
            .param("code", code)
            .query((rs, i) -> new PlanRow(
                rs.getString("code"),
                rs.getString("name_vi"),
                rs.getString("name_en"),
                rs.getString("description_vi"),
                rs.getString("description_en"),
                rs.getInt("price_vnd"),
                rs.getInt("duration_days"),
                rs.getString("tier"),
                rs.getInt("ai_daily_limit"),
                rs.getBoolean("active"),
                rs.getString("plan_type"),
                rs.getInt("credit_amount"),
                rs.getInt("seat_count"),
                rs.getInt("gift_pass_count")
            ))
            .optional();
    }

    void ensureUserExists(String userId) {
        Long count = db.sql("SELECT COUNT(*) FROM auth.users WHERE id = :id AND deactivated_at IS NULL")
            .param("id", userId)
            .query(Long.class)
            .single();
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
        }
    }

    void lockUser(String userId) {
        Optional<String> found = db.sql("SELECT id FROM auth.users WHERE id = :id FOR UPDATE")
            .param("id", userId)
            .query(String.class)
            .optional();
        if (found.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
        }
    }

    void lockUsersInOrder(String firstUserId, String secondUserId) {
        if (firstUserId == null && secondUserId == null) {
            return;
        }
        if (secondUserId == null || secondUserId.equals(firstUserId)) {
            lockUser(firstUserId);
            return;
        }
        if (firstUserId == null) {
            lockUser(secondUserId);
            return;
        }
        if (firstUserId.compareTo(secondUserId) <= 0) {
            lockUser(firstUserId);
            lockUser(secondUserId);
        } else {
            lockUser(secondUserId);
            lockUser(firstUserId);
        }
    }

    SubscriptionView createStackedSubscription(
        String userId,
        String orderId,
        String tier,
        int aiDailyLimit,
        int durationDays,
        Instant now
    ) {
        lockUser(userId);

        Optional<Instant> currentEndsAt = db.sql("""
                SELECT ends_at
                FROM billing.subscriptions
                WHERE user_id = :userId AND status = 'ACTIVE' AND ends_at > :now
                ORDER BY ends_at DESC
                LIMIT 1
                """)
            .param("userId", userId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query((rs, i) -> rs.getObject("ends_at", OffsetDateTime.class).toInstant())
            .optional();

        Instant startsAt = currentEndsAt.filter(end -> end.isAfter(now)).orElse(now);
        Instant endsAt = startsAt.plus(Duration.ofDays(durationDays));
        String subId = UlidCreator.getMonotonicUlid().toString();

        db.sql("""
                INSERT INTO billing.subscriptions (
                    id, user_id, order_id, tier, ai_daily_limit, starts_at, ends_at, status, created_at
                ) VALUES (
                    :id, :userId, :orderId, :tier, :aiDailyLimit, :startsAt, :endsAt, 'ACTIVE', :createdAt
                )
                """)
            .param("id", subId)
            .param("userId", userId)
            .param("orderId", orderId, Types.VARCHAR)
            .param("tier", tier)
            .param("aiDailyLimit", aiDailyLimit)
            .param("startsAt", startsAt.atOffset(ZoneOffset.UTC))
            .param("endsAt", endsAt.atOffset(ZoneOffset.UTC))
            .param("createdAt", now.atOffset(ZoneOffset.UTC))
            .update();

        return new SubscriptionView(subId, orderId, tier, aiDailyLimit, startsAt, endsAt, "ACTIVE", now);
    }

    String grantCreditWallet(String userId, String orderId, String source, int points, int validDays, Instant now) {
        if (points <= 0) return null;
        lockUser(userId);

        // Consolidate any unexpired leftover Top-up points into the new wallet so fractional balances never get stranded.
        record CarryOver(int carriedPoints, Instant maxExpiresAt) {}
        CarryOver carry = db.sql("""
                SELECT COALESCE(SUM(remaining_points), 0) AS carried, MAX(expires_at) AS max_exp
                FROM billing.ai_credit_wallets
                WHERE user_id = :userId AND remaining_points > 0 AND expires_at > :now
                """)
            .param("userId", userId)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query((rs, i) -> {
                OffsetDateTime maxExp = rs.getObject("max_exp", OffsetDateTime.class);
                return new CarryOver(rs.getInt("carried"), maxExp == null ? null : maxExp.toInstant());
            })
            .single();

        if (carry.carriedPoints() > 0) {
            db.sql("""
                    UPDATE billing.ai_credit_wallets
                    SET remaining_points = 0
                    WHERE user_id = :userId AND remaining_points > 0 AND expires_at > :now
                    """)
                .param("userId", userId)
                .param("now", now.atOffset(ZoneOffset.UTC))
                .update();
        }

        int totalPoints = points + carry.carriedPoints();
        String walletId = UlidCreator.getMonotonicUlid().toString();
        Instant baseExpiry = now.plus(Duration.ofDays(Math.max(1, validDays)));
        Instant expiresAt = (carry.maxExpiresAt() != null && carry.maxExpiresAt().isAfter(baseExpiry))
            ? carry.maxExpiresAt()
            : baseExpiry;

        db.sql("""
                INSERT INTO billing.ai_credit_wallets (
                    id, user_id, order_id, source, initial_points, remaining_points, expires_at, created_at
                ) VALUES (
                    :id, :userId, :orderId, :source, :points, :points, :expiresAt, :createdAt
                )
                """)
            .param("id", walletId)
            .param("userId", userId)
            .param("orderId", orderId, Types.VARCHAR)
            .param("source", source)
            .param("points", totalPoints)
            .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
            .param("createdAt", now.atOffset(ZoneOffset.UTC))
            .update();
        return walletId;
    }
}
