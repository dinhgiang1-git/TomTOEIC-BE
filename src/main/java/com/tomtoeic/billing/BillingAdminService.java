package com.tomtoeic.billing;

import com.tomtoeic.billing.BillingAccountLedger.PlanRow;
import com.tomtoeic.billing.BillingModels.AdminGrantRequest;
import com.tomtoeic.billing.BillingModels.AdminGrantResponse;
import com.tomtoeic.billing.BillingModels.AdminRevokeWalletResponse;
import com.tomtoeic.billing.BillingModels.Entitlement;
import com.tomtoeic.billing.BillingModels.SubscriptionView;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
class BillingAdminService {
    private static final Logger log = LoggerFactory.getLogger(BillingAdminService.class);
    private static final int DEFAULT_PRO_AI_LIMIT = 60;
    private static final int DEFAULT_INTENSIVE_AI_LIMIT = 200;

    private final JdbcClient db;
    private final EntitlementService entitlements;
    private final BillingAccountLedger ledger;
    private final Clock clock;

    BillingAdminService(
        JdbcClient db,
        EntitlementService entitlements,
        BillingAccountLedger ledger,
        @Qualifier("learningClock") Clock clock
    ) {
        this.db = db;
        this.entitlements = entitlements;
        this.ledger = ledger;
        this.clock = clock;
    }

