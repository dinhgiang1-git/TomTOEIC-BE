package com.tomtoeic.exam;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.analytics.*;
import com.tomtoeic.billing.EntitlementService;
import com.tomtoeic.leaderboard.*;
import com.tomtoeic.vocabulary.VocabularyReviewQueue;
import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.*;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.assessment.AssessmentJson.*;
import static com.tomtoeic.analytics.LearningEventModels.*;

@Service @Transactional
public class ExamService {
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.tomtoeic.billing.ContentAccess access;
    private final JdbcClient db;private final JdbcTemplate jdbc;private final AssessmentJson json;private final ExamStore store;private final VocabularyReviewQueue users;
    private final LearningEventService events;private final LearningRewards rewards;private final EntitlementService entitlements;private final Clock clock;private final boolean postgres;
    @Autowired
    public ExamService(JdbcClient db,DataSource dataSource,AssessmentJson json,ExamStore store,VocabularyReviewQueue users,LearningEventService events,LearningRewards rewards,EntitlementService entitlements,@Qualifier("learningClock") Clock clock,DatabaseDialect dialect) {
        this.db=db;this.jdbc=dataSource==null?null:new JdbcTemplate(dataSource);this.json=json;this.store=store;this.users=users;this.events=events;this.rewards=rewards;this.entitlements=entitlements;this.clock=clock;this.postgres=dialect.postgres();
    }
    public ExamService(JdbcClient db,AssessmentJson json,ExamStore store,VocabularyReviewQueue users,LearningEventService events,LearningRewards rewards,EntitlementService entitlements,@Qualifier("learningClock") Clock clock,DatabaseDialect dialect) {
        this(db,null,json,store,users,events,rewards,entitlements,clock,dialect);
    }
    private String cast(String name) {return postgres?"CAST(:"+name+" AS jsonb)":":"+name;}
    private record Attempt(String id,String testId,String status,String contentSnapshot,long revision,String draftAnswers,String lastSaveRequest,String lastSaveHash,String submitHash,String resultPayload,OffsetDateTime startedAt,OffsetDateTime expiresAt) {}
    private Attempt owned(String user,String id) {return db.sql("SELECT id,test_id,status,content_snapshot,revision,draft_answers,last_save_request,last_save_hash,submit_hash,result_payload,started_at,expires_at FROM exam.attempts WHERE id=:id AND user_id=:user").param("id",id).param("user",user).query(Attempt.class).optional().orElseThrow(AssessmentJson::missing);}
    private boolean expired(Attempt a) {return !clock.instant().isBefore(a.expiresAt().toInstant());}
    private ObjectNode view(Attempt a) {
        var snapshot=json.parse(a.contentSnapshot());var out=json.object().put("id",a.id()).put("testSlug",snapshot.path("slug").asText()).put("testTitle",snapshot.path("title").asText()).put("testType",snapshot.path("testType").asText()).put("contentVersion",snapshot.path("contentVersion").asText()).put("status",a.status()).put("revision",a.revision()).put("startedAt",a.startedAt().toString()).put("expiresAt",a.expiresAt().toString()).put("serverNow",clock.instant().toString());
        var groups=out.putArray("groups");snapshot.path("groups").forEach(g->groups.add(store.safeGroup(g)));out.set("answers",json.parse(a.draftAnswers()));if(a.resultPayload()!=null) out.set("result",json.parse(a.resultPayload()));return out;
    }
    public ObjectNode get(String user,String id) {
        var a=owned(user,id);
        if(a.status().equals("IN_PROGRESS") && expired(a)) {
            int updated=db.sql("UPDATE exam.attempts SET status='EXPIRED' WHERE id=:id AND status='IN_PROGRESS' AND expires_at<=:now")
                .param("id",id).param("now",clock.instant().atOffset(ZoneOffset.UTC)).update();
            if(updated>0) a=owned(user,id);
        }
        return view(a);
    }
    public ObjectNode current(String user,String slug) {require(slug!=null && slug.length()<=120,"slug không hợp lệ.");var out=json.object();var id=db.sql("SELECT a.id FROM exam.attempts a JOIN exam.tests t ON t.id=a.test_id WHERE a.user_id=:user AND t.slug=:slug AND a.status='IN_PROGRESS' AND a.expires_at>:now ORDER BY a.started_at DESC,a.id DESC LIMIT 1").param("user",user).param("slug",slug).param("now",clock.instant().atOffset(ZoneOffset.UTC)).query(String.class).optional();if(id.isPresent()) out.set("attempt",view(owned(user,id.get())));else out.putNull("attempt");return out;}
    public ObjectNode catalog(String user) {
        var restricted=access==null?java.util.Set.<String>of():access.locked(user,"exam");
        boolean canAccessPremium=entitlements.of(user).canAccessPremiumExams();
        var out=json.object();var items=out.putArray("items");
        record CatalogRow(String id,String slug,String title,String testType,int durationMinutes,boolean isPremium,String contentVersion,long questionCount,Integer bestScore,long attemptCount) {}
        var rows=db.sql("""
            SELECT t.id,t.slug,t.title,t.test_type,t.duration_minutes,t.is_premium,t.content_version,
                   COUNT(DISTINCT q.id) AS question_count,
                   MAX(CASE WHEN a.status='SUBMITTED' THEN a.total_score ELSE NULL END) AS best_score,COUNT(DISTINCT a.id) AS attempt_count
            FROM exam.tests t
            LEFT JOIN exam.question_groups g ON g.test_id=t.id AND g.content_version=t.content_version
            LEFT JOIN exam.questions q ON q.group_id=g.id
            LEFT JOIN exam.attempts a ON a.test_id=t.id AND a.user_id=:user
            WHERE t.published=true AND t.archived_at IS NULL
            GROUP BY t.id,t.slug,t.title,t.test_type,t.duration_minutes,t.is_premium,t.content_version,t.created_at
            ORDER BY t.created_at DESC,t.id DESC
            """).param("user",user).query((rs,i) -> new CatalogRow(
                rs.getString("id"),rs.getString("slug"),rs.getString("title"),rs.getString("test_type"),
                rs.getInt("duration_minutes"),rs.getBoolean("is_premium"),rs.getString("content_version"),
                rs.getLong("question_count"),rs.getObject("best_score",Integer.class),rs.getLong("attempt_count")
            )).list();
        Map<String,Set<Integer>> partsByTest=new HashMap<>();
        if(!rows.isEmpty()) {
            db.sql("""
                SELECT DISTINCT g.test_id,g.part
                FROM exam.question_groups g
                JOIN exam.tests t ON t.id=g.test_id AND t.content_version=g.content_version
                WHERE t.published=true AND t.archived_at IS NULL
                ORDER BY g.part
                """).query((rs,i) -> {
                partsByTest.computeIfAbsent(rs.getString("test_id"),k -> new TreeSet<>()).add(rs.getInt("part"));
                return null;
            }).list();
        }
        // One thin owner-scoped window query for latest attempt metadata, never per-card HTTP or answer content.
        Map<String,ObjectNode> latest=new HashMap<>();String attemptVersion=postgres?"a.content_snapshot->>'contentVersion'":"a.content_snapshot";
        if(!rows.isEmpty())db.sql("SELECT * FROM (SELECT a.id,a.test_id,a.status,a.started_at,a.expires_at,"+attemptVersion+" AS attempt_version,row_number() OVER(PARTITION BY a.test_id ORDER BY a.started_at DESC,a.id DESC) AS order_rank FROM exam.attempts a JOIN exam.tests t ON t.id=a.test_id WHERE a.user_id=:user AND t.published=true AND t.archived_at IS NULL) x WHERE order_rank=1")
            .param("user",user).query((rs,i)->{String version=rs.getString("attempt_version");if(!postgres)version=json.parse(version).path("contentVersion").asText();var expires=rs.getObject("expires_at",OffsetDateTime.class);String status=rs.getString("status");if(status.equals("IN_PROGRESS")&&!clock.instant().isBefore(expires.toInstant()))status="EXPIRED";latest.put(rs.getString("test_id"),json.object().put("id",rs.getString("id")).put("status",status).put("contentVersion",version).put("startedAt",rs.getObject("started_at",OffsetDateTime.class).toString()).put("expiresAt",expires.toString()));return true;}).list();
        for(var r:rows) {
            var item=items.addObject()
                .put("id",r.id()).put("slug",r.slug()).put("title",r.title()).put("testType",r.testType())
                .put("durationMinutes",r.durationMinutes()).put("isPremium",r.isPremium()).put("contentVersion",r.contentVersion())
                .put("questionCount",(int)r.questionCount()).put("locked",restricted.contains(r.id()) || r.isPremium() && !canAccessPremium).put("attemptCount",r.attemptCount());
            if(latest.containsKey(r.id())){var checkpoint=latest.get(r.id());checkpoint.put("contentChanged",!checkpoint.path("contentVersion").asText().equals(r.contentVersion()));item.set("latestAttempt",checkpoint);}
            var p=item.putArray("parts");
            partsByTest.getOrDefault(r.id(),Set.of()).forEach(p::add);
            if(r.bestScore()==null) item.putNull("bestEstimatedTotal");else item.put("bestEstimatedTotal",r.bestScore());
        }
        return out;
    }
    public ObjectNode history(String user) {
        var out=json.object();var items=out.putArray("items");db.sql("SELECT id,status,content_snapshot,started_at,expires_at,submitted_at,total_score FROM exam.attempts WHERE user_id=:user ORDER BY started_at DESC,id DESC LIMIT 30").param("user",user).query((rs,i)->{
            var snap=json.parse(rs.getString("content_snapshot"));var n=json.object().put("id",rs.getString("id")).put("testSlug",snap.path("slug").asText()).put("testTitle",snap.path("title").asText()).put("status",rs.getString("status").equals("IN_PROGRESS") && !clock.instant().isBefore(rs.getObject("expires_at",OffsetDateTime.class).toInstant())?"EXPIRED":rs.getString("status")).put("startedAt",rs.getObject("started_at",OffsetDateTime.class).toString()).put("scoreKind","practice_estimate_v1");var end=rs.getObject("submitted_at",OffsetDateTime.class);n.put("submittedAt",end==null?null:end.toString());Integer total=rs.getObject("total_score",Integer.class);if(total==null) n.putNull("estimatedTotal");else n.put("estimatedTotal",total);return n;
        }).list().forEach(items::add);return out;
    }
    public ObjectNode setup(String user, String slug) {
        var test = store.published(slug);
        var out = json.object().put("slug", slug).put("title", test.path("title").asText())
            .put("durationMinutes", test.path("durationMinutes").asInt())
            .put("locked", access!=null && access.locked(user,"exam").contains(test.path("id").asText()) || test.path("isPremium").asBoolean() && !entitlements.of(user).canAccessPremiumExams());
        Map<Integer, Integer> counts = new TreeMap<>();
        test.path("groups").forEach(g -> counts.merge(g.path("part").asInt(), g.path("questions").size(), Integer::sum));
        var parts = out.putArray("parts");
        counts.forEach((part, count) -> parts.addObject().put("part", part).put("questionCount", count));
        out.put("questionCount", counts.values().stream().mapToInt(Integer::intValue).sum());
        out.put("totalAttemptCount", db.sql("SELECT COUNT(*) FROM exam.attempts WHERE test_id=:test")
            .param("test", test.path("id").asText()).query(Long.class).single());
        var current = current(user, slug).path("attempt");
        if (current.isObject()) {
            int answered = 0, total = 0;
            for (var answer : current.path("answers")) if (answer.hasNonNull("selectedKey")) answered++;
            for (var group : current.path("groups")) total += group.path("questions").size();
            out.putObject("currentAttempt").put("id", current.path("id").asText())
                .put("answeredCount", answered).put("questionCount", total);
        } else out.putNull("currentAttempt");
        return out;
    }

