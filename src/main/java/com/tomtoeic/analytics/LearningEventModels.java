package com.tomtoeic.analytics;

import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class LearningEventModels {
    private LearningEventModels() {}
    public enum Domain {VOCABULARY,GRAMMAR,LISTENING,DIAGNOSTIC,EXAM,SPEAKING,WRITING}
    public enum Type {VOCAB_REVIEW,GRAMMAR_GRADE,LISTENING_CHECK,DIAGNOSTIC_ANSWER,EXAM_ANSWER,EXAM_COMPLETE,SPEAKING_ATTEMPT,WRITING_SUBMIT}
    public record EventInput(String userId,Type eventType,Domain domain,String contentId,String skillTag,
                             Boolean isCorrect,BigDecimal scoreValue,Integer durationMs,Map<String,Object> payload) {
        public static EventInput graded(String user,Type type,Domain domain,String content,String skill,boolean correct,Integer duration,Map<String,Object> payload) {
            return new EventInput(user,type,domain,content,skill,correct,BigDecimal.valueOf(correct?100:0),duration,payload);
        }
    }
    public record DomainStats(String domain,long eventCount,long gradedCount,long correctCount,Double accuracyPercent,long trackedDurationMs,long timedEventCount) {}
    public record WeakSkill(String domain,String skillTag,long gradedCount,long correctCount,Double accuracyPercent) {}
    public record Summary(int days,String timezone,LocalDate fromDate,LocalDate toDate,Instant asOf,
                          long eventCount,long gradedCount,long correctCount,Double accuracyPercent,
                          long trackedDurationMs,long timedEventCount,double studyMinutes,double durationCoveragePercent,
                          List<DomainStats> domains,int minimumSkillAttempts,List<WeakSkill> weakSkills) {}
}
