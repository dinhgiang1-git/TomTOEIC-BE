package com.tomtoeic.grammar;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.tomtoeic.listening.DictationDiff;
import static com.tomtoeic.grammar.GrammarGradingModels.*;

@Service
public class GrammarGradingService {
    private final JdbcClient db;
    private final GrammarTranslationAi ai;
    private final GrammarAiBudget budget;
    public GrammarGradingService(JdbcClient db,GrammarTranslationAi ai,GrammarAiBudget budget) {this.db=db;this.ai=ai;this.budget=budget;}
    public Result grade(String exerciseId,Input input,String identity,boolean signedIn) {
        Exercise exercise=db.sql("""
            SELECT e.direction,e.sentence_en,e.sentence_vi,p.structure FROM grammar.exercises e
            JOIN grammar.patterns p ON p.id=e.pattern_id JOIN grammar.lessons l ON l.id=p.lesson_id
            JOIN grammar.books b ON b.id=l.book_id WHERE e.id=:id
            """).param("id",exerciseId).query(Exercise.class).optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy bài tập ngữ pháp."));
        String target=exercise.direction().equals("en_to_vi") ? "vi" : "en";
        if (!target.equals(input.language())) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Ngôn ngữ đích không khớp hướng dịch của bài tập.");
        String reference=target.equals("vi") ? exercise.sentenceVi() : exercise.sentenceEn();
        var expected=DictationDiff.tokens(reference);var actual=DictationDiff.tokens(input.answer());
        if (!expected.isEmpty() && expected.equals(actual)) return new Result("correct","Bạn dịch đúng và đủ ý rồi!",reference,"exact");
        String user=signedIn?identity.substring(5):null;
        String key=exerciseId+"|"+input.language()+"|"+reference+"|"+input.answer();
        String version=ai.cacheVersion();
        if (version!=null && !version.isEmpty()) {
            key=version+"|"+exerciseId+"|"+input.language()+"|"+exercise.sentenceEn()+"|"
                +exercise.sentenceVi()+"|"+exercise.structure()+"|"+java.text.Normalizer.normalize(
                    input.answer().strip().replaceAll("\\s+"," "),java.text.Normalizer.Form.NFC);
        }
        var previous=budget.cached(user,key);
        if(previous.isPresent()) return new Result(previous.get().verdict(),previous.get().feedback(),reference,"ai");
        if (!ai.available()) return unavailable(reference);
        try(var ticket=budget.reserve(user,"GRAMMAR",key,true)) {
            if (!ticket.allowed()) return new Result("unavailable",signedIn?
                "Đã hết lượt AI. Bạn vẫn có thể đối chiếu đáp án.":"Đăng nhập để dùng AI. Bạn vẫn có thể đối chiếu đáp án.",reference,"unavailable");
            if (!budget.enter(identity,signedIn)) return new Result("unavailable","AI đang bận. Bạn hãy tự đối chiếu câu tham khảo nhé.",reference,"unavailable");
            try {
                Result result=ai.grade(exercise,input.answer(),input.language())
                    .map(d -> new Result(d.verdict(),d.feedback(),reference,"ai")).orElseGet(() -> unavailable(reference));
                if("ai".equals(result.source()))ticket.completeGrade(result.verdict(),result.feedback());
                return result;
            } finally {budget.exit();}
        }
    }
    private Result unavailable(String reference) {return new Result("unavailable","Chưa chấm được bằng AI. Bạn có thể đối chiếu câu tham khảo, chưa cần tính là sai nhé.",reference,"unavailable");}
}
