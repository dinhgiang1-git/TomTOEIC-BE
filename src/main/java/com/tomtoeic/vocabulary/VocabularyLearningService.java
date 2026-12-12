package com.tomtoeic.vocabulary;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.analytics.*;
import static com.tomtoeic.analytics.LearningEventModels.*;
import java.util.Map;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@Service
@Transactional(readOnly=true)
public class VocabularyLearningService {
    private final JdbcClient db;
    private final DatabaseDialect dialect;
    private final LearningEventService events;
    private final VocabularyReviewQueue reviews;
    public VocabularyLearningService(JdbcClient db,DatabaseDialect dialect,LearningEventService events,VocabularyReviewQueue reviews) { this.db=db;this.dialect=dialect;this.events=events;this.reviews=reviews; }
    /** Count unit-word memberships, matching the catalog and per-unit progress, in one query. */
    public List<BookProgress> booksProgress(String user) {
        return db.sql("""
            WITH unit_progress AS (
                SELECT u.id,u.book_id,count(uw.id) AS word_count,
                       coalesce(sum(CASE WHEN s.known THEN 1 ELSE 0 END),0) AS known_count,
                       coalesce(sum(CASE WHEN s.flagged THEN 1 ELSE 0 END),0) AS flagged_count
                FROM vocabulary.units u
                LEFT JOIN vocabulary.unit_words uw ON uw.unit_id=u.id
                LEFT JOIN vocabulary.word_learning_state s ON s.unit_id=uw.unit_id AND s.word_id=uw.word_id AND s.user_id=:user
                GROUP BY u.id,u.book_id
            )
            SELECT b.id AS book_id,b.slug AS book_slug,
                   coalesce(sum(u.word_count),0) AS word_count,
                   coalesce(sum(u.known_count),0) AS known_count,
                   coalesce(sum(u.flagged_count),0) AS flagged_count,
                   count(u.id) AS topic_count,
                   coalesce(sum(CASE WHEN u.word_count>0 AND u.known_count=u.word_count THEN 1 ELSE 0 END),0) AS completed_topic_count
            FROM vocabulary.books b JOIN vocabulary.collections c ON c.id=b.collection_id
            LEFT JOIN unit_progress u ON u.book_id=b.id
            GROUP BY b.id,b.slug,c.code,b.sort_order
            ORDER BY c.code,b.sort_order,b.id
            """).param("user",user).query(BookProgress.class).list();
    }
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
    public record CheckedLearning(WordState state,UnitProgress progress) {}
    /** Called only with the server-graded result; no client completion or correct flag. */
    @Transactional
    public CheckedLearning checked(String user,String requestedUnit,String word,boolean correct) {
        // Same lock order as manual state writes: user, then catalog membership.
        reviews.lockUser(user);
        String lock=dialect.postgres()?" FOR SHARE":" FOR UPDATE";
        List<String> units=requestedUnit==null
            ?db.sql("SELECT unit_id FROM vocabulary.unit_words WHERE word_id=:word ORDER BY unit_id LIMIT 2"+lock)
                .param("word",word).query(String.class).list()
            :db.sql("SELECT unit_id FROM vocabulary.unit_words WHERE word_id=:word AND unit_id=:unit"+lock)
                .param("word",word).param("unit",requestedUnit).query(String.class).list();
        if(units.isEmpty()) throw VocabularyQueryService.missing();
        if(units.size()!=1) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Từ thuộc nhiều chủ đề. Hãy gửi unitId của chủ đề đang học.");
        String unit=units.getFirst();
        if(correct) {
            // Preserve flagged and avoid touching an already-known row on retry.
            db.sql("UPDATE vocabulary.word_learning_state SET known=true,updated_at=now() WHERE user_id=:user AND unit_id=:unit AND word_id=:word AND known=false")
                .param("user",user).param("unit",unit).param("word",word).update();
            if(db.sql("SELECT count(*) FROM vocabulary.word_learning_state WHERE user_id=:user AND unit_id=:unit AND word_id=:word")
                    .param("user",user).param("unit",unit).param("word",word).query(Long.class).single()==0)
                db.sql("INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged) VALUES(:id,:user,:unit,:word,true,false)")
                    .param("id",UlidCreator.getMonotonicUlid().toString()).param("user",user).param("unit",unit).param("word",word).update();
        }
        WordState state=db.sql("SELECT unit_id,word_id,known,flagged,updated_at FROM vocabulary.word_learning_state WHERE user_id=:user AND unit_id=:unit AND word_id=:word")
            .param("user",user).param("unit",unit).param("word",word).query(WordState.class).optional().orElse(null);
        UnitProgress progress=db.sql("""
            SELECT u.id AS unit_id,count(uw.id) AS word_count,
                   coalesce(sum(CASE WHEN s.known THEN 1 ELSE 0 END),0) AS known_count,
                   coalesce(sum(CASE WHEN s.flagged THEN 1 ELSE 0 END),0) AS flagged_count
            FROM vocabulary.units u LEFT JOIN vocabulary.unit_words uw ON uw.unit_id=u.id
            LEFT JOIN vocabulary.word_learning_state s ON s.unit_id=uw.unit_id AND s.word_id=uw.word_id AND s.user_id=:user
            WHERE u.id=:unit GROUP BY u.id
            """).param("user",user).param("unit",unit).query(UnitProgress.class).single();
        return new CheckedLearning(state,progress);
    }
    @Transactional
    public WordState state(String user,String unit,String word,State state) {
        reviews.lockUser(user);
        // Postgres learners share this catalog lock; reconciliation still needs an exclusive delete lock.
        // H2 has no FOR SHARE: use its exclusive membership lock only in the compatibility dialect.
        String lock=dialect.postgres()?" FOR SHARE":" FOR UPDATE";
        if(db.sql("SELECT id FROM vocabulary.unit_words WHERE unit_id=:unit AND word_id=:word"+lock).param("unit",unit).param("word",word).query(String.class).optional().isEmpty()) throw VocabularyQueryService.missing();
        String sql=dialect.postgres()?"""
            INSERT INTO vocabulary.word_learning_state(id,user_id,unit_id,word_id,known,flagged)
            VALUES(:id,:user,:unit,:word,:known,:flagged)
            ON CONFLICT(user_id,unit_id,word_id) DO UPDATE SET known=EXCLUDED.known,flagged=EXCLUDED.flagged,updated_at=now()
            """:"""
            MERGE INTO vocabulary.word_learning_state t
            USING (VALUES (CAST(:id AS varchar(26)),CAST(:user AS varchar(26)),CAST(:unit AS varchar(26)),CAST(:word AS varchar(26)),CAST(:known AS boolean),CAST(:flagged AS boolean))) s(id,user_id,unit_id,word_id,known,flagged)
            ON t.user_id=s.user_id AND t.unit_id=s.unit_id AND t.word_id=s.word_id
            WHEN MATCHED THEN UPDATE SET known=s.known,flagged=s.flagged,updated_at=now()
            WHEN NOT MATCHED THEN INSERT(id,user_id,unit_id,word_id,known,flagged) VALUES(s.id,s.user_id,s.unit_id,s.word_id,s.known,s.flagged)
            """;
        db.sql(sql).param("id",UlidCreator.getMonotonicUlid().toString()).param("user",user).param("unit",unit).param("word",word)
            .param("known",state.known()).param("flagged",state.flagged()).update();
        if(state.known() || state.flagged()) reviews.enqueue(user,word);
        events.record(new EventInput(user,Type.VOCAB_REVIEW,Domain.VOCABULARY,word,null,null,null,null,Map.of("mode","self_report","known",state.known(),"flagged",state.flagged(),"unitId",unit)));
        return db.sql("SELECT unit_id,word_id,known,flagged,updated_at FROM vocabulary.word_learning_state WHERE user_id=:user AND unit_id=:unit AND word_id=:word")
            .param("user",user).param("unit",unit).param("word",word).query(WordState.class).single();
    }
}
