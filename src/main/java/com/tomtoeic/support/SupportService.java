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
            .param("request",request,java.sql.Types.VARCHAR).param("hash",hash).update();return one(user,id);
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
