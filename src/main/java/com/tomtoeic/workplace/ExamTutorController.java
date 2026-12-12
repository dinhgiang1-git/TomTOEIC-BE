package com.tomtoeic.workplace;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.workplace.WorkplaceModels.ExamExplanationResponse;

@RestController
@RequestMapping("/api/exams")
public class ExamTutorController {
    private final ExamTutorService tutor;

    public ExamTutorController(ExamTutorService tutor) {
        this.tutor = tutor;
    }

    @PostMapping("/attempts/{attemptId}/questions/{questionId}/explain")
    public ExamExplanationResponse explain(
        @AuthenticationPrincipal Jwt jwt,
        @PathVariable String attemptId,
        @PathVariable String questionId,
        HttpServletResponse response
    ) {
        response.setHeader("Cache-Control", "no-store");
        return tutor.explain(jwt.getSubject(), attemptId, questionId);
    }
}
