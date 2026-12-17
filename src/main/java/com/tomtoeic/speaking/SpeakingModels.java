package com.tomtoeic.speaking;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class SpeakingModels {
    private SpeakingModels() {}

    public enum TaskType {
        READ_ALOUD,
        DESCRIBE_PICTURE,
        RESPOND_QUESTIONS,
        EXPRESS_OPINION;

        public static TaskType parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Loại bài nói không hợp lệ.");
            }
            try {
                return TaskType.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Loại bài nói chỉ hỗ trợ: READ_ALOUD, DESCRIBE_PICTURE, RESPOND_QUESTIONS, EXPRESS_OPINION."
                );
            }
        }
    }

    public record PromptSummary(
        String id,
        String slug,
        String taskType,
        String title,
        String titleVi,
        String promptText,
        String promptTextVi,
        int prepSeconds,
        int speakSeconds,
        String difficulty,
        String imageUrl,
        List<String> keyVocabulary,
        String tipVi
    ) {}

    public record PromptDetail(
        String id,
        String slug,
        String taskType,
        String title,
        String titleVi,
        String promptText,
        String promptTextVi,
        String sampleAnswer,
        List<String> keyVocabulary,
        int prepSeconds,
        int speakSeconds,
        String tipVi,
        String imageUrl,
        String difficulty,
        boolean aiAvailable
    ) {}

    public record PromptListResponse(
        boolean aiAvailable,
        List<PromptSummary> items
    ) {}

    public record SubmitAttemptRequest(
        String transcript,
        Integer durationSeconds, Boolean useAi, String requestId
    ) {
        public SubmitAttemptRequest(String transcript,Integer durationSeconds) {this(transcript,durationSeconds,null,null);}
    }

    public record GradingResult(
        int pronunciationScore,
        int grammarScore,
        int vocabularyScore,
        int coherenceScore,
        int overallScore,
        String feedbackVi,
        List<String> strengthsVi,
        List<String> improvementsVi,
        String improvedSample,
        String gradingMode
    ) {}

    public record AttemptResponse(
        String id,
        String promptId,
        String promptSlug,
        String promptTitle,
        String promptTitleVi,
        String taskType,
        String transcript,
        int durationSeconds,
        int wordsPerMinute,
        int pronunciationScore,
        int grammarScore,
        int vocabularyScore,
        int coherenceScore,
        int overallScore,
        String cefrLevel,
        String feedbackVi,
        List<String> strengthsVi,
        List<String> improvementsVi,
        String improvedSample,
        String gradingMode,
        String createdAt
    ) {}

    public record AttemptSummaryStats(
        int totalAttempts,
        int averageOverallScore,
        int bestOverallScore
    ) {}

    public record AttemptHistoryResponse(
        List<AttemptResponse> items,
        AttemptSummaryStats summary
    ) {}

    public record PromptRecord(
        String id,
        String slug,
        TaskType taskType,
        String title,
        String titleVi,
        String promptText,
        String promptTextVi,
        String sampleAnswer,
        List<String> keyVocabulary,
        int prepSeconds,
        int speakSeconds,
        String tipVi,
        String imageUrl,
        String difficulty
    ) {}

    public static String cefrForOverallScore(int overallScore) {
        if (overallScore >= 180) return "C1";
        if (overallScore >= 160) return "B2";
        if (overallScore >= 120) return "B1";
        if (overallScore >= 90) return "A2";
        return "A1";
    }
}
