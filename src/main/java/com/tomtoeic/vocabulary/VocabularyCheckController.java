package com.tomtoeic.vocabulary;

import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import jakarta.servlet.http.HttpServletResponse;
import java.text.Normalizer;
import java.util.Locale;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import com.tomtoeic.leaderboard.*;
import com.tomtoeic.analytics.*;
import static com.tomtoeic.analytics.LearningEventModels.*;
import java.util.Map;

@RestController
public class VocabularyCheckController {
    public record Input(@NotBlank @jakarta.validation.constraints.Pattern(regexp="typing|choice|fill|dictation") String mode,@NotBlank @Size(max=2000) String answer,@Min(0) @Max(3600000) Integer durationMs) {}
    public record Result(boolean correct,String referenceAnswer,int pointsAwarded) {}
    public record CheckWord(String term,String meaning,String example) {}
    private final JdbcClient db;private final LearningRewards rewards;private final LearningEventService events;private final VocabularyReviewQueue reviews;
    public VocabularyCheckController(JdbcClient db,LearningRewards rewards,LearningEventService events,VocabularyReviewQueue reviews) {this.db=db;this.rewards=rewards;this.events=events;this.reviews=reviews;}
    @PostMapping("/api/vocabulary/words/{word}/check") public Result check(@PathVariable String word,@Valid @RequestBody Input input,@AuthenticationPrincipal Jwt jwt,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");
        CheckWord stored=db.sql("SELECT w.term,w.meaning_vi AS meaning,w.example_en AS example FROM vocabulary.words w WHERE w.id=:id AND EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.word_id=w.id)")
            .param("id",word).query(CheckWord.class).optional().orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy từ trong sách."));
        String expected=input.mode().equals("choice") ? stored.meaning() : stored.term();
        boolean correct;
        if (input.mode().equals("dictation")) {
            if (stored.example()==null || stored.example().isBlank()) throw invalid();
            expected=stored.example();correct=normalize(expected.replaceAll("\\p{P}","")).equals(normalize(input.answer().replaceAll("\\p{P}","")));
        } else {
            if (input.mode().equals("fill") && (stored.example()==null || !Pattern.compile("(?<![a-z0-9])"+Pattern.quote(stored.term())+"(?![a-z0-9])",Pattern.CASE_INSENSITIVE).matcher(stored.example()).find())) throw invalid();
            correct=normalize(expected).equals(normalize(input.answer()));
        }
        int awarded=correct ? rewards.verifiedCorrect(jwt.getSubject(),LeaderboardModels.Kind.VOCABULARY,word) : 0;
        reviews.enqueue(jwt.getSubject(),word);
        events.record(EventInput.graded(jwt.getSubject(),Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_"+input.mode(),correct,input.durationMs(),Map.of("mode",input.mode())));
        return new Result(correct,expected,awarded);
    }
    static String normalize(String value) {return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace('’','\'').strip().replaceAll("\\s+"," ");}
    private ResponseStatusException invalid() {return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Từ này chưa có ví dụ phù hợp cho chế độ đã chọn.");}
}
