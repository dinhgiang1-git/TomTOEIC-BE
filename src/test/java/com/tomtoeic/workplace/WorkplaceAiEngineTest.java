package com.tomtoeic.workplace;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.Test;
import static com.tomtoeic.workplace.WorkplaceModels.*;
import static org.assertj.core.api.Assertions.*;

class WorkplaceAiEngineTest {
    private final ObjectMapper json = new ObjectMapper();

    private WorkplaceAiEngine disabledEngine() {
        return new WorkplaceAiEngine(
            json, false, "openai", "", "", "",
            URI.create("https://api.openai.com/v1/responses"), null, Duration.ofSeconds(5)
        );
    }

    private ScenarioView itScenario() {
        return new ScenarioView(
            "01JWRK00000000000000000001",
            "it-production-outage-update",
            "IT",
            "B2",
            "Production Latency Spike & Rollback Briefing",
            "Báo cáo sự cố chậm hệ thống",
            "Senior Backend Engineer",
            "VP of Engineering",
            "Độ trễ API tăng 4 lần.",
            "Hi, how many customers are affected right now, and should we roll back?",
            List.of("root cause", "rollback", "mitigation", "estimated recovery", "impacted users", "post-mortem"),
            "Báo cáo rõ ảnh hưởng và phương án rollback."
        );
    }

    @Test
    void examTutorHeuristicDetectsWordFormTrapUnansweredAndCorrectCases() {
        var engine = disabledEngine();
        Map<String, String> options = new LinkedHashMap<>();
        options.put("A", "efficient");
        options.put("B", "efficiently");
        options.put("C", "efficiency");
        options.put("D", "efficiencies");

        var wrongCtx = new ExamQuestionContext(
            "att1", "q1", 101, 5, "word_form",
            "The team designed an ____ workflow for onboarding.",
            null, null, options, "B", "A", false,
            "Cần tính từ đứng trước danh từ workflow."
        );
        var wrongDraft = engine.explainExamHeuristic(wrongCtx);
        assertThat(wrongDraft.mode()).isEqualTo("heuristic");
        assertThat(wrongDraft.trapAnalysisVi()).contains("Word Form").contains("efficiently");
        assertThat(wrongDraft.correctReasonVi()).contains("A").contains("Cần tính từ");
        assertThat(wrongDraft.grammarTipVi()).contains("Word Form");
        assertThat(wrongDraft.memoryHookVi()).contains("A");

        var skippedCtx = new ExamQuestionContext(
            "att1", "q2", 12, 2, "wh_question",
            "Where is the conference room?",
            null, "Where is the conference room?", options, null, "A", false,
            "Câu hỏi Where cần địa điểm."
        );
        var skippedDraft = engine.explainExamHeuristic(skippedCtx);
        assertThat(skippedDraft.trapAnalysisVi()).contains("bỏ trống");
        assertThat(skippedDraft.grammarTipVi()).contains("Part 2");

        var rightCtx = new ExamQuestionContext(
            "att1", "q3", 155, 7, "paraphrase",
            "What is indicated about the shipment?",
            "The parcel will arrive Friday.", null, options, "A", "A", true,
            "Paraphrase từ arrive Friday."
        );
        var rightDraft = engine.explainExamHeuristic(rightCtx);
        assertThat(rightDraft.trapAnalysisVi()).contains("chọn đúng đáp án A");
        assertThat(rightDraft.grammarTipVi()).contains("Part 7");
    }

    @Test
    void roleplayHeuristicRewardsExecutiveReplyAndPenalizesInformalReply() {
        var engine = disabledEngine();
        var scenario = itScenario();

        String executiveReply = "Thank you for flagging this quickly. Currently about 15% of impacted users see elevated latency, so I recommend an immediate rollback within 10 minutes as mitigation while we isolate the root cause and prepare a full post-mortem.";
        String informalReply = "nope dunno lol maybe later";

        var strong = engine.evaluateAndReplyHeuristic(scenario, executiveReply, 1, false);
        var weak = engine.evaluateAndReplyHeuristic(scenario, informalReply, 1, false);

        assertThat(strong.gradingMode()).isEqualTo("heuristic");
        assertThat(strong.overallScore()).isGreaterThanOrEqualTo(80);
        assertThat(strong.clarityScore()).isGreaterThan(weak.clarityScore());
        assertThat(strong.toneScore()).isGreaterThan(weak.toneScore());
        assertThat(strong.vocabScore()).isGreaterThan(weak.vocabScore());
        assertThat(weak.overallScore()).isLessThanOrEqualTo(55);
        assertThat(weak.feedbackVi()).contains("suồng sã");
        assertThat(strong.betterVersionEn()).isNotBlank();
        assertThat(strong.partnerReplyEn()).isNotBlank();

        var finalEval = engine.evaluateAndReplyHeuristic(scenario, executiveReply, 4, true);
        assertThat(finalEval.partnerReplyEn()).contains("post-mortem");
    }

    @Test
    void aiParsersValidateSchemaAndRejectUnsafePayloads() throws Exception {
        var engine = disabledEngine();
        String validTutor = """
            {"trapAnalysisVi":"Bẫy từ loại.","correctReasonVi":"Cần tính từ.","grammarTipVi":"Adj + Noun.","memoryHookVi":"Nhìn sau chỗ trống."}
            """;
        var parsedTutor = engine.parseTutorJson(validTutor);
        assertThat(parsedTutor).isPresent();
        assertThat(parsedTutor.get().mode()).isEqualTo("ai");

        String unsafeTutor = """
            {"trapAnalysisVi":"<script>x</script>","correctReasonVi":"Ok","grammarTipVi":"Ok","memoryHookVi":"Ok"}
            """;
        assertThat(engine.parseTutorJson(unsafeTutor)).isEmpty();

        String validRoleplay = """
            {"clarityScore":88,"toneScore":90,"vocabScore":84,"overallScore":87,
             "feedbackVi":"Rất rõ ràng và chuyên nghiệp.",
             "betterVersionEn":"I recommend an immediate rollback.",
             "partnerReplyEn":"Sounds good, please proceed."}
            """;
        var parsedRoleplay = engine.parseRoleplayJson(validRoleplay);
        assertThat(parsedRoleplay).isPresent();
        assertThat(parsedRoleplay.get().gradingMode()).isEqualTo("ai");
        assertThat(parsedRoleplay.get().overallScore()).isEqualTo(87);

        String outOfBoundsRoleplay = """
            {"clarityScore":150,"toneScore":90,"vocabScore":84,"overallScore":87,
             "feedbackVi":"Ok","betterVersionEn":"Ok","partnerReplyEn":"Ok"}
            """;
        assertThat(engine.parseRoleplayJson(outOfBoundsRoleplay)).isEmpty();
    }
}
