package com.tomtoeic.workplace;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

public final class WorkplaceModels {
    private WorkplaceModels() {}

    public static final int MAX_USER_TURNS = 4;

    public enum Industry {
        IT,
        FINANCE,
        MARKETING,
        LOGISTICS,
        INTERVIEW,
        MEETING;

        public static Industry parse(String raw) {
            if (raw == null || raw.isBlank()) {
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Ngành nghề không hợp lệ.");
            }
            try {
                return Industry.valueOf(raw.trim().toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException ex) {
                throw new ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Ngành nghề chỉ hỗ trợ: IT, FINANCE, MARKETING, LOGISTICS, INTERVIEW, MEETING."
                );
            }
        }
    }

    public record ExamExplanationResponse(
        String id,
        String attemptId,
        String questionId,
        int questionNumber,
        int part,
        String skillTag,
        String selectedKey,
        String correctKey,
        boolean isCorrect,
        String trapAnalysisVi,
        String correctReasonVi,
        String grammarTipVi,
        String memoryHookVi,
        String mode,
        boolean cached,
        String createdAt
    ) {}

    public record ExamQuestionContext(
        String attemptId,
        String questionId,
        int questionNumber,
        int part,
        String skillTag,
        String prompt,
        String passage,
        String transcript,
        Map<String, String> options,
        String selectedKey,
        String correctKey,
        boolean isCorrect,
        String baseExplanationVi
    ) {}

    public record TutorExplanationDraft(
        String trapAnalysisVi,
        String correctReasonVi,
        String grammarTipVi,
        String memoryHookVi,
        String mode
    ) {}

    public record ScenarioView(
        String id,
        String slug,
        String industry,
        String difficulty,
        String title,
        String titleVi,
        String roleUser,
        String rolePartner,
        String situationVi,
        String openingMessageEn,
        List<String> keyPhrases,
        String goalVi
    ) {}

    public record ScenarioListResponse(
        boolean aiAvailable,
        List<ScenarioView> items
    ) {}

    public record StartSessionRequest(String scenarioSlug) {}

    public record RespondRequest(String message, Boolean finish, String requestId) {
        public RespondRequest(String message,Boolean finish){this(message,finish,null);}
    }

    public record TurnView(
        String id,
        int turnIndex,
        String speaker,
        String messageEn,
        Integer clarityScore,
        Integer toneScore,
        Integer vocabScore,
        Integer overallScore,
        String feedbackVi,
        String betterVersionEn,
        String gradingMode,
        String createdAt
    ) {}

    public record SessionSummaryView(
        String id,
        String scenarioId,
        String scenarioSlug,
        String scenarioTitle,
        String scenarioTitleVi,
        String industry,
        String difficulty,
        String roleUser,
        String rolePartner,
        String status,
        int turnCount,
        int maxTurns,
        int avgScore,
        String createdAt,
        String updatedAt
    ) {}

    public record SessionDetailResponse(
        String id,
        ScenarioView scenario,
        String status,
        int turnCount,
        int maxTurns,
        int avgScore,
        List<TurnView> turns,
        String createdAt,
        String updatedAt
    ) {}

    public record RespondResponse(
        SessionDetailResponse session,
        TurnView userTurn,
        TurnView partnerTurn
    ) {}

    public record SessionHistoryResponse(List<SessionSummaryView> items) {}

    public record RoleplayEvaluation(
        int clarityScore,
        int toneScore,
        int vocabScore,
        int overallScore,
        String feedbackVi,
        String betterVersionEn,
        String partnerReplyEn,
        String gradingMode
    ) {}
}
