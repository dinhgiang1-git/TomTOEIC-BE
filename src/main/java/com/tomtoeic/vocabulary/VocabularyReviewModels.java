package com.tomtoeic.vocabulary;

import jakarta.validation.constraints.*;
import java.time.*;
import java.util.List;

public final class VocabularyReviewModels {
    private VocabularyReviewModels() {}
    public record Input(@NotNull @Min(1) @Max(4) Integer rating,@Min(0) @Max(3600000) Integer durationMs,
        @NotBlank @Pattern(regexp="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}") String requestId,@NotNull @Min(0) Long expectedRevision) {}
    public record CardSnapshot(String id,String wordId,long revision,String state,double stability,double difficulty,int elapsedDays,int scheduledDays,
                               int reps,int lapses,OffsetDateTime dueAt,OffsetDateTime lastReviewedAt) {}
    public record Interval(int rating,String label,long intervalSeconds,int scheduledDays,String nextState,Instant dueAt) {}
    public record ReviewCard(String id,String wordId,long revision,String state,double stability,double difficulty,int elapsedDays,int scheduledDays,int reps,int lapses,
        OffsetDateTime dueAt,OffsetDateTime lastReviewedAt,VocabularyModels.Word word,List<Interval> nextIntervals) {}
    public record Due(Instant asOf,String timezone,long dueCount,long newCount,long reviewedToday,long reviewCountToday,OffsetDateTime nextDueAt,List<ReviewCard> items) {}
    public record Result(CardSnapshot card,List<Interval> nextIntervals,int pointsAwarded) {}
    public record Enqueued(String wordId,boolean enqueued) {}
    public record Retry(String requestHash,String responsePayload) {}
}
