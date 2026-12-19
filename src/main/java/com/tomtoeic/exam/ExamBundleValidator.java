package com.tomtoeic.exam;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.assessment.AssessmentJson;
import java.util.*;
import static com.tomtoeic.assessment.AssessmentJson.*;
/** Canonical CMS/CLI validator. Pure JSON: no DB, HTTP, migration or publisher side effects. */
public final class ExamBundleValidator {
 private final AssessmentJson json;
 public ExamBundleValidator(AssessmentJson json){this.json=json;}
    private static void mediaUrl(String value) {
        if (value != null && value.matches("/exam-media/[a-z0-9-]+/[a-f0-9]{64}\\.(mp3|jpg|png|webp)")) return;
        url(value);
    }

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
            String clipAudioUrl=text(g,"clipAudioUrl",500,false);if(clipAudioUrl!=null) out.put("clipAudioUrl",clipAudioUrl);
            mediaUrl(out.path("audioUrl").asText(null));mediaUrl(clipAudioUrl);mediaUrl(out.path("imageUrl").asText(null));var questions=g.path("questions");require(questions.isArray() && !questions.isEmpty() && questions.size()<=200,"Mỗi nhóm cần1..200 câu.");var qs=out.putArray("questions");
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
}
