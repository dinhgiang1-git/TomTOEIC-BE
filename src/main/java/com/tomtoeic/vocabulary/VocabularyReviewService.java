package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.analytics.*;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.leaderboard.LeaderboardModels;
import com.tomtoeic.leaderboard.LearningRewards;
import java.math.BigDecimal;
import java.time.*;
import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.vocabulary.VocabularyReviewModels.*;
import static com.tomtoeic.analytics.LearningEventModels.*;

@Service
@Transactional
public class VocabularyReviewService {
    private final JdbcClient db;private final VocabularyReviewQueue queue;private final VocabularyQueryService words;private final Clock clock;
    private final LearningEventService events;private final LearningRewards rewards;private final ObjectMapper json;private final DatabaseDialect dialect;private final FsrsScheduler scheduler=new FsrsScheduler();
    private static final String COLUMNS="c.id,c.word_id,c.revision,c.state,c.stability,c.difficulty,c.elapsed_days,c.scheduled_days,c.reps,c.lapses,c.due_at,c.last_reviewed_at";
    public VocabularyReviewService(JdbcClient db,VocabularyReviewQueue queue,VocabularyQueryService words,@Qualifier("learningClock") Clock clock,LearningEventService events,LearningRewards rewards,ObjectMapper json,DatabaseDialect dialect) {
        this.db=db;this.queue=queue;this.words=words;this.clock=clock;this.events=events;this.rewards=rewards;this.json=json;this.dialect=dialect;
    }
    public Due due(String user,int limit) {
        if(limit<1 || limit>100) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"limit phải từ1 đến100.");
        queue.legacy(user);Instant now=clock.instant();OffsetDateTime time=now.atOffset(ZoneOffset.UTC);
        String base=" FROM vocabulary.review_cards c JOIN vocabulary.words w ON w.id=c.word_id WHERE c.user_id=:user AND "+VocabularyReviewQueue.ACCESS;
        long due=count("SELECT count(*)"+base+" AND c.due_at<=:now",user,time);
        long fresh=db.sql("SELECT count(*)"+base+" AND c.state='NEW'").param("user",user).query(Long.class).single();
        var cards=db.sql("SELECT "+COLUMNS+base+" AND c.due_at<=:now ORDER BY c.due_at,c.id LIMIT :limit").param("user",user).param("now",time).param("limit",limit).query(CardSnapshot.class).list();
        Map<String,VocabularyModels.Word> hydrated=new HashMap<>();
        if(!cards.isEmpty()) {
            var rows=db.sql("SELECT "+VocabularyQueryService.WORD_COLUMNS+" FROM vocabulary.words w WHERE w.id IN (:ids)").param("ids",cards.stream().map(CardSnapshot::wordId).toList()).query(VocabularyModels.WordRow.class).list();
            words.hydrate(rows).forEach(word -> hydrated.put(word.id(),word));
        }
        OffsetDateTime next=db.sql("SELECT min(c.due_at)"+base+" AND c.due_at>:now").param("user",user).param("now",time).query(OffsetDateTime.class).optional().orElse(null);
        OffsetDateTime today=now.atZone(LearningRewards.STUDY_ZONE).toLocalDate().atStartOfDay(LearningRewards.STUDY_ZONE).toOffsetDateTime();
        long reviewed=db.sql("SELECT count(DISTINCT card_id) FROM vocabulary.review_logs WHERE user_id=:user AND reviewed_at>=:today AND reviewed_at<=:now").param("user",user).param("today",today).param("now",time).query(Long.class).single();
        long reviews=db.sql("SELECT count(*) FROM vocabulary.review_logs WHERE user_id=:user AND reviewed_at>=:today AND reviewed_at<=:now").param("user",user).param("today",today).param("now",time).query(Long.class).single();
        return new Due(now,LearningRewards.STUDY_ZONE.getId(),due,fresh,reviewed,reviews,next,cards.stream().map(c -> new ReviewCard(c.id(),c.wordId(),c.revision(),c.state(),c.stability(),c.difficulty(),c.elapsedDays(),c.scheduledDays(),c.reps(),c.lapses(),c.dueAt(),c.lastReviewedAt(),hydrated.get(c.wordId()),intervals(c,now))).toList());
    }
    private long count(String sql,String user,OffsetDateTime now) {return db.sql(sql).param("user",user).param("now",now).query(Long.class).single();}
    private CardSnapshot card(String user,String word) {return db.sql("SELECT "+COLUMNS+" FROM vocabulary.review_cards c WHERE c.user_id=:user AND c.word_id=:word").param("user",user).param("word",word).query(CardSnapshot.class).optional().orElseThrow(VocabularyReviewQueue::missing);}
    private FsrsScheduler.CardState state(CardSnapshot c) {return new FsrsScheduler.CardState(FsrsScheduler.State.valueOf(c.state()),c.stability(),c.difficulty(),c.reps(),c.lapses(),c.lastReviewedAt()==null?null:c.lastReviewedAt().toInstant());}
    private List<Interval> intervals(CardSnapshot c,Instant now) {
        List<Interval> out=new ArrayList<>();String[] labels={"Again","Hard","Good","Easy"};
        for(int rating=1;rating<=4;rating++) {var n=scheduler.schedule(state(c),rating,now);out.add(new Interval(rating,labels[rating-1],Duration.between(now,n.dueAt()).getSeconds(),n.scheduledDays(),n.state().name(),n.dueAt()));}
        return List.copyOf(out);
    }
    public Result review(String user,String word,Input input) {
        queue.lockUser(user);String request=UUID.fromString(input.requestId()).toString();String hash=hash(Arrays.asList(word,input.rating(),input.durationMs(),input.expectedRevision()));
        var retry=db.sql("SELECT request_hash,response_payload FROM vocabulary.review_logs WHERE user_id=:user AND request_id=:request").param("user",user).param("request",request).query(Retry.class).optional();
        if(retry.isPresent()) {
            if(!retry.get().requestHash().equals(hash)) throw conflict("requestId đã dùng cho lượt ôn khác.");
            try {return json.readValue(retry.get().responsePayload(),Result.class);}catch(Exception e) {throw new IllegalStateException("Invalid review snapshot",e);}
        }
        queue.accessible(user,word);CardSnapshot before=card(user,word);Instant now=clock.instant();
        if(before.revision()!=input.expectedRevision()) throw conflict("Thẻ đã được cập nhật. Tải lại trước khi đánh giá.");
        if(before.dueAt().toInstant().isAfter(now)) throw conflict("Thẻ chưa đến hạn ôn lại.");
        var next=scheduler.schedule(state(before),input.rating(),now);OffsetDateTime time=now.atOffset(ZoneOffset.UTC);
        db.sql("UPDATE vocabulary.review_cards SET state=:state,stability=:stability,difficulty=:difficulty,elapsed_days=:elapsed,scheduled_days=:scheduled,reps=:reps,lapses=:lapses,revision=revision+1,due_at=:due,last_reviewed_at=:now,updated_at=:now WHERE id=:id AND user_id=:user")
            .param("state",next.state().name()).param("stability",next.stability()).param("difficulty",next.difficulty()).param("elapsed",next.elapsedDays()).param("scheduled",next.scheduledDays()).param("reps",next.reps()).param("lapses",next.lapses())
            .param("due",next.dueAt().atOffset(ZoneOffset.UTC)).param("now",time).param("id",before.id()).param("user",user).update();
        boolean recalled=input.rating()>=3;
        db.sql("UPDATE vocabulary.word_learning_state SET known=:known,updated_at=:now WHERE user_id=:user AND word_id=:word").param("known",recalled).param("now",time).param("user",user).param("word",word).update();
        int pointsAwarded=recalled?rewards.verifiedCorrect(user,LeaderboardModels.Kind.VOCABULARY,word):0;
        var current=card(user,word);Instant previewAt=current.dueAt().toInstant().isAfter(now)?current.dueAt().toInstant():now;
        var result=new Result(current,intervals(current,previewAt),pointsAwarded);String snapshot;
        try {snapshot=json.writeValueAsString(result);}catch(Exception e) {throw new IllegalStateException("Cannot serialize review snapshot",e);}
        db.sql("INSERT INTO vocabulary.review_logs(id,card_id,user_id,rating,state_before,scheduled_days,duration_ms,request_id,request_hash,response_payload,reviewed_at) VALUES(:id,:card,:user,:rating,:before,:days,:duration,:request,:hash,"+(dialect.postgres()?"CAST(:response AS jsonb)":":response")+",:now)")
            .param("id",UlidCreator.getMonotonicUlid().toString()).param("card",before.id()).param("user",user).param("rating",input.rating()).param("before",before.state()).param("days",next.scheduledDays()).param("duration",input.durationMs(),java.sql.Types.INTEGER)
            .param("request",request).param("hash",hash).param("response",snapshot).param("now",time).update();
        events.record(new EventInput(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_fsrs",recalled,BigDecimal.valueOf(input.rating()),input.durationMs(),Map.of("mode","fsrs","rating",input.rating())));
        return result;
    }
    private String hash(Object value) {try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(value)));}catch(Exception e) {throw new IllegalStateException(e);}}
    private static ResponseStatusException conflict(String message) {return new ResponseStatusException(HttpStatus.CONFLICT,message);}
}
