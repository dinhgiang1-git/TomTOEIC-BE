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
    public ObjectNode normalize(JsonNode input) {
        require(input!=null && input.isObject(),"Đề phải là object.");var n=json.object();String slug=text(input,"slug",120,true),type=text(input,"testType",16,true);
        require(slug.matches("[a-z0-9-]+") && Set.of("MINI_TEST","FULL_TEST","PART_DRILL").contains(type),"slug hoặc testType không hợp lệ.");
        n.put("slug",slug).put("title",text(input,"title",200,true)).put("testType",type).put("durationMinutes",integer(input,"durationMinutes",5,150)).put("isPremium",bool(input,"isPremium")).put("published",bool(input,"published")).put("mediaReviewed",bool(input,"mediaReviewed"));
        n.put("sourceUrl",text(input,"sourceUrl",1000,false)).put("rightsNote",text(input,"rightsNote",2000,false));url(n.path("sourceUrl").asText(null));
        var groups=input.path("groups");require(groups.isArray() && groups.size()<=200,"groups phải là mảng tối đa200 nhóm.");var normalized=n.putArray("groups");Set<String> sources=new HashSet<>(),positions=new HashSet<>();Set<Integer> numbers=new TreeSet<>(),parts=new HashSet<>();int[] counts=new int[8];boolean published=n.path("published").asBoolean();
        for(int gi=0;gi<groups.size();gi++) {
            var g=groups.get(gi);String key=text(g,"sourceKey",120,true);require(key.matches("[a-zA-Z0-9_-]+") && sources.add(key),"groups["+gi+"]: sourceKey không hợp lệ hoặc trùng.");int part=integer(g,"part",1,7),position=integer(g,"position",0,199);require(positions.add(part+":"+position),"Vị trí nhóm trong Part bị trùng.");parts.add(part);
            var out=normalized.addObject().put("sourceKey",key).put("part",part).put("position",position);
            for(var entry:Map.of("instructions",5000,"passage",30000,"audioUrl",500,"imageUrl",500,"transcript",30000).entrySet()) out.put(entry.getKey(),text(g,entry.getKey(),entry.getValue(),false));
            url(out.path("audioUrl").asText(null));url(out.path("imageUrl").asText(null));var questions=g.path("questions");require(questions.isArray() && !questions.isEmpty() && questions.size()<=200,"Mỗi nhóm cần1..200 câu.");var qs=out.putArray("questions");
            for(var q:questions) {
                int number=integer(q,"questionNumber",1,200);require(numbers.add(number) && numbers.size()<=200,"Số câu trùng hoặc vượt200.");String skill=text(q,"skillTag",64,true);require(skill.matches("[a-z0-9_]+"),"skillTag không hợp lệ.");counts[part]++;
                var nq=qs.addObject().put("questionNumber",number).put("skillTag",skill).put("prompt",text(q,"prompt",5000,true)).put("correctKey",text(q,"correctKey",4,true)).put("explanationVi",text(q,"explanationVi",10000,true));var options=q.path("options");require(options.isArray() && options.size()==(part==2?3:4),"Số lựa chọn không phù hợp Part.");Set<String> keys=new HashSet<>();var opts=nq.putArray("options");
                for(var o:options) {String k=text(o,"key",1,true);require((part==2?Set.of("A","B","C"):Set.of("A","B","C","D")).contains(k) && keys.add(k),"Key lựa chọn không hợp lệ hoặc trùng.");opts.addObject().put("key",k).put("text",Objects.toString(text(o,"text",2000,part>2),""));}require(keys.contains(nq.path("correctKey").asText()),"correctKey không có trong options.");
            }
            if(published) {
                if(part<=4) require(!out.path("audioUrl").asText("").isBlank() && n.path("mediaReviewed").asBoolean(),"Part1–4 cần audio đã kiểm tra.");if(part==1) require(!out.path("imageUrl").asText("").isBlank(),"Part1 cần ảnh.");if(part>=6) require(!out.path("passage").asText("").isBlank(),"Part6/7 cần đoạn văn.");
                if(type.equals("FULL_TEST")) require(questions.size()==(part==3||part==4?3:part==6?4:part==7?questions.size():1),"Số câu/nhóm không đúng cấu trúc full test.");
            }
        }
        if(published) {
            require(!numbers.isEmpty() && numbers.iterator().next()==1 && Collections.max(numbers)==numbers.size(),"Đề đã xuất bản cần đánh số liên tục từ1.");require(!n.path("sourceUrl").asText("").isBlank() && !n.path("rightsNote").asText("").isBlank(),"Xuất bản cần nguồn và xác nhận quyền dùng.");
            if(type.equals("PART_DRILL")) require(parts.size()==1,"PART_DRILL chỉ gồm một Part.");
            if(type.equals("FULL_TEST")) {require(n.path("durationMinutes").asInt()==120,"FULL_TEST cần120phút.");int[] expected={0,6,25,39,30,30,16,54};require(Arrays.equals(counts,expected),"FULL_TEST cần200câu đúng phân bố6/25/39/30/30/16/54.");}
        }
        // Canonical order makes formatting / group order in import files irrelevant.
        var sorted=new ArrayList<JsonNode>();normalized.forEach(sorted::add);sorted.sort(Comparator.comparingInt((JsonNode g)->g.path("part").asInt()).thenComparingInt(g->g.path("position").asInt()));normalized.removeAll();sorted.forEach(normalized::add);
        int expectedNumber=1;
        for(var group:normalized) {
            var questions=(ArrayNode)group.path("questions");var ordered=new ArrayList<JsonNode>();questions.forEach(ordered::add);ordered.sort(Comparator.comparingInt(q->q.path("questionNumber").asInt()));questions.removeAll();ordered.forEach(questions::add);
            if(published && type.equals("FULL_TEST")) for(var q:questions) require(q.path("questionNumber").asInt()==expectedNumber++,"FULL_TEST cần đánh số theo thứ tự Part và nhóm từ1 đến200.");
        }
        return n;
    }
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
            String group=id();db.sql("INSERT INTO exam.question_groups(id,test_id,content_version,source_key,part,position,instructions,passage,audio_url,image_url,transcript) VALUES(:id,:test,:version,:key,:part,:position,:instructions,:passage,:audio,:image,:transcript)")
                .param("id",group).param("test",id).param("version",hash).param("key",g.path("sourceKey").asText()).param("part",g.path("part").asInt()).param("position",g.path("position").asInt()).param("instructions",g.path("instructions").asText(null),Types.VARCHAR).param("passage",g.path("passage").asText(null),Types.VARCHAR).param("audio",g.path("audioUrl").asText(null),Types.VARCHAR).param("image",g.path("imageUrl").asText(null),Types.VARCHAR).param("transcript",g.path("transcript").asText(null),Types.VARCHAR).update();
            for(var q:g.path("questions")) db.sql("INSERT INTO exam.questions(id,group_id,question_number,skill_tag,prompt,options,correct_key,explanation_vi) VALUES(:id,:group,:number,:skill,:prompt,"+cast+",:correct,:explanation)")
                .param("id",id()).param("group",group).param("number",q.path("questionNumber").asInt()).param("skill",q.path("skillTag").asText()).param("prompt",q.path("prompt").asText()).param("options",q.path("options").toString()).param("correct",q.path("correctKey").asText()).param("explanation",q.path("explanationVi").asText()).update();
        }return get(id);
    }
    public void archive(String id) {get(id);db.sql("UPDATE exam.tests SET archived_at=now(),published=false,version=version+1,updated_at=now() WHERE id=:id").param("id",id).update();}
    public ObjectNode safeGroup(JsonNode group) {
        var out=json.object();for(String key:List.of("id","part","position","instructions","passage","audioUrl","imageUrl")) out.set(key,group.path(key));var questions=out.putArray("questions");for(var q:group.path("questions")) {var safe=questions.addObject();for(String key:List.of("id","questionNumber","skillTag","prompt","options")) safe.set(key,q.path(key));}return out;
    }
}
