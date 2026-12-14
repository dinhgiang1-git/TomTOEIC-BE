package com.tomtoeic.listening;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class ListeningModels {
    private ListeningModels() {}
    public record Page<T>(List<T> items,int page,int size,long total) {}
    public record Channel(String id,String code,String title,long lessonCount) {}
    public record Audio(String id,String url,String gender,String locale) {}
    public record Media(String kind) {}
    public record Capabilities(boolean timedTranscript,boolean dictation,boolean shadowing,boolean recordingUpload) {}
    public record Lesson(String id,String slug,String title,String channel,String level,String bookSlug,int segmentCount,
                         Media media,Capabilities capabilities,String contentVersion) {}
    public record Segment(String id,int position,List<Audio> audio) {}
    public record Detail(String id,String slug,String title,String channel,String level,String bookSlug,int segmentCount,
                         Media media,Capabilities capabilities,String contentVersion,List<Segment> segments) {}
    public record LessonRow(String id,String slug,String title,String channel,String level,String bookSlug) {}
    public record SegmentRow(String id,int position,String textEn,String textVi) {}
    public record AudioRow(String wordId,String id,String url,String gender,String locale) {}
    public record Content(LessonRow lesson,String version,List<SegmentRow> rows,List<Segment> segments) {}
    public record CheckInput(@NotBlank @Pattern(regexp="[0-9a-f]{64}") String contentVersion,@NotNull @Size(max=2000) String answer,@Min(0) @Max(3600000) Integer durationMs) {}
    public record RevealInput(@NotBlank @Pattern(regexp="[0-9a-f]{64}") String contentVersion) {}
    public record Token(String operation,String expected,String actual) {}
    public record Check(String contentVersion,boolean correct,String referenceText,String translation,List<Token> tokens,List<ListeningWords.Word> words) {}
    public record Reveal(String contentVersion,String referenceText,String translation,List<ListeningWords.Word> words) {}
    public record ProgressInput(@NotBlank @Pattern(regexp="[0-9a-f]{64}") String contentVersion,
        @Min(0) long expectedRevision,@NotBlank @Pattern(regexp="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}") String requestId,
        @NotBlank @Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String segmentId,
        @NotBlank @Pattern(regexp="listen|dictation|shadow") String mode,@NotNull Boolean completed) {}
    public record Progress(String lessonId,String contentVersion,long revision,String segmentId,String mode,
                           boolean completed,boolean contentChanged,OffsetDateTime updatedAt) {}
    public record StoredProgress(String contentVersion,long revision,String segmentId,String mode,boolean completed,
                                 String requestId,String requestHash,OffsetDateTime updatedAt) {}
}
