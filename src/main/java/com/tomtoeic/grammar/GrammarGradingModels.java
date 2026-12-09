package com.tomtoeic.grammar;

import jakarta.validation.constraints.*;

public final class GrammarGradingModels {
    private GrammarGradingModels() {}
    public record Input(@NotBlank @Size(max=2000) String answer,@NotBlank @Pattern(regexp="vi|en") String language,@Min(0) @Max(3600000) Integer durationMs) {}
    public record Result(String verdict,String feedback,String referenceTranslation,String source) {}
    public record Exercise(String direction,String sentenceEn,String sentenceVi,String structure) {}
    public record Decision(String verdict,String feedback) {}
}
