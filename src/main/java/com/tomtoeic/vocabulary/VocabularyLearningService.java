package com.tomtoeic.vocabulary;

import com.github.f4b6a3.ulid.UlidCreator;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@Service
@Transactional(readOnly=true)
public class VocabularyLearningService {
    private final JdbcClient db;
    public VocabularyLearningService(JdbcClient db) { this.db=db; }
    public List<UnitProgress> progress(String user,String book) {
        if (db.sql("SELECT count(*) FROM vocabulary.books WHERE slug=:slug").param("slug",book).query(Long.class).single()==0) throw VocabularyQueryService.missing();
        return db.sql("""
            SELECT u.id AS unit_id,count(uw.id) AS word_count,
                   coalesce(sum(CASE WHEN s.known THEN 1 ELSE 0 END),0) AS known_count,
                   coalesce(sum(CASE WHEN s.flagged THEN 1 ELSE 0 END),0) AS flagged_count
            FROM vocabulary.units u JOIN vocabulary.books b ON b.id=u.book_id
            LEFT JOIN vocabulary.unit_words uw ON uw.unit_id=u.id
            LEFT JOIN vocabulary.word_learning_state s ON s.unit_id=uw.unit_id AND s.word_id=uw.word_id AND s.user_id=:user
            WHERE b.slug=:book GROUP BY u.id,u.sort_order ORDER BY u.sort_order,u.id
            """).param("user",user).param("book",book).query(UnitProgress.class).list();
    }
    public List<WordState> states(String user,String unit) {
        if (db.sql("SELECT count(*) FROM vocabulary.units WHERE id=:id").param("id",unit).query(Long.class).single()==0) throw VocabularyQueryService.missing();
        return db.sql("SELECT unit_id,word_id,known,flagged,updated_at FROM vocabulary.word_learning_state WHERE user_id=:user AND unit_id=:unit ORDER BY word_id")
            .param("user",user).param("unit",unit).query(WordState.class).list();
    }
    @Transactional
    public WordState state(String user,String unit,String word,State state) {
        // Lock the membership so a concurrent catalog reconciliation cannot remove it mid-update.
        if (db.sql("SELECT id FROM vocabulary.unit_words WHERE unit_id=:unit AND word_id=:word FOR UPDATE").param("unit",unit).param("word",word).query(String.class).optional().isEmpty()) throw VocabularyQueryService.missing();
        int updated=db.sql("UPDATE vocabulary.word_learning_state SET known=:known,flagged=:flagged,updated_at=now() WHERE user_id=:user AND unit_id=:unit AND word_id=:word")
            .param("user",user).param("unit",unit).param("word",word).param("known",state.known()).param("flagged",state.flagged()).update();
        if (updated==0) db.sql("""
                INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged)
                VALUES(:id,:user,:unit,:word,:known,:flagged)
                """).param("id",UlidCreator.getMonotonicUlid().toString()).param("user",user).param("unit",unit).param("word",word)
                .param("known",state.known()).param("flagged",state.flagged()).update();
        return db.sql("SELECT unit_id,word_id,known,flagged,updated_at FROM vocabulary.word_learning_state WHERE user_id=:user AND unit_id=:unit AND word_id=:word")
            .param("user",user).param("unit",unit).param("word",word).query(WordState.class).single();
    }
}
