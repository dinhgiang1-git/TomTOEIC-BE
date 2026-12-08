package com.tomtoeic.listening;

import com.github.f4b6a3.ulid.UlidCreator;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.listening.ListeningModels.*;

@Service
public class ListeningProgressService {
    private final JdbcClient db;
    private final ListeningContentService content;
    public ListeningProgressService(JdbcClient db,ListeningContentService content) {this.db=db;this.content=content;}
    private Optional<StoredProgress> stored(String user,String lesson) {
        return db.sql("SELECT content_version,revision,segment_id,mode,completed,request_id,request_hash,updated_at FROM listening.progress WHERE user_id=:user AND lesson_id=:lesson")
            .param("user",user).param("lesson",lesson).query(StoredProgress.class).optional();
    }
    private Progress response(String lesson,Content c,StoredProgress s) {
        return new Progress(lesson,s.contentVersion(),s.revision(),s.segmentId(),s.mode(),s.completed(),!c.version().equals(s.contentVersion()),s.updatedAt());
    }
    @Transactional(readOnly=true)
    public Progress get(String user,String lesson) {
        Content c=content.content(lesson);
        return stored(user,lesson).map(s -> response(lesson,c,s)).orElseGet(() -> new Progress(lesson,c.version(),0,c.segments().getFirst().id(),"listen",false,false,null));
    }
    @Transactional
    public Progress put(String user,String lesson,ProgressInput input) {
        // Serialize checkpoints per user, including the initial insert; avoid races without vendor-specific upsert.
        if (db.sql("SELECT id FROM auth.users WHERE id=:id AND deactivated_at IS NULL FOR UPDATE").param("id",user).query(String.class).optional().isEmpty()) throw ListeningContentService.missing();
        Content c=content.content(lesson);ListeningContentService.version(c,input.contentVersion());ListeningContentService.segment(c,input.segmentId());
        Optional<StoredProgress> old=stored(user,lesson);
        String requestId=UUID.fromString(input.requestId()).toString();
        String hash=content.hash(List.of(input.contentVersion(),input.expectedRevision(),requestId,input.segmentId(),input.mode(),input.completed()));
        if (old.isPresent() && old.get().requestId().equals(requestId)) {
            if (!old.get().requestHash().equals(hash)) throw ListeningContentService.conflict("requestId đã được dùng với payload khác.");
            return response(lesson,c,old.get());
        }
        long revision=old.map(StoredProgress::revision).orElse(0L);
        if (revision!=input.expectedRevision()) throw ListeningContentService.conflict("Tiến độ đã được cập nhật từ nơi khác. Đọc lại trước khi lưu.");
        if (old.isEmpty()) db.sql("""
            INSERT INTO listening.progress(id,user_id,lesson_id,content_version,revision,segment_id,mode,completed,request_id,request_hash)
            VALUES(:id,:user,:lesson,:version,1,:segment,:mode,:completed,:request,:hash)
            """).param("id",UlidCreator.getMonotonicUlid().toString()).param("user",user).param("lesson",lesson).param("version",c.version())
            .param("segment",input.segmentId()).param("mode",input.mode()).param("completed",input.completed()).param("request",requestId).param("hash",hash).update();
        else db.sql("""
            UPDATE listening.progress SET content_version=:version,revision=:revision,segment_id=:segment,mode=:mode,completed=:completed,
            request_id=:request,request_hash=:hash,updated_at=now() WHERE user_id=:user AND lesson_id=:lesson
            """).param("version",c.version()).param("revision",revision+1).param("segment",input.segmentId()).param("mode",input.mode())
            .param("completed",input.completed()).param("request",requestId).param("hash",hash).param("user",user).param("lesson",lesson).update();
        return response(lesson,c,stored(user,lesson).orElseThrow());
    }
}
