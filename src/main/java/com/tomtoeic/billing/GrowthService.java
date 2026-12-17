package com.tomtoeic.billing;

import com.github.f4b6a3.ulid.UlidCreator;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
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
public class GrowthService {
    private static final Logger log = LoggerFactory.getLogger(GrowthService.class);
    public static final int REFERRER_REWARD_DAYS = 7;
    public static final int REFEREE_REWARD_DAYS = 3;
    public static final int REFERRER_ANNUAL_CAP_DAYS = 90;
    public static final int REFEREE_MAX_ACCOUNT_AGE_DAYS = 14;
    private static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient db;
    private final BillingService billing;
    private final BillingAccountLedger ledger;
    private final Clock clock;
    private final TransactionTemplate nestedTx;

    public GrowthService(
        JdbcClient db,
        BillingService billing,
        BillingAccountLedger ledger,
        @Qualifier("learningClock") Clock clock,
        PlatformTransactionManager txManager
    ) {
        this.db = db;
        this.billing = billing;
        this.ledger = ledger;
        this.clock = clock;
        this.nestedTx = new TransactionTemplate(txManager);
        this.nestedTx.setPropagationBehavior(TransactionDefinition.PROPAGATION_NESTED);
    }

    public record MyReferralView(
        String status,
        String referralCode,
        String referrerName,
        int refereeRewardDays,
        Instant qualifiedAt
    ) {}

    public record GiftPassView(
        String id,
        String code,
        String passType,
        int durationDays,
        String status,
        Instant expiresAt,
        Instant redeemedAt,
        Instant createdAt
    ) {}

    public record GrowthSummary(
        String referralCode,
        int invitedTotal,
        int qualifiedCount,
        int rewardDaysEarned,
        int rewardDaysCap,
        int referrerRewardDays,
        int refereeRewardDays,
        MyReferralView myReferral,
        List<GiftPassView> giftPasses
    ) {}

    public record ReferralPreview(
        boolean valid,
        String code,
        String referrerName,
        int refereeRewardDays,
        int referrerRewardDays
    ) {}

    public record GiftPreview(
        boolean valid,
        String code,
        String passType,
        int durationDays,
        String status,
        String ownerName,
        Instant expiresAt
    ) {}

    public record RedeemGiftResponse(
        String code,
        String passType,
        int durationDays,
        BillingModels.SubscriptionView subscription,
        BillingModels.Entitlement entitlement
    ) {}

    public record ReferralActionResponse(
        String status,
        boolean qualified,
        int refereeRewardDays,
        int referrerRewardDays,
        String message
    ) {}

    static String randomCode(String prefix) {
        StringBuilder sb = new StringBuilder(prefix).append('-');
        for (int i = 0; i < 6; i++) {
            sb.append(ALPHABET.charAt(RANDOM.nextInt(ALPHABET.length())));
        }
        return sb.toString();
    }

    @Transactional
    public String ensureReferralCode(String userId) {
        Optional<String> existing = db.sql("SELECT code FROM billing.referral_codes WHERE user_id = :u")
            .param("u", userId).query(String.class).optional();
        if (existing.isPresent()) return existing.get();

        ledger.lockUser(userId);
        existing = db.sql("SELECT code FROM billing.referral_codes WHERE user_id = :u")
            .param("u", userId).query(String.class).optional();
        if (existing.isPresent()) return existing.get();

        Instant now = clock.instant();
        for (int attempt = 0; attempt < 10; attempt++) {
            String candidate = randomCode("TOM");
            try {
                nestedTx.executeWithoutResult(status -> db.sql("INSERT INTO billing.referral_codes(user_id, code, created_at) VALUES(:u, :c, :at)")
                    .param("u", userId).param("c", candidate).param("at", now.atOffset(ZoneOffset.UTC)).update());
                return candidate;
            } catch (DuplicateKeyException dup) {
                log.warn("BILLING_AUDIT event=referral_code_collision userId={} attempt={}", userId, attempt + 1);
            }
        }
        throw new IllegalStateException("Không thể tạo mã giới thiệu duy nhất.");
    }

