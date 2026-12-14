package com.tomtoeic.listening;

import com.github.f4b6a3.ulid.UlidCreator;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.listening.VideoModels.*;
import static com.tomtoeic.listening.ListeningContentService.*;

@Service
public class VideoProgressService {
    private final JdbcClient db;private final VideoContentService content;
    public VideoProgressService(JdbcClient db,VideoContentService content) {this.db=db;this.content=content;}
    private Optional<Stored> stored(String user,String video) {return db.sql("SELECT content_version,revision,position_ms,cue_id,mode,completed,request_id,request_hash,updated_at FROM listening.video_progress WHERE user_id=:u AND video_id=:v")
        .param("u",user).param("v",video).query(Stored.class).optional();}
    private Progress response(Content c,Stored s) {return new Progress(c.row().id(),s.contentVersion(),s.revision(),s.positionMs(),s.cueId(),s.mode(),s.completed(),!c.row().contentVersion().equals(s.contentVersion()),s.updatedAt());}
    @Transactional(readOnly=true) public Progress get(String user,String video) {var c=content.content(video);return stored(user,video).map(s -> response(c,s)).orElseGet(() -> new Progress(video,c.row().contentVersion(),0,0,null,"listen",false,false,null));}
    @Transactional(readOnly=true) public List<Progress> batch(String user,String ids){
        if(ids==null||ids.isBlank())return List.of();if(ids.length()>1400)throw bad("At most 50 video IDs.");String[] raw=ids.split(",",-1);if(raw.length>50)throw bad("At most 50 video IDs.");LinkedHashSet<String> selected=new LinkedHashSet<>();for(String id:raw){if(!id.matches("[0-7][0-9A-HJKMNP-TV-Z]{25}"))throw bad("Invalid video ID.");selected.add(id);}
        var rows=db.sql("""
            SELECT p.video_id,p.content_version,p.revision,p.position_ms,p.cue_id,p.mode,p.completed,
                   CASE WHEN p.content_version<>v.content_version THEN true ELSE false END AS content_changed,p.updated_at
            FROM listening.video_progress p JOIN listening.videos v ON v.id=p.video_id
            WHERE p.user_id=:user AND p.video_id IN (:ids)
            """).param("user",user).param("ids",selected).query(Progress.class).list();
        Map<String,Progress> byId=new HashMap<>();rows.forEach(row->byId.put(row.videoId(),row));return selected.stream().map(byId::get).filter(Objects::nonNull).toList();
    }
    @Transactional public Progress put(String user,String video,Input input) {
        if(db.sql("SELECT id FROM auth.users WHERE id=:id AND deactivated_at IS NULL FOR UPDATE").param("id",user).query(String.class).optional().isEmpty()) throw missing();
        var c=content.content(video);VideoContentService.version(c,input.contentVersion());
        if(input.cueId()!=null) VideoContentService.cue(c,input.cueId());
        if(input.mode().equals("dictation") && c.cues().isEmpty()) throw bad("Video chưa có phụ đề căn giờ để luyện dictation tự chấm.");
        var old=stored(user,video);String request=UUID.fromString(input.requestId()).toString();
        String hash=content.hash(Arrays.asList(input.contentVersion(),input.expectedRevision(),request,input.positionMs(),input.cueId(),input.mode(),input.completed()));
        if(old.isPresent() && old.get().requestId().equals(request)) {
            if(!old.get().requestHash().equals(hash)) throw conflict("requestId đã được dùng với payload khác.");
            return response(c,old.get());
        }
        long revision=old.map(Stored::revision).orElse(0L);
        if(revision!=input.expectedRevision()) throw conflict("Tiến độ đã được cập nhật từ nơi khác. Đọc lại trước khi lưu.");
        if(old.isEmpty()) db.sql("INSERT INTO listening.video_progress(id,user_id,video_id,content_version,revision,position_ms,cue_id,mode,completed,request_id,request_hash) VALUES(:id,:u,:v,:version,1,:position,:cue,:mode,:completed,:request,:hash)")
            .param("id",UlidCreator.getMonotonicUlid().toString()).param("u",user).param("v",video).param("version",input.contentVersion()).param("position",input.positionMs())
            .param("cue",input.cueId(),java.sql.Types.VARCHAR).param("mode",input.mode()).param("completed",input.completed()).param("request",request).param("hash",hash).update();
        else db.sql("UPDATE listening.video_progress SET content_version=:version,revision=:revision,position_ms=:position,cue_id=:cue,mode=:mode,completed=:completed,request_id=:request,request_hash=:hash,updated_at=now() WHERE user_id=:u AND video_id=:v")
            .param("version",input.contentVersion()).param("revision",revision+1).param("position",input.positionMs()).param("cue",input.cueId(),java.sql.Types.VARCHAR).param("mode",input.mode())
            .param("completed",input.completed()).param("request",request).param("hash",hash).param("u",user).param("v",video).update();
        return response(c,stored(user,video).orElseThrow());
    }
}
