package com.tomtoeic.assessment;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.leaderboard.LearningRewards;
import com.tomtoeic.vocabulary.VocabularyReviewQueue;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.TemporalAdjusters;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.assessment.AssessmentJson.*;

@Service
@Transactional
public class RoadmapService {
    @org.springframework.beans.factory.annotation.Autowired(required=false) private com.tomtoeic.billing.ContentAccess access;
    private final JdbcClient db;private final AssessmentJson json;private final Clock clock;private final VocabularyReviewQueue users;private final boolean postgres;private final String weakCast;
    public RoadmapService(JdbcClient db,AssessmentJson json,@Qualifier("learningClock") Clock clock,VocabularyReviewQueue users,DatabaseDialect dialect) {this.db=db;this.json=json;this.clock=clock;this.users=users;this.postgres=dialect.postgres();this.weakCast=postgres?"CAST(:weak AS jsonb)":":weak";}
    public record Activation(String planId,boolean activated) {}
    private record Candidate(String unitId,String bookSlug,String slug,String title,String level,String collection,long wordCount,long knownCount) {}
    private record Grammar(String lessonId,String slug,String level,String title,String bookSlug) {}
    private record TaskSource(String type,String title,String route) {}
    private ObjectNode plan(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
        var n=json.object().put("id",rs.getString("id")).put("diagnosticAttemptId",rs.getString("diagnostic_attempt_id")).put("currentScore",rs.getInt("current_score")).put("targetScore",rs.getInt("target_score")).put("targetDays",rs.getInt("target_days")).put("dailyMinutes",rs.getInt("daily_minutes")).put("createdAt",rs.getObject("created_at",OffsetDateTime.class).toString());n.set("weakSkills",json.parse(rs.getString("weak_skills")));return n;
    }
    private Optional<ObjectNode> active(String user) {return db.sql("SELECT * FROM assessment.study_plans WHERE user_id=:user AND active=true").param("user",user).query(this::plan).optional();}
    public Activation activate(String user,String attempt,int current,int target,int targetDays,int minutes,JsonNode weak) {
        String latest=db.sql("SELECT id FROM assessment.diagnostic_attempts WHERE user_id=:user ORDER BY started_at DESC,id DESC LIMIT 1").param("user",user).query(String.class).single();
        if(!latest.equals(attempt)) return new Activation(null,false);
        db.sql("UPDATE assessment.study_plans SET active=false,updated_at=now() WHERE user_id=:user AND active=true").param("user",user).update();String id=id();
        db.sql("INSERT INTO assessment.study_plans(id,user_id,diagnostic_attempt_id,current_score,target_score,target_days,daily_minutes,weak_skills) VALUES(:id,:user,:attempt,:current,:target,:days,:minutes,"+weakCast+")")
            .param("id",id).param("user",user).param("attempt",attempt).param("current",current).param("target",target).param("days",targetDays).param("minutes",minutes).param("weak",weak.toString()).update();
        ensureToday(user,active(user).orElseThrow());return new Activation(id,true);
    }
    private LocalDate today() {return clock.instant().atZone(LearningRewards.STUDY_ZONE).toLocalDate();}
    private static String segment(String value) {return URLEncoder.encode(value,StandardCharsets.UTF_8).replace("+","%20");}
    private static int band(String level) {return switch(level) {case "A1" -> 0;case "A2" -> 1;case "B1" -> 2;case "B2" -> 3;case "C1" -> 4;default -> 5;};}
    private static int scoreBand(int score) {return score<350?0:score<550?1:score<750?2:score<900?3:score<970?4:5;}
    private List<TaskSource> sources(String user,ObjectNode plan) {
        var lockedUnits=access==null?java.util.Set.<String>of():access.locked(user,"vocabulary");
        var lockedGrammar=access==null?java.util.Set.<String>of():access.locked(user,"grammar");
        var lockedVideo=access==null?java.util.Set.<String>of():access.locked(user,"video");
        int wanted=scoreBand(plan.path("currentScore").asInt());List<TaskSource> out=new ArrayList<>();
        LocalDate recentCutoff=today().minusDays(7);
        Set<String> recentRefs=new HashSet<>(db.sql("SELECT DISTINCT target_ref FROM assessment.daily_tasks WHERE user_id=:user AND (task_date>=:since OR completed_at IS NOT NULL)")
            .param("user",user).param("since",recentCutoff).query(String.class).list());
        var units=db.sql("""
            SELECT u.id AS unit_id,b.slug AS book_slug,u.slug,u.title,b.level_code AS level,c.code AS collection,
            (SELECT count(*) FROM vocabulary.unit_words uw WHERE uw.unit_id=u.id) AS word_count,
            (SELECT count(*) FROM vocabulary.word_learning_state s WHERE s.unit_id=u.id AND s.user_id=:user AND s.known=true) AS known_count
            FROM vocabulary.units u JOIN vocabulary.books b ON b.id=u.book_id JOIN vocabulary.collections c ON c.id=b.collection_id
            WHERE EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.unit_id=u.id)
            """).param("user",user).query(Candidate.class).list().stream().filter(c->!lockedUnits.contains(c.unitId()))
            .sorted(Comparator.comparingInt((Candidate c) -> recentRefs.contains(vocabRoute(c))?1:0)
                .thenComparingInt(c -> Math.abs(band(c.level())-wanted))
                .thenComparingInt(c -> c.collection().equals("TOEIC")?0:1)
                .thenComparingDouble(c -> (double)c.knownCount()/c.wordCount())
                .thenComparing(Candidate::unitId)).toList();
        if(!units.isEmpty()) {var c=units.getFirst();out.add(new TaskSource("VOCAB_UNIT","Học từ: "+c.title(),vocabRoute(c)));}
        var grammar=db.sql("SELECT l.id AS lesson_id,l.slug,b.level_code AS level,l.title_vi AS title,b.slug AS book_slug FROM grammar.lessons l JOIN grammar.books b ON b.id=l.book_id WHERE l.available=true AND EXISTS(SELECT 1 FROM grammar.patterns p WHERE p.lesson_id=l.id AND p.details_loaded=true) ORDER BY b.position,l.position,l.id")
            .query(Grammar.class).list().stream().filter(g->!lockedGrammar.contains(g.lessonId()))
            .min(Comparator.comparingInt((Grammar g) -> recentRefs.contains(grammarRoute(g))?1:0)
                .thenComparingInt(g -> Math.abs(band(g.level())-wanted)));
        grammar.ifPresent(g -> out.add(new TaskSource("GRAMMAR_LESSON","Ngữ pháp: "+Objects.toString(g.title(),g.slug()),grammarRoute(g))));
        record VideoRow(String id,String title,String level) {}
        var video=db.sql("SELECT id,title,level FROM listening.videos WHERE catalog_active=true ORDER BY slug,id")
            .query(VideoRow.class).list().stream().filter(v->!lockedVideo.contains(v.id()))
            .min(Comparator.comparingInt((VideoRow v) -> recentRefs.contains("/luyen-nghe/?video="+v.id())?1:0)
                .thenComparingInt(v -> Math.abs(band(v.level())-wanted)));
        video.ifPresent(v -> out.add(new TaskSource("LISTENING_VIDEO","Luyện nghe: "+v.title(),"/luyen-nghe/?video="+v.id())));
        Set<String> submittedExamSlugs=new HashSet<>(db.sql("SELECT DISTINCT t.slug FROM exam.attempts a JOIN exam.tests t ON t.id=a.test_id WHERE a.user_id=:user AND a.status='SUBMITTED'")
            .param("user",user).query(String.class).list());
        record MiniTestRow(String slug,String title) {}
        var miniTest=db.sql("SELECT t.slug,t.title FROM exam.tests t WHERE t.published=true AND t.is_premium=false AND t.archived_at IS NULL AND t.test_type='MINI_TEST' AND EXISTS(SELECT 1 FROM exam.question_groups g JOIN exam.questions q ON q.group_id=g.id WHERE g.test_id=t.id AND g.content_version=t.content_version) ORDER BY t.created_at,t.id")
            .query(MiniTestRow.class).list().stream()
            .min(Comparator.comparingInt((MiniTestRow m) -> (recentRefs.contains("/thi-thu/?test="+segment(m.slug())) || submittedExamSlugs.contains(m.slug()))?1:0));
        miniTest.ifPresent(m -> out.add(new TaskSource("MINI_TEST","Luyện thi: "+m.title(),"/thi-thu/?test="+segment(m.slug()))));
        boolean listeningWeak=false;for(var weak:plan.path("weakSkills")) if(weak.path("part").asInt()<=4) {listeningWeak=true;break;}
        final boolean prioritizeListening=listeningWeak;
        out.sort(Comparator.comparingInt(t -> t.type().equals(prioritizeListening?"LISTENING_VIDEO":"GRAMMAR_LESSON")?1:2));
        out.removeIf(t -> t.route().length()>160);
        int max=plan.path("dailyMinutes").asInt()>=40?4:3;return out.subList(0,Math.min(max,out.size()));
    }
    private static String vocabRoute(Candidate c) {
        String route=c.bookSlug().replaceFirst("^toeic-","").replaceFirst("(^|-)(c1|c2)$","$1c1-c2");
        return "/tu-vung/"+segment(route)+"/?unit="+segment(c.slug());
    }
    private static String grammarRoute(Grammar g) {
        return "/ngu-phap/"+segment(g.level().startsWith("C")?"c1-c2":g.level().toLowerCase(Locale.ROOT))+"/?book="+segment(g.bookSlug())+"&lesson="+segment(g.slug());
    }
    private void ensureToday(String user,ObjectNode plan) {
        LocalDate today=today();
        // Keep old review tasks for history. If they were the only tasks, append lessons after them.
        record ExistingTasks(int lastPosition, long activeCount) {}
        var existing=db.sql("SELECT COALESCE(MAX(position),0) AS last_position, COUNT(CASE WHEN task_type<>'VOCAB_FSRS' THEN 1 END) AS active_count FROM assessment.daily_tasks WHERE plan_id=:plan AND task_date=:today")
            .param("plan",plan.path("id").asText()).param("today",today).query(ExistingTasks.class).single();
        if(existing.activeCount()>0) return;
        var sources=sources(user,plan);if(sources.isEmpty()) return;int budget=plan.path("dailyMinutes").asInt(),minutes=budget/sources.size(),position=0;
        String sql=postgres
            ?"INSERT INTO assessment.daily_tasks(id,plan_id,user_id,task_date,position,task_type,title,target_ref,estimated_minutes) VALUES(:id,:plan,:user,:date,:position,:type,:title,:route,:minutes) ON CONFLICT (plan_id,task_date,position) DO NOTHING"
            :"INSERT INTO assessment.daily_tasks(id,plan_id,user_id,task_date,position,task_type,title,target_ref,estimated_minutes) SELECT :id,:plan,:user,:date,:position,:type,:title,:route,:minutes WHERE NOT EXISTS(SELECT 1 FROM assessment.daily_tasks WHERE plan_id=:plan AND task_date=:date AND position=:position)";
        for(var source:sources) {position++;String title=source.title();if(title.length()>200) title=title.substring(0,200);db.sql(sql)
            .param("id",id()).param("plan",plan.path("id").asText()).param("user",user).param("date",today).param("position",existing.lastPosition()+position).param("type",source.type()).param("title",title).param("route",source.route()).param("minutes",position==sources.size()?budget-minutes*(sources.size()-1):minutes).update();}
    }
    private ObjectNode task(java.sql.ResultSet rs,int row) throws java.sql.SQLException {
        var out=json.object().put("id",rs.getString("id")).put("taskDate",rs.getObject("task_date",LocalDate.class).toString()).put("position",rs.getInt("position")).put("taskType",rs.getString("task_type")).put("title",rs.getString("title")).put("targetRef",rs.getString("target_ref")).put("estimatedMinutes",rs.getInt("estimated_minutes"));var complete=rs.getObject("completed_at",OffsetDateTime.class);out.put("completedAt",complete==null?null:complete.toString());return out;
    }
    public ObjectNode current(String user) {
        var current=active(user);var out=json.object();var tasks=out.putArray("tasks");var missing=out.putArray("missingTaskTypes");LocalDate today=today(),monday=today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));var week=out.putObject("weeklyProgress").put("fromDate",monday.toString()).put("toDate",today.toString()).put("total",0).put("completed",0);
        if(current.isEmpty()) {out.putNull("plan").put("contentReady",false);return out;}
        var plan=current.get();out.set("plan",plan);ensureToday(user,plan);var rows=db.sql("SELECT * FROM assessment.daily_tasks WHERE user_id=:user AND plan_id=:plan AND task_date=:today AND task_type<>'VOCAB_FSRS' ORDER BY position").param("user",user).param("plan",plan.path("id").asText()).param("today",today).query(this::task).list();rows.forEach(tasks::add);
        long total=db.sql("SELECT count(*) FROM assessment.daily_tasks WHERE user_id=:user AND plan_id=:plan AND task_type<>'VOCAB_FSRS' AND task_date BETWEEN :from AND :to").param("user",user).param("plan",plan.path("id").asText()).param("from",monday).param("to",today).query(Long.class).single();
        long completed=db.sql("SELECT count(*) FROM assessment.daily_tasks WHERE user_id=:user AND plan_id=:plan AND task_type<>'VOCAB_FSRS' AND task_date BETWEEN :from AND :to AND completed_at IS NOT NULL").param("user",user).param("plan",plan.path("id").asText()).param("from",monday).param("to",today).query(Long.class).single();week.put("total",total).put("completed",completed);out.put("contentReady",rows.size()>=3);
        for(String type:List.of("VOCAB_UNIT","GRAMMAR_LESSON","LISTENING_VIDEO")) if(rows.stream().noneMatch(t -> t.path("taskType").asText().equals(type))) missing.add(type);return out;
    }
    public ObjectNode complete(String user,String task) {
        users.lockUser(user);LocalDate today=today();String where=" WHERE id=:id AND user_id=:user AND task_date<=:today AND task_type<>'VOCAB_FSRS' AND plan_id IN (SELECT id FROM assessment.study_plans WHERE user_id=:user AND active=true)";
        if(db.sql("SELECT count(*) FROM assessment.daily_tasks"+where).param("id",task).param("user",user).param("today",today).query(Long.class).single()==0) throw missing();
        db.sql("UPDATE assessment.daily_tasks SET completed_at=:now"+where+" AND completed_at IS NULL").param("now",clock.instant().atOffset(ZoneOffset.UTC)).param("id",task).param("user",user).param("today",today).update();
        return db.sql("SELECT * FROM assessment.daily_tasks"+where).param("id",task).param("user",user).param("today",today).query(this::task).single();
    }
}
