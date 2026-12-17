package com.tomtoeic.billing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AiUsage {
    private static final Logger log = LoggerFactory.getLogger(AiUsage.class);

    @org.springframework.beans.factory.annotation.Value("${billing.require-ai-login:false}")
    private boolean requireLogin;

    public Ticket guest() { return requireLogin ? Ticket.denied() : Ticket.unmetered(); }

    public record CachedGrade(String verdict, String feedback) {}

    record WalletDebit(String walletId, int points) {}

    public Optional<CachedGrade> grade(String user, String input) {
        return db.sql("""
            SELECT verdict,feedback FROM billing.ai_usage
            WHERE user_id=:u AND request_hash=:hash AND state='USED' AND verdict IS NOT NULL AND started_at>=:since
            ORDER BY started_at DESC LIMIT 1
            """).param("u", user).param("hash", digest(user + "|GRAMMAR|" + input))
            .param("since", clock.instant().minus(Duration.ofDays(1)).atOffset(ZoneOffset.UTC))
            .query((r, i) -> new CachedGrade(r.getString(1), r.getString(2))).optional();
    }

    private final JdbcClient db;
    private final LearningPolicy policy;
    private final Clock clock;
    private final TransactionTemplate tx;

    public AiUsage(
        JdbcClient db,
        LearningPolicy policy,
        @Qualifier("learningClock") Clock clock,
        PlatformTransactionManager txManager
    ) {
        this.db = db;
        this.policy = policy;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    // A short user-row lock serializes reservations across instances. No HTTP inside this transaction.
    @Transactional
    public Ticket reserve(String user, String feature, String input) {
        db.sql("SELECT id FROM auth.users WHERE id=:u FOR UPDATE").param("u", user).query(String.class).single();
        var now = clock.instant();
        var context = policy.context(user, now);
        boolean dict = "TRANSLATE".equalsIgnoreCase(feature);
        int points = LearningPolicy.featurePoints(feature);

        String hash = digest(user + "|" + feature + "|" + input);
        boolean pending = db.sql("""
            SELECT count(*) FROM billing.ai_usage WHERE user_id=:u AND request_hash=:h
              AND state='HELD' AND expires_at>:now
            """).param("u", user).param("h", hash).param("now", now.atOffset(ZoneOffset.UTC))
            .query(Integer.class).single() > 0;
        if (pending) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Yêu cầu đang được xử lý. Vui lòng chờ kết quả.");
        }

        List<WalletDebit> debits = List.of();
        if (context.creditsMode()) {
            var credits = context.usage().credits();
            if (credits.allowanceRemaining() < points) {
                debits = drawFromWallets(user, points, now);
                if (debits.isEmpty()) return Ticket.denied();
            }
        } else {
            var balance = dict ? context.usage().translation() : context.usage().study();
            if (balance.remaining() == 0) {
                // Even in v1/v2 mode, purchased Top-up wallets act as a safety net when allowance is depleted.
                debits = drawFromWallets(user, points, now);
                if (debits.isEmpty()) return Ticket.denied();
            }
        }

        String primaryWalletId = debits.isEmpty() ? null : debits.getFirst().walletId();
        String id = UUID.randomUUID().toString();
        db.sql("""
            INSERT INTO billing.ai_usage(id,user_id,feature,bucket,request_hash,state,started_at,expires_at,period_key,over_preview,points,wallet_id)
            VALUES(:id,:user,:feature,:bucket,:hash,'HELD',:now,:expiry,:period,:preview,:points,:wallet)
            """).param("id", id)
            .param("user", user)
            .param("feature", feature)
            .param("bucket", dict ? "TRANSLATE" : "STUDY")
            .param("hash", hash)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .param("expiry", now.plusSeconds(180).atOffset(ZoneOffset.UTC))
            .param("period", context.key())
            .param("preview", dict ? context.translationPreview() : context.studyPreview())
            .param("points", points)
            .param("wallet", primaryWalletId)
            .update();

        for (WalletDebit debit : debits) {
            db.sql("""
                INSERT INTO billing.ai_usage_wallet_debits(usage_id, wallet_id, points)
                VALUES(:usageId, :walletId, :points)
                """)
                .param("usageId", id)
                .param("walletId", debit.walletId())
                .param("points", debit.points())
                .update();
        }

        return new Ticket(db, id, true, clock, primaryWalletId, points, tx);
    }

    /**
     * Reaps expired HELD reservations that debited AI credit wallets (e.g., after a process crash)
     * and refunds their points back to billing.ai_credit_wallets atomically.
     */
    @Scheduled(fixedDelayString = "${billing.ai-usage-reaper-delay-ms:60000}")
    public int reapExpiredHeldReservations() {
        Instant now = clock.instant();
        record ExpiredHold(String id, String userId, String walletId, int points) {}
        List<ExpiredHold> expired = db.sql("""
                SELECT id, user_id, wallet_id, points
                FROM billing.ai_usage
                WHERE state = 'HELD' AND wallet_id IS NOT NULL AND expires_at <= :now
                ORDER BY expires_at ASC
                LIMIT 200
                """)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query((rs, i) -> new ExpiredHold(
                rs.getString("id"),
                rs.getString("user_id"),
                rs.getString("wallet_id"),
                rs.getInt("points")
            ))
            .list();

        int reapedCount = 0;
        int refundedPoints = 0;
        for (ExpiredHold hold : expired) {
            Integer refunded = tx.execute(status -> {
                // Preserve global lock order: auth.users -> billing.ai_usage -> billing.ai_credit_wallets.
                Optional<String> lockedUser = db.sql("SELECT id FROM auth.users WHERE id = :u FOR UPDATE")
                    .param("u", hold.userId())
                    .query(String.class)
                    .optional();
                if (lockedUser.isEmpty()) {
                    return 0;
                }
                int transitioned = db.sql("""
                        UPDATE billing.ai_usage
                        SET state = 'RELEASED'
                        WHERE id = :id AND state = 'HELD' AND expires_at <= :now
                        """)
                    .param("id", hold.id())
                    .param("now", now.atOffset(ZoneOffset.UTC))
                    .update();
                if (transitioned == 0) {
                    return 0;
                }
                return refundUsageWallets(db, hold.id(), hold.walletId(), hold.points());
            });
            if (refunded != null && refunded > 0) {
                reapedCount++;
                refundedPoints += refunded;
            }
        }
        if (reapedCount > 0) {
            log.info(
                "BILLING_AUDIT event=ai_usage_reaped count={} refundedPoints={}",
                reapedCount, refundedPoints
            );
        }
        return reapedCount;
    }

    private List<WalletDebit> drawFromWallets(String user, int points, Instant now) {
        record WalletRow(String id, int remainingPoints) {}
        List<WalletRow> wallets = db.sql("""
            SELECT id, remaining_points
            FROM billing.ai_credit_wallets
            WHERE user_id = :u AND remaining_points > 0 AND expires_at > :now
            ORDER BY expires_at ASC, created_at ASC, id ASC
            """)
            .param("u", user)
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query((rs, i) -> new WalletRow(rs.getString("id"), rs.getInt("remaining_points")))
            .list();

        int available = 0;
        for (WalletRow w : wallets) {
            available += w.remainingPoints();
            if (available >= points) break;
        }
        if (available < points) {
            return List.of();
        }

        List<WalletDebit> debits = new ArrayList<>();
        int remainingNeeded = points;
        for (WalletRow w : wallets) {
            if (remainingNeeded <= 0) break;
            int take = Math.min(w.remainingPoints(), remainingNeeded);
            int updated = db.sql("""
                UPDATE billing.ai_credit_wallets
                SET remaining_points = remaining_points - :pts
                WHERE id = :id AND remaining_points >= :pts
                """)
                .param("pts", take)
                .param("id", w.id())
                .update();
            if (updated != 1) {
                throw new IllegalStateException("Concurrent wallet debit mismatch for wallet " + w.id());
            }
            debits.add(new WalletDebit(w.id(), take));
            remainingNeeded -= take;
        }
        return debits;
    }

    static int refundUsageWallets(JdbcClient db, String usageId, String fallbackWalletId, int fallbackPoints) {
        List<WalletDebit> debits = db.sql("""
                SELECT wallet_id, points
                FROM billing.ai_usage_wallet_debits
                WHERE usage_id = :usageId
                ORDER BY wallet_id ASC
                """)
            .param("usageId", usageId)
            .query((rs, i) -> new WalletDebit(rs.getString("wallet_id"), rs.getInt("points")))
            .list();

        if (!debits.isEmpty()) {
            int total = 0;
            for (WalletDebit debit : debits) {
                db.sql("UPDATE billing.ai_credit_wallets SET remaining_points = remaining_points + :pts WHERE id = :wid")
                    .param("pts", debit.points())
                    .param("wid", debit.walletId())
                    .update();
                total += debit.points();
            }
            return total;
        }

        if (fallbackWalletId != null && fallbackPoints > 0) {
            db.sql("UPDATE billing.ai_credit_wallets SET remaining_points = remaining_points + :pts WHERE id = :wid")
                .param("pts", fallbackPoints)
                .param("wid", fallbackWalletId)
                .update();
            return fallbackPoints;
        }
        return 0;
    }

    static String digest(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public record Ticket(
        JdbcClient db,
        String id,
        boolean allowed,
        Clock clock,
        String walletId,
        int points,
        TransactionTemplate tx
    ) implements AutoCloseable {
        public Ticket(JdbcClient db, String id, boolean allowed, Clock clock, String walletId, int points) {
            this(db, id, allowed, clock, walletId, points, null);
        }

        public static Ticket denied() { return new Ticket(null, null, false, null, null, 0, null); }
        public static Ticket unmetered() { return new Ticket(null, null, true, null, null, 0, null); }

        // Join the transaction that persists the actual assessment.
        // Allow completing any reservation still in state='HELD' even if expires_at just passed.
        public void completeGrade(String verdict, String feedback) {
            if (id != null) {
                db.sql("""
                    UPDATE billing.ai_usage SET state='USED',verdict=:v,feedback=:f
                    WHERE id=:id AND state='HELD'
                    """).param("v", verdict).param("f", feedback).param("id", id).update();
            }
        }

        public void complete(String mode) {
            if (id != null && "ai".equalsIgnoreCase(mode)) {
                db.sql("UPDATE billing.ai_usage SET state='USED' WHERE id=:id AND state='HELD'")
                    .param("id", id).update();
            }
        }

        public void close() {
            if (id != null) {
                Runnable releaseAction = () -> {
                    int released = db.sql("UPDATE billing.ai_usage SET state='RELEASED' WHERE id=:id AND state='HELD'")
                        .param("id", id).update();
                    if (released > 0) {
                        refundUsageWallets(db, id, walletId, points);
                    }
                };
                if (tx != null) {
                    tx.executeWithoutResult(status -> releaseAction.run());
                } else {
                    releaseAction.run();
                }
            }
        }
    }
}
