package com.tomtoeic.vocabulary;

import com.github.f4b6a3.ulid.UlidCreator;
import java.sql.Types;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@Service
@Transactional(readOnly=true)
public class VocabularyNotebookService {
    private final JdbcClient db;
    private final VocabularyQueryService queries;
    public VocabularyNotebookService(JdbcClient db,VocabularyQueryService queries) { this.db=db;this.queries=queries; }
    private static final String NOTEBOOK_SQL="""
        SELECT n.id,n.title,n.description,(SELECT count(*) FROM vocabulary.notebook_words nw WHERE nw.notebook_id=n.id) AS word_count
        FROM vocabulary.notebooks n WHERE n.owner_user_id=:user
        """;
    public List<Notebook> list(String user) { return db.sql(NOTEBOOK_SQL+" ORDER BY n.updated_at DESC,n.id").param("user",user).query(Notebook.class).list(); }
    public Notebook get(String user,String id) { return db.sql(NOTEBOOK_SQL+" AND n.id=:id").param("user",user).param("id",id).query(Notebook.class).optional().orElseThrow(VocabularyQueryService::missing); }
    private void lock(String user,String id) {
        if (db.sql("SELECT id FROM vocabulary.notebooks WHERE id=:id AND owner_user_id=:user FOR UPDATE").param("id",id).param("user",user).query(String.class).optional().isEmpty()) throw VocabularyQueryService.missing();
    }
    @Transactional
    public Notebook create(String user,NotebookInput input) {
        String id=id();
        db.sql("INSERT INTO vocabulary.notebooks(id,owner_user_id,title,description,visibility) VALUES(:id,:user,:title,:description,'PRIVATE')")
            .param("id",id).param("user",user).param("title",input.title().strip()).param("description",input.description(),Types.VARCHAR).update();
        return get(user,id);
    }
    @Transactional
    public Notebook update(String user,String id,NotebookInput input) {
        lock(user,id);
        db.sql("UPDATE vocabulary.notebooks SET title=:title,description=:description,updated_at=now() WHERE id=:id")
            .param("id",id).param("title",input.title().strip()).param("description",input.description(),Types.VARCHAR).update();
        return get(user,id);
    }
    @Transactional
    public void delete(String user,String id) {
        lock(user,id);
        db.sql("DELETE FROM vocabulary.notebook_words WHERE notebook_id=:id").param("id",id).update();
        db.sql("DELETE FROM vocabulary.notebooks WHERE id=:id").param("id",id).update();
        // Word records are retained to avoid deleting content referenced elsewhere.
    }
    public Page<Word> words(String user,String notebook,int page,int size,String query) {
        get(user,notebook); VocabularyQueryService.paging(page,size);
        String search=VocabularyQueryService.search(query);
        String from=" FROM vocabulary.words w JOIN vocabulary.notebook_words nw ON nw.word_id=w.id WHERE nw.notebook_id=:id AND (lower(w.term) LIKE :q ESCAPE '!' OR lower(w.meaning_vi) LIKE :q ESCAPE '!')";
        long total=db.sql("SELECT count(*)"+from).param("id",notebook).param("q",search).query(Long.class).single();
        List<WordRow> rows=db.sql("SELECT "+VocabularyQueryService.WORD_COLUMNS+from+" ORDER BY nw.sort_order,nw.id LIMIT :size OFFSET :offset")
            .param("id",notebook).param("q",search).param("size",size).param("offset",(long)page*size).query(WordRow.class).list();
        return new Page<>(queries.hydrate(rows),page,size,total);
    }
    @Transactional
    public Word add(String user,String notebook,WordInput input) {
        lock(user,notebook);
        String word=id();
        db.sql("""
            INSERT INTO vocabulary.words(id,term,meaning_vi,reading,part_of_speech,example_en,example_vi)
            VALUES(:id,:term,:meaning,:ipa,:part,:example,:translation)
            """).param("id",word).param("term",input.term().strip()).param("meaning",input.meaning().strip())
            .param("ipa",input.ipa(),Types.VARCHAR).param("part",input.part(),Types.VARCHAR).param("example",input.example(),Types.VARCHAR).param("translation",input.translation(),Types.VARCHAR).update();
        link(notebook,word);
        return privateWord(notebook,word);
    }
    @Transactional
    public Word copy(String user,String notebook,String word) {
        lock(user,notebook);
        // Copy values, not a shared mutable word row, so editing personal entries cannot alter a book.
        Word original=queries.word(word);
        Word copied=add(user,notebook,new WordInput(original.term(),original.meaning(),original.ipa(),original.part(),original.example(),original.translation()));
        db.sql("UPDATE vocabulary.words SET image_url=:url WHERE id=:id").param("url",original.imageUrl(),Types.VARCHAR).param("id",copied.id()).update();
        for (AdditionalMeaning meaning : original.additionalMeanings()) {
            db.sql("INSERT INTO vocabulary.word_additional_meanings(id,word_id,part_of_speech,meaning_vi,sort_order) VALUES(:id,:word,:part,:meaning,:position)")
                .param("id",id()).param("word",copied.id()).param("part",meaning.part(),Types.VARCHAR).param("meaning",meaning.meaning())
                .param("position",original.additionalMeanings().indexOf(meaning)).update();
        }
        for (Audio audio : original.audio()) {
            db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:word,:kind,:locale,:gender,:url)")
                .param("id",id()).param("word",copied.id()).param("kind",audio.kind()).param("locale",audio.locale()).param("gender",audio.gender()).param("url",audio.url()).update();
        }
        return privateWord(notebook,copied.id());
    }
    @Transactional
    public Word edit(String user,String notebook,String word,WordInput input) {
        lock(user,notebook); privateWord(notebook,word);
        // Always replace this notebook's link with a new private word (copy on write).
        Word replacement=add(user,notebook,input);
        db.sql("UPDATE vocabulary.notebook_words SET sort_order=(SELECT sort_order FROM vocabulary.notebook_words WHERE notebook_id=:notebook AND word_id=:old) WHERE notebook_id=:notebook AND word_id=:replacement")
            .param("notebook",notebook).param("old",word).param("replacement",replacement.id()).update();
        db.sql("DELETE FROM vocabulary.notebook_words WHERE notebook_id=:notebook AND word_id=:word").param("notebook",notebook).param("word",word).update();
        return replacement;
    }
    @Transactional
    public void remove(String user,String notebook,String word) {
        lock(user,notebook);
        int removed=db.sql("DELETE FROM vocabulary.notebook_words WHERE notebook_id=:notebook AND word_id=:word").param("notebook",notebook).param("word",word).update();
        if (removed==0) throw VocabularyQueryService.missing();
        touch(notebook);
    }
    private void link(String notebook,String word) {
        long position=db.sql("SELECT coalesce(max(sort_order),-1)+1 FROM vocabulary.notebook_words WHERE notebook_id=:id").param("id",notebook).query(Long.class).single();
        db.sql("INSERT INTO vocabulary.notebook_words(id,notebook_id,word_id,sort_order) VALUES(:id,:notebook,:word,:position)")
            .param("id",id()).param("notebook",notebook).param("word",word).param("position",position).update(); touch(notebook);
    }
    private void touch(String notebook) { db.sql("UPDATE vocabulary.notebooks SET updated_at=now() WHERE id=:id").param("id",notebook).update(); }
    private Word privateWord(String notebook,String word) {
        WordRow row=db.sql("SELECT "+VocabularyQueryService.WORD_COLUMNS+" FROM vocabulary.words w JOIN vocabulary.notebook_words nw ON nw.word_id=w.id WHERE nw.notebook_id=:notebook AND w.id=:word")
            .param("notebook",notebook).param("word",word).query(WordRow.class).optional().orElseThrow(VocabularyQueryService::missing);
        return queries.hydrate(List.of(row)).getFirst();
    }
    private static String id() { return UlidCreator.getMonotonicUlid().toString(); }
}
