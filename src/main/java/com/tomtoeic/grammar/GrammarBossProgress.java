package com.tomtoeic.grammar;

import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.analytics.LearningEventService;
import com.tomtoeic.analytics.LearningEventModels.*;
import com.tomtoeic.leaderboard.LearningRewards;
import com.tomtoeic.leaderboard.LeaderboardModels.Kind;
import static com.tomtoeic.grammar.GrammarBossController.*;
import static com.tomtoeic.grammar.GrammarStudioValidator.*;

@Service
class GrammarBossProgress {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final LearningRewards rewards;
    private final LearningEventService events;
    GrammarBossProgress(JdbcClient db,ObjectMapper json,LearningRewards rewards,LearningEventService events){
        this.db=db;this.json=json;this.rewards=rewards;this.events=events;
    }
    private static final String JOIN=" JOIN grammar.patterns p ON p.id=x.pattern_id JOIN grammar.lessons l ON l.id=p.lesson_id JOIN grammar.books b ON b.id=l.book_id WHERE b.slug=:book ";
    Map<String,Set<String>> traps(String book){
        Map<String,Set<String>> map=new TreeMap<>();
        for(String table:List.of("mcq_questions","error_spot_questions")){
            db.sql("SELECT x.pattern_id,x.document FROM grammar."+table+" x"+JOIN+" AND x.published=true")
              .param("book",book).query((rs,n)->{
                try{map.computeIfAbsent(json.readTree(rs.getString(2)).path("trap").asText(),k->new HashSet<>()).add(rs.getString(1));}
                catch(java.io.IOException e){throw new IllegalStateException(e);}
                return true;
              }).list();
        }
        return map;
    }
    private static final String WEAK=" FROM grammar.user_pattern_mastery x"+JOIN+" AND x.user_id=:user AND x.weak_score>0 ";
    List<String> weak(String user,String book){
        return db.sql("SELECT x.pattern_id"+WEAK+"ORDER BY x.weak_score DESC,x.last_tested_at,x.pattern_id LIMIT 20").param("user",user).param("book",book).query(String.class).list();
    }
    Object status(String user,String book){
        var lessons=new LinkedHashMap<String,Map<String,Object>>();
        record Attempt(String scopeId,int correctCount,int totalCount,boolean passed,String quizVersion,java.time.OffsetDateTime createdAt){}
        var attempts=db.sql("""
            SELECT a.scope_id,a.correct_count,a.total_count,a.passed,a.quiz_version,a.created_at
            FROM grammar.boss_attempts a JOIN grammar.lessons l ON l.id=a.scope_id JOIN grammar.books b ON b.id=l.book_id
            WHERE b.slug=:book AND a.user_id=:user AND a.scope_type='LESSON' AND a.mode='full'
            ORDER BY a.created_at DESC,a.id DESC
            """).param("book",book).param("user",user).query(Attempt.class).list();
        for(var a:attempts){
            var r=lessons.computeIfAbsent(a.scopeId(),k->new HashMap<>());
            r.putIfAbsent("lastVersion",a.quizVersion());r.putIfAbsent("updatedAt",a.createdAt());r.putIfAbsent("weakPatternCount",0);
            if(!r.containsKey("bestTotal")||a.correctCount()*(int)r.get("bestTotal")>a.totalCount()*(int)r.get("bestCorrect")){
                r.put("bestCorrect",a.correctCount());r.put("bestTotal",a.totalCount());r.put("passed",a.passed());
                r.put("bestPercent",Math.round(a.correctCount()*100.0/a.totalCount()));
            }
        }
        var weak=db.sql("SELECT l.id"+WEAK).param("book",book).param("user",user).query(String.class).list();
        for(String id:weak)if(lessons.containsKey(id))lessons.get(id).merge("weakPatternCount",1,(a,b)->(int)a+1);
        var traps=new ArrayList<>(traps(book).keySet());traps.add("SENTENCE_ORDER");
        return Map.of("lessons",lessons,"weakPatternCount",weak.size(),"traps",traps);
    }
    int save(String user,Spec s,JsonNode input,List<Detail> items,List<Map<String,Object>> breakdown,int correct,boolean passed,boolean crown,Integer duration){
        String hash=GrammarStudioSources.hash(input);
        String request=input.has("requestId")?text(input,"requestId",36):UUID.nameUUIDFromBytes(hash.getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        try{require(UUID.fromString(request).toString().equals(request),"Invalid requestId.");}catch(IllegalArgumentException invalid){throw error(400,"Invalid requestId.");}
        if(db.sql("SELECT id FROM auth.users WHERE id=:id AND deactivated_at IS NULL FOR UPDATE").param("id",user).query(String.class).optional().isEmpty())throw error(401,"Account inactive.");
        var old=db.sql("SELECT request_hash FROM grammar.boss_attempts WHERE user_id=:u AND request_id=:r").param("u",user).param("r",request).query(String.class).optional();
        if(old.isPresent()){if(!old.get().equals(hash))throw error(409,"Request ID reused with different answers.");return 0;}
        String type=switch(s.mode()){case "full","quick"->"LESSON";case "drill","weak"->"WEAK_PATTERNS";default->"BOOK";};
        var summary=items.stream().map(i->Map.of("id",i.id(),"patternId",i.patternId(),"kind",i.kind(),"correct",i.correct(),"trap",i.trap())).toList();
        db.sql("""
            INSERT INTO grammar.boss_attempts(id,user_id,request_id,request_hash,scope_type,scope_id,mode,quiz_version,correct_count,total_count,passed,duration_ms,pattern_breakdown,item_results)
            VALUES(:id,:u,:r,:hash,:type,:scope,:mode,:version,:correct,:total,:passed,:duration,cast(:patterns as jsonb),cast(:items as jsonb))
            """).param("id",UlidCreator.getMonotonicUlid().toString()).param("u",user).param("r",request).param("hash",hash).param("type",type).param("scope",s.scope())
            .param("mode",s.mode()).param("version",input.path("version").asText()).param("correct",correct).param("total",items.size()).param("passed",passed)
            .param("duration",duration,java.sql.Types.INTEGER).param("patterns",json.valueToTree(breakdown).toString()).param("items",json.valueToTree(summary).toString()).update();
        for(var row:breakdown){
            int n=(int)row.get("total"),c=(int)row.get("correct");
            var params=Map.of("u",user,"p",row.get("patternId"),"c",c,"n",n,"ok",n==c,"w",100*(n-c)/n);
            if(db.sql("UPDATE grammar.user_pattern_mastery SET correct_total=correct_total+:c,attempt_total=attempt_total+:n,last_correct=:ok,weak_score=:w,last_tested_at=now() WHERE user_id=:u AND pattern_id=:p").params(params).update()==0)
                db.sql("INSERT INTO grammar.user_pattern_mastery(user_id,pattern_id,correct_total,attempt_total,last_correct,weak_score) VALUES(:u,:p,:c,:n,:ok,:w)").params(params).update();
        }
        List<EventInput> batch=new ArrayList<>();
        for(var i:items){
            Integer ms=duration==null?null:Math.min(3600000,duration/items.size()+(batch.size()<duration%items.size()?1:0));
            batch.add(EventInput.graded(user,Type.GRAMMAR_GRADE,Domain.GRAMMAR,i.id(),"boss_"+i.trap().toLowerCase(Locale.ROOT),i.correct(),ms,Map.of("mode",s.mode(),"lessonId",i.lessonId())));
        }
        events.recordBatch(batch);
        return crown?rewards.verifiedCorrect(user,Kind.GRAMMAR_BOSS,s.scope()):0;
    }
}
