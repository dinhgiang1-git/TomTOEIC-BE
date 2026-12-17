package com.tomtoeic.billing;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

@Service
public class SubmissionReceipts {
    private final JdbcClient db;
    public SubmissionReceipts(JdbcClient db) {this.db=db;}

    public record Key(String user,String feature,String requestId,String hash) {}
    public Key key(String user,String feature,String requestId,String body) {
        if(requestId==null) return null; // Older apps did not send a key.
        if(!requestId.matches("[a-zA-Z0-9_-]{1,64}"))
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Mã yêu cầu không hợp lệ.");
        return new Key(user,feature,requestId,AiUsage.digest(user+"|"+body));
    }

    public String find(Key key) {
        if(key==null)return null;
        return db.sql("""
            SELECT request_hash,result_id FROM billing.ai_receipts
            WHERE user_id=:user AND feature=:feature AND request_id=:request
            """).param("user",key.user()).param("feature",key.feature()).param("request",key.requestId())
            .query((r,i)->{
                if(!key.hash().equals(r.getString(1)))
                    throw new ResponseStatusException(HttpStatus.CONFLICT,"Mã yêu cầu đã dùng cho bài khác.");
                return r.getString(2);
            }).optional().orElse(null);
    }

    public void save(Key key,String id) {
        if(key==null)return;
        try {
            db.sql("""
                INSERT INTO billing.ai_receipts(user_id,feature,request_id,request_hash,result_id)
                VALUES(:user,:feature,:request,:hash,:result)
                """).param("user",key.user()).param("feature",key.feature()).param("request",key.requestId())
                .param("hash",key.hash()).param("result",id).update();
        } catch(org.springframework.dao.DuplicateKeyException duplicate) {
            throw new ResponseStatusException(HttpStatus.CONFLICT,"Bài đã được xử lý. Hãy tải lại kết quả.");
        }
    }
}