    @Transactional
    AdminGrantResponse adminGrant(AdminGrantRequest request) {
        if (request == null || request.userId() == null || request.userId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId là bắt buộc.");
        }
        String userId = request.userId().trim();
        ledger.lockUser(userId);

        String tier;
        int durationDays;
        int aiDailyLimit;

        if (request.planCode() != null && !request.planCode().isBlank()) {
            PlanRow plan = ledger.findPlan(request.planCode().trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy gói cước."));
            if ("TOPUP".equalsIgnoreCase(plan.planType())) {
                Instant now = clock.instant();
                String walletId = ledger.grantCreditWallet(userId, null, "ADMIN_GRANT", plan.creditAmount(), plan.durationDays(), now);
                log.info(
                    "BILLING_AUDIT event=admin_grant_wallet userId={} planCode={} points={} validDays={} walletId={}",
                    userId, plan.code(), plan.creditAmount(), plan.durationDays(), walletId
                );
                return new AdminGrantResponse(null, entitlements.of(userId));
            }
            tier = plan.tier();
            durationDays = request.durationDays() != null ? request.durationDays() : plan.durationDays();
            aiDailyLimit = request.aiDailyLimit() != null ? request.aiDailyLimit() : plan.aiDailyLimit();
        } else {
            if (request.tier() == null || request.tier().isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Cần cung cấp planCode hoặc tier (PRO/INTENSIVE).");
            }
            tier = request.tier().trim().toUpperCase(Locale.ROOT);
            if (!"PRO".equals(tier) && !"INTENSIVE".equals(tier)) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Tier phải là PRO hoặc INTENSIVE.");
            }
            if (request.durationDays() == null) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "durationDays là bắt buộc khi không truyền planCode.");
            }
            durationDays = request.durationDays();
            aiDailyLimit = request.aiDailyLimit() != null
                ? request.aiDailyLimit()
                : ("INTENSIVE".equals(tier) ? DEFAULT_INTENSIVE_AI_LIMIT : DEFAULT_PRO_AI_LIMIT);
        }

        if (durationDays < 1 || durationDays > 3650) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "durationDays phải từ 1 đến 3650 ngày.");
        }
        if (aiDailyLimit < 1 || aiDailyLimit > 10000) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "aiDailyLimit không hợp lệ.");
        }

        Instant now = clock.instant();
        SubscriptionView sub = ledger.createStackedSubscription(userId, null, tier, aiDailyLimit, durationDays, now);
        Entitlement entitlement = entitlements.of(userId);
        log.info(
            "BILLING_AUDIT event=admin_grant_subscription userId={} subscriptionId={} tier={} durationDays={} aiDailyLimit={}",
            userId, sub.id(), tier, durationDays, aiDailyLimit
        );
        return new AdminGrantResponse(sub, entitlement);
    }

    @Transactional
    AdminGrantResponse adminRevokeSubscription(String subscriptionId) {
        // Non-locking lookup of user_id first so auth.users is ALWAYS locked before billing.subscriptions.
        String userId = db.sql("SELECT user_id FROM billing.subscriptions WHERE id = :id")
            .param("id", subscriptionId)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy gói đăng ký."));

        ledger.lockUser(userId);

        record SubLookup(String id, String userId, String orderId, String tier, int aiDailyLimit,
                         Instant startsAt, Instant endsAt, String status, Instant createdAt) {}
        SubLookup sub = db.sql("""
                SELECT id, user_id, order_id, tier, ai_daily_limit, starts_at, ends_at, status, created_at
                FROM billing.subscriptions
                WHERE id = :id
                FOR UPDATE
                """)
            .param("id", subscriptionId)
            .query((rs, i) -> new SubLookup(
                rs.getString("id"),
                rs.getString("user_id"),
                rs.getString("order_id"),
                rs.getString("tier"),
                rs.getInt("ai_daily_limit"),
                rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                rs.getObject("ends_at", OffsetDateTime.class).toInstant(),
                rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()
            ))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy gói đăng ký."));

        if (!"REVOKED".equals(sub.status())) {
            db.sql("UPDATE billing.subscriptions SET status = 'REVOKED' WHERE id = :id")
                .param("id", sub.id())
                .update();
        }
        log.info(
            "BILLING_AUDIT event=admin_revoke_subscription subscriptionId={} userId={} previousStatus={}",
            sub.id(), sub.userId(), sub.status()
        );
        SubscriptionView view = new SubscriptionView(
            sub.id(), sub.orderId(), sub.tier(), sub.aiDailyLimit(),
            sub.startsAt(), sub.endsAt(), "REVOKED", sub.createdAt()
        );
        return new AdminGrantResponse(view, entitlements.of(sub.userId()));
    }

    @Transactional
    AdminRevokeWalletResponse adminRevokeWallet(String walletId) {
        // Non-locking lookup of user_id first so auth.users is ALWAYS locked before billing.ai_credit_wallets.
        String userId = db.sql("SELECT user_id FROM billing.ai_credit_wallets WHERE id = :id")
            .param("id", walletId)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy ví Điểm AI."));

        ledger.lockUser(userId);

        record WalletLookup(String id, String userId, int remainingPoints) {}
        WalletLookup wallet = db.sql("""
                SELECT id, user_id, remaining_points
                FROM billing.ai_credit_wallets
                WHERE id = :id
                FOR UPDATE
                """)
            .param("id", walletId)
            .query((rs, i) -> new WalletLookup(rs.getString("id"), rs.getString("user_id"), rs.getInt("remaining_points")))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy ví Điểm AI."));

        Instant now = clock.instant();
        db.sql("UPDATE billing.ai_credit_wallets SET remaining_points = 0, expires_at = :now WHERE id = :id")
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("id", wallet.id())
            .update();

        int remaining = db.sql("""
                SELECT COALESCE(SUM(remaining_points), 0)
                FROM billing.ai_credit_wallets
                WHERE user_id = :u AND remaining_points > 0 AND expires_at > :now
                """)
            .param("u", wallet.userId())
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query(Integer.class)
            .single();

        log.info(
            "BILLING_AUDIT event=admin_revoke_wallet walletId={} userId={} revokedPoints={} remainingTopupPoints={}",
            wallet.id(), wallet.userId(), wallet.remainingPoints(), remaining
        );
        return new AdminRevokeWalletResponse(wallet.id(), wallet.userId(), wallet.remainingPoints(), remaining);
    }
}
