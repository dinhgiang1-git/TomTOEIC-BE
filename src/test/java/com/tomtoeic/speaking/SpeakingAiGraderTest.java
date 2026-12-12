package com.tomtoeic.speaking;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import static com.tomtoeic.speaking.SpeakingModels.*;
import static org.assertj.core.api.Assertions.*;

class SpeakingAiGraderTest {
    private final ObjectMapper json = new ObjectMapper();

    private SpeakingAiGrader disabledGrader() {
        return new SpeakingAiGrader(json, false, "openai", "", "", "", URI.create("https://api.openai.com/v1/responses"), null, Duration.ofSeconds(5));
    }

    private PromptRecord readAloudPrompt() {
        return new PromptRecord(
            "01JSPC00000000000000000001",
            "read-aloud-flight-boarding",
            TaskType.READ_ALOUD,
            "Airport Gate Boarding Announcement",
            "Thông báo lên máy bay",
            "Good afternoon, passengers on Flight 408 to Singapore. We are now ready to begin boarding at Gate 14. Please have your boarding pass and passport ready for inspection. Families with young children and priority members may board first. Once inside the cabin, please place large bags in the overhead bins and keep the aisles clear.",
            "Đọc to đoạn thông báo",
            "Good afternoon, passengers on Flight 408 to Singapore. We are now ready to begin boarding at Gate 14.",
            List.of("passengers", "boarding", "inspection", "priority", "cabin", "overhead", "aisles"),
            45,
            45,
            "Bật rõ âm cuối -s/-ed.",
            null,
            "BEGINNER"
        );
    }

    private PromptRecord opinionPrompt() {
        return new PromptRecord(
            "01JSPC00000000000000000007",
            "express-opinion-remote-work",
            TaskType.EXPRESS_OPINION,
            "Remote Work vs. Traditional Office",
            "Làm việc từ xa hay văn phòng",
            "Some people prefer working remotely from home, while others prefer working together in a traditional office. Which arrangement do you think is better?",
            "Nêu quan điểm về làm việc từ xa",
            "In my opinion, a flexible remote work arrangement is better for most professionals today.",
            List.of("arrangement", "eliminates", "productivity", "refreshed", "deadlines", "brainstorming", "work-life balance"),
            45,
            60,
            "Dùng khung PREP.",
            null,
            "ADVANCED"
        );
    }

    private PromptRecord picturePrompt() {
        return new PromptRecord(
            "01JSPC00000000000000000003",
            "describe-picture-team-meeting",
            TaskType.DESCRIBE_PICTURE,
            "Office Team Strategy Meeting",
            "Cuộc họp nhóm văn phòng",
            "Describe the picture in as much detail as you can.",
            "Mô tả ảnh cuộc họp nhóm",
            "This photograph shows a small business team having a productive meeting.",
            List.of("foreground", "colleagues", "conference", "pointing", "attentively", "background", "collaborative", "atmosphere"),
            45,
            30,
            "Dùng thì hiện tại tiếp diễn.",
            "https://images.unsplash.com/photo-1552664730-d307ca884978?auto=format&fit=crop&w=1200&q=80",
            "INTERMEDIATE"
        );
    }

    @Test
    void readAloudAccurateDeliveryScoresHighAndIsDeterministic() {
        var grader = disabledGrader();
        var prompt = readAloudPrompt();
        var first = grader.grade(prompt, prompt.promptText(), 28, 124, true);
        var second = grader.grade(prompt, prompt.promptText(), 28, 124, true);

        assertThat(first).isEqualTo(second);
        assertThat(first.gradingMode()).isEqualTo("heuristic");
        assertThat(first.pronunciationScore()).isGreaterThanOrEqualTo(90);
        assertThat(first.overallScore()).isBetween(170, 200);
        assertThat(first.feedbackVi()).contains("TOEIC Speaking");
        assertThat(first.strengthsVi()).isNotEmpty();
        assertThat(first.improvementsVi()).isNotEmpty();
        assertThat(first.improvedSample()).isEqualTo(prompt.sampleAnswer());
    }

    @Test
    void readAloudDetectsDroppedVietnameseL1FinalConsonants() {
        var grader = disabledGrader();
        var prompt = readAloudPrompt();
        String dropped = "Good afternoon, passenger on Flight 408 to Singapore. We are now ready to begin boarding at Gate 14. Please have your boarding pass and passport ready for inspection. Families with young children and priority member may board first. Once inside the cabin, please place large bag in the overhead bin and keep the aisle clear.";

        var exactResult = grader.gradeHeuristic(prompt, prompt.promptText(), 28, 124);
        var droppedResult = grader.gradeHeuristic(prompt, dropped, 28, 124);

        assertThat(droppedResult.pronunciationScore()).isLessThan(exactResult.pronunciationScore());
        assertThat(droppedResult.improvementsVi())
            .anySatisfy(tip -> assertThat(tip).contains("âm cuối -s/-ed").contains("passengers"));
    }

