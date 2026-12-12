package com.tomtoeic.assessment;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.analytics.*;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.vocabulary.VocabularyReviewQueue;
import java.time.*;
import java.util.*;
import java.math.BigDecimal;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.assessment.AssessmentJson.*;
import static com.tomtoeic.analytics.LearningEventModels.*;

@Service
@Transactional
public class DiagnosticService {
    private final JdbcClient db;private final AssessmentJson json;private final DiagnosticQuestionStore bank;private final VocabularyReviewQueue users;
    private final RoadmapService roadmap;private final LearningEventService events;private final Clock clock;private final boolean postgres;
    public DiagnosticService(JdbcClient db,AssessmentJson json,DiagnosticQuestionStore bank,VocabularyReviewQueue users,RoadmapService roadmap,LearningEventService events,@Qualifier("learningClock") Clock clock,DatabaseDialect dialect) {
        this.db=db;this.json=json;this.bank=bank;this.users=users;this.roadmap=roadmap;this.events=events;this.clock=clock;this.postgres=dialect.postgres();
    }
    private String cast(String name) {return postgres?"CAST(:"+name+" AS jsonb)":":"+name;}
    private record Attempt(String id,int targetScore,int targetDays,int dailyMinutes,String status,String requestHash,long revision,String draftAnswers,
        String lastSaveRequest,String lastSaveHash,String submitHash,String resultPayload,OffsetDateTime startedAt,OffsetDateTime expiresAt) {}
    private static final String FIELDS="id,target_score,target_days,daily_minutes,status,request_hash,revision,draft_answers,last_save_request,last_save_hash,submit_hash,result_payload,started_at,expires_at";
    private Attempt owned(String user,String id) {return db.sql("SELECT "+FIELDS+" FROM assessment.diagnostic_attempts WHERE user_id=:user AND id=:id").param("user",user).param("id",id).query(Attempt.class).optional().orElseThrow(AssessmentJson::missing);}
    private List<ObjectNode> questions(String attempt) {return db.sql("SELECT question_snapshot FROM assessment.diagnostic_attempt_questions WHERE attempt_id=:id ORDER BY position").param("id",attempt).query(String.class).list().stream().map(s -> (ObjectNode)json.parse(s)).toList();}
    private boolean expired(Attempt attempt) {return !clock.instant().isBefore(attempt.expiresAt().toInstant());}
    private ObjectNode view(Attempt attempt) {
        var qs=questions(attempt.id());
        var out=json.object().put("id",attempt.id()).put("status",attempt.status()).put("targetScore",attempt.targetScore()).put("targetDays",attempt.targetDays()).put("dailyMinutes",attempt.dailyMinutes()).put("revision",attempt.revision())
            .put("startedAt",attempt.startedAt().toString()).put("expiresAt",attempt.expiresAt().toString()).put("serverNow",clock.instant().toString());
        var safe=out.putArray("questions");qs.forEach(q -> safe.add(bank.safe(q)));
        out.set("answers",json.parse(attempt.draftAnswers()));
        if(attempt.resultPayload()!=null) {
            var result=(ObjectNode)json.parse(attempt.resultPayload());
            enrichReview(result,qs);
            out.set("result",result);
        }
        return out;
    }
    private void enrichReview(ObjectNode result,List<ObjectNode> qs) {
        var reviewNode=result.path("review");
        if(!reviewNode.isArray() || reviewNode.isEmpty()) return;
        Map<String,ObjectNode> byId=new HashMap<>();
        for(var q:qs) byId.put(q.path("id").asText(),q);
        for(var item:reviewNode) {
            if(!(item instanceof ObjectNode entry)) continue;
            var q=byId.get(entry.path("questionId").asText());
            if(q==null) continue;
            if(!entry.has("prompt")) entry.put("prompt",q.path("prompt").asText());
            if(!entry.has("passage")) entry.put("passage",q.path("passage").asText(null));
            if(!entry.has("options")) entry.set("options",q.path("options").deepCopy());
        }
    }
    public ObjectNode current(String user) {
        var existing=db.sql("SELECT id FROM assessment.diagnostic_attempts WHERE user_id=:user AND status='IN_PROGRESS' AND expires_at>:now ORDER BY started_at DESC,id DESC LIMIT 1").param("user",user).param("now",clock.instant().atOffset(ZoneOffset.UTC)).query(String.class).optional();
        var out=json.object();out.set("attempt",existing.map(id -> view(owned(user,id))).orElse(null));if(existing.isEmpty()) out.putNull("attempt");return out;
    }
    public ObjectNode get(String user,String id) {
        var attempt=owned(user,id);
        if(attempt.status().equals("IN_PROGRESS") && expired(attempt)) {
            int updated=db.sql("UPDATE assessment.diagnostic_attempts SET status='EXPIRED' WHERE id=:id AND status='IN_PROGRESS' AND expires_at<=:now")
                .param("id",id).param("now",clock.instant().atOffset(ZoneOffset.UTC)).update();
            if(updated>0) attempt=owned(user,id);
        }
        return view(attempt);
    }
    public ObjectNode start(String user,JsonNode input) {
        int target=integer(input,"targetScore",300,990),days=integer(input,"targetDays",14,365),minutes=integer(input,"dailyMinutes",10,180);String request=requestId(input);String hash=json.hash(json.object().put("targetScore",target).put("targetDays",days).put("dailyMinutes",minutes));users.lockUser(user);
        var old=db.sql("SELECT id,request_hash FROM assessment.diagnostic_attempts WHERE user_id=:user AND request_id=:request").param("user",user).param("request",request).query((rs,i) -> new String[]{rs.getString("id"),rs.getString("request_hash")}).optional();
        if(old.isPresent()) {if(!old.get()[1].equals(hash)) throw conflict("requestId đã dùng với mục tiêu khác.");return get(user,old.get()[0]);}
        if(current(user).path("attempt").isObject()) throw conflict("Bạn đã có một lượt đang làm. Tiếp tục lượt đó trước.");
        var pool=bank.pool();if(!bank.availability(pool).path("ready").asBoolean()) throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE,"Bộ câu hỏi chưa đủ nội dung đã kiểm tra. Vui lòng quay lại sau.");
        boolean fullMode=bank.fullReady(pool);
        int[] quotas=fullMode?new int[]{0,2,3,3,3,3,3,3}:new int[]{0,0,0,0,0,8,6,6};
        List<ObjectNode> selected=new ArrayList<>();
        for(int part=1;part<=7;part++) {
            int quota=quotas[part];if(quota<=0) continue;
            final int p=part;var candidates=new ArrayList<>(pool.stream().filter(q -> q.path("part").asInt()==p).toList());
            Collections.shuffle(candidates);candidates.sort(Comparator.comparingDouble(q -> q.path("difficulty").asDouble()));
            for(int i=0;i<quota;i++) selected.add(candidates.get((int)Math.round((double)i*(candidates.size()-1)/(quota-1))));
        }
        String id=id();Instant now=clock.instant();db.sql("INSERT INTO assessment.diagnostic_attempts(id,user_id,target_score,target_days,daily_minutes,status,request_id,request_hash,started_at,expires_at) VALUES(:id,:user,:target,:days,:minutes,'IN_PROGRESS',:request,:hash,:now,:expires)")
            .param("id",id).param("user",user).param("target",target).param("days",days).param("minutes",minutes).param("request",request).param("hash",hash).param("now",now.atOffset(ZoneOffset.UTC)).param("expires",now.plusSeconds(600).atOffset(ZoneOffset.UTC)).update();
        int position=0;for(var question:selected) db.sql("INSERT INTO assessment.diagnostic_attempt_questions(id,attempt_id,question_id,position,question_snapshot) VALUES(:id,:attempt,:question,:position,"+cast("snapshot")+")")
            .param("id",id()).param("attempt",id).param("question",question.path("id").asText()).param("position",position++).param("snapshot",question.toString()).update();return view(owned(user,id));
    }
    private ArrayNode merge(Attempt attempt,JsonNode input,List<ObjectNode> questions) {
        var submitted=input.path("answers");require(submitted.isArray() && submitted.size()<=20,"answers phải là mảng tối đa20 phần tử.");Map<String,ObjectNode> allowed=new LinkedHashMap<>();questions.forEach(q -> allowed.put(q.path("id").asText(),q));Map<String,ObjectNode> draft=new LinkedHashMap<>();for(var a:json.parse(attempt.draftAnswers())) draft.put(a.path("questionId").asText(),(ObjectNode)a.deepCopy());Set<String> seen=new HashSet<>();
        for(var a:submitted) {
            String id=text(a,"questionId",26,true);require(allowed.containsKey(id) && seen.add(id),"questionId không thuộc lượt này hoặc bị trùng.");require(a.has("selectedKey"),"Thiếu selectedKey (null để xóa lựa chọn).");String key=text(a,"selectedKey",4,false);
            if(key!=null) {boolean found=false;for(var option:allowed.get(id).path("options")) if(option.path("key").asText().equals(key)) found=true;require(found,"Lựa chọn không hợp lệ cho câu hỏi.");}
            var saved=json.object().put("questionId",id).put("selectedKey",key);if(a.hasNonNull("durationMs")) saved.put("durationMs",integer(a,"durationMs",0,3600000));else if(draft.containsKey(id) && draft.get(id).hasNonNull("durationMs")) saved.set("durationMs",draft.get(id).get("durationMs"));draft.put(id,saved);
        }
        var result=json.array();for(String id:allowed.keySet()) if(draft.containsKey(id)) result.add(draft.get(id));return result;
    }
    public ObjectNode save(String user,String id,JsonNode input) {
        String request=requestId(input);long revision=revision(input,"expectedRevision");users.lockUser(user);Attempt attempt=owned(user,id);String hash=json.hash(input);
        if(request.equals(attempt.lastSaveRequest())) {if(!hash.equals(attempt.lastSaveHash())) throw conflict("requestId đã dùng với đáp án khác.");return get(user,id);}
        if(!attempt.status().equals("IN_PROGRESS") || expired(attempt)) throw conflict("Lượt làm bài đã đóng hoặc hết hạn.");if(revision!=attempt.revision()) throw conflict("Đáp án đã đổi từ nơi khác. Tải lại trước khi lưu.");var draft=merge(attempt,input,questions(id));
        db.sql("UPDATE assessment.diagnostic_attempts SET draft_answers="+cast("answers")+",revision=revision+1,last_save_request=:request,last_save_hash=:hash WHERE id=:id")
            .param("answers",draft.toString()).param("request",request).param("hash",hash).param("id",id).update();return view(owned(user,id));
    }
    private static int estimate(double correct,double total) {return (int)Math.max(5,Math.min(495,5*Math.round((5+490*correct/total)/5)));}
    public ObjectNode submit(String user,String id,JsonNode input) {
        requestId(input);long revision=revision(input,"expectedRevision");users.lockUser(user);Attempt attempt=owned(user,id);String hash=json.hash(input);
        if(attempt.status().equals("COMPLETED")) {if(!hash.equals(attempt.submitHash())) throw conflict("Lượt này đã nộp. Không thay đổi đáp án sau nộp.");return (ObjectNode)json.parse(attempt.resultPayload());}
        if(revision!=attempt.revision()) throw conflict("Đáp án đã đổi. Tải lại trước khi nộp.");var questions=questions(id);require(questions.size()==20,"Snapshot đề không đầy đủ.");boolean timedOut=expired(attempt);var draft=timedOut?(ArrayNode)json.parse(attempt.draftAnswers()):merge(attempt,input,questions);Map<String,JsonNode> answers=new HashMap<>();draft.forEach(a -> answers.put(a.path("questionId").asText(),a));
        double[] totalWeight=new double[2],correctWeight=new double[2];int[] partCount=new int[8],partCorrect=new int[8];Map<String,ObjectNode> skills=new TreeMap<>();int answered=0,correct=0;var review=json.array();OffsetDateTime now=clock.instant().atOffset(ZoneOffset.UTC);
        List<EventInput> batchEvents=new ArrayList<>(questions.size());
        for(var q:questions) {
            String question=q.path("id").asText(),key=q.path("correctKey").asText(),skill=q.path("skillTag").asText();int part=q.path("part").asInt(),section=part<=4?0:1;var answer=answers.get(question);String selected=answer==null?null:answer.path("selectedKey").asText(null);boolean right=key.equals(selected);Integer duration=answer!=null && answer.hasNonNull("durationMs")?answer.path("durationMs").asInt():null;
            if(selected!=null) answered++;if(right) {correct++;partCorrect[part]++;}partCount[part]++;double weight=Math.exp(q.path("difficulty").asDouble()*.2);totalWeight[section]+=weight;if(right) correctWeight[section]+=weight;
            String group=part+":"+skill;var bucket=skills.computeIfAbsent(group,k -> json.object().put("part",part).put("skillTag",skill).put("questionCount",0).put("correctCount",0));bucket.put("questionCount",bucket.path("questionCount").asInt()+1);if(right) bucket.put("correctCount",bucket.path("correctCount").asInt()+1);
            db.sql("INSERT INTO assessment.diagnostic_answers(id,attempt_id,question_id,selected_key,is_correct,duration_ms,answered_at) VALUES(:id,:attempt,:question,:selected,:correct,:duration,:now)").param("id",id()).param("attempt",id).param("question",question).param("selected",Objects.toString(selected,"")).param("correct",right).param("duration",duration,java.sql.Types.INTEGER).param("now",now).update();
            var reviewItem=review.addObject()
                .put("questionId",question)
                .put("part",part)
                .put("prompt",q.path("prompt").asText())
                .put("passage",q.path("passage").asText(null))
                .put("selectedKey",selected)
                .put("correctKey",key)
                .put("isCorrect",right)
                .put("explanationVi",q.path("explanationVi").asText());
            reviewItem.set("options",q.path("options").deepCopy());
            batchEvents.add(EventInput.graded(user,Type.DIAGNOSTIC_ANSWER,Domain.DIAGNOSTIC,question,skill,right,duration,Map.of("mode","diagnostic","source","server")));
        }
        events.recordBatch(batchEvents);
        for(var skill:skills.values()) skill.put("accuracyPercent",Math.round(10000.0*skill.path("correctCount").asInt()/skill.path("questionCount").asInt())/100.0);
        var weak=json.array();skills.values().stream().filter(s -> s.path("correctCount").asInt()<s.path("questionCount").asInt()).sorted(Comparator.comparingDouble((ObjectNode s) -> s.path("accuracyPercent").asDouble()).thenComparing(Comparator.comparingInt((ObjectNode s) -> s.path("questionCount").asInt()).reversed()).thenComparing(s -> s.path("skillTag").asText())).limit(3).forEach(weak::add);
        int listening=totalWeight[0]>0?estimate(correctWeight[0],totalWeight[0]):0,reading=totalWeight[1]>0?estimate(correctWeight[1],totalWeight[1]):0;var activation=roadmap.activate(user,id,listening+reading,attempt.targetScore(),attempt.targetDays(),attempt.dailyMinutes(),weak);
        var result=json.object().put("attemptId",id).put("status","COMPLETED").put("revision",revision+1).put("estimatedListening",listening).put("estimatedReading",reading).put("estimatedTotal",listening+reading).put("scoreKind","diagnostic_estimate_v1").put("officialScore",false).put("questionCount",20).put("answeredCount",answered).put("correctCount",correct).put("timedOut",timedOut).put("planId",activation.planId()).put("planActivated",activation.activated());result.set("review",review);result.set("weakSkills",weak);var parts=result.putArray("parts");for(int part=1;part<=7;part++) if(partCount[part]>0) parts.addObject().put("part",part).put("questionCount",partCount[part]).put("correctCount",partCorrect[part]).put("accuracyPercent",Math.round(10000.0*partCorrect[part]/partCount[part])/100.0);
        db.sql("UPDATE assessment.diagnostic_attempts SET status='COMPLETED',estimated_listening=:listening,estimated_reading=:reading,estimated_total=:total,draft_answers="+cast("draft")+",revision=revision+1,submit_hash=:hash,result_payload="+cast("result")+",completed_at=:now WHERE id=:id")
            .param("listening",listening).param("reading",reading).param("total",listening+reading).param("draft",draft.toString()).param("hash",hash).param("result",result.toString()).param("now",now).param("id",id).update();return result;
    }
}
