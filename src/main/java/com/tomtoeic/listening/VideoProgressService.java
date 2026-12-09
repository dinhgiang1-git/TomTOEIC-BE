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