    @Transactional
    public GrowthSummary summary(String userId) {
        String code = ensureReferralCode(userId);
        Instant now = clock.instant();

        record RefStats(int total, int qualified, int earnedDays) {}
        RefStats stats = db.sql("""
                SELECT count(*) AS total,
                       COALESCE(SUM(CASE WHEN status='QUALIFIED' THEN 1 ELSE 0 END), 0) AS qualified,
                       COALESCE(SUM(CASE WHEN status='QUALIFIED' THEN referrer_reward_days ELSE 0 END), 0) AS earned
                FROM billing.referrals
                WHERE referrer_user_id = :u
                """).param("u", userId)
            .query((rs, i) -> new RefStats(rs.getInt("total"), rs.getInt("qualified"), rs.getInt("earned")))
            .single();

        MyReferralView myRef = db.sql("""
                SELECT r.status, r.referral_code, u.display_name, r.referee_reward_days, r.qualified_at
                FROM billing.referrals r
                JOIN auth.users u ON u.id = r.referrer_user_id
                WHERE r.referee_user_id = :u
                """).param("u", userId)
            .query((rs, i) -> {
                OffsetDateTime qAt = rs.getObject("qualified_at", OffsetDateTime.class);
                return new MyReferralView(
                    rs.getString("status"),
                    rs.getString("referral_code"),
                    rs.getString("display_name"),
                    rs.getInt("referee_reward_days"),
                    qAt == null ? null : qAt.toInstant()
                );
            }).optional().orElse(null);

        List<GiftPassView> passes = db.sql("""
                SELECT id, code, pass_type, duration_days, status, expires_at, redeemed_at, created_at
                FROM billing.gift_passes
                WHERE owner_user_id = :u
                ORDER BY created_at DESC, id DESC
                LIMIT 30
                """).param("u", userId)
            .query((rs, i) -> {
                String rawStatus = rs.getString("status");
                Instant exp = rs.getObject("expires_at", OffsetDateTime.class).toInstant();
                String effective = ("AVAILABLE".equals(rawStatus) && !now.isBefore(exp)) ? "EXPIRED" : rawStatus;
                OffsetDateTime red = rs.getObject("redeemed_at", OffsetDateTime.class);
                return new GiftPassView(
                    rs.getString("id"),
                    rs.getString("code"),
                    rs.getString("pass_type"),
                    rs.getInt("duration_days"),
                    effective,
                    exp,
                    red == null ? null : red.toInstant(),
                    rs.getObject("created_at", OffsetDateTime.class).toInstant()
                );
            }).list();

        return new GrowthSummary(
            code,
            stats.total(),
            stats.qualified(),
            Math.min(REFERRER_ANNUAL_CAP_DAYS, stats.earnedDays()),
            REFERRER_ANNUAL_CAP_DAYS,
            REFERRER_REWARD_DAYS,
            REFEREE_REWARD_DAYS,
            myRef,
            passes
        );
    }

    public ReferralPreview previewReferral(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return new ReferralPreview(false, "", null, REFEREE_REWARD_DAYS, REFERRER_REWARD_DAYS);
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        return db.sql("""
                SELECT rc.code, u.display_name
                FROM billing.referral_codes rc
                JOIN auth.users u ON u.id = rc.user_id
                WHERE rc.code = :c AND u.deactivated_at IS NULL
                """).param("c", code)
            .query((rs, i) -> new ReferralPreview(
                true, rs.getString("code"), rs.getString("display_name"), REFEREE_REWARD_DAYS, REFERRER_REWARD_DAYS
            )).optional()
            .orElseGet(() -> new ReferralPreview(false, code, null, REFEREE_REWARD_DAYS, REFERRER_REWARD_DAYS));
    }

    @Transactional
    public ReferralActionResponse applyReferral(String refereeId, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vui lòng nhập mã giới thiệu.");
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);

        // Non-locking lookup of referrerId first so BOTH auth.users rows are locked in ascending id order
        // BEFORE locking/modifying billing.referrals or computing referrer's 90-day annual cap.
        Optional<String> referrerOpt = db.sql("""
                SELECT rc.user_id FROM billing.referral_codes rc
                JOIN auth.users u ON u.id = rc.user_id
                WHERE rc.code = :c AND u.deactivated_at IS NULL
                """).param("c", code).query(String.class).optional();
        if (referrerOpt.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Mã giới thiệu không tồn tại.");
        }
        String referrerId = referrerOpt.get();
        if (referrerId.equals(refereeId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bạn không thể tự nhập mã giới thiệu của chính mình.");
        }

        ledger.lockUsersInOrder(refereeId, referrerId);

        Optional<String> existing = db.sql("SELECT status FROM billing.referrals WHERE referee_user_id = :u")
            .param("u", refereeId).query(String.class).optional();
        if (existing.isPresent()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Tài khoản của bạn đã áp dụng mã giới thiệu trước đó.");
        }

        Instant now = clock.instant();
        Instant createdAt = db.sql("SELECT created_at FROM auth.users WHERE id = :u")
            .param("u", refereeId).query((rs, i) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single();
        if (Duration.between(createdAt, now).toDays() > REFEREE_MAX_ACCOUNT_AGE_DAYS) {
            throw new ResponseStatusException(
                HttpStatus.CONFLICT,
                "Mã giới thiệu chỉ áp dụng cho tài khoản mới đăng ký trong vòng 14 ngày."
            );
        }

        Long referrerActive = db.sql("SELECT COUNT(*) FROM auth.users WHERE id = :u AND deactivated_at IS NULL")
            .param("u", referrerId).query(Long.class).single();
        if (referrerActive == 0) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Mã giới thiệu không tồn tại.");
        }

        db.sql("""
                INSERT INTO billing.referrals(
                    id, referrer_user_id, referee_user_id, referral_code, status,
                    referrer_reward_days, referee_reward_days, created_at
                ) VALUES (:id, :referrer, :referee, :code, 'PENDING', :rDays, :eDays, :at)
                """)
            .param("id", UlidCreator.getMonotonicUlid().toString())
            .param("referrer", referrerId)
            .param("referee", refereeId)
            .param("code", code)
            .param("rDays", REFERRER_REWARD_DAYS)
            .param("eDays", REFEREE_REWARD_DAYS)
            .param("at", now.atOffset(ZoneOffset.UTC))
            .update();

        return qualifyIfEligible(refereeId, now);
    }