    private ObjectNode configureAttempt(ObjectNode test, JsonNode input) {
        var snapshot = test.deepCopy();
        if (input.has("parts")) {
            var selected = input.path("parts");
            require(selected.isArray() && !selected.isEmpty() && selected.size() <= 7, "parts cần từ 1 đến 7 Part.");
            Set<Integer> parts = new TreeSet<>();
            Set<Integer> available = new HashSet<>();
            snapshot.path("groups").forEach(g -> available.add(g.path("part").asInt()));
            for (var part : selected) {
                require(part.isIntegralNumber() && part.canConvertToInt() && available.contains(part.asInt())
                    && parts.add(part.asInt()), "Part không hợp lệ hoặc bị trùng.");
            }
            var groups = snapshot.putArray("groups");
            test.path("groups").forEach(g -> { if (parts.contains(g.path("part").asInt())) groups.add(g.deepCopy()); });
        }
        if (input.has("mode") && !input.get("mode").isNull()) {
            String mode = text(input, "mode", 16, true);
            require(Set.of("parts", "full", "listening", "reading").contains(mode), "mode không hợp lệ.");
            snapshot.put("audioMode", mode);
            if ("parts".equals(mode)) {
                for (var g : snapshot.path("groups")) {
                    String clip = g.path("clipAudioUrl").asText(null);
                    if (clip != null && !clip.isBlank()) ((ObjectNode) g).put("audioUrl", clip);
                }
            }
        }
        if (input.has("durationMinutes"))
            snapshot.put("durationMinutes", integer(input, "durationMinutes", 5, 150));
        return snapshot;
    }

