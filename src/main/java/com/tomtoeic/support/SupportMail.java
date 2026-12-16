package com.tomtoeic.support;

import java.time.OffsetDateTime;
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
import org.springframework.transaction.annotation.Transactional;

/** Transactional outbox: saving a message never depends on SMTP availability. */
@Service
public class SupportMail {
    @Configuration @EnableScheduling static class Scheduling {}
    private final JdbcClient db;
    private final ObjectProvider<JavaMailSender> sender;
    private final String recipient,from,dashboard,host;
    public SupportMail(JdbcClient db,ObjectProvider<JavaMailSender> sender,
        @Value("${SUPPORT_EMAIL_TO:tomtoeic.work@gmail.com}") String recipient,
        @Value("${SUPPORT_EMAIL_FROM:}") String from,
        @Value("${spring.mail.host:}") String host,
        @Value("${SUPPORT_DASHBOARD_URL:http://localhost:3000/admin/?tab=support}") String dashboard) {
        this.db=db;this.sender=sender;this.recipient=recipient;this.from=from;this.dashboard=dashboard;this.host=host;
    }
    public boolean configured() {return sender.getIfAvailable()!=null && !recipient.isBlank() && !from.isBlank() && !host.isBlank();}
    public String recipient() {return recipient;}
    public long pending() {return db.sql("SELECT COUNT(*) FROM support.email_outbox WHERE sent_at IS NULL").query(Long.class).single();}
    public record Pending(String id,String displayName,String email,String body,boolean hasImage,int attempts) {}
    @Scheduled(initialDelayString="${app.support.mail-delay-ms:30000}",fixedDelayString="${app.support.mail-delay-ms:30000}")
    @Transactional
    public void deliver() {
        if(!configured()) return;
        // Claim rows while holding the transaction lock, including across application instances.
        var ids=db.sql("SELECT message_id FROM support.email_outbox WHERE sent_at IS NULL AND next_attempt_at<=CURRENT_TIMESTAMP ORDER BY message_id LIMIT 10 FOR UPDATE SKIP LOCKED").query(String.class).list();
        for(String id:ids) {
            var row=db.sql("SELECT m.id,u.display_name,u.email,m.body,(m.image IS NOT NULL) AS has_image,o.attempts FROM support.email_outbox o JOIN support.messages m ON m.id=o.message_id JOIN auth.users u ON u.id=m.user_id WHERE m.id=:id")
                .param("id",id).query(Pending.class).single();
            try {
                var mail=new SimpleMailMessage();mail.setFrom(from);mail.setTo(recipient);
                mail.setSubject("[TomTOEIC] Tin nhắn hỗ trợ mới");
                mail.setText("Người gửi: "+row.displayName()+" <"+row.email()+">\n\n"+row.body()+(row.hasImage()?"\n[Ảnh đính kèm: xem trong dashboard]":"")+"\n\nTrả lời trong dashboard: "+dashboard+"\nMã tin nhắn: "+id);
                sender.getObject().send(mail);
                db.sql("UPDATE support.email_outbox SET sent_at=CURRENT_TIMESTAMP WHERE message_id=:id").param("id",id).update();
            } catch(Exception error) {
                // No message content, credentials or addresses in logs. Retry with a capped backoff.
                LoggerFactory.getLogger(SupportMail.class).warn("Support email delivery failed for {}; retry queued ({})",id,error.getClass().getSimpleName());
                db.sql("UPDATE support.email_outbox SET attempts=attempts+1,next_attempt_at=:next WHERE message_id=:id")
                    .param("id",id).param("next",OffsetDateTime.now().plusSeconds(Math.min(3600,30L << Math.min(row.attempts(),7)))).update();
            }
        }
    }
}