    @Transactional
    public ReferralActionResponse qualifyReferral(String refereeId) {
        // Non-locking lookup of referrerId first so BOTH auth.users rows are locked in ascending id order
        // BEFORE locking billing.referrals and reading earnedLastYear against the 90-day annual cap.
        String referrerId = db.sql("SELECT referrer_user_id FROM billing.referrals WHERE referee_user_id = :u")
            .param("u", refereeId)
            .query(String.class)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bạn chưa áp dụng mã giới thiệu nào."));

        ledger.lockUsersInOrder(refereeId, referrerId);
        return qualifyIfEligible(refereeId, clock.instant());
    }

    private ReferralActionResponse qualifyIfEligible(String refereeId, Instant now) {
        record PendingRef(String id, String referrerId, String status, int referrerDays, int refereeDays) {}
        PendingRef ref = db.sql("""
                SELECT id, referrer_user_id, status, referrer_reward_days, referee_reward_days
                FROM billing.referrals
                WHERE referee_user_id = :u
                FOR UPDATE
                """).param("u", refereeId)
            .query((rs, i) -> new PendingRef(
                rs.getString("id"),
                rs.getString("referrer_user_id"),
                rs.getString("status"),
                rs.getInt("referrer_reward_days"),
                rs.getInt("referee_reward_days")
            )).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Bạn chưa áp dụng mã giới thiệu nào."));

        if ("QUALIFIED".equals(ref.status())) {
            return new ReferralActionResponse(
                "QUALIFIED", true, ref.refereeDays(), ref.referrerDays(),
                "Bạn đã nhận thưởng 3 ngày Premium từ lời mời này."
            );
        }

        if (!hasCompletedStudyActivity(refereeId)) {
            return new ReferralActionResponse(
                "PENDING", false, ref.refereeDays(), ref.referrerDays(),
                "Đã lưu mã giới thiệu! Hoàn thành 1 bài học hoặc bài kiểm tra đầu tiên rồi bấm nhận thưởng để mở khóa 3 ngày Premium."
            );
        }

        // Referrer's auth.users row is already locked in ascending id order before reading earnedLastYear.
        Instant yearAgo = now.minus(Duration.ofDays(365));
        int earnedLastYear = db.sql("""
                SELECT COALESCE(SUM(referrer_reward_days), 0)
                FROM billing.referrals
                WHERE referrer_user_id = :r AND status = 'QUALIFIED' AND qualified_at >= :since
                """).param("r", ref.referrerId()).param("since", yearAgo.atOffset(ZoneOffset.UTC))
            .query(Integer.class).single();
        int grantReferrerDays = Math.max(0, Math.min(ref.referrerDays(), REFERRER_ANNUAL_CAP_DAYS - earnedLastYear));

        db.sql("""
                UPDATE billing.referrals
                SET status = 'QUALIFIED', referrer_reward_days = :granted, qualified_at = :at
                WHERE id = :id
                """)
            .param("granted", grantReferrerDays)
            .param("at", now.atOffset(ZoneOffset.UTC))
            .param("id", ref.id())
            .update();

        billing.grantBonusSubscription(refereeId, "INTENSIVE", 60, ref.refereeDays(), now);
        if (grantReferrerDays > 0) {
            billing.grantBonusSubscription(ref.referrerId(), "INTENSIVE", 60, grantReferrerDays, now);
        }

        log.info(
            "BILLING_AUDIT event=referral_qualified referralId={} refereeId={} referrerId={} refereeDays={} referrerDays={}",
            ref.id(), refereeId, ref.referrerId(), ref.refereeDays(), grantReferrerDays
        );

        return new ReferralActionResponse(
            "QUALIFIED", true, ref.refereeDays(), grantReferrerDays,
            "Chúc mừng! Bạn đã nhận ngay " + ref.refereeDays() + " ngày Premium và tặng bạn mời +" + grantReferrerDays + " ngày Premium."
        );
    }

