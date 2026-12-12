package com.tomtoeic.writing;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class WritingAiGraderTest {
    private final ObjectMapper json = new ObjectMapper();

    private WritingAiGrader.PromptContext emailPrompt() {
        return new WritingAiGrader.PromptContext(
            "email-reschedule-client-meeting",
            "EMAIL_REPLY",
            "Respond to an Email: Rescheduling a Client Review",
            "Respond to Hannah Brooks. Explain one reason to reschedule Thursday's meeting, propose two Friday time slots, and confirm delivery metrics and a video link.",
            80,
            180,
            "Dear Hannah,\n\nThank you for your email. Could we reschedule to Friday at 10:00 AM or 3:00 PM?\n\nBest regards,\nMinh"
        );
    }

    private WritingAiGrader.PromptContext photoPrompt() {
        return new WritingAiGrader.PromptContext(
            "photo-office-team-discussion",
            "PHOTO_SENTENCE",
            "Describe a Picture: Office Team Review",
            "Write ONE or TWO accurate sentences describing the photograph. You MUST use both target words/phrases: colleagues / review.",
            12,
            45,
            "Several colleagues are gathered around a wooden table to review the project plan together."
        );
    }

    private WritingAiGrader.PromptContext opinionPrompt() {
        return new WritingAiGrader.PromptContext(
            "opinion-remote-vs-office-work",
            "OPINION",
            "Opinion Essay: Hybrid Remote Work vs. Full-Time Office",
            "Which arrangement is more effective: hybrid remote work or full-time office? Give specific reasons and examples.",
            120,
            300,
            "In my opinion, a hybrid schedule combines deep focus with regular team collaboration."
        );
    }

    private WritingAiGrader heuristicOnly() {
        return new WritingAiGrader(json, false, "openai", "", "", "", null, null, Duration.ofSeconds(2));
    }

    @Test
    void heuristicGradesStrongEmailInRangeAbovePassingThresholdDeterministically() {
        WritingAiGrader grader = heuristicOnly();
        String response = """
            Dear Hannah,

            Thank you for reaching out about our quarterly review meeting. Unfortunately, I need to reschedule Thursday afternoon because our operations team is conducting a mandatory warehouse audit at that time.

            However, I would be happy to meet on Friday at either 10:00 AM or 3:00 PM. Please let me know which option fits your schedule and your regional manager's availability best.

            In addition, I can confirm that the updated delivery metrics report and a video conference link will be shared at least two hours before we meet so everyone can prepare effectively.

            Best regards,
            Minh Nguyen
            """;

        var first = grader.grade(emailPrompt(), response, "vi", true);
        var second = grader.grade(emailPrompt(), response, "vi", true);

        assertThat(first).isEqualTo(second);
        assertThat(first.gradingMode()).isEqualTo("heuristic");
        assertThat(first.wordCountStatus()).isEqualTo("IN_RANGE");
        assertThat(first.wordCount()).isBetween(80, 180);
        assertThat(first.overallScore()).isGreaterThanOrEqualTo(140).isLessThanOrEqualTo(200);
        assertThat(first.cefrLevel()).isIn("B1", "B2", "C1");
        assertThat(first.taskScore()).isBetween(65, 100);
        assertThat(first.grammarScore()).isBetween(65, 100);
        assertThat(first.vocabularyScore()).isBetween(50, 100);
        assertThat(first.organizationScore()).isBetween(65, 100);
        assertThat(first.feedbackVi()).isNotBlank();
        assertThat(first.strengthsVi()).isNotEmpty();
        assertThat(first.improvementsVi()).isNotEmpty();
        assertThat(first.improvedSample()).contains("Dear Hannah");
    }

    @Test
    void heuristicPenalizesVeryShortAnswerAndDetectsUnderWordCount() {
        WritingAiGrader grader = heuristicOnly();
        var result = grader.grade(emailPrompt(), "Ok Friday works.", "vi", false);

        assertThat(result.wordCountStatus()).isEqualTo("UNDER");
        assertThat(result.wordCount()).isEqualTo(3);
        assertThat(result.overallScore()).isLessThan(100);
        assertThat(result.improvementsVi()).anyMatch(tip -> tip.contains("ngắn"));
    }

    @Test
    void heuristicDetectsVietnameseL1PitfallsAndOverWordCount() {
        WritingAiGrader grader = heuristicOnly();
        String text = """
            Although remote work is flexible, but i am agree that we must discuss about office rules because traffic is bad so employees are tired.
            """ + " Many professionals prefer balanced schedules for better team productivity and focus every week. ".repeat(35);

        var result = grader.grade(opinionPrompt(), text, "vi", false);

        assertThat(result.wordCountStatus()).isEqualTo("OVER");
        assertThat(result.improvementsVi())
            .anyMatch(tip -> tip.contains("vượt mức"))
            .anyMatch(tip -> tip.contains("although") || tip.contains("to-be") || tip.contains("discuss") || tip.contains("because"));
    }

    @Test
    void heuristicChecksPhotoTargetKeywords() {
        WritingAiGrader grader = heuristicOnly();
        var matched = grader.grade(
            photoPrompt(),
            "Several colleagues are sitting around a conference table in a bright office to review a project presentation on a laptop.",
            "vi",
            false
        );
        var missed = grader.grade(
            photoPrompt(),
            "People sit near a big table inside a bright room looking at one small computer screen together today.",
            "vi",
            false
        );

        assertThat(matched.wordCountStatus()).isEqualTo("IN_RANGE");
        assertThat(matched.taskScore()).isGreaterThan(missed.taskScore());
        assertThat(matched.strengthsVi()).anyMatch(s -> s.contains("colleagues") && s.contains("review"));
        assertThat(missed.improvementsVi()).anyMatch(s -> s.contains("colleagues") || s.contains("review"));
    }

    @Test
    void openAiValidResponseReturnsAiModeAndInvalidResponseFallsBackToHeuristic() throws Exception {
        String validOpenAiJson = """
            {
              "status": "completed",
              "output": [
                {
                  "type": "message",
                  "content": [
                    {
                      "type": "output_text",
                      "text": "{\\"taskScore\\":88,\\"grammarScore\\":84,\\"vocabularyScore\\":86,\\"organizationScore\\":90,\\"overallScore\\":175,\\"feedbackVi\\":\\"Bài viết rõ ràng, lịch sự và trả lời đủ các yêu cầu của email.\\",\\"strengthsVi\\":[\\"Mở bài và kết bài đúng chuẩn email công sở.\\"],\\"improvementsVi\\":[\\"Có thể đa dạng thêm cụm từ nối giữa các đoạn.\\"],\\"improvedSample\\":\\"Dear Hannah, Thank you for your email. Could we reschedule to Friday at 10:00 AM? Best regards, Minh\\"}"
                    }
                  ]
                }
              ]
            }
            """;

        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        try {
            server.createContext("/ok", exchange -> {
                byte[] body = validOpenAiJson.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            server.createContext("/bad-xss", exchange -> {
                String unsafe = """
                    {"status":"completed","output":[{"type":"message","content":[{"type":"output_text","text":"{\\"taskScore\\":90,\\"grammarScore\\":90,\\"vocabularyScore\\":90,\\"organizationScore\\":90,\\"overallScore\\":180,\\"feedbackVi\\":\\"<script>alert(1)</script>\\",\\"strengthsVi\\":[\\"Good\\"],\\"improvementsVi\\":[\\"Tip\\"],\\"improvedSample\\":\\"Sample\\"}"}]}]}
                    """;
                byte[] body = unsafe.getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream os = exchange.getResponseBody()) {
                    os.write(body);
                }
            });
            server.createContext("/error", exchange -> {
                exchange.sendResponseHeaders(503, -1);
                exchange.close();
            });
            server.start();
            int port = server.getAddress().getPort();

            var aiGrader = new WritingAiGrader(
                json, true, "openai", "test-key", "", "gpt-4.1-mini",
                URI.create("http://127.0.0.1:" + port + "/ok"), null, Duration.ofSeconds(3)
            );
            assertThat(aiGrader.aiAvailable()).isTrue();
            var aiResult = aiGrader.grade(emailPrompt(), "Dear Hannah, Could we meet Friday at 10 AM instead? Best regards, Minh.", "vi", true);
            assertThat(aiResult.gradingMode()).isEqualTo("ai");
            assertThat(aiResult.overallScore()).isEqualTo(175);
            assertThat(aiResult.cefrLevel()).isEqualTo("B2");
            assertThat(aiResult.wordCountStatus()).isEqualTo("UNDER");

            var xssGrader = new WritingAiGrader(
                json, true, "openai", "test-key", "", "gpt-4.1-mini",
                URI.create("http://127.0.0.1:" + port + "/bad-xss"), null, Duration.ofSeconds(3)
            );
            var fallbackFromXss = xssGrader.grade(emailPrompt(), "Dear Hannah, Could we meet Friday at 10 AM? Best regards, Minh.", "vi", true);
            assertThat(fallbackFromXss.gradingMode()).isEqualTo("heuristic");

            var errorGrader = new WritingAiGrader(
                json, true, "openai", "test-key", "", "gpt-4.1-mini",
                URI.create("http://127.0.0.1:" + port + "/error"), null, Duration.ofSeconds(3)
            );
            var fallbackFromError = errorGrader.grade(emailPrompt(), "Dear Hannah, Could we meet Friday at 10 AM? Best regards, Minh.", "vi", true);
            assertThat(fallbackFromError.gradingMode()).isEqualTo("heuristic");
        } finally {
            server.stop(0);
        }
    }

    @Test
    void geminiResponseIgnoresThoughtPartAndParsesStructuredJson() throws Exception {
        String geminiPayload = """
            {
              "candidates": [
                {
                  "finishReason": "STOP",
                  "content": {
                    "parts": [
                      { "thought": true, "text": "internal chain of thought" },
                      { "text": "{\\"taskScore\\":85,\\"grammarScore\\":82,\\"vocabularyScore\\":80,\\"organizationScore\\":84,\\"overallScore\\":165,\\"feedbackVi\\":\\"Câu mô tả đúng trọng tâm bức ảnh và dùng đủ từ khóa.\\",\\"strengthsVi\\":[\\"Chia đúng thì hiện tại tiếp diễn.\\"],\\"improvementsVi\\":[\\"Có thể thêm chi tiết bối cảnh phía sau.\\"],\\"improvedSample\\":\\"Several colleagues are reviewing project plans around a wooden table.\\"}" }
                    ]
                  }
                }
              ]
            }
            """;

        var grader = new WritingAiGrader(
            json, true, "gemini", "", "gem-key", "gemini-2.5-flash",
            null, URI.create("http://127.0.0.1:1/unused"), Duration.ofSeconds(2)
        );
        assertThat(grader.aiAvailable()).isTrue();
        var parsed = grader.parseGeminiResponse(json.readTree(geminiPayload), 18, "IN_RANGE");
        assertThat(parsed).isPresent();
        assertThat(parsed.get().gradingMode()).isEqualTo("ai");
        assertThat(parsed.get().overallScore()).isEqualTo(165);
        assertThat(parsed.get().cefrLevel()).isEqualTo("B2");
        assertThat(parsed.get().wordCount()).isEqualTo(18);
        assertThat(parsed.get().wordCountStatus()).isEqualTo("IN_RANGE");
    }
}
