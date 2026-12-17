package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.billing.BillingAccountLedger.PlanRow;
import com.tomtoeic.billing.BillingModels.*;
import com.tomtoeic.billing.PaymentGateway.CreatePaymentRequest;
import com.tomtoeic.billing.PaymentGateway.CreatePaymentResult;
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
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class BillingService {
    private static final Logger log = LoggerFactory.getLogger(BillingService.class);
    private static final String SPRINT_PLAN_CODE = "PREMIUM_SPRINT_7D";
    private static final Set<String> SPRINT_UPGRADE_TARGETS = Set.of("PREMIUM_QUARTERLY", "PREMIUM_YEARLY");
    private static final int EARLY_RENEWAL_WINDOW_DAYS = 7;
    private static final int EARLY_RENEWAL_QUARTERLY_BONUS = 5;
    private static final int EARLY_RENEWAL_YEARLY_BONUS = 15;

    private final JdbcClient db;
    private final PaymentGateway gateway;
    private final EntitlementService entitlements;
    private final BillingProperties properties;
    private final Clock clock;
    private final LearningPolicy policy;
    private final ContentAccess access;
    private final TransactionTemplate tx;
    private final BillingAccountLedger ledger;
    private final BillingFulfillmentService fulfillment;
    private final BillingAdminService admin;
    private final BillingAnalyticsService analytics;

    public BillingService(
        JdbcClient db,
        PaymentGateway gateway,
        EntitlementService entitlements,
        BillingProperties properties,
        LearningPolicy policy,
        ContentAccess access,
        @Qualifier("learningClock") Clock clock,
        PlatformTransactionManager txManager,
        BillingAccountLedger ledger,
        BillingFulfillmentService fulfillment,
        BillingAdminService admin,
        BillingAnalyticsService analytics
    ) {
        this.db = db;
        this.gateway = gateway;
        this.entitlements = entitlements;
        this.properties = properties;
        this.clock = clock;
        this.policy = policy;
        this.access = access;
        this.tx = new TransactionTemplate(txManager);
        this.ledger = ledger;
        this.fulfillment = fulfillment;
        this.admin = admin;
        this.analytics = analytics;
    }

    private record PreparedOrder(
        OrderView reused,
        PlanRow plan,
        String orderId,
        long orderCode,
        int payableVnd,
        int discountVnd,
        String creditFromOrderId,
        int effectiveDurationDays,
        Instant createdAt,
        Instant expiresAt
    ) {
        static PreparedOrder reused(OrderView existing) {
            return new PreparedOrder(existing, null, null, 0L, 0, 0, null, 0, null, null);
        }
    }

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
        return findActiveSprintCreditInternal(userId, now, null, null);
    }

    private SprintCreditStatus findActiveSprintCreditInternal(
        String userId,
        Instant now,
        String excludingSwitchToPlanCode,
        String excludingSwitchPlanType
    ) {
        if (userId == null || userId.isBlank()) {
            return new SprintCreditStatus(false, 0, null, null);
        }
        Instant cutoff = now.minus(Duration.ofDays(7));
        record SprintOrder(String id, int amountVnd, Instant paidAt) {}

        Optional<SprintOrder> found;
        if (excludingSwitchToPlanCode == null || excludingSwitchPlanType == null) {
            found = db.sql("""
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
        } else {
            // Exclude stale same-category PENDING orders for other plans that will be auto-cancelled upon switching.
            found = db.sql("""
                    SELECT o.id, o.amount_vnd, o.paid_at
                    FROM billing.orders o
                    WHERE o.user_id = :userId
                      AND o.plan_code = :sprintCode
                      AND o.status = 'PAID'
                      AND o.paid_at >= :cutoff
                      AND NOT EXISTS (
                          SELECT 1 FROM billing.orders u
                          WHERE u.credit_from_order_id = o.id
                            AND (
                                u.status = 'PAID'
                                OR (
                                    u.status = 'PENDING'
                                    AND u.expires_at > :now
                                    AND NOT (
                                        u.plan_code <> :newPlanCode
                                        AND u.plan_code IN (SELECT code FROM billing.plans WHERE plan_type = :planType)
                                    )
                                )
                            )
                      )
                    ORDER BY o.paid_at DESC
                    LIMIT 1
                    """)
                .param("userId", userId)
                .param("sprintCode", SPRINT_PLAN_CODE)
                .param("cutoff", cutoff.atOffset(ZoneOffset.UTC))
                .param("now", now.atOffset(ZoneOffset.UTC))
                .param("newPlanCode", excludingSwitchToPlanCode)
                .param("planType", excludingSwitchPlanType)
                .query((rs, i) -> new SprintOrder(
                    rs.getString("id"),
                    rs.getInt("amount_vnd"),
                    rs.getObject("paid_at", OffsetDateTime.class).toInstant()
                ))
                .optional();
        }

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

    /**
     * Intentionally NOT annotated with @Transactional:
     * Phase 1 (short tx) validates & prepares order metadata + allocates DB sequence orderCode;
     * Phase 2 calls external PayOS gateway HTTP OUTSIDE any DB transaction or auth.users FOR UPDATE lock;
     * Phase 3 (short tx) re-validates invariants, cancels stale category orders, and persists the new order.
     */
    public OrderView createOrder(String userId, String rawPlanCode) {
        if (rawPlanCode == null || rawPlanCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Mã gói không được để trống.");
        }
        String planCode = rawPlanCode.trim().toUpperCase(Locale.ROOT);

        // Fail fast before opening DB locks if live mode is requested without PayOS credentials.
        if (!gateway.isStubMode() && !properties.isLivePayOsConfigured()) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "Cổng thanh toán PayOS chưa được cấu hình.");
        }

        // Phase 1: short transaction to validate, check reusable PENDING order, compute pricing, and draw DB orderCode.
        PreparedOrder prepared = tx.execute(status -> prepareOrderInTx(userId, planCode));
        if (prepared == null) {
            throw new IllegalStateException("Order preparation transaction returned null");
        }
        if (prepared.reused() != null) {
            return prepared.reused();
        }

        // Phase 2: external HTTP call to PayOS runs completely OUTSIDE any DB transaction and row lock.
        CreatePaymentResult created = gateway.createPaymentLink(new CreatePaymentRequest(
            prepared.orderId(),
            prepared.orderCode(),
            prepared.payableVnd(),
            "TOMTOEIC " + prepared.plan().code(),
            properties.returnUrl(),
            properties.cancelUrl(),
            prepared.expiresAt()
        ));

        // Phase 3: short transaction to re-verify invariants, cancel stale category orders, and persist the order.
        return tx.execute(status -> persistPreparedOrderInTx(userId, prepared, created));
    }

    private PreparedOrder prepareOrderInTx(String userId, String planCode) {
        PlanRow plan = ledger.findPlan(planCode)
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy gói cước."));
        if (!plan.active()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Gói cước này hiện không mở bán.");
        }

        ledger.lockUser(userId);
        ledger.ensureUserExists(userId);

        Instant now = clock.instant();
        validateSprintEligibility(userId, plan);

        Optional<String> existingSamePlanOrderId = findReusablePendingOrder(userId, plan.code(), now);
        if (existingSamePlanOrderId.isPresent()) {
            return PreparedOrder.reused(getOrder(userId, existingSamePlanOrderId.get()));
        }

        int discountVnd = 0;
        String creditFromOrderId = null;
        if (SPRINT_UPGRADE_TARGETS.contains(plan.code())) {
            SprintCreditStatus credit = findActiveSprintCreditInternal(userId, now, plan.code(), plan.planType());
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
        long orderCode = ledger.nextOrderCode();

        return new PreparedOrder(
            null,
            plan,
            orderId,
            orderCode,
            payableVnd,
            discountVnd,
            creditFromOrderId,
            effectiveDurationDays,
            now,
            expiresAt
        );
    }

    private OrderView persistPreparedOrderInTx(String userId, PreparedOrder prepared, CreatePaymentResult created) {
        PlanRow plan = prepared.plan();
        ledger.lockUser(userId);
        ledger.ensureUserExists(userId);

        Instant now = clock.instant();
        validateSprintEligibility(userId, plan);

        // If another concurrent request already created a reusable PENDING order for this exact plan while HTTP was in flight, reuse it.
        Optional<String> existingSamePlanOrderId = findReusablePendingOrder(userId, plan.code(), now);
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

        // Guard against concurrent double-spend of Sprint upgrade credit while external PayOS HTTP call was in flight.
        if (prepared.creditFromOrderId() != null) {
            SprintCreditStatus rechecked = findActiveSprintCredit(userId, now);
            if (!rechecked.eligible() || !prepared.creditFromOrderId().equals(rechecked.sourceOrderId())) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Ưu đãi trừ tiền gói Nước rút đã được sử dụng hoặc hết hạn. Vui lòng thử tạo đơn lại."
                );
            }
        }

        db.sql("""
                INSERT INTO billing.orders (
                    id, user_id, plan_code, amount_vnd, discount_vnd, credit_from_order_id,
                    provider, provider_order_code, checkout_url, qr_code, status, paid_at, created_at, expires_at
                ) VALUES (
                    :id, :userId, :planCode, :amountVnd, :discountVnd, :creditFromOrderId,
                    :provider, :providerOrderCode, :checkoutUrl, :qrCode, 'PENDING', NULL, :createdAt, :expiresAt
                )
                """)
            .param("id", prepared.orderId())
            .param("userId", userId)
            .param("planCode", plan.code())
            .param("amountVnd", prepared.payableVnd())
            .param("discountVnd", prepared.discountVnd())
            .param("creditFromOrderId", prepared.creditFromOrderId(), Types.VARCHAR)
            .param("provider", created.provider())
            .param("providerOrderCode", created.providerOrderCode())
            .param("checkoutUrl", created.checkoutUrl(), Types.VARCHAR)
            .param("qrCode", created.qrCode(), Types.VARCHAR)
            .param("createdAt", prepared.createdAt().atOffset(ZoneOffset.UTC))
            .param("expiresAt", prepared.expiresAt().atOffset(ZoneOffset.UTC))
            .update();

        int version = "TOPUP".equalsIgnoreCase(plan.planType())
            ? 3
            : policy.offer(plan.code(), plan.aiDailyLimit(), plan.durationDays()).policyVersion();
        db.sql("""
            INSERT INTO billing.order_policy(order_id,version,plan_code,duration_days,tier,daily_limit)
            VALUES(:id,:version,:code,:days,:tier,:daily)
            """)
            .param("id", prepared.orderId())
            .param("version", version)
            .param("code", plan.code())
            .param("days", prepared.effectiveDurationDays())
            .param("tier", plan.tier())
            .param("daily", plan.aiDailyLimit())
            .update();

        log.info(
            "BILLING_AUDIT event=order_created orderId={} userId={} planCode={} amountVnd={} discountVnd={} orderCode={} stubMode={}",
            prepared.orderId(), userId, plan.code(), prepared.payableVnd(), prepared.discountVnd(),
            created.providerOrderCode(), created.stubMode()
        );

        return new OrderView(
            prepared.orderId(),
            plan.code(),
            plan.nameVi(),
            plan.nameEn(),
            plan.tier(),
            prepared.effectiveDurationDays(),
            prepared.payableVnd(),
            prepared.discountVnd(),
            plan.planType(),
            plan.creditAmount(),
            created.provider(),
            created.providerOrderCode(),
            created.checkoutUrl(),
            created.qrCode(),
            "PENDING",
            created.stubMode(),
            null,
            prepared.createdAt(),
            prepared.expiresAt()
        );
    }

    private void validateSprintEligibility(String userId, PlanRow plan) {
        if (!SPRINT_PLAN_CODE.equals(plan.code())) {
            return;
        }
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

    private Optional<String> findReusablePendingOrder(String userId, String planCode, Instant now) {
        Instant reuseCutoff = now.plus(Duration.ofMinutes(5));
        return db.sql("""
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
            .param("planCode", planCode)
            .param("reuseCutoff", reuseCutoff.atOffset(ZoneOffset.UTC))
            .param("stubMode", gateway.isStubMode())
            .query(String.class)
            .optional();
    }

    @Transactional
    public OrderView simulatePay(String userId, String orderId) {
        if (!properties.isStubModeEnabled() || !gateway.isStubMode()) {
            throw new ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "Chức năng thanh toán thử chỉ khả dụng ở chế độ stub."
            );
        }
        ledger.lockUser(userId);
        record OrderLookup(String providerOrderCode, int amountVnd, String status, Instant expiresAt) {}
        OrderLookup lookup = db.sql("""
                SELECT provider_order_code, amount_vnd, status, expires_at
                FROM billing.orders
                WHERE id = :id AND user_id = :userId
                FOR UPDATE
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

        log.info("BILLING_AUDIT event=simulate_pay orderId={} userId={} orderCode={}", orderId, userId, lookup.providerOrderCode());
        fulfillment.fulfillPaidOrder(lookup.providerOrderCode(), lookup.amountVnd());
        return getOrder(userId, orderId);
    }

    @Transactional
    public OrderView cancelOrder(String userId, String orderId) {
        // Lock auth.users BEFORE billing.orders to maintain global lock ordering.
        ledger.lockUser(userId);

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
            log.info("BILLING_AUDIT event=order_cancelled orderId={} userId={}", orderId, userId);
        }
        return getOrder(userId, orderId);
    }

    public WebhookAck handlePayOsWebhook(String rawBody, String headerSignature) {
        return fulfillment.handlePayOsWebhook(rawBody, headerSignature);
    }

    SubscriptionView grantBonusSubscription(String userId, String tier, int aiDailyLimit, int durationDays, Instant now) {
        return ledger.createStackedSubscription(userId, null, tier, aiDailyLimit, durationDays, now);
    }

    Entitlement entitlementOf(String userId) {
        return entitlements.of(userId);
    }

    public AdminGrantResponse adminRevokeSubscription(String subscriptionId) {
        return admin.adminRevokeSubscription(subscriptionId);
    }

    public AdminRevokeWalletResponse adminRevokeWallet(String walletId) {
        return admin.adminRevokeWallet(walletId);
    }

    public AdminGrowthAnalytics adminGrowthAnalytics(int rawDays) {
        return analytics.adminGrowthAnalytics(rawDays);
    }

    public AdminGrantResponse adminGrant(AdminGrantRequest request) {
        return admin.adminGrant(request);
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
