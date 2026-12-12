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
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@RestController
public class VocabularyCheckController {
    public record Input(@NotBlank @jakarta.validation.constraints.Pattern(regexp="typing|choice|fill|dictation") String mode,@NotBlank @Size(max=2000) String answer,@Min(0) @Max(3600000) Integer durationMs,
                        @jakarta.validation.constraints.Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String unitId,
                        @jakarta.validation.constraints.Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String selectedOptionId) {
        public Input(String mode,String answer,Integer durationMs,String unitId) {this(mode,answer,durationMs,unitId,null);}
    }
    public record Result(boolean correct,String referenceAnswer,int pointsAwarded,WordState state,UnitProgress progress) {}
    public record CheckWord(String term,String meaning,String example) {}
    private final JdbcClient db;private final LearningRewards rewards;private final LearningEventService events;private final VocabularyReviewQueue reviews;private final VocabularyLearningService learning;
    public VocabularyCheckController(JdbcClient db,LearningRewards rewards,LearningEventService events,VocabularyReviewQueue reviews,VocabularyLearningService learning) {this.db=db;this.rewards=rewards;this.events=events;this.reviews=reviews;this.learning=learning;}
    @Transactional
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
        var checked=learning.checked(jwt.getSubject(),input.unitId(),word,correct);
        int awarded=correct ? rewards.verifiedCorrect(jwt.getSubject(),LeaderboardModels.Kind.VOCABULARY,word) : 0;
        reviews.enqueue(jwt.getSubject(),word);
        Map<String,Object> metadata=new java.util.HashMap<>();metadata.put("mode",input.mode());metadata.put("unitId",checked.progress().unitId());
        if(!correct && input.selectedOptionId()!=null && !word.equals(input.selectedOptionId()) && (input.mode().equals("choice") || input.mode().equals("fill"))) {
            String column=input.mode().equals("choice")?"meaning_vi":"term";
            var selected=db.sql("SELECT "+column+" FROM vocabulary.words w WHERE id=:id AND EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.word_id=w.id)")
                .param("id",input.selectedOptionId()).query(String.class).optional();
            if(selected.isPresent() && normalize(selected.get()).equals(normalize(input.answer()))) metadata.put("selectedOptionId",input.selectedOptionId());
        }
        events.record(EventInput.graded(jwt.getSubject(),Type.VOCAB_REVIEW,Domain.VOCABULARY,word,"vocab_"+input.mode(),correct,input.durationMs(),metadata));
        return new Result(correct,expected,awarded,checked.state(),checked.progress());
    }
    static String normalize(String value) {return Normalizer.normalize(value,Normalizer.Form.NFKC).toLowerCase(Locale.ROOT).replace('’','\'').strip().replaceAll("\\s+"," ");}
    private ResponseStatusException invalid() {return new ResponseStatusException(HttpStatus.BAD_REQUEST,"Từ này chưa có ví dụ phù hợp cho chế độ đã chọn.");}
}
