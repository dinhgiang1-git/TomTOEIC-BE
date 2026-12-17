package com.tomtoeic.billing;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class AiUsage {
    @org.springframework.beans.factory.annotation.Value("${billing.require-ai-login:false}")
    private boolean requireLogin;

    public Ticket guest() { return requireLogin ? Ticket.denied() : Ticket.unmetered(); }

    public record CachedGrade(String verdict, String feedback) {}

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

    public AiUsage(JdbcClient db, LearningPolicy policy, @Qualifier("learningClock") Clock clock) {
        this.db = db;
        this.policy = policy;
        this.clock = clock;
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

        String walletId = null;
        if (context.creditsMode()) {
            var credits = context.usage().credits();
            if (credits.allowanceRemaining() < points) {
                walletId = drawFromWallet(user, points, now);
                if (walletId == null) return Ticket.denied();
            }
        } else {
            var balance = dict ? context.usage().translation() : context.usage().study();
            if (balance.remaining() == 0) {
                // Even in v1/v2 mode, a purchased Top-up wallet acts as a safety net when allowance is depleted.
                walletId = drawFromWallet(user, points, now);
                if (walletId == null) return Ticket.denied();
            }
        }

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
            .param("wallet", walletId)
            .update();
        return new Ticket(db, id, true, clock, walletId, points);
    }

    private String drawFromWallet(String user, int points, Instant now) {
        Optional<String> found = db.sql("""
            SELECT id FROM billing.ai_credit_wallets
            WHERE user_id=:u AND remaining_points >= :pts AND expires_at > :now
            ORDER BY expires_at ASC, created_at ASC
            LIMIT 1
            """).param("u", user).param("pts", points).param("now", now.atOffset(ZoneOffset.UTC))
            .query(String.class).optional();
        if (found.isEmpty()) return null;
        String wid = found.get();
        int updated = db.sql("""
            UPDATE billing.ai_credit_wallets
            SET remaining_points = remaining_points - :pts
            WHERE id = :id AND remaining_points >= :pts
            """).param("pts", points).param("id", wid).update();
        return updated == 1 ? wid : null;
    }

    static String digest(String input) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) { throw new IllegalStateException(e); }
    }

    public record Ticket(JdbcClient db, String id, boolean allowed, Clock clock, String walletId, int points) implements AutoCloseable {
        public static Ticket denied() { return new Ticket(null, null, false, null, null, 0); }
        public static Ticket unmetered() { return new Ticket(null, null, true, null, null, 0); }

        // Join the transaction that persists the actual assessment.
        public void completeGrade(String verdict, String feedback) {
            if (id != null) {
                db.sql("""
                    UPDATE billing.ai_usage SET state='USED',verdict=:v,feedback=:f
                    WHERE id=:id AND state='HELD' AND expires_at>:now
                    """).param("v", verdict).param("f", feedback).param("id", id)
                    .param("now", clock.instant().atOffset(ZoneOffset.UTC)).update();
            }
        }

        public void complete(String mode) {
            if (id != null && "ai".equalsIgnoreCase(mode)) {
                db.sql("UPDATE billing.ai_usage SET state='USED' WHERE id=:id AND state='HELD' AND expires_at>:now")
                    .param("id", id).param("now", clock.instant().atOffset(ZoneOffset.UTC)).update();
            }
        }

        public void close() {
            if (id != null) {
                int released = db.sql("UPDATE billing.ai_usage SET state='RELEASED' WHERE id=:id AND state='HELD'")
                    .param("id", id).update();
                if (released > 0 && walletId != null && points > 0) {
                    db.sql("UPDATE billing.ai_credit_wallets SET remaining_points = remaining_points + :pts WHERE id=:wid")
                        .param("pts", points).param("wid", walletId).update();
                }
            }
        }
    }
}