    private boolean hasCompletedStudyActivity(String userId) {
        Integer count = db.sql("""
                SELECT
                    (SELECT COUNT(*) FROM analytics.learning_events WHERE user_id = :u)
                  + (SELECT COUNT(*) FROM speaking.attempts WHERE user_id = :u)
                  + (SELECT COUNT(*) FROM workplace.sessions WHERE user_id = :u)
                  + (SELECT COUNT(*) FROM billing.ai_usage WHERE user_id = :u AND state = 'USED')
                """).param("u", userId).query(Integer.class).single();
        return count != null && count > 0;
    }

    public GiftPreview previewGift(String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            return new GiftPreview(false, "", null, 0, "INVALID", null, null);
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        Instant now = clock.instant();
        return db.sql("""
                SELECT g.code, g.pass_type, g.duration_days, g.status, g.expires_at, u.display_name
                FROM billing.gift_passes g
                JOIN auth.users u ON u.id = g.owner_user_id
                WHERE g.code = :c
                """).param("c", code)
            .query((rs, i) -> {
                String status = rs.getString("status");
                Instant exp = rs.getObject("expires_at", OffsetDateTime.class).toInstant();
                String effective = ("AVAILABLE".equals(status) && !now.isBefore(exp)) ? "EXPIRED" : status;
                return new GiftPreview(
                    true,
                    rs.getString("code"),
                    rs.getString("pass_type"),
                    rs.getInt("duration_days"),
                    effective,
                    rs.getString("display_name"),
                    exp
                );
            }).optional()
            .orElseGet(() -> new GiftPreview(false, code, null, 0, "NOT_FOUND", null, null));
    }

    @Transactional
    public RedeemGiftResponse redeemGift(String userId, String rawCode) {
        if (rawCode == null || rawCode.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Vui lòng nhập mã quà tặng.");
        }
        String code = rawCode.trim().toUpperCase(Locale.ROOT);
        ledger.lockUser(userId);

        record LockedGift(String id, String ownerId, String passType, int durationDays, String status, Instant expiresAt) {}
        LockedGift gift = db.sql("""
                SELECT id, owner_user_id, pass_type, duration_days, status, expires_at
                FROM billing.gift_passes
                WHERE code = :c
                FOR UPDATE
                """).param("c", code)
            .query((rs, i) -> new LockedGift(
                rs.getString("id"),
                rs.getString("owner_user_id"),
                rs.getString("pass_type"),
                rs.getInt("duration_days"),
                rs.getString("status"),
                rs.getObject("expires_at", OffsetDateTime.class).toInstant()
            )).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy mã quà tặng."));

        Instant now = clock.instant();
        if ("REDEEMED".equals(gift.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mã quà tặng này đã được sử dụng.");
        }
        if ("REVOKED".equals(gift.status())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mã quà tặng này đã bị thu hồi.");
        }
        if (!now.isBefore(gift.expiresAt())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Mã quà tặng này đã hết hạn.");
        }
        if (gift.ownerId().equals(userId)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Bạn không thể tự nhận mã quà tặng/suất nhóm của chính mình — hãy gửi cho bạn học!");
        }

        if ("FRIEND_GIFT_7D".equals(gift.passType())) {
            Long priorPaidOrGift = db.sql("""
                    SELECT
                        (SELECT COUNT(*) FROM billing.orders o JOIN billing.plans p ON p.code=o.plan_code
                         WHERE o.user_id=:u AND o.status='PAID' AND p.plan_type <> 'TOPUP')
                      + (SELECT COUNT(*) FROM billing.gift_passes WHERE redeemed_by_user_id=:u AND pass_type='FRIEND_GIFT_7D')
                    """).param("u", userId).query(Long.class).single();
            if (priorPaidOrGift > 0) {
                throw new ResponseStatusException(
                    HttpStatus.CONFLICT,
                    "Vé tặng bạn 7 ngày chỉ áp dụng cho tài khoản mới chưa từng mua Premium hoặc nhận vé tặng trước đó."
                );
            }
        }

        db.sql("""
                UPDATE billing.gift_passes
                SET status = 'REDEEMED', redeemed_by_user_id = :u, redeemed_at = :at
                WHERE id = :id
                """).param("u", userId).param("at", now.atOffset(ZoneOffset.UTC)).param("id", gift.id()).update();

        var sub = billing.grantBonusSubscription(userId, "INTENSIVE", 60, gift.durationDays(), now);
        log.info(
            "BILLING_AUDIT event=gift_pass_redeemed giftId={} userId={} ownerId={} passType={} durationDays={}",
            gift.id(), userId, gift.ownerId(), gift.passType(), gift.durationDays()
        );
        return new RedeemGiftResponse(code, gift.passType(), gift.durationDays(), sub, billing.entitlementOf(userId));
    }
}
