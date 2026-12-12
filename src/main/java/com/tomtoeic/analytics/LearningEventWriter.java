package com.tomtoeic.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.common.DatabaseDialect;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Types;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.BatchPreparedStatementSetter;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.tomtoeic.analytics.LearningEventModels.*;

/** Separate proxied savepoint: roll back a failed event without aborting its learning transaction. */
@Service
public class LearningEventWriter {
    private final JdbcClient db;private final JdbcTemplate jdbc;private final DatabaseDialect dialect;private final ObjectMapper json;private final Clock clock;
    private static final Set<String> PAYLOAD_KEYS=Set.of("mode","source","verdict","unitId","lessonId","videoId","known","flagged","rating","selectedOptionId");
    private record PreparedEvent(String id,EventInput input,String payload) {}
    @Autowired
    public LearningEventWriter(JdbcClient db,DataSource dataSource,DatabaseDialect dialect,ObjectMapper json,@Qualifier("learningClock") Clock clock) {
        this.db=db;this.jdbc=dataSource==null?null:new JdbcTemplate(dataSource);this.dialect=dialect;this.json=json;this.clock=clock;
    }
    public LearningEventWriter(JdbcClient db,DatabaseDialect dialect,ObjectMapper json,@Qualifier("learningClock") Clock clock) {
        this(db,null,dialect,json,clock);
    }
    @Transactional(propagation=Propagation.NESTED,timeout=2) public void write(EventInput input) {
        validate(input);String payload=serializePayload(input);
        insertOne(input,payload,clock.instant().atOffset(ZoneOffset.UTC));
    }
    @Transactional(propagation=Propagation.NESTED,timeout=5) public void writeBatch(List<EventInput> inputs) {
        if(inputs==null || inputs.isEmpty()) return;
        List<PreparedEvent> batch=new ArrayList<>(inputs.size());
        for(EventInput input:inputs) {
            validate(input);
            batch.add(new PreparedEvent(UlidCreator.getMonotonicUlid().toString(),input,serializePayload(input)));
        }
        OffsetDateTime time=clock.instant().atOffset(ZoneOffset.UTC);
        if(jdbc==null) {
            for(PreparedEvent item:batch) insertOne(item.input(),item.payload(),time);
            return;
        }
        String cast=dialect.postgres()?"CAST(? AS jsonb)":"?";
        String sql="""
            INSERT INTO analytics.learning_events(id,user_id,event_type,domain,content_id,skill_tag,is_correct,score_value,duration_ms,payload,occurred_at)
            SELECT ?,id,?,?,?,?,?,?,?,"""+cast+",? FROM auth.users WHERE id=? AND deactivated_at IS NULL";
        jdbc.batchUpdate(sql,new BatchPreparedStatementSetter() {
            @Override public void setValues(PreparedStatement ps,int i) throws SQLException {
                PreparedEvent item=batch.get(i);EventInput in=item.input();
                ps.setString(1,item.id());
                ps.setString(2,in.eventType().name());
                ps.setString(3,in.domain().name());
                ps.setString(4,in.contentId());
                ps.setObject(5,in.skillTag(),Types.VARCHAR);
                ps.setObject(6,in.isCorrect(),Types.BOOLEAN);
                ps.setObject(7,in.scoreValue(),Types.NUMERIC);
                ps.setObject(8,in.durationMs(),Types.INTEGER);
                ps.setString(9,item.payload());
                ps.setObject(10,time);
                ps.setString(11,in.userId());
            }
            @Override public int getBatchSize() {return batch.size();}
        });
    }
    private void insertOne(EventInput input,String payload,OffsetDateTime time) {
        String cast=dialect.postgres()?"CAST(:payload AS jsonb)":":payload";
        db.sql("""
            INSERT INTO analytics.learning_events(id,user_id,event_type,domain,content_id,skill_tag,is_correct,score_value,duration_ms,payload,occurred_at)
            SELECT :id,id,:type,:domain,:content,:skill,:correct,:score,:duration,
            """+cast+",:time FROM auth.users WHERE id=:user AND deactivated_at IS NULL")
            .param("id",UlidCreator.getMonotonicUlid().toString()).param("user",input.userId()).param("type",input.eventType().name()).param("domain",input.domain().name())
            .param("content",input.contentId()).param("skill",input.skillTag(),Types.VARCHAR).param("correct",input.isCorrect(),Types.BOOLEAN)
            .param("score",input.scoreValue(),Types.NUMERIC).param("duration",input.durationMs(),Types.INTEGER).param("payload",payload).param("time",time).update();
    }
    private String serializePayload(EventInput input) {
        try {return json.writeValueAsString(input.payload()==null?Map.of():input.payload());}catch(Exception error) {throw new IllegalArgumentException("Invalid event payload");}
    }
    private static void validate(EventInput input) {
        if(input.eventType()==null || input.domain()==null || input.contentId()==null || input.contentId().isBlank() || input.contentId().length()>64 ||
            (input.skillTag()!=null && !input.skillTag().matches("[a-z0-9_]{1,64}")) || (input.durationMs()!=null && (input.durationMs()<0 || input.durationMs()>3600000)) ||
            (input.scoreValue()!=null && (input.scoreValue().compareTo(BigDecimal.ZERO)<0 || input.scoreValue().compareTo(new BigDecimal("9999.99"))>0))) throw new IllegalArgumentException("Invalid learning event");
        if(input.payload()!=null) for(var entry:input.payload().entrySet()) {
            if(!PAYLOAD_KEYS.contains(entry.getKey()) || !(entry.getValue() instanceof Boolean || entry.getValue() instanceof String value && value.length()<=120 || entry.getKey().equals("rating") && entry.getValue() instanceof Integer rating && rating>=1 && rating<=4)) throw new IllegalArgumentException("Unexpected telemetry payload field");
        }
    }
}
