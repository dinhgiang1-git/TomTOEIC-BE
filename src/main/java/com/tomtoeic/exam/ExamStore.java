package com.tomtoeic.exam;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import java.sql.*;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.assessment.AssessmentJson.*;

/** Aggregate versions are immutable. Replacing a test never deletes rows referenced by attempts. */
@Service @Transactional
public class ExamStore {
    private final JdbcClient db;private final AssessmentJson json;private final String cast;
    public ExamStore(JdbcClient db,AssessmentJson json,DatabaseDialect dialect) {this.db=db;this.json=json;this.cast=dialect.postgres()?"CAST(:options AS jsonb)":":options";}
    public ObjectNode normalize(JsonNode input) {return new ExamBundleValidator(json).normalize(input);}
    private ObjectNode row(ResultSet rs,int index) throws SQLException {
        return json.object().put("id",rs.getString("id")).put("slug",rs.getString("slug")).put("title",rs.getString("title")).put("testType",rs.getString("test_type")).put("durationMinutes",rs.getInt("duration_minutes")).put("isPremium",rs.getBoolean("is_premium")).put("published",rs.getBoolean("published")).put("sourceUrl",rs.getString("source_url")).put("rightsNote",rs.getString("rights_note")).put("mediaReviewed",rs.getBoolean("media_reviewed")).put("version",rs.getLong("version")).put("contentVersion",rs.getString("content_version")).put("createdAt",rs.getObject("created_at",OffsetDateTime.class).toString()).put("updatedAt",rs.getObject("updated_at",OffsetDateTime.class).toString());
    }
    public ObjectNode get(String id) {
        var test=db.sql("SELECT * FROM exam.tests WHERE id=:id AND archived_at IS NULL").param("id",id).query(this::row).optional().orElseThrow(AssessmentJson::missing);
        hydrateGroups(List.of(test));
        return test;
    }
    public ObjectNode list() {return list(0,30);}
    public ObjectNode list(int page,int size) {
        require(page>=0 && page<=100000 && size>=1 && size<=100,"page hoặc size không hợp lệ.");
        long total=db.sql("SELECT count(*) FROM exam.tests WHERE archived_at IS NULL").query(Long.class).single();
        var tests=db.sql("SELECT * FROM exam.tests WHERE archived_at IS NULL ORDER BY updated_at DESC,id DESC LIMIT :limit OFFSET :offset")
            .param("limit",size).param("offset",(long)page*size).query(this::row).list();
        hydrateGroups(tests);
        var out=json.object().put("page",page).put("size",size).put("total",total);
        var items=out.putArray("items");
        tests.forEach(items::add);
        return out;
    }
    private void hydrateGroups(List<ObjectNode> tests) {
        if(tests.isEmpty()) return;
        Map<String,ObjectNode> testById=new LinkedHashMap<>();
        Map<String,ArrayNode> groupsByTest=new HashMap<>();
        Map<String,Integer> questionCounts=new HashMap<>();
        for(var t:tests) {
            String tid=t.path("id").asText();
            testById.put(tid,t);
            groupsByTest.put(tid,t.putArray("groups"));
            questionCounts.put(tid,0);
        }
        record GroupEntry(String testId,ObjectNode node) {}
        var groupEntries=db.sql("""
            SELECT g.* FROM exam.question_groups g
            JOIN exam.tests t ON t.id=g.test_id AND t.content_version=g.content_version
            WHERE g.test_id IN (:ids)
            ORDER BY g.part,g.position,g.id
            """).param("ids",new ArrayList<>(testById.keySet())).query((rs,i) -> {
            var g=json.object().put("id",rs.getString("id")).put("sourceKey",rs.getString("source_key")).put("part",rs.getInt("part")).put("position",rs.getInt("position"));
            for(String[] field:List.of(new String[]{"instructions","instructions"},new String[]{"passage","passage"},new String[]{"audioUrl","audio_url"},new String[]{"imageUrl","image_url"},new String[]{"transcript","transcript"})) g.put(field[0],rs.getString(field[1]));
            String clipAudio=rs.getString("clip_audio_url");if(clipAudio!=null) g.put("clipAudioUrl",clipAudio);
            return new GroupEntry(rs.getString("test_id"),g);
        }).list();
        Map<String,ArrayNode> questionsByGroup=new HashMap<>();
        Map<String,String> testIdByGroup=new HashMap<>();
        for(var entry:groupEntries) {
            String gid=entry.node().path("id").asText();
            questionsByGroup.put(gid,entry.node().putArray("questions"));
            testIdByGroup.put(gid,entry.testId());
            groupsByTest.get(entry.testId()).add(entry.node());
        }
        if(!questionsByGroup.isEmpty()) {
            db.sql("SELECT * FROM exam.questions WHERE group_id IN (:gids) ORDER BY question_number")
                .param("gids",new ArrayList<>(questionsByGroup.keySet())).query((rs,i) -> {
                String gid=rs.getString("group_id");
                var q=json.object().put("id",rs.getString("id")).put("questionNumber",rs.getInt("question_number")).put("skillTag",rs.getString("skill_tag")).put("prompt",rs.getString("prompt")).put("correctKey",rs.getString("correct_key")).put("explanationVi",rs.getString("explanation_vi"));
                q.set("options",json.parse(rs.getString("options")));
                questionsByGroup.get(gid).add(q);
                String tid=testIdByGroup.get(gid);
                questionCounts.put(tid,questionCounts.get(tid)+1);
                return gid;
            }).list();
        }
        for(var t:tests) t.put("questionCount",questionCounts.get(t.path("id").asText()));
    }
    public ObjectNode published(String slug) {String id=db.sql("SELECT id FROM exam.tests WHERE slug=:slug AND published=true AND archived_at IS NULL").param("slug",slug).query(String.class).optional().orElseThrow(AssessmentJson::missing);return get(id);}
    public ObjectNode create(JsonNode input) {var n=normalize(input);if(db.sql("SELECT count(*) FROM exam.tests WHERE slug=:slug").param("slug",n.path("slug").asText()).query(Long.class).single()>0) throw conflict("slug đã tồn tại.");return save(null,n,0);}
    public ObjectNode update(String id,JsonNode input) {var old=get(id);var n=normalize(input);require(old.path("slug").asText().equals(n.path("slug").asText()),"Không đổi slug của đề đã tạo.");return save(old,n,revision(input,"expectedVersion"));}
    public ObjectNode imports(JsonNode input) {
        var n=normalize(input);String slug=n.path("slug").asText();var old=db.sql("SELECT id,archived_at FROM exam.tests WHERE slug=:slug FOR UPDATE").param("slug",slug).query((rs,i)->new String[]{rs.getString("id"),rs.getString("archived_at")}).optional();ObjectNode exam;String outcome;
        if(old.isEmpty()) {exam=save(null,n,0);outcome="inserted";}else {require(old.get()[1]==null,"slug đã lưu trữ, không tái sử dụng.");exam=get(old.get()[0]);if(exam.path("contentVersion").asText().equals(json.hash(n))) outcome="unchanged";else {exam=save(exam,n,revision(input,"expectedVersion"));outcome="updated";}}
        var out=json.object().put("outcome",outcome);out.set("exam",exam);return out;
    }
    private ObjectNode save(ObjectNode old,ObjectNode n,long expected) {
        String hash=json.hash(n),id=old==null?id():old.path("id").asText();if(old!=null && expected!=old.path("version").asLong()) throw conflict("Đề đã thay đổi. Tải lại trước khi lưu.");
        String sql=old==null?"INSERT INTO exam.tests(id,slug,title,test_type,duration_minutes,is_premium,published,source_url,rights_note,media_reviewed,content_version) VALUES(:id,:slug,:title,:type,:duration,:premium,:published,:source,:rights,:reviewed,:hash)":
            "UPDATE exam.tests SET title=:title,test_type=:type,duration_minutes=:duration,is_premium=:premium,published=:published,source_url=:source,rights_note=:rights,media_reviewed=:reviewed,content_version=:hash,version=version+1,updated_at=now() WHERE id=:id AND slug=:slug AND version=:expected AND archived_at IS NULL";
        var stmt=db.sql(sql).param("id",id).param("slug",n.path("slug").asText()).param("title",n.path("title").asText()).param("type",n.path("testType").asText()).param("duration",n.path("durationMinutes").asInt()).param("premium",n.path("isPremium").asBoolean()).param("published",n.path("published").asBoolean()).param("source",n.path("sourceUrl").asText(null),Types.VARCHAR).param("rights",n.path("rightsNote").asText(null),Types.VARCHAR).param("reviewed",n.path("mediaReviewed").asBoolean()).param("hash",hash);if(old!=null) stmt.param("expected",expected);if(stmt.update()!=1) throw conflict("Đề đã thay đổi.");
        // If an editor returns to a previous canonical version, reuse its immutable rows.
        if(db.sql("SELECT count(*) FROM exam.question_groups WHERE test_id=:id AND content_version=:hash").param("id",id).param("hash",hash).query(Long.class).single()==0) for(var g:n.path("groups")) {
            String group=id();db.sql("INSERT INTO exam.question_groups(id,test_id,content_version,source_key,part,position,instructions,passage,audio_url,clip_audio_url,image_url,transcript) VALUES(:id,:test,:version,:key,:part,:position,:instructions,:passage,:audio,:clipAudio,:image,:transcript)")
                .param("id",group).param("test",id).param("version",hash).param("key",g.path("sourceKey").asText()).param("part",g.path("part").asInt()).param("position",g.path("position").asInt()).param("instructions",g.path("instructions").asText(null),Types.VARCHAR).param("passage",g.path("passage").asText(null),Types.VARCHAR).param("audio",g.path("audioUrl").asText(null),Types.VARCHAR).param("clipAudio",g.path("clipAudioUrl").asText(null),Types.VARCHAR).param("image",g.path("imageUrl").asText(null),Types.VARCHAR).param("transcript",g.path("transcript").asText(null),Types.VARCHAR).update();
            for(var q:g.path("questions")) db.sql("INSERT INTO exam.questions(id,group_id,question_number,skill_tag,prompt,options,correct_key,explanation_vi) VALUES(:id,:group,:number,:skill,:prompt,"+cast+",:correct,:explanation)")
                .param("id",id()).param("group",group).param("number",q.path("questionNumber").asInt()).param("skill",q.path("skillTag").asText()).param("prompt",q.path("prompt").asText()).param("options",q.path("options").toString()).param("correct",q.path("correctKey").asText()).param("explanation",q.path("explanationVi").asText()).update();
        }return get(id);
    }
    public void archive(String id) {get(id);db.sql("UPDATE exam.tests SET archived_at=now(),published=false,version=version+1,updated_at=now() WHERE id=:id").param("id",id).update();}
    public ObjectNode safeGroup(JsonNode group) {
        var out=json.object();for(String key:List.of("id","part","position","instructions","passage","audioUrl","imageUrl")) out.set(key,group.path(key));var questions=out.putArray("questions");for(var q:group.path("questions")) {var safe=questions.addObject();for(String key:List.of("id","questionNumber","skillTag","prompt","options")) safe.set(key,q.path(key));}return out;
    }
}
