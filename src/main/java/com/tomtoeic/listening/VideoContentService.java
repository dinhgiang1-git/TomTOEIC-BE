package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.listening.ListeningContentService.*;
import static com.tomtoeic.listening.VideoModels.*;

@Service
@Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class VideoContentService {
    private final JdbcClient db;private final ObjectMapper json;private final ListeningContentService hashes;
    public VideoContentService(JdbcClient db,ObjectMapper json,ListeningContentService hashes) {this.db=db;this.json=json;this.hashes=hashes;}
    ObjectNode parse(String value) {try {return (ObjectNode)json.readTree(value);} catch(Exception e) {throw new IllegalStateException("Invalid stored video metadata",e);}}
    String hash(Object value) {return hashes.hash(value);}
    public Content content(String id) {
        if (id==null || !id.matches("[0-7][0-9A-HJKMNP-TV-Z]{25}")) throw missing();
        // Read metadata/version and active cues in one MVCC snapshot, including during an editor import.
        record Snapshot(Row row,Cue cue) {}
        var rows=db.sql("""
            SELECT v.id,v.metadata,v.content_version,c.id AS cue_id,c.position,c.start_ms,c.end_ms,c.text_en,c.text_vi,c.words_json
            FROM listening.videos v LEFT JOIN listening.video_cues c ON c.video_id=v.id AND c.active=true
            WHERE v.id=:id ORDER BY c.position
            """).param("id",id).query((rs,index) -> new Snapshot(
                new Row(rs.getString("id"),rs.getString("metadata"),rs.getString("content_version")),
                rs.getString("cue_id")==null?null:new Cue(rs.getString("cue_id"),rs.getInt("position"),rs.getInt("start_ms"),rs.getInt("end_ms"),rs.getString("text_en"),rs.getString("text_vi"),rs.getString("words_json")))).list();
        if(rows.isEmpty()) throw missing();
        Row row=rows.getFirst().row();
        return new Content(row,parse(row.metadata()),rows.stream().map(Snapshot::cue).filter(Objects::nonNull).toList());
    }

    public ListeningModels.Page<ObjectNode> catalog(String channel,String level,String q,int page,int size) {
        if (page<0 || page>100000 || size<1 || size>100 || q.length()>120 || (channel!=null && !VideoImporter.CHANNELS.containsKey(channel)) ||
            (level!=null && !Set.of("A1","A2","B1","B2","C1","C2").contains(level))) throw bad("Bộ lọc video không hợp lệ.");
        String where=" WHERE catalog_active=true AND (:channel IS NULL OR channel=:channel) AND (:level IS NULL OR level=:level) AND (lower(title) LIKE :q ESCAPE '!' OR lower(channel) LIKE :q ESCAPE '!')";
        String search="%"+q.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        long total=db.sql("SELECT count(*) FROM listening.videos"+where).param("channel",channel,java.sql.Types.VARCHAR).param("level",level,java.sql.Types.VARCHAR).param("q",search).query(Long.class).single();
        var rows=db.sql("SELECT id,metadata,content_version FROM listening.videos"+where+" ORDER BY slug,id LIMIT :size OFFSET :offset")
            .param("channel",channel,java.sql.Types.VARCHAR).param("level",level,java.sql.Types.VARCHAR).param("q",search).param("size",size).param("offset",(long)page*size).query(Row.class).list();
        return new ListeningModels.Page<>(rows.stream().map(this::summary).toList(),page,size,total);
    }
    private ObjectNode summary(Row row) {var out=parse(row.metadata());out.put("id",row.id());out.put("contentVersion",row.contentVersion());return out;}
    public ObjectNode detail(String id) {
        var c=content(id);var out=summary(c.row());ArrayNode cues=out.putArray("cues");
        for(var cue:c.cues()) cues.addObject().put("id",cue.id()).put("position",cue.position()).put("startMs",cue.startMs()).put("endMs",cue.endMs());
        return out;
    }
    static void version(Content c,String version) {if(!c.row().contentVersion().equals(version)) throw conflict("Nội dung video đã thay đổi. Tải lại bài học.");}
    static Cue cue(Content c,String id) {return c.cues().stream().filter(x -> x.id().equals(id)).findFirst().orElseThrow(ListeningContentService::missing);}
    public ListeningModels.Reveal reveal(String video,String cue,String version) {var c=content(video);version(c,version);var s=cue(c,cue);return new ListeningModels.Reveal(version,s.textEn(),s.textVi(),words(s));}
    public ListeningModels.Check check(String video,String cue,ListeningModels.CheckInput input) {
        var c=content(video);version(c,input.contentVersion());var s=cue(c,cue);
        List<ListeningModels.Token> diff;
        try {diff=DictationDiff.compare(s.textEn(),input.answer());}catch(IllegalArgumentException e) {throw bad(e.getMessage());}
        return new ListeningModels.Check(c.row().contentVersion(),diff.stream().allMatch(t -> t.operation().equals("equal")),s.textEn(),s.textVi(),diff,words(s));
    }
    public List<ListeningWords.Word> words(Cue cue){return new ListeningWords(json).parse(cue.textEn(),cue.wordsJson(),cue.startMs(),cue.endMs());}

}