    @Test
    void expressOpinionRewardsStructureAndVocabWhilePenalizingMinimalTranscript() {
        var grader = disabledGrader();
        var prompt = opinionPrompt();
        String strongAnswer = "In my opinion, a remote work arrangement is better for most professionals. First, working from home eliminates daily commuting, which helps employees stay refreshed and improves productivity. For example, when I save one hour every morning, I finish my deadlines more accurately. Second, teams can still do effective brainstorming through video calls while enjoying better work-life balance. Overall, remote work creates strong results for both workers and companies.";
        String weakAnswer = "Yes I like home work.";

        var strong = grader.gradeHeuristic(prompt, strongAnswer, 42, 122);
        var weak = grader.gradeHeuristic(prompt, weakAnswer, 8, 38);

        assertThat(strong.overallScore()).isGreaterThanOrEqualTo(155);
        assertThat(strong.vocabularyScore()).isGreaterThan(weak.vocabularyScore());
        assertThat(strong.coherenceScore()).isGreaterThan(weak.coherenceScore());
        assertThat(weak.overallScore()).isLessThanOrEqualTo(85);
        assertThat(weak.improvementsVi()).anySatisfy(tip -> assertThat(tip).contains("Tốc độ nói hơi chậm"));
    }

    @Test
    void describePictureFlagsMissingLocationConnectorsAndFastPaceWithFillers() {
        var grader = disabledGrader();
        var prompt = picturePrompt();
        String rushed = "um uh people people sit at a table looking at computer um talking talking about work in a room";

        var result = grader.gradeHeuristic(prompt, rushed, 6, 190);

        assertThat(result.overallScore()).isLessThan(120);
        assertThat(result.improvementsVi())
            .anySatisfy(tip -> assertThat(tip).contains("hơi nhanh"))
            .anySatisfy(tip -> assertThat(tip).contains("In the foreground"));
    }

    @Test
    void aiAvailabilityChecksProviderAndModelConfiguration() {
        var openAiReady = new SpeakingAiGrader(json, true, "openai", "sk-test", "", "gpt-4o-mini", URI.create("https://api.openai.com/v1/responses"), null, Duration.ofSeconds(5));
        var openAiMissingKey = new SpeakingAiGrader(json, true, "openai", "", "", "gpt-4o-mini", URI.create("https://api.openai.com/v1/responses"), null, Duration.ofSeconds(5));
        var geminiReady = new SpeakingAiGrader(json, true, "gemini", "", "g-key", "gemini-2.5-flash-lite", null, URI.create("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-lite:generateContent"), Duration.ofSeconds(5));
        var geminiBadModel = new SpeakingAiGrader(json, true, "gemini", "", "g-key", "bad/model", null, null, Duration.ofSeconds(5));

        assertThat(disabledGrader().aiAvailable()).isFalse();
        assertThat(openAiReady.aiAvailable()).isTrue();
        assertThat(openAiMissingKey.aiAvailable()).isFalse();
        assertThat(geminiReady.aiAvailable()).isTrue();
        assertThat(geminiBadModel.aiAvailable()).isFalse();
    }

    @Test
    void aiParsersAcceptValidSchemaAndRejectUnsafeOrOutOfBoundsPayloads() throws Exception {
        var grader = disabledGrader();
        String validInner = """
            {"pronunciationScore":84,"grammarScore":80,"vocabularyScore":78,"coherenceScore":86,"overallScore":165,
             "feedbackVi":"Bài nói rõ ý và tốc độ ổn định.",
             "strengthsVi":["Ngữ điệu tự nhiên","Dùng đúng từ khóa"],
             "improvementsVi":["Bật rõ âm cuối -s"],
             "improvedSample":"In my opinion, remote work boosts productivity."}
            """;

        var openAiEnvelope = json.readTree("""
            {"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":%s}]}]}
            """.formatted(json.writeValueAsString(validInner)));
        var parsedOpenAi = grader.parseOpenAiResponse(openAiEnvelope);
        assertThat(parsedOpenAi).isPresent();
        assertThat(parsedOpenAi.get().gradingMode()).isEqualTo("ai");
        assertThat(parsedOpenAi.get().overallScore()).isEqualTo(165);

        var geminiEnvelope = json.readTree("""
            {"candidates":[{"finishReason":"STOP","content":{"parts":[{"text":%s}]}}]}
            """.formatted(json.writeValueAsString(validInner)));
        var parsedGemini = grader.parseGeminiResponse(geminiEnvelope);
        assertThat(parsedGemini).isPresent();
        assertThat(parsedGemini.get().gradingMode()).isEqualTo("ai");

        String unsafeHtml = """
            {"pronunciationScore":84,"grammarScore":80,"vocabularyScore":78,"coherenceScore":86,"overallScore":165,
             "feedbackVi":"<script>alert(1)</script>",
             "strengthsVi":["Ok"],"improvementsVi":["Fix"],"improvedSample":"Sample."}
            """;
        assertThat(grader.parseGradingJson(unsafeHtml)).isEmpty();

        String outOfBounds = """
            {"pronunciationScore":120,"grammarScore":80,"vocabularyScore":78,"coherenceScore":86,"overallScore":250,
             "feedbackVi":"Good","strengthsVi":["Ok"],"improvementsVi":["Fix"],"improvedSample":"Sample."}
            """;
        assertThat(grader.parseGradingJson(outOfBounds)).isEmpty();
    }

    @Test
    void cefrBandsMapOfficialToeicSpeakingScale() {
        assertThat(cefrForOverallScore(190)).isEqualTo("C1");
        assertThat(cefrForOverallScore(165)).isEqualTo("B2");
        assertThat(cefrForOverallScore(130)).isEqualTo("B1");
        assertThat(cefrForOverallScore(95)).isEqualTo("A2");
        assertThat(cefrForOverallScore(60)).isEqualTo("A1");
    }
}
