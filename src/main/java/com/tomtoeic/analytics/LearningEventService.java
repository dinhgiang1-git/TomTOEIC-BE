package com.tomtoeic.analytics;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import static com.tomtoeic.analytics.LearningEventModels.*;

@Service
public class LearningEventService {
    private final LearningEventWriter writer;private final boolean strict;private final AtomicLong failures=new AtomicLong();
    public LearningEventService(LearningEventWriter writer,@Value("${app.analytics.strict:false}") boolean strict) {this.writer=writer;this.strict=strict;}
    public void record(EventInput input) {
        if(input==null || input.userId()==null) return;
        // NESTED uses a savepoint on an existing JDBC transaction; otherwise starts a short new transaction.
        // One connection per learner, no afterCommit REQUIRES_NEW pool starvation. Outer rollback also removes the event.
        writeSafely(input);
    }

    public void recordBatch(List<EventInput> inputs) {
        if(inputs==null || inputs.isEmpty()) return;
        List<EventInput> valid=inputs.stream().filter(i -> i!=null && i.userId()!=null).toList();
        if(valid.isEmpty()) return;
        try {writer.writeBatch(valid);}catch(RuntimeException error) {
            failures.incrementAndGet();
            LoggerFactory.getLogger(getClass()).warn("Learning telemetry batch dropped: count={}, reason={}",valid.size(),error.getClass().getSimpleName());
            if(strict) throw error;
        }
    }

    private void writeSafely(EventInput input) {
        try {writer.write(input);}catch(RuntimeException error) {
            failures.incrementAndGet();
            // No answers, user IDs, SQL text, credentials or provider messages in the failure log.
            LoggerFactory.getLogger(getClass()).warn("Learning telemetry dropped: type={}, reason={}",input.eventType(),error.getClass().getSimpleName());
            if(strict) throw error;
        }
    }
    public long failureCount() {return failures.get();}
}
