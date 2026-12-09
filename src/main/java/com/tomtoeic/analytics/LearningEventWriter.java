package com.tomtoeic.analytics;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.common.DatabaseDialect;
import java.time.*;
import java.math.BigDecimal;
import java.util.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.*;
import static com.tomtoeic.analytics.LearningEventModels.*;

/** Separate proxied savepoint: roll back a failed event without aborting its learning transaction. */
@Service
public class LearningEventWriter {
    private final JdbcClient db;private final DatabaseDialect dialect;private final ObjectMapper json;private final Clock clock;
    private static final Set<String> PAYLOAD_KEYS=Set.of("mode","source","verdict","unitId","lessonId","videoId","known","flagged","rating");
    public LearningEventWriter(JdbcClient db,DatabaseDialect dialect,ObjectMapper json,@Qualifier("learningClock") Clock clock) {this.db=db;this.dialect=dialect;this.json=json;this.clock=clock;}
    @Transactional(propagation=Propagation.NESTED,timeout=2) public void write(EventInput input) {
        validate(input);String payload;
        try {payload=json.writeValueAsString(input.payload()==null?Map.of():input.payload());}catch(Exception error) {throw new IllegalArgumentException("Invalid event payload");}
        String cast=dialect.postgres()?"CAST(:payload AS jsonb)":":payload";
        db.sql("""
            INSERT INTO analytics.learning_events(id,user_id,event_type,domain,content_id,skill_tag,is_correct,score_value,duration_ms,payload,occurred_at)
            SELECT :id,id,:type,:domain,:content,:skill,:correct,:score,:duration,
            """+cast+",:time FROM auth.users WHERE id=:user AND deactivated_at IS NULL")
            .param("id",UlidCreator.getMonotonicUlid().toString()).param("user",input.userId()).param("type",input.eventType().name()).param("domain",input.domain().name())
            .param("content",input.contentId()).param("skill",input.skillTag(),java.sql.Types.VARCHAR).param("correct",input.isCorrect(),java.sql.Types.BOOLEAN)
            .param("score",input.scoreValue(),java.sql.Types.NUMERIC).param("duration",input.durationMs(),java.sql.Types.INTEGER).param("payload",payload).param("time",clock.instant().atOffset(ZoneOffset.UTC)).update();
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
