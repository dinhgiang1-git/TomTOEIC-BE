package com.tomtoeic.vocabulary;

import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.common.DatabaseDialect;
import java.time.*;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
public class VocabularyReviewQueue {
    private final JdbcClient db;private final Clock clock;private final boolean postgres;
    public VocabularyReviewQueue(JdbcClient db,@Qualifier("learningClock") Clock clock,DatabaseDialect dialect) {this.db=db;this.clock=clock;this.postgres=dialect.postgres();}
    public static final String ACCESS="""
        (EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.word_id=w.id) OR
         EXISTS(SELECT 1 FROM vocabulary.notebook_words nw JOIN vocabulary.notebooks n ON n.id=nw.notebook_id WHERE nw.word_id=w.id AND (n.owner_user_id=:user OR n.visibility='PUBLIC')))
        """;
    public void lockUser(String user) {
        if(db.sql("SELECT id FROM auth.users WHERE id=:user AND deactivated_at IS NULL FOR UPDATE").param("user",user).query(String.class).optional().isEmpty()) throw missing();
    }
    public boolean enqueue(String user,String word) {
        lockUser(user);accessible(user,word);return insert(user,word);
    }
    void accessible(String user,String word) {
        if(word==null || !word.matches("[0-7][0-9A-HJKMNP-TV-Z]{25}") || db.sql("SELECT w.id FROM vocabulary.words w WHERE w.id=:word AND "+ACCESS).param("word",word).param("user",user).query(String.class).optional().isEmpty()) throw missing();
    }
    private boolean insert(String user,String word) {
        String sql=postgres
            ?"INSERT INTO vocabulary.review_cards(id,user_id,word_id,due_at) VALUES(:id,:user,:word,:due) ON CONFLICT (user_id,word_id) DO NOTHING"
            :"INSERT INTO vocabulary.review_cards(id,user_id,word_id,due_at) SELECT :id,:user,:word,:due WHERE NOT EXISTS(SELECT 1 FROM vocabulary.review_cards WHERE user_id=:user AND word_id=:word)";
        return db.sql(sql)
            .param("id",UlidCreator.getMonotonicUlid().toString()).param("user",user).param("word",word).param("due",clock.instant().atOffset(ZoneOffset.UTC)).update()>0;
    }
    public void legacy(String user) {
        var words=db.sql("SELECT DISTINCT s.word_id FROM vocabulary.word_learning_state s JOIN vocabulary.words w ON w.id=s.word_id WHERE s.user_id=:user AND (s.known=true OR s.flagged=true) AND "+ACCESS+" AND NOT EXISTS(SELECT 1 FROM vocabulary.review_cards c WHERE c.user_id=:user AND c.word_id=s.word_id) ORDER BY s.word_id LIMIT 500").param("user",user).query(String.class).list();
        for(String word:words) insert(user,word);
    }
    static ResponseStatusException missing() {return new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy thẻ hoặc từ bạn có quyền ôn tập.");}
}
