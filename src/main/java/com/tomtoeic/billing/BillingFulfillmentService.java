package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.billing.BillingAccountLedger.PlanRow;
import com.tomtoeic.billing.BillingModels.WebhookAck;
import com.tomtoeic.billing.PaymentGateway.VerifiedWebhook;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.function.UnaryOperator;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
class BillingFulfillmentService {
    private static final Logger log = LoggerFactory.getLogger(BillingFulfillmentService.class);
    private static final int GIFT_CODE_MAX_ATTEMPTS = 10;

    private final JdbcClient db;
    private final PaymentGateway gateway;
    private final BillingAccountLedger ledger;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final TransactionTemplate requiresNewTx;
    private final TransactionTemplate nestedTx;

    BillingFulfillmentService(
        JdbcClient db,
        PaymentGateway gateway,
        BillingAccountLedger ledger,
        @Qualifier("learningClock") Clock clock,
        PlatformTransactionManager txManager
    ) {
        this.db = db;
        this.gateway = gateway;
        this.ledger = ledger;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.requiresNewTx = new TransactionTemplate(txManager);
        this.requiresNewTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.nestedTx = new TransactionTemplate(txManager);
        this.nestedTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    private record LockedOrder(
        String id,
        String userId,
        String planCode,
        int amountVnd,
        String status,
        Instant expiresAt
    ) {}

    record FulfillmentOutcome(
        boolean processed,
        String orderId,
        String userId,
        int orderAmountVnd,
        String webhookStatus,
        String note
    ) {}

    WebhookAck handlePayOsWebhook(String rawBody, String headerSignature) {
        VerifiedWebhook verified = gateway.verifyWebhook(rawBody, headerSignature);
        Instant now = clock.instant();
        log.info(
            "BILLING_AUDIT event=payos_webhook_verified orderCode={} paid={} rawCode={} amountVnd={}",
            verified.providerOrderCode(), verified.paid(), verified.rawCode(), verified.amountVnd()
        );

        if (!verified.paid()) {
            tx.executeWithoutResult(status -> recordWebhookEvent(
                "PAYOS",
                verified.providerOrderCode(),
                "IGNORED",
                rawBody,
                "Non-paid status code: " + verified.rawCode(),
                now
            ));
            return new WebhookAck(true, false, "IGNORED", null);
        }

        try {
            FulfillmentOutcome outcome = tx.execute(status -> {
                FulfillmentOutcome res = fulfillPaidOrderInTx(verified.providerOrderCode(), verified.amountVnd(), true);
                recordWebhookEvent("PAYOS", verified.providerOrderCode(), res.webhookStatus(), rawBody, res.note(), now);
                return res;
            });
            if (outcome == null) {
                throw new IllegalStateException("Fulfillment transaction returned null");
            }
            if ("LATE_SETTLED_RECONCILE".equals(outcome.webhookStatus())) {
                log.warn(
                    "BILLING_AUDIT event=webhook_late_settled_reconcile orderId={} userId={} orderCode={} paidAmountVnd={} orderAmountVnd={}",
                    outcome.orderId(), outcome.userId(), verified.providerOrderCode(), verified.amountVnd(), outcome.orderAmountVnd()
                );
                return new WebhookAck(true, false, "LATE_SETTLED_RECONCILE", outcome.orderId());
            }
            return new WebhookAck(true, outcome.processed(), "PAID", outcome.orderId());
        } catch (ResponseStatusException ex) {
            String auditStatus = ex.getStatusCode().value() == HttpStatus.NOT_FOUND.value()
                ? "ORDER_NOT_FOUND"
                : ex.getStatusCode().value() == HttpStatus.BAD_REQUEST.value()
                    ? "REJECTED_AMOUNT"
                    : "FAILED";
            recordWebhookEventRequiresNew("PAYOS", verified.providerOrderCode(), auditStatus, rawBody, ex.getReason(), now);
            throw ex;
        }
    }

    @Transactional
    FulfillmentOutcome fulfillPaidOrder(String providerOrderCode, Integer paidAmountVnd) {
        return fulfillPaidOrderInTx(providerOrderCode, paidAmountVnd, false);
    }

    private FulfillmentOutcome fulfillPaidOrderInTx(String providerOrderCode, Integer paidAmountVnd, boolean fromWebhook) {
        // Look up user_id without lock first, then lock auth.users BEFORE billing.orders to preserve global lock order.
        String ownerUserId = db.sql("""
                SELECT user_id
                FROM billing.orders
                WHERE provider_order_code = :code
                """)
            .param("code", providerOrderCode)
            .query(String.class)
            .optional()
            .orElseThrow(() -> {
                log.warn("BILLING_AUDIT event=fulfillment_order_not_found orderCode={}", providerOrderCode);
                return new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng tương ứng.");
            });

        ledger.lockUser(ownerUserId);

        LockedOrder order = db.sql("""
                SELECT id, user_id, plan_code, amount_vnd, status, expires_at
                FROM billing.orders
                WHERE provider_order_code = :code
                FOR UPDATE
                """)
            .param("code", providerOrderCode)
            .query((rs, i) -> new LockedOrder(
                rs.getString("id"),
                rs.getString("user_id"),
                rs.getString("plan_code"),
                rs.getInt("amount_vnd"),
                rs.getString("status"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant()
            ))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn hàng tương ứng."));

        if ("PAID".equals(order.status())) {
            log.info("BILLING_AUDIT event=fulfillment_duplicate_paid orderId={} userId={} orderCode={}",
                order.id(), order.userId(), providerOrderCode);
            return new FulfillmentOutcome(false, order.id(), order.userId(), order.amountVnd(), "DUPLICATE_PAID", null);
        }

        if (paidAmountVnd == null || paidAmountVnd < order.amountVnd()) {
            log.warn(
                "BILLING_AUDIT event=fulfillment_rejected_amount orderId={} userId={} orderCode={} paidAmountVnd={} expectedAmountVnd={}",
                order.id(), order.userId(), providerOrderCode, paidAmountVnd, order.amountVnd()
            );
            throw new ResponseStatusException(
                HttpStatus.BAD_REQUEST,
                "Số tiền thanh toán không hợp lệ hoặc thấp hơn giá trị đơn hàng."
            );
        }

        if ("CANCELLED".equals(order.status())) {
            if (fromWebhook) {
                String note = "Verified paid webhook received for CANCELLED order " + order.id()
                    + " (paidAmountVnd=" + paidAmountVnd + ", orderAmountVnd=" + order.amountVnd()
                    + "); requires manual reconciliation.";
                return new FulfillmentOutcome(false, order.id(), order.userId(), order.amountVnd(), "LATE_SETTLED_RECONCILE", note);
            }
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng đã bị hủy.");
        }

        Instant now = clock.instant();
        db.sql("UPDATE billing.orders SET status = 'PAID', paid_at = :paidAt WHERE id = :id")
            .param("paidAt", now.atOffset(ZoneOffset.UTC))
            .param("id", order.id())
            .update();

        PlanRow plan = ledger.findPlan(order.planCode())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Không tìm thấy cấu hình gói."));

        if ("TOPUP".equalsIgnoreCase(plan.planType())) {
            String walletId = ledger.grantCreditWallet(order.userId(), order.id(), "TOPUP", plan.creditAmount(), plan.durationDays(), now);
            log.info(
                "BILLING_AUDIT event=order_fulfilled_topup orderId={} userId={} planCode={} amountVnd={} points={} walletId={}",
                order.id(), order.userId(), order.planCode(), order.amountVnd(), plan.creditAmount(), walletId
            );
            return new FulfillmentOutcome(true, order.id(), order.userId(), order.amountVnd(), "PAID", null);
        }

        record Purchased(String tier, int daily, int days) {}
        var bought = db.sql("SELECT tier,daily_limit,duration_days FROM billing.order_policy WHERE order_id=:id")
            .param("id", order.id())
            .query((rs, i) -> new Purchased(rs.getString(1), rs.getInt(2), rs.getInt(3)))
            .optional()
            .orElseGet(() -> new Purchased(plan.tier(), plan.aiDailyLimit(), plan.durationDays()));
        var sub = ledger.createStackedSubscription(order.userId(), order.id(), bought.tier(), bought.daily(), bought.days(), now);

        if ("SQUAD".equalsIgnoreCase(plan.planType()) && plan.seatCount() > 1) {
            mintGiftPasses(order.userId(), order.id(), "SQUAD_SEAT", bought.days(), plan.seatCount() - 1, 30, now);
        }
        if (plan.giftPassCount() > 0) {
            mintGiftPasses(order.userId(), order.id(), "FRIEND_GIFT_7D", 7, plan.giftPassCount(), 90, now);
        }

        log.info(
            "BILLING_AUDIT event=order_fulfilled_subscription orderId={} userId={} planCode={} amountVnd={} subscriptionId={} durationDays={}",
            order.id(), order.userId(), order.planCode(), order.amountVnd(), sub.id(), bought.days()
        );
        return new FulfillmentOutcome(true, order.id(), order.userId(), order.amountVnd(), "PAID", null);
    }

    void mintGiftPasses(
        String ownerUserId,
        String orderId,
        String passType,
        int durationDays,
        int count,
        int claimWindowDays,
        Instant now
    ) {
        mintGiftPasses(ownerUserId, orderId, passType, durationDays, count, claimWindowDays, now, GrowthService::randomCode);
    }

    void mintGiftPasses(
        String ownerUserId,
        String orderId,
        String passType,
        int durationDays,
        int count,
        int claimWindowDays,
        Instant now,
        UnaryOperator<String> codeGenerator
    ) {
        String prefix = "SQUAD_SEAT".equals(passType) ? "SQD" : "GFT";
        Instant expiresAt = now.plus(Duration.ofDays(claimWindowDays));
        for (int i = 0; i < count; i++) {
            boolean inserted = false;
            for (int attempt = 0; attempt < GIFT_CODE_MAX_ATTEMPTS; attempt++) {
                String code = codeGenerator.apply(prefix);
                try {
                    nestedTx.executeWithoutResult(status -> db.sql("""
                            INSERT INTO billing.gift_passes(
                                id, code, owner_user_id, source_order_id, pass_type,
                                duration_days, status, expires_at, created_at
                            ) VALUES (
                                :id, :code, :owner, :orderId, :passType,
                                :days, 'AVAILABLE', :exp, :at
                            )
                            """)
                        .param("id", UlidCreator.getMonotonicUlid().toString())
                        .param("code", code)
                        .param("owner", ownerUserId)
                        .param("orderId", orderId, Types.VARCHAR)
                        .param("passType", passType)
                        .param("days", durationDays)
                        .param("exp", expiresAt.atOffset(ZoneOffset.UTC))
                        .param("at", now.atOffset(ZoneOffset.UTC))
                        .update());
                    inserted = true;
                    break;
                } catch (DuplicateKeyException dup) {
                    log.warn(
                        "BILLING_AUDIT event=gift_pass_code_collision orderId={} passType={} attempt={}",
                        orderId, passType, attempt + 1
                    );
                }
            }
            if (!inserted) {
                throw new IllegalStateException("Không thể tạo mã quà tặng duy nhất sau " + GIFT_CODE_MAX_ATTEMPTS + " lần thử.");
            }
        }
        log.info(
            "BILLING_AUDIT event=gift_passes_minted orderId={} ownerUserId={} passType={} count={}",
            orderId, ownerUserId, passType, count
        );
    }

    private void recordWebhookEventRequiresNew(
        String provider,
        String orderCode,
        String status,
        String payloadJson,
        String errorNote,
        Instant receivedAt
    ) {
        requiresNewTx.executeWithoutResult(txStatus ->
            recordWebhookEvent(provider, orderCode, status, payloadJson, errorNote, receivedAt)
        );
    }

    private void recordWebhookEvent(
        String provider,
        String orderCode,
        String status,
        String payloadJson,
        String errorNote,
        Instant receivedAt
    ) {
        db.sql("""
                INSERT INTO billing.webhook_events (
                    id, provider, order_code, status, payload_json, error_note, received_at
                ) VALUES (
                    :id, :provider, :orderCode, :status, :payloadJson, :errorNote, :receivedAt
                )
                """)
            .param("id", UlidCreator.getMonotonicUlid().toString())
            .param("provider", provider)
            .param("orderCode", orderCode, Types.VARCHAR)
            .param("status", status)
            .param("payloadJson", payloadJson == null ? "" : payloadJson)
            .param("errorNote", errorNote, Types.VARCHAR)
            .param("receivedAt", receivedAt.atOffset(ZoneOffset.UTC))
            .update();
    }
}
