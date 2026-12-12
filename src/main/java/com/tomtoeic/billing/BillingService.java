package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.billing.BillingModels.*;
import com.tomtoeic.billing.PaymentGateway.CreatePaymentRequest;
import com.tomtoeic.billing.PaymentGateway.CreatePaymentResult;
import com.tomtoeic.billing.PaymentGateway.VerifiedWebhook;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BillingService {
    private static final int DEFAULT_PRO_AI_LIMIT = 60;
    private static final int DEFAULT_INTENSIVE_AI_LIMIT = 200;
    private static final AtomicLong ORDER_CODE_SEQ =
        new AtomicLong((System.currentTimeMillis() % 1_000_000_000L) * 1000L + 100L);

    private final JdbcClient db;
    private final PaymentGateway gateway;
    private final EntitlementService entitlements;
    private final BillingProperties properties;
    private final Clock clock;

    public BillingService(
        JdbcClient db,
        PaymentGateway gateway,
        EntitlementService entitlements,
        BillingProperties properties,
        @Qualifier("learningClock") Clock clock
    ) {
        this.db = db;
        this.gateway = gateway;
        this.entitlements = entitlements;
        this.properties = properties;
        this.clock = clock;
    }

    private record PlanRow(
        String code,
        String nameVi,
        String nameEn,
        String descriptionVi,
        String descriptionEn,
        int priceVnd,
        int durationDays,
        String tier,
        int aiDailyLimit,
        boolean active
    ) {
        PlanView toView() {
            return new PlanView(code, nameVi, nameEn, descriptionVi, descriptionEn, priceVnd, durationDays, tier, aiDailyLimit);
        }
    }

    private record LockedOrder(
        String id,
        String userId,
        String planCode,
        int amountVnd,
        String status,
        Instant expiresAt
    ) {}

    private record FulfillmentResult(boolean processed, String orderId) {}

    public PlansResponse listPlans() {
        List<PlanView> plans = db.sql("""
                SELECT code, name_vi, name_en, description_vi, description_en,
                       price_vnd, duration_days, tier, ai_daily_limit, active
                FROM billing.plans
                WHERE active = true
                ORDER BY sort_order ASC, price_vnd ASC
                """)
            .query((rs, i) -> new PlanView(
                rs.getString("code"),
                rs.getString("name_vi"),
                rs.getString("name_en"),
                rs.getString("description_vi"),
                rs.getString("description_en"),
                rs.getInt("price_vnd"),
                rs.getInt("duration_days"),
                rs.getString("tier"),
                rs.getInt("ai_daily_limit")
            ))
            .list();
        return new PlansResponse(plans, gateway.isStubMode());
    }

    public BillingMeResponse me(String userId) {
        Entitlement entitlement = entitlements.of(userId);
        Instant now = clock.instant();

        List<SubscriptionView> subscriptions = db.sql("""
                SELECT id, order_id, tier, ai_daily_limit, starts_at, ends_at, status, created_at
                FROM billing.subscriptions
                WHERE user_id = :userId
                ORDER BY created_at DESC, id DESC
                LIMIT 20
                """)
            .param("userId", userId)
            .query((rs, i) -> new SubscriptionView(
                rs.getString("id"),
                rs.getString("order_id"),
                rs.getString("tier"),
                rs.getInt("ai_daily_limit"),
                rs.getObject("starts_at", OffsetDateTime.class).toInstant(),
                rs.getObject("ends_at", OffsetDateTime.class).toInstant(),
                rs.getString("status"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant()
            ))
            .list();

        List<OrderView> orders = db.sql("""
                SELECT o.id, o.plan_code, p.name_vi, p.name_en, p.tier, p.duration_days,
                       o.amount_vnd, o.provider, o.provider_order_code, o.checkout_url, o.qr_code,
                       o.status, o.paid_at, o.created_at, o.expires_at
                FROM billing.orders o
                JOIN billing.plans p ON p.code = o.plan_code
                WHERE o.user_id = :userId
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT 20
                """)
            .param("userId", userId)
            .query((rs, i) -> mapOrderView(rs, now))
            .list();

        return new BillingMeResponse(entitlement, subscriptions, orders, gateway.isStubMode());
    }

    public OrderView getOrder(String userId, String orderId) {
        Instant now = clock.instant();
        return db.sql("""
                SELECT o.id, o.plan_code, p.name_vi, p.name_en, p.tier, p.duration_days,
                       o.amount_vnd, o.provider, o.provider_order_code, o.checkout_url, o.qr_code,
                       o.status, o.paid_at, o.created_at, o.expires_at
                FROM billing.orders o
                JOIN billing.plans p ON p.code = o.plan_code
                WHERE o.id = :id AND o.user_id = :userId
                """)
            .param("id", orderId)
            .param("userId", userId)
            .query((rs, i) -> mapOrderView(rs, now))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn thanh toán."));
    }

    @Transactional
    public OrderView createOrder(String userId, String rawPlanCode) {
        if (rawPlanCode == null || rawPlanCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã gói không được để trống.");
        }
        String planCode = rawPlanCode.trim().toUpperCase(Locale.ROOT);
        PlanRow plan = findPlan(planCode)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy gói cước."));
        if (!plan.active()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Gói cước này hiện không mở bán.");
        }

        ensureUserExists(userId);

        Instant now = clock.instant();
        Instant expiresAt = now.plus(Duration.ofMinutes(properties.orderExpiryMinutes()));
        String orderId = UlidCreator.getMonotonicUlid().toString();
        long orderCode = ORDER_CODE_SEQ.incrementAndGet();

        CreatePaymentResult created = gateway.createPaymentLink(new CreatePaymentRequest(
            orderId,
            orderCode,
            plan.priceVnd(),
            "TOMTOEIC " + plan.code(),
            properties.returnUrl(),
            properties.cancelUrl(),
            expiresAt
        ));

        db.sql("""
                INSERT INTO billing.orders (
                    id, user_id, plan_code, amount_vnd, provider, provider_order_code,
                    checkout_url, qr_code, status, paid_at, created_at, expires_at
                ) VALUES (
                    :id, :userId, :planCode, :amountVnd, :provider, :providerOrderCode,
                    :checkoutUrl, :qrCode, 'PENDING', NULL, :createdAt, :expiresAt
                )
                """)
            .param("id", orderId)
            .param("userId", userId)
            .param("planCode", plan.code())
            .param("amountVnd", plan.priceVnd())
            .param("provider", created.provider())
            .param("providerOrderCode", created.providerOrderCode())
            .param("checkoutUrl", created.checkoutUrl(), Types.VARCHAR)
            .param("qrCode", created.qrCode(), Types.VARCHAR)
            .param("createdAt", now.atOffset(ZoneOffset.UTC))
            .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
            .update();

        return new OrderView(
            orderId,
            plan.code(),
            plan.nameVi(),
            plan.nameEn(),
            plan.tier(),
            plan.durationDays(),
            plan.priceVnd(),
            created.provider(),
            created.providerOrderCode(),
            created.checkoutUrl(),
            created.qrCode(),
            "PENDING",
            created.stubMode(),
            null,
            now,
            expiresAt
        );
    }

    @Transactional
    public OrderView simulatePay(String userId, String orderId) {
        if (!gateway.isStubMode()) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Chức năng thanh toán thử chỉ khả dụng ở chế độ stub."
            );
        }
        record OrderLookup(String providerOrderCode, int amountVnd, String status, Instant expiresAt) {}
        OrderLookup lookup = db.sql("""
                SELECT provider_order_code, amount_vnd, status, expires_at
                FROM billing.orders
                WHERE id = :id AND user_id = :userId
                """)
            .param("id", orderId)
            .param("userId", userId)
            .query((rs, i) -> new OrderLookup(
                rs.getString("provider_order_code"),
                rs.getInt("amount_vnd"),
                rs.getString("status"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant()
            ))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn thanh toán."));

        if ("PENDING".equals(lookup.status()) && !clock.instant().isBefore(lookup.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn thanh toán đã hết hạn.");
        }

        fulfillPaidOrder(lookup.providerOrderCode(), lookup.amountVnd());
        return getOrder(userId, orderId);
    }

    @Transactional
    public WebhookAck handlePayOsWebhook(String rawBody, String headerSignature) {
        VerifiedWebhook verified = gateway.verifyWebhook(rawBody, headerSignature);
        if (!verified.paid()) {
            return new WebhookAck(true, false, "IGNORED", null);
        }
        FulfillmentResult result = fulfillPaidOrder(verified.providerOrderCode(), verified.amountVnd());
        return new WebhookAck(true, result.processed(), "PAID", result.orderId());
    }

    private FulfillmentResult fulfillPaidOrder(String providerOrderCode, Integer paidAmountVnd) {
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
            return new FulfillmentResult(false, order.id());
        }
        if ("CANCELLED".equals(order.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng đã bị hủy.");
        }
        if (paidAmountVnd != null && paidAmountVnd < order.amountVnd()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Số tiền thanh toán thấp hơn giá trị đơn hàng.");
        }

        Instant now = clock.instant();
        db.sql("UPDATE billing.orders SET status = 'PAID', paid_at = :paidAt WHERE id = :id")
            .param("paidAt", now.atOffset(ZoneOffset.UTC))
            .param("id", order.id())
            .update();

        PlanRow plan = findPlan(order.planCode())
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Không tìm thấy cấu hình gói."));

        createStackedSubscription(order.userId(), order.id(), plan.tier(), plan.aiDailyLimit(), plan.durationDays(), now);
        return new FulfillmentResult(true, order.id());
    }

    @Transactional
    public AdminGrantResponse adminGrant(AdminGrantRequest request) {
        if (request == null || request.userId() == null || request.userId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId là bắt buộc.");
        }
        String userId = request.userId().trim();
        lockUser(userId);

        String tier;
        int durationDays;
        int aiDailyLimit;

        if (request.planCode() != null && !request.planCode().isBlank()) {
            PlanRow plan = findPlan(request.planCode().trim().toUpperCase(Locale.ROOT))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy gói cước."));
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
        SubscriptionView sub = createStackedSubscription(userId, null, tier, aiDailyLimit, durationDays, now);
        Entitlement entitlement = entitlements.of(userId);
        return new AdminGrantResponse(sub, entitlement);
    }

    private SubscriptionView createStackedSubscription(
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

    private Optional<PlanRow> findPlan(String code) {
        return db.sql("""
                SELECT code, name_vi, name_en, description_vi, description_en,
                       price_vnd, duration_days, tier, ai_daily_limit, active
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
                rs.getBoolean("active")
            ))
            .optional();
    }

    private void ensureUserExists(String userId) {
        Long count = db.sql("SELECT COUNT(*) FROM auth.users WHERE id = :id AND deactivated_at IS NULL")
            .param("id", userId)
            .query(Long.class)
            .single();
        if (count == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
        }
    }

    private void lockUser(String userId) {
        Optional<String> found = db.sql("SELECT id FROM auth.users WHERE id = :id FOR UPDATE")
            .param("id", userId)
            .query(String.class)
            .optional();
        if (found.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy người dùng.");
        }
    }

    private OrderView mapOrderView(java.sql.ResultSet rs, Instant now) throws java.sql.SQLException {
        String rawStatus = rs.getString("status");
        OffsetDateTime paidAtRaw = rs.getObject("paid_at", OffsetDateTime.class);
        Instant createdAt = rs.getObject("created_at", OffsetDateTime.class).toInstant();
        Instant expiresAt = rs.getObject("expires_at", OffsetDateTime.class).toInstant();
        String effectiveStatus = ("PENDING".equals(rawStatus) && !now.isBefore(expiresAt)) ? "EXPIRED" : rawStatus;
        return new OrderView(
            rs.getString("id"),
            rs.getString("plan_code"),
            rs.getString("name_vi"),
            rs.getString("name_en"),
            rs.getString("tier"),
            rs.getInt("duration_days"),
            rs.getInt("amount_vnd"),
            rs.getString("provider"),
            rs.getString("provider_order_code"),
            rs.getString("checkout_url"),
            rs.getString("qr_code"),
            effectiveStatus,
            gateway.isStubMode(),
            paidAtRaw == null ? null : paidAtRaw.toInstant(),
            createdAt,
            expiresAt
        );
    }
}
