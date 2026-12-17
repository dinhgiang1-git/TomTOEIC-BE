package com.tomtoeic.support;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import org.springframework.http.MediaType;

@SpringBootTest(properties={"SUPPORT_EMAIL_FROM=support@example.test","spring.mail.host=localhost","app.support.mail-delay-ms=3600000"})
@AutoConfigureMockMvc @ActiveProfiles("test")
class SupportInboxIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    @Autowired SupportMail mail;
    @MockitoBean JavaMailSender sender;
    String user(String role) {
        String id=UlidCreator.getUlid().toString();
        db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Support QA',:role)").param("id",id).param("email",id+"@example.test").param("role",role).update();return id;
    }
    String send(String user,String body,String request) throws Exception {
        return json.readTree(mvc.perform(post("/api/support/messages").with(jwt().jwt(j->j.subject(user))).contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("body",body,"requestId",request)))).andExpect(status().isCreated()).andReturn().getResponse().getContentAsString()).path("id").asText();
    }
    @Test void inboxAuthorizationReadCursorRepliesAndDurableEmailRetry() throws Exception {
        String learner=user("USER"),other=user("USER"),admin=user("ADMIN"),request=UUID.randomUUID().toString();
        mvc.perform(get("/api/admin/support/summary")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/support/conversations").with(jwt().jwt(j->j.subject(learner)))).andExpect(status().isForbidden());
        String first=send(learner,"Xin chào",request);
        assertThat(send(learner,"Xin chào",request)).isEqualTo(first);
        assertThat(db.sql("SELECT COUNT(*) FROM support.email_outbox WHERE message_id=:id").param("id",first).query(Long.class).single()).isEqualTo(1);
        String second=send(learner,"Tin đến sau",UUID.randomUUID().toString());
        mvc.perform(get("/api/admin/support/conversations").param("search",learner).with(jwt().jwt(j->j.subject(admin))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.items[0].userId").value(learner)).andExpect(jsonPath("$.items[0].unreadCount").value(2));
        mvc.perform(post("/api/admin/support/read").param("userId",learner).with(jwt().jwt(j->j.subject(admin))).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("throughId",first)))).andExpect(status().isNoContent());
        mvc.perform(get("/api/admin/support/conversations").param("search",learner).param("unread","true").with(jwt().jwt(j->j.subject(admin))))
            .andExpect(jsonPath("$.items[0].unreadCount").value(1));
        mvc.perform(get("/api/support/messages").param("userId",learner).with(jwt().jwt(j->j.subject(other)))).andExpect(jsonPath("$.items").isEmpty());
        mvc.perform(post("/api/support/read").with(jwt().jwt(j->j.subject(other))).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("throughId",second)))).andExpect(status().isNotFound());
        var reply=mvc.perform(post("/api/admin/support/messages").param("userId",learner).with(jwt().jwt(j->j.subject(admin))).contentType(MediaType.APPLICATION_JSON).content("{\"body\":\"Chào bạn, mình giúp được gì?\"}"))
            .andExpect(status().isCreated()).andExpect(jsonPath("$.sender").value("support")).andReturn();
        String replyId=json.readTree(reply.getResponse().getContentAsString()).path("id").asText();
        mvc.perform(get("/api/support/unread").with(jwt().jwt(j->j.subject(learner)))).andExpect(jsonPath("$.unreadCount").value(1));
        mvc.perform(post("/api/support/read").with(jwt().jwt(j->j.subject(learner))).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("throughId",replyId)))).andExpect(status().isNoContent());
        mvc.perform(get("/api/support/unread").with(jwt().jwt(j->j.subject(learner)))).andExpect(jsonPath("$.unreadCount").value(0));
        mvc.perform(get("/api/admin/support/conversations").param("search","%_").with(jwt().jwt(j->j.subject(admin)))).andExpect(jsonPath("$.items").isEmpty());
        doThrow(new MailSendException("Offline")).when(sender).send(any(SimpleMailMessage.class));
        mail.deliver();
        assertThat(db.sql("SELECT attempts FROM support.email_outbox WHERE message_id=:id").param("id",first).query(Integer.class).single()).isEqualTo(1);
        assertThat(db.sql("SELECT sent_at FROM support.email_outbox WHERE message_id=:id").param("id",first).query(java.time.OffsetDateTime.class).optional()).isEmpty();
        reset(sender);
        db.sql("UPDATE support.email_outbox SET next_attempt_at=CURRENT_TIMESTAMP WHERE message_id=:id").param("id",first).update();
        mail.deliver();
        verify(sender).send(argThat((SimpleMailMessage message)->message.getText().contains(first) && message.getTo()[0].equals("tomtoeic.work@gmail.com")));
        assertThat(db.sql("SELECT COUNT(*) FROM support.email_outbox WHERE message_id=:id AND sent_at IS NOT NULL").param("id",first).query(Long.class).single()).isEqualTo(1);
    }

    @Test void deliverRunsSmtpOutsideDbTransactionAndCapsRetriesAtMaxAttempts() throws Exception {
        String learner = user("USER");
        String msgId = send(learner, "Kiểm tra ngoài transaction", UUID.randomUUID().toString());
        var txActiveDuringSmtp = new java.util.concurrent.atomic.AtomicBoolean(true);
        doAnswer(inv -> {
            txActiveDuringSmtp.set(org.springframework.transaction.support.TransactionSynchronizationManager.isActualTransactionActive());
            return null;
        }).when(sender).send(any(SimpleMailMessage.class));

        db.sql("UPDATE support.email_outbox SET next_attempt_at=CURRENT_TIMESTAMP WHERE message_id=:id").param("id", msgId).update();
        mail.deliver();
        assertThat(txActiveDuringSmtp.get()).isFalse();
        assertThat(db.sql("SELECT COUNT(*) FROM support.email_outbox WHERE message_id=:id AND sent_at IS NOT NULL").param("id", msgId).query(Long.class).single()).isEqualTo(1);

        // Once attempts reach MAX_ATTEMPTS (10), deliver() must not retry again.
        reset(sender);
        String exhaustedId = send(learner, "Hết lượt thử lại", UUID.randomUUID().toString());
        db.sql("UPDATE support.email_outbox SET attempts=:max, next_attempt_at=CURRENT_TIMESTAMP WHERE message_id=:id")
            .param("max", SupportMail.MAX_ATTEMPTS).param("id", exhaustedId).update();
        mail.deliver();
        verify(sender, never()).send(any(SimpleMailMessage.class));
    }
}
