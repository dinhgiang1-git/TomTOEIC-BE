package com.tomtoeic.support;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Transactional outbox: saving a message never depends on SMTP availability. */
@Service
public class SupportMail {
    private static final Logger log = LoggerFactory.getLogger(SupportMail.class);
    public static final int MAX_ATTEMPTS = 10;
    private static final long CLAIM_LEASE_SECONDS = 300L;

    @Configuration @EnableScheduling static class Scheduling {}
    private final JdbcClient db;
    private final ObjectProvider<JavaMailSender> sender;
    private final TransactionTemplate tx;
    private final String recipient, from, dashboard, host;

    public SupportMail(
        JdbcClient db,
        ObjectProvider<JavaMailSender> sender,
        PlatformTransactionManager txManager,
        @Value("${SUPPORT_EMAIL_TO:tomtoeic.work@gmail.com}") String recipient,
        @Value("${SUPPORT_EMAIL_FROM:}") String from,
        @Value("${spring.mail.host:}") String host,
        @Value("${SUPPORT_DASHBOARD_URL:http://localhost:3000/admin/?tab=support}") String dashboard
    ) {
        this.db = db;
        this.sender = sender;
        this.tx = new TransactionTemplate(txManager);
        this.recipient = recipient;
        this.from = from;
        this.dashboard = dashboard;
        this.host = host;
    }

    public boolean configured() {
        return sender.getIfAvailable() != null && !recipient.isBlank() && !from.isBlank() && !host.isBlank();
    }

    public String recipient() { return recipient; }

    public long pending() {
        return db.sql("SELECT COUNT(*) FROM support.email_outbox WHERE sent_at IS NULL AND attempts < :maxAttempts")
            .param("maxAttempts", MAX_ATTEMPTS)
            .query(Long.class)
            .single();
    }

    public record Pending(String id, String displayName, String email, String body, boolean hasImage, int attempts) {}

    /**
     * Delivers due support emails without holding any DB transaction or connection open during SMTP I/O.
     * Phase 1 (short tx): claim up to 10 eligible rows with a temporary lease.
     * Phase 2 (no tx): perform SMTP send.
     * Phase 3 (short tx): mark sent_at or record retry backoff (capped at MAX_ATTEMPTS).
     */
    @Scheduled(initialDelayString="${app.support.mail-delay-ms:30000}", fixedDelayString="${app.support.mail-delay-ms:30000}")
    public void deliver() {
        if (!configured()) return;
        List<Pending> batch = claimBatch();
        for (Pending row : batch) {
            try {
                var mail = new SimpleMailMessage();
                mail.setFrom(from);
                mail.setTo(recipient);
                mail.setSubject("[TomTOEIC] Tin nhắn hỗ trợ mới");
                mail.setText(
                    "Người gửi: " + row.displayName() + " <" + row.email() + ">\n\n"
                        + row.body() + (row.hasImage() ? "\n[Ảnh đính kèm: xem trong dashboard]" : "")
                        + "\n\nTrả lời trong dashboard: " + dashboard + "\nMã tin nhắn: " + row.id()
                );
                sender.getObject().send(mail);
                markSent(row.id());
            } catch (Exception error) {
                // No message content, credentials or addresses in logs. Retry with capped backoff and attempt limit.
                markFailed(row, error);
            }
        }
    }

    private List<Pending> claimBatch() {
        List<Pending> claimed = tx.execute(status -> {
            var ids = db.sql("""
                SELECT message_id
                FROM support.email_outbox
                WHERE sent_at IS NULL AND attempts < :maxAttempts AND next_attempt_at <= CURRENT_TIMESTAMP
                ORDER BY message_id
                LIMIT 10
                FOR UPDATE SKIP LOCKED
                """)
                .param("maxAttempts", MAX_ATTEMPTS)
                .query(String.class)
                .list();
            if (ids.isEmpty()) return List.of();
            OffsetDateTime leaseUntil = OffsetDateTime.now().plusSeconds(CLAIM_LEASE_SECONDS);
            List<Pending> rows = new ArrayList<>(ids.size());
            for (String id : ids) {
                db.sql("UPDATE support.email_outbox SET next_attempt_at = :lease WHERE message_id = :id")
                    .param("lease", leaseUntil)
                    .param("id", id)
                    .update();
                rows.add(db.sql("""
                    SELECT m.id, u.display_name, u.email, m.body, (m.image IS NOT NULL) AS has_image, o.attempts
                    FROM support.email_outbox o
                    JOIN support.messages m ON m.id = o.message_id
                    JOIN auth.users u ON u.id = m.user_id
                    WHERE m.id = :id
                    """)
                    .param("id", id)
                    .query(Pending.class)
                    .single());
            }
            return rows;
        });
        return claimed == null ? List.of() : claimed;
    }

    private void markSent(String id) {
        tx.executeWithoutResult(status ->
            db.sql("UPDATE support.email_outbox SET sent_at = CURRENT_TIMESTAMP WHERE message_id = :id AND sent_at IS NULL")
                .param("id", id)
                .update()
        );
    }

    private void markFailed(Pending row, Exception error) {
        int nextAttempts = row.attempts() + 1;
        if (nextAttempts >= MAX_ATTEMPTS) {
            log.error("Support email delivery permanently failed for {} after {} attempts ({})",
                row.id(), nextAttempts, error.getClass().getSimpleName());
        } else {
            log.warn("Support email delivery failed for {}; retry {}/{} queued ({})",
                row.id(), nextAttempts, MAX_ATTEMPTS, error.getClass().getSimpleName());
        }
        OffsetDateTime nextAttemptAt = OffsetDateTime.now().plusSeconds(Math.min(3600, 30L << Math.min(row.attempts(), 7)));
        tx.executeWithoutResult(status ->
            db.sql("UPDATE support.email_outbox SET attempts = attempts + 1, next_attempt_at = :next WHERE message_id = :id")
                .param("id", row.id())
                .param("next", nextAttemptAt)
                .update()
        );
    }
}
