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
import java.util.Set;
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
    private static final String SPRINT_PLAN_CODE = "PREMIUM_SPRINT_7D";
    private static final Set<String> SPRINT_UPGRADE_TARGETS = Set.of("PREMIUM_QUARTERLY", "PREMIUM_YEARLY");
    private static final AtomicLong ORDER_CODE_SEQ =
        new AtomicLong((System.currentTimeMillis() % 1_000_000_000L) * 1000L + 100L);

    private final JdbcClient db;
    private final PaymentGateway gateway;
    private final EntitlementService entitlements;
    private final BillingProperties properties;
    private final Clock clock;
    private final LearningPolicy policy;
    private final ContentAccess access;

    public BillingService(
        JdbcClient db,
        PaymentGateway gateway,
        EntitlementService entitlements,
        BillingProperties properties,
        LearningPolicy policy,
        ContentAccess access,
        @Qualifier("learningClock") Clock clock
    ) {
        this.db = db;
        this.gateway = gateway;
        this.entitlements = entitlements;
        this.properties = properties;
        this.clock = clock;
        this.policy = policy;
        this.access = access;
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
        boolean active,
        String planType,
        int creditAmount,
        int seatCount,
        int giftPassCount
    ) {}

    private record LockedOrder(
        String id,
        String userId,
        String planCode,
        int amountVnd,
        String status,
        Instant expiresAt
    ) {}

    private record FulfillmentResult(boolean processed, String orderId) {}

    private static final int EARLY_RENEWAL_WINDOW_DAYS = 7;
    private static final int EARLY_RENEWAL_QUARTERLY_BONUS = 5;
    private static final int EARLY_RENEWAL_YEARLY_BONUS = 15;

    public EarlyRenewalStatus findEarlyRenewalStatus(String userId, Instant now) {
        if (userId == null || userId.isBlank()) {
            return new EarlyRenewalStatus(false, null, EARLY_RENEWAL_QUARTERLY_BONUS, EARLY_RENEWAL_YEARLY_BONUS);
        }
        Entitlement ent = entitlements.of(userId);
        Instant through = ent.paidThrough() != null ? ent.paidThrough() : ent.activeUntil();
        if (!ent.canAccessPremiumExams() || through == null) {
            return new EarlyRenewalStatus(false, null, EARLY_RENEWAL_QUARTERLY_BONUS, EARLY_RENEWAL_YEARLY_BONUS);
        }
        if (findActiveSprintCredit(userId, now).eligible()) {
            return new EarlyRenewalStatus(false, null, EARLY_RENEWAL_QUARTERLY_BONUS, EARLY_RENEWAL_YEARLY_BONUS);
        }
        boolean withinWindow = through.isAfter(now) && !through.isAfter(now.plus(Duration.ofDays(EARLY_RENEWAL_WINDOW_DAYS)));
        return new EarlyRenewalStatus(
            withinWindow,
            withinWindow ? through : null,
            EARLY_RENEWAL_QUARTERLY_BONUS,
            EARLY_RENEWAL_YEARLY_BONUS
        );
    }

    public boolean isSprintOfferEligible(String userId) {
        if (userId == null || userId.isBlank()) {
            return true;
        }
        if (entitlements.of(userId).canAccessPremiumExams()) {
            return false;
        }
        Long previousSprints = db.sql("""
                SELECT COUNT(*)
                FROM billing.orders
                WHERE user_id = :userId
                  AND plan_code = :sprintCode
                  AND status = 'PAID'
                """)
            .param("userId", userId)
            .param("sprintCode", SPRINT_PLAN_CODE)
            .query(Long.class)
            .single();
        return previousSprints == 0;
    }

    public SprintCreditStatus findActiveSprintCredit(String userId, Instant now) {
        if (userId == null || userId.isBlank()) {
            return new SprintCreditStatus(false, 0, null, null);
        }
        Instant cutoff = now.minus(Duration.ofDays(7));
        record SprintOrder(String id, int amountVnd, Instant paidAt) {}
        Optional<SprintOrder> found = db.sql("""
                SELECT o.id, o.amount_vnd, o.paid_at
                FROM billing.orders o
                WHERE o.user_id = :userId
                  AND o.plan_code = :sprintCode
                  AND o.status = 'PAID'
                  AND o.paid_at >= :cutoff
                  AND NOT EXISTS (
                      SELECT 1 FROM billing.orders u
                      WHERE u.credit_from_order_id = o.id
                        AND (u.status = 'PAID' OR (u.status = 'PENDING' AND u.expires_at > :now))
                  )
                ORDER BY o.paid_at DESC
                LIMIT 1
                """)
            .param("userId", userId)
            .param("sprintCode", SPRINT_PLAN_CODE)
            .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query((rs, i) -> new SprintOrder(
                rs.getString("id"),
                rs.getInt("amount_vnd"),
                rs.getObject("paid_at", OffsetDateTime.class).toInstant()
            ))
            .optional();

        return found
            .map(s -> new SprintCreditStatus(true, s.amountVnd(), s.paidAt().plus(Duration.ofDays(7)), s.id()))
            .orElseGet(() -> new SprintCreditStatus(false, 0, null, null));
    }

    public PlansResponse listPlans(String user) {
        Instant now = clock.instant();
        SprintCreditStatus sprintCredit = findActiveSprintCredit(user, now);

        List<PlanView> plans = db.sql("""
                SELECT code, name_vi, name_en, description_vi, description_en,
                       price_vnd, duration_days, tier, ai_daily_limit, active,
                       plan_type, credit_amount, seat_count, gift_pass_count
                FROM billing.plans
                WHERE active = true
                ORDER BY sort_order ASC, price_vnd ASC
                """)
            .query((rs, i) -> {
                String code = rs.getString("code");
                int price = rs.getInt("price_vnd");
                int durationDays = rs.getInt("duration_days");
                int aiDailyLimit = rs.getInt("ai_daily_limit");
                String planType = rs.getString("plan_type");
                int creditAmount = rs.getInt("credit_amount");
                int seatCount = rs.getInt("seat_count");
                int giftPassCount = rs.getInt("gift_pass_count");
                int discount = (sprintCredit.eligible() && SPRINT_UPGRADE_TARGETS.contains(code))
                    ? Math.min(sprintCredit.discountVnd(), Math.max(0, price - 1000))
                    : 0;
                return new PlanView(
                    code,
                    rs.getString("name_vi"),
                    rs.getString("name_en"),
                    rs.getString("description_vi"),
                    rs.getString("description_en"),
                    price,
                    durationDays,
                    rs.getString("tier"),
                    aiDailyLimit,
                    "TOPUP".equalsIgnoreCase(planType) ? null : policy.offer(code, aiDailyLimit, durationDays),
                    policy.dictionaryAvailable(),
                    policy.studyAvailable(),
                    planType,
                    creditAmount,
                    discount,
                    price - discount,
                    seatCount,
                    giftPassCount
                );
            })
            .list();

        boolean cohort = user == null ? policy.percent == 100 : policy.cohort(user);
        var free = policy.creditsV3
            ? LearningPolicy.creditTerms("FREE", properties.freeAiDailyLimit(), 0)
            : LearningPolicy.terms("FREE", properties.freeAiDailyLimit(), policy.enforce && cohort, 0);
        return new PlansResponse(
            plans,
            access.compareLibrary(user == null || cohort || policy.percent == 100),
            free,
            gateway.isStubMode(),
            sprintCredit,
            isSprintOfferEligible(user),
            findEarlyRenewalStatus(user, now)
        );
    }

    public LearningPolicy.Usage usage(String userId) {
        return policy.usage(userId);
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
                SELECT o.id, o.plan_code, p.name_vi, p.name_en,
                       COALESCE(snapshot.tier, p.tier) AS tier,
                       COALESCE(snapshot.duration_days, p.duration_days) AS duration_days,
                       o.amount_vnd, o.discount_vnd, p.plan_type, p.credit_amount,
                       o.provider, o.provider_order_code, o.checkout_url, o.qr_code,
                       o.status, o.paid_at, o.created_at, o.expires_at
                FROM billing.orders o
                JOIN billing.plans p ON p.code = o.plan_code
                LEFT JOIN billing.order_policy snapshot ON snapshot.order_id = o.id
                WHERE o.user_id = :userId
                ORDER BY o.created_at DESC, o.id DESC
                LIMIT 20
                """)
            .param("userId", userId)
            .query((rs, i) -> mapOrderView(rs, now))
            .list();

        return new BillingMeResponse(
            entitlement,
            subscriptions,
            orders,
            policy.usage(userId),
            gateway.isStubMode(),
            access.dailyPassStatus(userId),
            findActiveSprintCredit(userId, now),
            findEarlyRenewalStatus(userId, now)
        );
    }

    public OrderView getOrder(String userId, String orderId) {
        Instant now = clock.instant();
        return db.sql("""
                SELECT o.id, o.plan_code, p.name_vi, p.name_en,
                       COALESCE(snapshot.tier, p.tier) AS tier,
                       COALESCE(snapshot.duration_days, p.duration_days) AS duration_days,
                       o.amount_vnd, o.discount_vnd, p.plan_type, p.credit_amount,
                       o.provider, o.provider_order_code, o.checkout_url, o.qr_code,
                       o.status, o.paid_at, o.created_at, o.expires_at
                FROM billing.orders o
                JOIN billing.plans p ON p.code = o.plan_code
                LEFT JOIN billing.order_policy snapshot ON snapshot.order_id = o.id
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

        lockUser(userId);
        ensureUserExists(userId);

        Instant now = clock.instant();
        if (SPRINT_PLAN_CODE.equals(plan.code())) {
            if (entitlements.of(userId).canAccessPremiumExams()) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Tài khoản của bạn đang có gói Premium. Gói Nước rút 7 ngày chỉ áp dụng cho tài khoản chưa có gói Premium."
                );
            }
            Long previousSprints = db.sql("""
                    SELECT COUNT(*) FROM billing.orders
                    WHERE user_id = :userId AND plan_code = :sprintCode AND status = 'PAID'
                    """)
                .param("userId", userId)
                .param("sprintCode", SPRINT_PLAN_CODE)
                .query(Long.class)
                .single();
            if (previousSprints > 0) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Gói Nước rút 7 ngày chỉ áp dụng 1 lần duy nhất cho mỗi tài khoản."
                );
            }
        }

        // Never create or reuse an order when live mode is requested without PayOS credentials.
        if (!gateway.isStubMode() && !properties.isLivePayOsConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cổng thanh toán PayOS chưa được cấu hình.");
        }

        // Reuse an active PENDING order for the exact same plan if it still has > 5 minutes left and a valid QR/checkout URL.
        Instant reuseCutoff = now.plus(Duration.ofMinutes(5));
        Optional<String> existingSamePlanOrderId = db.sql("""
                SELECT id FROM billing.orders
                WHERE user_id = :userId
                  AND plan_code = :planCode
                  AND status = 'PENDING'
                  AND expires_at > :reuseCutoff
                  AND (qr_code IS NOT NULL OR checkout_url IS NOT NULL)
                  AND (:stubMode = true OR checkout_url IS NULL OR checkout_url NOT LIKE '%stub=true%')
                ORDER BY created_at DESC
                LIMIT 1
                """)
            .param("userId", userId)
            .param("planCode", plan.code())
            .param("reuseCutoff", reuseCutoff.atOffset(ZoneOffset.UTC))
            .param("stubMode", gateway.isStubMode())
            .query(String.class)
            .optional();
        if (existingSamePlanOrderId.isPresent()) {
            return getOrder(userId, existingSamePlanOrderId.get());
        }

        // Switching to a different plan of the same category cancels stale PENDING orders,
        // preventing orphan QR codes and immediately freeing any held Sprint upgrade credit.
        db.sql("""
                UPDATE billing.orders
                SET status = 'CANCELLED'
                WHERE user_id = :userId
                  AND status = 'PENDING'
                  AND plan_code <> :planCode
                  AND plan_code IN (SELECT code FROM billing.plans WHERE plan_type = :planType)
                """)
            .param("userId", userId)
            .param("planCode", plan.code())
            .param("planType", plan.planType())
            .update();

        int discountVnd = 0;
        String creditFromOrderId = null;
        if (SPRINT_UPGRADE_TARGETS.contains(plan.code())) {
            SprintCreditStatus credit = findActiveSprintCredit(userId, now);
            if (credit.eligible()) {
                discountVnd = Math.min(credit.discountVnd(), Math.max(0, plan.priceVnd() - 1000));
                creditFromOrderId = credit.sourceOrderId();
            }
        }
        int bonusDays = 0;
        if (discountVnd == 0 && SPRINT_UPGRADE_TARGETS.contains(plan.code())) {
            EarlyRenewalStatus renewal = findEarlyRenewalStatus(userId, now);
            if (renewal.eligible()) {
                bonusDays = "PREMIUM_YEARLY".equals(plan.code())
                    ? renewal.yearlyBonusDays()
                    : renewal.quarterlyBonusDays();
            }
        }
        int effectiveDurationDays = plan.durationDays() + bonusDays;
        int payableVnd = plan.priceVnd() - discountVnd;

        Instant expiresAt = now.plus(Duration.ofMinutes(properties.orderExpiryMinutes()));
        String orderId = UlidCreator.getMonotonicUlid().toString();
        long orderCode = ORDER_CODE_SEQ.incrementAndGet();

        CreatePaymentResult created = gateway.createPaymentLink(new CreatePaymentRequest(
            orderId,
            orderCode,
            payableVnd,
            "TOMTOEIC " + plan.code(),
            properties.returnUrl(),
            properties.cancelUrl(),
            expiresAt
        ));

        db.sql("""
                INSERT INTO billing.orders (
                    id, user_id, plan_code, amount_vnd, discount_vnd, credit_from_order_id,
                    provider, provider_order_code, checkout_url, qr_code, status, paid_at, created_at, expires_at
                ) VALUES (
                    :id, :userId, :planCode, :amountVnd, :discountVnd, :creditFromOrderId,
                    :provider, :providerOrderCode, :checkoutUrl, :qrCode, 'PENDING', NULL, :createdAt, :expiresAt
                )
                """)
            .param("id", orderId)
            .param("userId", userId)
            .param("planCode", plan.code())
            .param("amountVnd", payableVnd)
            .param("discountVnd", discountVnd)
            .param("creditFromOrderId", creditFromOrderId, Types.VARCHAR)
            .param("provider", created.provider())
            .param("providerOrderCode", created.providerOrderCode())
            .param("checkoutUrl", created.checkoutUrl(), Types.VARCHAR)
            .param("qrCode", created.qrCode(), Types.VARCHAR)
            .param("createdAt", now.atOffset(ZoneOffset.UTC))
            .param("expiresAt", expiresAt.atOffset(ZoneOffset.UTC))
            .update();

        int version = "TOPUP".equalsIgnoreCase(plan.planType())
            ? 3
            : policy.offer(plan.code(), plan.aiDailyLimit(), plan.durationDays()).policyVersion();
        db.sql("""
            INSERT INTO billing.order_policy(order_id,version,plan_code,duration_days,tier,daily_limit)
            VALUES(:id,:version,:code,:days,:tier,:daily)
            """)
            .param("id", orderId)
            .param("version", version)
            .param("code", plan.code())
            .param("days", effectiveDurationDays)
            .param("tier", plan.tier())
            .param("daily", plan.aiDailyLimit())
            .update();

        return new OrderView(
            orderId,
            plan.code(),
            plan.nameVi(),
            plan.nameEn(),
            plan.tier(),
            effectiveDurationDays,
            payableVnd,
            discountVnd,
            plan.planType(),
            plan.creditAmount(),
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
    public OrderView cancelOrder(String userId, String orderId) {
        record OrderRow(String status) {}
        OrderRow row = db.sql("""
                SELECT status FROM billing.orders
                WHERE id = :id AND user_id = :userId
                FOR UPDATE
                """)
            .param("id", orderId)
            .param("userId", userId)
            .query((rs, i) -> new OrderRow(rs.getString("status")))
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đơn thanh toán."));

        if ("PAID".equals(row.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Đơn hàng đã thanh toán không thể hủy.");
        }
        if ("PENDING".equals(row.status())) {
            db.sql("UPDATE billing.orders SET status = 'CANCELLED' WHERE id = :id")
                .param("id", orderId)
                .update();
        }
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

        if ("TOPUP".equalsIgnoreCase(plan.planType())) {
            grantCreditWallet(order.userId(), order.id(), "TOPUP", plan.creditAmount(), plan.durationDays(), now);
            return new FulfillmentResult(true, order.id());
        }

        record Purchased(String tier, int daily, int days) {}
        var bought = db.sql("SELECT tier,daily_limit,duration_days FROM billing.order_policy WHERE order_id=:id")
            .param("id", order.id()).query((rs, i) -> new Purchased(rs.getString(1), rs.getInt(2), rs.getInt(3)))
            .optional().orElseGet(() -> new Purchased(plan.tier(), plan.aiDailyLimit(), plan.durationDays()));
        createStackedSubscription(order.userId(), order.id(), bought.tier(), bought.daily(), bought.days(), now);

        if ("SQUAD".equalsIgnoreCase(plan.planType()) && plan.seatCount() > 1) {
            mintGiftPasses(order.userId(), order.id(), "SQUAD_SEAT", bought.days(), plan.seatCount() - 1, 30, now);
        }
        if (plan.giftPassCount() > 0) {
            mintGiftPasses(order.userId(), order.id(), "FRIEND_GIFT_7D", 7, plan.giftPassCount(), 90, now);
        }
        return new FulfillmentResult(true, order.id());
    }

    private void mintGiftPasses(
        String ownerUserId,
        String orderId,
        String passType,
        int durationDays,
        int count,
        int claimWindowDays,
        Instant now
    ) {
        String prefix = "SQUAD_SEAT".equals(passType) ? "SQD" : "GFT";
        Instant expiresAt = now.plus(Duration.ofDays(claimWindowDays));
        for (int i = 0; i < count; i++) {
            String code = GrowthService.randomCode(prefix);
            db.sql("""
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
                .update();
        }
    }

    SubscriptionView grantBonusSubscription(String userId, String tier, int aiDailyLimit, int durationDays, Instant now) {
        return createStackedSubscription(userId, null, tier, aiDailyLimit, durationDays, now);
    }

    Entitlement entitlementOf(String userId) {
        return entitlements.of(userId);
    }

    private void grantCreditWallet(String userId, String orderId, String source, int points, int validDays, Instant now) {
        if (points <= 0) return;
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
    }

    @Transactional
    public AdminGrantResponse adminRevokeSubscription(String subscriptionId) {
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

        lockUser(sub.userId());
        if (!"REVOKED".equals(sub.status())) {
            db.sql("UPDATE billing.subscriptions SET status = 'REVOKED' WHERE id = :id")
                .param("id", sub.id())
                .update();
        }
        SubscriptionView view = new SubscriptionView(
            sub.id(), sub.orderId(), sub.tier(), sub.aiDailyLimit(),
            sub.startsAt(), sub.endsAt(), "REVOKED", sub.createdAt()
        );
        return new AdminGrantResponse(view, entitlements.of(sub.userId()));
    }

    @Transactional
    public AdminRevokeWalletResponse adminRevokeWallet(String walletId) {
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

        lockUser(wallet.userId());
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
        return new AdminRevokeWalletResponse(wallet.id(), wallet.userId(), wallet.remainingPoints(), remaining);
    }

    public AdminGrowthAnalytics adminGrowthAnalytics(int rawDays) {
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
            if ("TOPUP".equalsIgnoreCase(plan.planType())) {
                Instant now = clock.instant();
                grantCreditWallet(userId, null, "ADMIN_GRANT", plan.creditAmount(), plan.durationDays(), now);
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
            rs.getInt("discount_vnd"),
            rs.getString("plan_type"),
            rs.getInt("credit_amount"),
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
