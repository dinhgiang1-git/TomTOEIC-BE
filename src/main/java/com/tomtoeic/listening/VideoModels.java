package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class VideoModels {
    private VideoModels() {}
    public record Row(String id,String metadata,String contentVersion) {}
    public record Cue(String id,int position,int startMs,int endMs,String textEn,String textVi,String wordsJson) {}
    public record Content(Row row,ObjectNode metadata,List<Cue> cues) {}
    public record Input(@NotBlank @Pattern(regexp="[0-9a-f]{64}") String contentVersion,
        @NotNull @Min(0) Long expectedRevision,
        @NotBlank @Pattern(regexp="[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}") String requestId,
        @NotNull @Min(0) @Max(86400000) Integer positionMs,
        @Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String cueId,
        @NotBlank @Pattern(regexp="listen|dictation|shadow") String mode,@NotNull Boolean completed) {}
    public record Stored(String contentVersion,long revision,int positionMs,String cueId,String mode,boolean completed,
                         String requestId,String requestHash,OffsetDateTime updatedAt) {}
    public record Progress(String videoId,String contentVersion,long revision,int positionMs,String cueId,String mode,
                           boolean completed,boolean contentChanged,OffsetDateTime updatedAt) {}
}
