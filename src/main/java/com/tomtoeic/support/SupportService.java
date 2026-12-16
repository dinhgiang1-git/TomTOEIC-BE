package com.tomtoeic.support;

import com.github.f4b6a3.ulid.UlidCreator;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.support.SupportModels.*;

@Service
public class SupportService {
    private final JdbcClient db;
    public SupportService(JdbcClient db) {this.db=db;}
    private static ResponseStatusException bad(String message) {return new ResponseStatusException(HttpStatus.BAD_REQUEST,message);}
    private static ResponseStatusException missing() {return new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy hội thoại hoặc tin nhắn.");}
    private void active(String user,boolean lock) {
        if(db.sql("SELECT id FROM auth.users WHERE id=:id AND deactivated_at IS NULL"+(lock?" FOR UPDATE":"")).param("id",user).query(String.class).optional().isEmpty()) throw missing();
    }
    @Transactional(readOnly=true) public Page messages(String user,int limit,String before) {
        if(limit<1 || limit>30) throw bad("limit phải từ1 đến30.");active(user,false);
        String where=" WHERE user_id=:user";Message cursor=null;
        if(before!=null) {
            if(!before.matches("[0-7][0-9A-HJKMNP-TV-Z]{25}")) throw bad("Cursor không hợp lệ.");
            cursor=one(user,before);where+=" AND (created_at<:time OR (created_at=:time AND id<:before))";
        }
        var query=db.sql("SELECT id,sender,body,image,created_at FROM support.messages"+where+" ORDER BY created_at DESC,id DESC LIMIT :limit").param("user",user).param("limit",limit+1);
        if(cursor!=null) query.param("time",cursor.createdAt()).param("before",before);
        var rows=new ArrayList<>(query.query(Message.class).list());boolean more=rows.size()>limit;
        if(more) rows.removeLast();String next=more?rows.getLast().id():null;Collections.reverse(rows);
        return new Page(List.copyOf(rows),more,next);
    }
    private Message one(String user,String id) {return db.sql("SELECT id,sender,body,image,created_at FROM support.messages WHERE user_id=:user AND id=:id").param("user",user).param("id",id).query(Message.class).optional().orElseThrow(SupportService::missing);}
    @Transactional public Message send(String user,String sender,Input input) {
        String body=input.body().strip();String image=validateImage(input.image());
        if(body.isBlank() && image==null) throw bad("Nhập tin nhắn hoặc đính kèm ảnh.");
        active(user,true); // Serialize idempotency keys including the first insert, scoped to the conversation owner.
        String request=input.requestId()==null?null:UUID.fromString(input.requestId()).toString();
        String hash=hash(body+"\u0000"+Objects.toString(image,""));
        if(request!=null) {
            var previous=db.sql("SELECT id,request_hash FROM support.messages WHERE user_id=:user AND sender=:sender AND client_request_id=:request")
                .param("user",user).param("sender",sender).param("request",request).query(Previous.class).optional();
            if(previous.isPresent()) {
                if(!previous.get().requestHash().equals(hash)) throw new ResponseStatusException(HttpStatus.CONFLICT,"requestId đã được dùng với tin nhắn khác.");
                return one(user,previous.get().id());
            }
        }
        String id=UlidCreator.getMonotonicUlid().toString();
        db.sql("INSERT INTO support.messages(id,user_id,sender,body,image,client_request_id,request_hash) VALUES(:id,:user,:sender,:body,:image,:request,:hash)")
            .param("id",id).param("user",user).param("sender",sender).param("body",body).param("image",image,java.sql.Types.VARCHAR)
            .param("request",request,java.sql.Types.VARCHAR).param("hash",hash).update();
        if(sender.equals("learner")) db.sql("INSERT INTO support.email_outbox(message_id) VALUES(:id)").param("id",id).update();
        return one(user,id);
    }
    @Transactional(readOnly=true) public Inbox inbox(String search,boolean unread,int page) {
        if(page<0 || page>10000 || search.length()>120) throw bad("Bộ lọc không hợp lệ.");
        String filter=" WHERE u.deactivated_at IS NULL AND (LOWER(u.display_name) LIKE :search ESCAPE '!' OR LOWER(u.email) LIKE :search ESCAPE '!')";
        if(unread) filter+=" AND EXISTS(SELECT 1 FROM support.messages n WHERE n.user_id=u.id AND n.sender='learner' AND n.admin_read_at IS NULL)";
        var rows=new ArrayList<>(db.sql("""
            SELECT u.id AS user_id,u.display_name,u.email,m.id AS last_message_id,
              CASE WHEN m.body='' THEN '[Ảnh đính kèm]' ELSE m.body END AS preview,m.sender,m.created_at AS updated_at,
              (SELECT COUNT(*) FROM support.messages n WHERE n.user_id=u.id AND n.sender='learner' AND n.admin_read_at IS NULL) AS unread_count
            FROM auth.users u JOIN support.messages m ON m.user_id=u.id
            """+filter+" AND NOT EXISTS(SELECT 1 FROM support.messages newer WHERE newer.user_id=u.id AND (newer.created_at>m.created_at OR (newer.created_at=m.created_at AND newer.id>m.id))) ORDER BY m.created_at DESC,m.id DESC LIMIT 31 OFFSET :offset")
            .param("search","%"+search.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%")
            .param("offset",page*30).query(Conversation.class).list());
        boolean more=rows.size()>30;if(more) rows.removeLast();return new Inbox(List.copyOf(rows),page,more);
    }
    public long unreadCount(boolean admin,String user) {
        return db.sql("SELECT COUNT(*) FROM support.messages m JOIN auth.users u ON u.id=m.user_id WHERE u.deactivated_at IS NULL AND "+(admin?"m.sender='learner' AND m.admin_read_at IS NULL":"m.user_id=:user AND m.sender='support' AND m.learner_read_at IS NULL"))
            .param("user",user).query(Long.class).single();
    }
    public long conversations() {return db.sql("SELECT COUNT(DISTINCT m.user_id) FROM support.messages m JOIN auth.users u ON u.id=m.user_id WHERE u.deactivated_at IS NULL").query(Long.class).single();}
    @Transactional public void read(String user,boolean admin,String throughId) {
        active(user,true);var through=one(user,throughId);
        db.sql("UPDATE support.messages SET "+(admin?"admin_read_at":"learner_read_at")+"=CURRENT_TIMESTAMP WHERE user_id=:user AND sender=:sender AND (created_at<:time OR (created_at=:time AND id<=:id))")
            .param("user",user).param("sender",admin?"learner":"support").param("time",through.createdAt()).param("id",throughId).update();
    }
    static String validateImage(String image) {
        if(image==null) return null;
        int comma=image.indexOf(',');if(comma<0 || image.length()>1398130) throw bad("Ảnh không hợp lệ hoặc vượt1MiB.");
        String prefix=image.substring(0,comma);if(!Set.of("data:image/png;base64","data:image/jpeg;base64","data:image/webp;base64").contains(prefix)) throw bad("Chỉ nhận ảnh PNG, JPEG hoặc WebP dạng base64.");
        byte[] bytes;
        try {bytes=Base64.getDecoder().decode(image.substring(comma+1));}catch(IllegalArgumentException e) {throw bad("Base64 ảnh không hợp lệ.");}
        if(bytes.length==0 || bytes.length>1048576) throw bad("Ảnh vượt1MiB hoặc rỗng.");
        boolean valid=switch(prefix) {
            case "data:image/png;base64" -> bytes.length>=33 && Arrays.equals(Arrays.copyOf(bytes,8),new byte[]{(byte)137,80,78,71,13,10,26,10}) && new String(bytes,12,4,StandardCharsets.US_ASCII).equals("IHDR");
            case "data:image/jpeg;base64" -> bytes.length>=4 && bytes[0]==(byte)255 && bytes[1]==(byte)216 && bytes[2]==(byte)255 && bytes[bytes.length-2]==(byte)255 && bytes[bytes.length-1]==(byte)217;
            default -> bytes.length>=20 && new String(bytes,0,4,StandardCharsets.US_ASCII).equals("RIFF") && new String(bytes,8,4,StandardCharsets.US_ASCII).equals("WEBP") && Set.of("VP8 ","VP8L","VP8X").contains(new String(bytes,12,4,StandardCharsets.US_ASCII));
        };
        if(!valid) throw bad("Nội dung ảnh không khớp định dạng khai báo.");return image;
    }
    private static String hash(String value) {try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(Exception e) {throw new IllegalStateException(e);}}
}