    public ObjectNode start(String user,String slug,JsonNode input) {
        String request=requestId(input);if(input.has("newAttempt")) bool(input,"newAttempt");users.lockUser(user);var old=db.sql("SELECT id FROM exam.attempts WHERE user_id=:user AND request_id=:request").param("user",user).param("request",request).query(String.class).optional();
        if(old.isPresent()) {var a=owned(user,old.get());if(!json.parse(a.contentSnapshot()).path("slug").asText().equals(slug)) throw conflict("requestId đã dùng cho đề khác.");var saved=json.parse(a.contentSnapshot());var configured=configureAttempt((ObjectNode)saved,input);
            if(input.has("parts")) {
                Set<Integer> actual=new HashSet<>();
                saved.path("groups").forEach(g -> actual.add(g.path("part").asInt()));
                if(actual.size()!=input.path("parts").size()) throw conflict("requestId đã dùng với cấu hình thi khác.");
            }
            if(!configured.equals(saved)) throw conflict("requestId đã dùng với cấu hình thi khác.");
            return get(user,old.get());}
        if(access!=null)access.check(user,"exam",slug,false);
        var test=store.published(slug);if(test.path("isPremium").asBoolean() && !entitlements.of(user).canAccessPremiumExams()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"Đề này dành cho gói Premium. Hãy nâng cấp để mở khóa.");store.normalize(test);
        if(!input.path("newAttempt").asBoolean() && current(user,slug).path("attempt").isObject()) throw conflict("Bạn đã có lượt đang làm cho đề này. Hãy tiếp tục lượt cũ.");
        test=configureAttempt(test,input);
        String id=id();Instant now=clock.instant();db.sql("INSERT INTO exam.attempts(id,user_id,test_id,status,content_snapshot,request_id,started_at,expires_at) VALUES(:id,:user,:test,'IN_PROGRESS',"+cast("snapshot")+",:request,:now,:expires)")
            .param("id",id).param("user",user).param("test",test.path("id").asText()).param("snapshot",test.toString()).param("request",request).param("now",now.atOffset(ZoneOffset.UTC)).param("expires",now.plusSeconds(60L*test.path("durationMinutes").asInt()).atOffset(ZoneOffset.UTC)).update();return view(owned(user,id));
    }
    private LinkedHashMap<String,JsonNode> questions(Attempt a) {var out=new LinkedHashMap<String,JsonNode>();for(var g:json.parse(a.contentSnapshot()).path("groups")) for(var q:g.path("questions")) out.put(q.path("id").asText(),q);return out;}
    private ArrayNode merge(Attempt a,JsonNode input) {
        var submitted=input.path("answers");require(submitted.isArray() && submitted.size()<=200,"answers phải là mảng tối đa200 phần tử.");var allowed=questions(a);Map<String,ObjectNode> draft=new HashMap<>();for(var old:json.parse(a.draftAnswers())) draft.put(old.path("questionId").asText(),(ObjectNode)old.deepCopy());Set<String> seen=new HashSet<>();
        for(var item:submitted) {String id=text(item,"questionId",26,true);require(allowed.containsKey(id) && seen.add(id),"questionId trùng hoặc không thuộc lượt của bạn.");require(item.has("selectedKey"),"selectedKey bắt buộc (null để xóa).");String key=text(item,"selectedKey",1,false);if(key!=null) {boolean valid=false;for(var option:allowed.get(id).path("options")) if(option.path("key").asText().equals(key)) valid=true;require(valid,"Lựa chọn không hợp lệ.");}
            var saved=json.object().put("questionId",id).put("selectedKey",key);boolean flag=item.has("flagged")?bool(item,"flagged"):draft.containsKey(id) && draft.get(id).path("flagged").asBoolean();saved.put("flagged",flag);
            if(item.hasNonNull("durationMs")) saved.put("durationMs",integer(item,"durationMs",0,3600000));else if(draft.containsKey(id) && draft.get(id).hasNonNull("durationMs")) saved.set("durationMs",draft.get(id).get("durationMs"));draft.put(id,saved);
        }var result=json.array();allowed.keySet().forEach(id->{if(draft.containsKey(id)) result.add(draft.get(id));});return result;
    }
    public ObjectNode save(String user,String id,JsonNode input) {
        String request=requestId(input);long rev=revision(input,"expectedRevision");users.lockUser(user);var a=owned(user,id);String hash=json.hash(input);
        if(request.equals(a.lastSaveRequest())) {if(!hash.equals(a.lastSaveHash())) throw conflict("requestId đã dùng với đáp án khác.");return get(user,id);}if(!a.status().equals("IN_PROGRESS") || expired(a)) throw conflict("Lượt đã đóng hoặc hết giờ.");if(rev!=a.revision()) throw conflict("Đáp án đã đổi ở nơi khác. Tải lại trước khi lưu.");var draft=merge(a,input);
        db.sql("UPDATE exam.attempts SET draft_answers="+cast("draft")+",revision=revision+1,last_save_request=:request,last_save_hash=:hash WHERE id=:id").param("draft",draft.toString()).param("request",request).param("hash",hash).param("id",id).update();return view(owned(user,id));
    }
    private static Integer estimate(int correct,int count) {return count==0?null:Math.max(5,Math.min(495,(int)(5*Math.round((5+490.0*correct/count)/5))));}
    public ObjectNode submit(String user,String id,JsonNode input) {
        requestId(input);long revision=revision(input,"expectedRevision");users.lockUser(user);var a=owned(user,id);String hash=json.hash(input);
        if(a.status().equals("SUBMITTED")) {if(!hash.equals(a.submitHash())) throw conflict("Đã nộp bài, không đổi đáp án.");return (ObjectNode)json.parse(a.resultPayload());}if(revision!=a.revision()) throw conflict("Đáp án đã thay đổi. Tải lại trước khi nộp.");
        boolean timeout=expired(a);var draft=timeout?(ArrayNode)json.parse(a.draftAnswers()):merge(a,input);Map<String,JsonNode> answers=new HashMap<>();draft.forEach(answer->answers.put(answer.path("questionId").asText(),answer));var snapshot=json.parse(a.contentSnapshot());
        int[] counts=new int[8],corrects=new int[8];Map<String,int[]> skills=new TreeMap<>();int answered=0,totalCorrect=0;var review=json.array();
        record AnswerRow(String rowId,String questionId,String selectedKey,boolean correct,boolean flagged) {}
        List<AnswerRow> answerRows=new ArrayList<>();
        List<EventInput> batchEvents=new ArrayList<>();
        Instant submitNow=clock.instant();OffsetDateTime submitTime=submitNow.atOffset(ZoneOffset.UTC);
        for(var group:snapshot.path("groups")) for(var q:group.path("questions")) {
            int part=group.path("part").asInt();String question=q.path("id").asText(),key=q.path("correctKey").asText();var answer=answers.get(question);String selected=answer==null?null:answer.path("selectedKey").asText(null);boolean correct=key.equals(selected),flagged=answer!=null && answer.path("flagged").asBoolean();Integer duration=answer!=null && answer.hasNonNull("durationMs")?answer.path("durationMs").asInt():null;
            counts[part]++;if(correct) {corrects[part]++;totalCorrect++;}if(selected!=null) answered++;String skill=q.path("skillTag").asText();var bucket=skills.computeIfAbsent(skill,k->new int[2]);bucket[0]++;if(correct) bucket[1]++;
            answerRows.add(new AnswerRow(id(),question,selected,correct,flagged));
            review.addObject().put("questionId",question).put("selectedKey",selected).put("flagged",flagged).put("isCorrect",correct).put("correctKey",key).put("explanationVi",q.path("explanationVi").asText());
            batchEvents.add(EventInput.graded(user,Type.EXAM_ANSWER,Domain.EXAM,question,skill,correct,duration,Map.of("mode","exam","source","server")));
        }
        if(!answerRows.isEmpty()) {
            if(jdbc!=null) {
                jdbc.batchUpdate(
                    "INSERT INTO exam.answers(id,attempt_id,question_id,selected_key,is_correct,flagged,updated_at) VALUES(?,?,?,?,?,?,?)",
                    new BatchPreparedStatementSetter() {
                        @Override public void setValues(PreparedStatement ps,int i) throws SQLException {
                            AnswerRow row=answerRows.get(i);
                            ps.setString(1,row.rowId());
                            ps.setString(2,id);
                            ps.setString(3,row.questionId());
                            ps.setObject(4,row.selectedKey(),Types.VARCHAR);
                            ps.setBoolean(5,row.correct());
                            ps.setBoolean(6,row.flagged());
                            ps.setObject(7,submitTime);
                        }
                        @Override public int getBatchSize() {return answerRows.size();}
                    }
                );
            } else {
                for(AnswerRow row:answerRows) {
                    db.sql("INSERT INTO exam.answers(id,attempt_id,question_id,selected_key,is_correct,flagged,updated_at) VALUES(:id,:attempt,:question,:selected,:correct,:flagged,:now)")
                        .param("id",row.rowId()).param("attempt",id).param("question",row.questionId()).param("selected",row.selectedKey(),Types.VARCHAR).param("correct",row.correct()).param("flagged",row.flagged()).param("now",submitTime).update();
                }
            }
        }
        int lc=0,rc=0,ln=0,rn=0;for(int p=1;p<=7;p++) if(p<=4) {lc+=corrects[p];ln+=counts[p];}else {rc+=corrects[p];rn+=counts[p];}Integer ls=estimate(lc,ln),rs=estimate(rc,rn),total=ls==null||rs==null?null:ls+rs;int points=totalCorrect>0?rewards.verifiedCorrect(user,LeaderboardModels.Kind.EXAM,a.testId()):0;
        var result=json.object().put("attemptId",id).put("status","SUBMITTED").put("revision",revision+1).put("testSlug",snapshot.path("slug").asText()).put("testTitle",snapshot.path("title").asText()).put("questionCount",ln+rn).put("answeredCount",answered).put("correctCount",totalCorrect).put("listeningCorrect",lc).put("readingCorrect",rc).put("listeningQuestionCount",ln).put("readingQuestionCount",rn).put("estimatedListening",ls).put("estimatedReading",rs).put("estimatedTotal",total).put("scoreKind","practice_estimate_v1").put("officialScore",false).put("timedOut",timeout).put("pointsAwarded",points);
        var parts=result.putArray("parts");for(int p=1;p<=7;p++) if(counts[p]>0) parts.addObject().put("part",p).put("questionCount",counts[p]).put("correctCount",corrects[p]).put("accuracyPercent",Math.round(10000.0*corrects[p]/counts[p])/100.0);
        var skillRows=result.putArray("skills");skills.forEach((skill,count)->skillRows.addObject().put("skillTag",skill).put("questionCount",count[0]).put("correctCount",count[1]).put("accuracyPercent",Math.round(10000.0*count[1]/count[0])/100.0));result.set("review",review);result.set("groups",snapshot.path("groups").deepCopy());
        int elapsedMs=(int)Math.min(3600000L,Math.max(0L,Duration.between(a.startedAt().toInstant(),submitNow).toMillis()));
        batchEvents.add(new EventInput(user,Type.EXAM_COMPLETE,Domain.EXAM,a.testId(),null,null,total==null?null:BigDecimal.valueOf(total),elapsedMs,Map.of("mode","exam","source","server")));
        events.recordBatch(batchEvents);
        db.sql("UPDATE exam.attempts SET status='SUBMITTED',revision=revision+1,draft_answers="+cast("draft")+",submit_hash=:hash,result_payload="+cast("result")+",submitted_at=:now,listening_correct=:lc,reading_correct=:rc,listening_score=:ls,reading_score=:rs,total_score=:total WHERE id=:id")
            .param("draft",draft.toString()).param("hash",hash).param("result",result.toString()).param("now",submitTime).param("lc",lc).param("rc",rc).param("ls",ls,Types.INTEGER).param("rs",rs,Types.INTEGER).param("total",total,Types.INTEGER).param("id",id).update();return result;
    }
    public ObjectNode review(String user,String id,boolean incorrectOnly) {
        var a=owned(user,id);if(!a.status().equals("SUBMITTED")) throw conflict("Nộp bài trước khi xem lời giải.");var result=(ObjectNode)json.parse(a.resultPayload());if(!incorrectOnly) return result;Set<String> wrong=new HashSet<>();var review=json.array();for(var answer:result.path("review")) if(!answer.path("isCorrect").asBoolean()) {wrong.add(answer.path("questionId").asText());review.add(answer);}result.set("review",review);
        var groups=json.array();for(var group:result.path("groups")) {var copy=(ObjectNode)group.deepCopy();var qs=json.array();for(var question:group.path("questions")) if(wrong.contains(question.path("id").asText())) qs.add(question);if(!qs.isEmpty()) {copy.set("questions",qs);groups.add(copy);}}result.set("groups",groups);return result;
    }
}
