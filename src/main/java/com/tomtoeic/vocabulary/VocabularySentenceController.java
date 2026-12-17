package com.tomtoeic.vocabulary;

import com.tomtoeic.common.DecisionClient;
import com.tomtoeic.grammar.GrammarAiBudget;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

@RestController
public class VocabularySentenceController {
    private final DecisionClient decisions;
    private final GrammarAiBudget budget;
    private final JdbcClient db;

    public VocabularySentenceController(DecisionClient decisions, GrammarAiBudget budget, JdbcClient db) {
        this.decisions=decisions;
        this.budget=budget;
        this.db=db;
    }

    public record Draft(@NotBlank @Size(max=500) String sentence) {}
    public record Result(String verdict) {}
    record Target(String term,String meaning) {}

    @PostMapping("/api/vocabulary/words/{word}/sentence")
    public Result check(@PathVariable String word,@Valid @RequestBody Draft draft,@AuthenticationPrincipal Jwt jwt) {
        if (jwt==null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        if (!decisions.available()) return new Result("unavailable");
        var target=db.sql("""
            SELECT term,meaning_vi AS meaning FROM vocabulary.words w WHERE w.id=:id
            AND EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.word_id=w.id)
            """).param("id",word).query(Target.class).optional()
            .orElseThrow(()->new ResponseStatusException(HttpStatus.NOT_FOUND));
        String user=jwt.getSubject(), sentence=draft.sentence().strip();
        try (var ticket=budget.reserve(user,"VOCAB_SENTENCE",word+"|"+sentence,true)) {
            if (!ticket.allowed()) return new Result("limit");
            if (!budget.enter("user:"+user,true)) return new Result("busy");
            try {
                var p=decisions.probability("VOCAB_SENTENCE",Map.of("target",target,"studentAnswer",sentence),
                    "valid","Is this a complete, natural English sentence using the target word or phrase in the given sense? Allow inflections. Reject unrelated text and isolated words.");
                if (p.isEmpty()) return new Result("unavailable");
                if (p.getAsDouble()>0.05 && p.getAsDouble()<0.95) return new Result("uncertain");
                ticket.complete("ai");
                return new Result(p.getAsDouble()>=0.95?"correct":"incorrect");
            } finally { budget.exit(); }
        }
    }
}
