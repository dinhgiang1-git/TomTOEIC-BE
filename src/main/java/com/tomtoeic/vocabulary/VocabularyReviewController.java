package com.tomtoeic.vocabulary;

import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.vocabulary.VocabularyReviewModels.*;

@RestController
@RequestMapping("/api/vocabulary/reviews")
public class VocabularyReviewController {
    private final VocabularyReviewService reviews;private final VocabularyReviewQueue queue;
    public VocabularyReviewController(VocabularyReviewService reviews,VocabularyReviewQueue queue) {this.reviews=reviews;this.queue=queue;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping("/due") public Due due(@AuthenticationPrincipal org.springframework.security.oauth2.jwt.Jwt jwt,@RequestParam(defaultValue="20") int limit) {return reviews.due(jwt.getSubject(),limit);}
    @PostMapping("/{word}/enqueue") public Enqueued enqueue(@AuthenticationPrincipal Jwt jwt,@PathVariable String word) {return new Enqueued(word,queue.enqueue(jwt.getSubject(),word));}
    @PostMapping("/{word}") public Result review(@AuthenticationPrincipal Jwt jwt,@PathVariable String word,@Valid @RequestBody Input input) {return reviews.review(jwt.getSubject(),word,input);}
}
