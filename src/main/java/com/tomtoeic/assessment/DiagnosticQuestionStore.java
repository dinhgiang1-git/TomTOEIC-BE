package com.tomtoeic.assessment;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.common.DatabaseDialect;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.assessment.AssessmentJson.*;

@Service
@Transactional
public class DiagnosticQuestionStore {
    private final JdbcClient db;private final AssessmentJson json;private final String cast;
    public DiagnosticQuestionStore(JdbcClient db,AssessmentJson json,DatabaseDialect dialect) {this.db=db;this.json=json;this.cast=dialect.postgres()?"CAST(:options AS jsonb)":":options";}
    public ObjectNode normalize(JsonNode input) {
        require(input!=null && input.isObject(),"Câu hỏi phải là object.");var n=json.object();String source=text(input,"sourceKey",120,true),skill=text(input,"skillTag",64,true);
        require(source.matches("[a-zA-Z0-9_-]+") && skill.matches("[a-z0-9_]+"),"sourceKey hoặc skillTag không hợp lệ.");int part=integer(input,"part",1,7);
        require(input.path("difficulty").isNumber() && Double.isFinite(input.path("difficulty").asDouble()) && Math.abs(input.path("difficulty").asDouble())<=3,"difficulty phải từ-3 đến3.");
        n.put("sourceKey",source).put("part",part).put("skillTag",skill).put("difficulty",Math.round(input.path("difficulty").asDouble()*100)/100.0).put("prompt",text(input,"prompt",5000,true));
        for(var entry:Map.of("passage",20000,"audioUrl",500,"imageUrl",500,"sourceUrl",1000,"rightsNote",2000).entrySet()) n.put(entry.getKey(),text(input,entry.getKey(),entry.getValue(),false));
        url(n.path("audioUrl").asText(null));url(n.path("imageUrl").asText(null));url(n.path("sourceUrl").asText(null));
        n.put("correctKey",text(input,"correctKey",4,true)).put("explanationVi",text(input,"explanationVi",10000,true)).put("active",bool(input,"active")).put("mediaReviewed",bool(input,"mediaReviewed"));
        var options=input.path("options");require(options.isArray() && options.size()==(part==2?3:4),"Số lựa chọn không khớp Part.");Set<String> keys=new HashSet<>();var normalized=n.putArray("options");
        for(var option:options) {String key=text(option,"key",1,true);require((part==2?Set.of("A","B","C"):Set.of("A","B","C","D")).contains(key) && keys.add(key),"Lựa chọn phải có key duy nhất A/B/C/D.");normalized.addObject().put("key",key).put("text",Objects.toString(text(option,"text",2000,part>2),""));}
        require(keys.contains(n.path("correctKey").asText()),"correctKey phải thuộc options.");
        if(n.path("active").asBoolean()) {
            require(!n.path("sourceUrl").asText("").isBlank() && !n.path("rightsNote").asText("").isBlank(),"Câu đang sử dụng cần sourceUrl và rightsNote.");
            if(part<=4) require(!n.path("audioUrl").asText("").isBlank() && n.path("mediaReviewed").asBoolean(),"Part1–4 cần audioUrl và mediaReviewed=true.");
            if(part==1) require(!n.path("imageUrl").asText("").isBlank(),"Part1 cần imageUrl.");
            if(part>=6) require(!n.path("passage").asText("").isBlank(),"Part6/7 cần passage.");
        }
        return n;
    }
    private ObjectNode row(ResultSet rs,int index) throws SQLException {
        var n=json.object().put("id",rs.getString("id")).put("sourceKey",rs.getString("source_key")).put("part",rs.getInt("part")).put("skillTag",rs.getString("skill_tag")).put("difficulty",rs.getDouble("difficulty"))
            .put("prompt",rs.getString("prompt")).put("passage",rs.getString("passage")).put("audioUrl",rs.getString("audio_url")).put("imageUrl",rs.getString("image_url")).put("correctKey",rs.getString("correct_key")).put("explanationVi",rs.getString("explanation_vi"))
            .put("active",rs.getBoolean("active")).put("sourceUrl",rs.getString("source_url")).put("rightsNote",rs.getString("rights_note")).put("mediaReviewed",rs.getBoolean("media_reviewed")).put("version",rs.getLong("version"));
        n.set("options",json.parse(rs.getString("options")));n.put("createdAt",rs.getObject("created_at",OffsetDateTime.class).toString()).put("updatedAt",rs.getObject("updated_at",OffsetDateTime.class).toString());return n;
    }
    public ObjectNode get(String id) {return db.sql("SELECT * FROM assessment.diagnostic_questions WHERE id=:id AND archived_at IS NULL").param("id",id).query(this::row).optional().orElseThrow(AssessmentJson::missing);}
    public ObjectNode list(int page,int size,Integer part,String q) {
        require(page>=0 && page<=100000 && size>=1 && size<=100 && (part==null || part>=1 && part<=7) && q.length()<=120,"Bộ lọc không hợp lệ.");
        String where=" WHERE archived_at IS NULL AND (:part IS NULL OR part=:part) AND (lower(prompt) LIKE :q ESCAPE '!' OR lower(source_key) LIKE :q ESCAPE '!')";
        String search="%"+q.toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        long total=db.sql("SELECT count(*) FROM assessment.diagnostic_questions"+where).param("part",part,Types.INTEGER).param("q",search).query(Long.class).single();
        var rows=db.sql("SELECT * FROM assessment.diagnostic_questions"+where+" ORDER BY created_at DESC,id DESC LIMIT :limit OFFSET :offset").param("part",part,Types.INTEGER).param("q",search).param("limit",size).param("offset",(long)page*size).query(this::row).list();
        var out=json.object().put("page",page).put("size",size).put("total",total);var items=out.putArray("items");rows.forEach(items::add);return out;
    }
    public ObjectNode create(JsonNode input) {var normalized=normalize(input);if(db.sql("SELECT count(*) FROM assessment.diagnostic_questions WHERE source_key=:key").param("key",normalized.path("sourceKey").asText()).query(Long.class).single()>0) throw conflict("sourceKey đã tồn tại.");return save(null,normalized,null);}
    public ObjectNode update(String id,JsonNode input) {var old=get(id);var n=normalize(input);require(old.path("sourceKey").asText().equals(n.path("sourceKey").asText()),"Không đổi sourceKey của câu đã tạo.");return save(old,n,revision(input,"expectedVersion"));}
    private ObjectNode save(ObjectNode old,ObjectNode n,Long expectedVersion) {
        String hash=json.hash(n);if(old!=null && expectedVersion!=old.path("version").asLong()) throw conflict("Câu hỏi đã được sửa. Tải lại trước khi lưu.");String id=old==null?id():old.path("id").asText();
        String sql=old==null?"INSERT INTO assessment.diagnostic_questions(id,source_key,part,skill_tag,difficulty,prompt,passage,audio_url,image_url,options,correct_key,explanation_vi,active,source_url,rights_note,media_reviewed,content_hash) VALUES(:id,:source,:part,:skill,:difficulty,:prompt,:passage,:audio,:image,"+cast+",:correct,:explanation,:active,:url,:rights,:reviewed,:hash)":
            "UPDATE assessment.diagnostic_questions SET part=:part,skill_tag=:skill,difficulty=:difficulty,prompt=:prompt,passage=:passage,audio_url=:audio,image_url=:image,options="+cast+",correct_key=:correct,explanation_vi=:explanation,active=:active,source_url=:url,rights_note=:rights,media_reviewed=:reviewed,content_hash=:hash,version=version+1,updated_at=now() WHERE id=:id AND source_key=:source AND version=:version AND archived_at IS NULL";
        var statement=db.sql(sql).param("id",id).param("source",n.path("sourceKey").asText()).param("part",n.path("part").asInt()).param("skill",n.path("skillTag").asText()).param("difficulty",n.path("difficulty").asDouble()).param("prompt",n.path("prompt").asText())
            .param("passage",n.path("passage").asText(null),Types.VARCHAR).param("audio",n.path("audioUrl").asText(null),Types.VARCHAR).param("image",n.path("imageUrl").asText(null),Types.VARCHAR).param("options",n.path("options").toString())
            .param("correct",n.path("correctKey").asText()).param("explanation",n.path("explanationVi").asText()).param("active",n.path("active").asBoolean()).param("url",n.path("sourceUrl").asText(null),Types.VARCHAR).param("rights",n.path("rightsNote").asText(null),Types.VARCHAR).param("reviewed",n.path("mediaReviewed").asBoolean()).param("hash",hash);
        if(old!=null) statement.param("version",expectedVersion);if(statement.update()!=1) throw conflict("Câu hỏi đã thay đổi.");return get(id);
    }
    public ObjectNode importQuestions(JsonNode input) {
        var array=input.path("questions");require(array.isArray() && !array.isEmpty() && array.size()<=500,"questions phải từ1 đến500 câu.");List<ObjectNode> normalized=new ArrayList<>();Set<String> keys=new HashSet<>();
        for(int i=0;i<array.size();i++) {try {var n=normalize(array.get(i));require(keys.add(n.path("sourceKey").asText()),"sourceKey trùng trong file.");normalized.add(n);}catch(org.springframework.web.server.ResponseStatusException e) {throw bad("questions["+i+"]: "+e.getReason());}}
        int inserted=0,updated=0,unchanged=0;
        for(int i=0;i<array.size();i++) {
            var n=normalized.get(i);var existing=db.sql("SELECT id,content_hash,archived_at FROM assessment.diagnostic_questions WHERE source_key=:key FOR UPDATE").param("key",n.path("sourceKey").asText()).query((rs,index) -> new String[]{rs.getString("id"),rs.getString("content_hash"),rs.getString("archived_at")}).optional();
            if(existing.isEmpty()) {save(null,n,null);inserted++;}
            else {require(existing.get()[2]==null,"sourceKey đã được lưu trữ, dùng key mới.");if(existing.get()[1].equals(json.hash(n))) unchanged++;else {save(get(existing.get()[0]),n,revision(array.get(i),"expectedVersion"));updated++;}}
        }
        return json.object().put("inserted",inserted).put("updated",updated).put("unchanged",unchanged).put("total",array.size());
    }
    public void archive(String id) {if(db.sql("SELECT count(*) FROM assessment.diagnostic_questions WHERE id=:id").param("id",id).query(Long.class).single()==0) throw missing();db.sql("UPDATE assessment.diagnostic_questions SET active=false,archived_at=now(),version=version+1,updated_at=now() WHERE id=:id AND archived_at IS NULL").param("id",id).update();}
    public List<ObjectNode> active() {return db.sql("SELECT * FROM assessment.diagnostic_questions WHERE active=true AND archived_at IS NULL ORDER BY part,id").query(this::row).list();}
    public List<ObjectNode> pool() {return active().stream().filter(q -> {try {normalize(q);return true;}catch(org.springframework.web.server.ResponseStatusException invalid) {return false;}}).toList();}
    public ObjectNode safe(JsonNode question) {var out=json.object();for(String key:List.of("id","part","skillTag","difficulty","prompt","passage","audioUrl","imageUrl","options")) out.set(key,question.path(key));return out;}
    public ObjectNode availability() {return availability(pool());}
    boolean fullReady(List<ObjectNode> pool) {
        int[] counts=new int[8];Set<Integer> levels=new HashSet<>();
        for(var q:pool) {counts[q.path("part").asInt()]++;levels.add(q.path("difficulty").asDouble()<=-1?-1:q.path("difficulty").asDouble()>=1?1:0);}
        if(pool.size()<30 || levels.size()<3) return false;
        for(int part=1;part<=7;part++) if(counts[part]<(part==1?2:3)) return false;
        return true;
    }
    boolean readingReady(List<ObjectNode> pool) {
        int[] counts=new int[8];Set<Integer> levels=new HashSet<>();
        for(var q:pool) {
            int p=q.path("part").asInt();
            if(p>=5 && p<=7) {counts[p]++;levels.add(q.path("difficulty").asDouble()<=-1?-1:q.path("difficulty").asDouble()>=1?1:0);}
        }
        return pool.size()>=30 && levels.size()>=3 && counts[5]>=8 && counts[6]>=6 && counts[7]>=6;
    }
    ObjectNode availability(List<ObjectNode> pool) {
        int[] counts=new int[8];Set<Integer> levels=new HashSet<>();for(var q:pool) {counts[q.path("part").asInt()]++;levels.add(q.path("difficulty").asDouble()<=-1?-1:q.path("difficulty").asDouble()>=1?1:0);}
        boolean full=fullReady(pool),readingOnly=!full && readingReady(pool);
        String notice=readingOnly
            ?"Bài đánh giá hiện chấm kỹ năng Đọc (Part 5–7) để ước lượng nội bộ khi tư liệu Nghe chưa bật; không phải điểm ETS đã hiệu chuẩn."
            :"Điểm ước lượng nội bộ để gợi ý học tập, không phải điểm ETS đã hiệu chuẩn.";
        var out=json.object().put("activeQuestions",pool.size()).put("requiredQuestions",30).put("estimatedMinutes",10).put("mode",full?"full":readingOnly?"reading_only":"unavailable").put("scoringNotice",notice);
        var reasons=out.putArray("reasons");var byPart=out.putArray("byPart");
        for(int part=1;part<=7;part++) byPart.addObject().put("part",part).put("questionCount",counts[part]);
        if(!full && !readingOnly) {
            if(pool.size()<30) reasons.add("Cần ít nhất30 câu hỏi đã kiểm tra và bật sử dụng.");
            for(int part=1;part<=7;part++) if(counts[part]<(part==1?2:3)) reasons.add("Part"+part+" chưa đủ câu hỏi cho bài kiểm tra.");
            if(levels.size()<3) reasons.add("Cần đủ3 mức độ khó.");
        }
        out.put("ready",full || readingOnly);return out;
    }
}
