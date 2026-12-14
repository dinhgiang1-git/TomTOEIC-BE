package com.tomtoeic.vocabulary;

import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import java.util.Locale;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@Service
@Transactional(readOnly=true)
public class VocabularyQueryService {
    private final JdbcClient db;
    public VocabularyQueryService(JdbcClient db) { this.db=db; }
    private static final String BOOK_SQL="""
        SELECT b.id,b.slug,b.title,b.level_code AS level,b.collection_code AS collection,b.cover_url,b.premium,
               b.loaded_unit_count AS topic_count,b.loaded_item_count AS word_count,
               b.source_unit_count AS source_topic_count,b.source_item_count AS source_word_count
        FROM vocabulary.book_catalog b
        """;
    private static final String UNIT_SQL="""
        SELECT u.id,u.book_id,u.slug,u.title,u.cover_url,u.sort_order AS position,
               (SELECT count(*) FROM vocabulary.unit_words uw WHERE uw.unit_id=u.id) AS word_count,
               u.source_item_count AS source_word_count FROM vocabulary.units u
        """;
    static final String WORD_COLUMNS="""
        w.id,w.term,w.part_of_speech AS part,coalesce(w.reading,w.ipa_us,w.ipa_uk) AS ipa,
        w.meaning_vi AS meaning,w.example_en AS example,w.example_vi AS translation,w.image_url
        """;
    public List<Collection> collections() {
        List<Book> books=db.sql(BOOK_SQL+" ORDER BY b.collection_code,b.sort_order,b.id").query(Book.class).list();
        return db.sql("SELECT id,code,title FROM vocabulary.collections ORDER BY sort_order,id").query(CollectionRow.class).list().stream()
            .map(c -> new Collection(c.id(),c.code(),c.title(),books.stream().filter(b -> b.collection().equals(c.code())).toList())).toList();
    }
    public Book book(String slug) { return db.sql(BOOK_SQL+" WHERE b.slug=:slug").param("slug",slug).query(Book.class).optional().orElseThrow(VocabularyQueryService::missing); }
    public List<Unit> units(String bookSlug) {
        var book=book(bookSlug);
        return db.sql(UNIT_SQL+" WHERE u.book_id=:book ORDER BY u.sort_order,u.id").param("book",book.id()).query(Unit.class).list();
    }
    public Unit unit(String bookSlug,String unitSlug) {
        return db.sql(UNIT_SQL+" JOIN vocabulary.books b ON b.id=u.book_id WHERE b.slug=:book AND u.slug=:unit")
            .param("book",bookSlug).param("unit",unitSlug).query(Unit.class).optional().orElseThrow(VocabularyQueryService::missing);
    }
    public Page<Word> words(String bookSlug,String unitSlug,int page,int size,String search) {
        paging(page,size); search=search(search);
        var unit=unit(bookSlug,unitSlug);
        String from=" FROM vocabulary.words w JOIN vocabulary.unit_words uw ON uw.word_id=w.id WHERE uw.unit_id=:unit AND (lower(w.term) LIKE :q ESCAPE '!' OR lower(w.meaning_vi) LIKE :q ESCAPE '!')";
        long total=db.sql("SELECT count(*)"+from).param("unit",unit.id()).param("q",search).query(Long.class).single();
        var rows=db.sql("SELECT "+WORD_COLUMNS+from+" ORDER BY uw.sort_order,uw.id LIMIT :size OFFSET :offset")
            .param("unit",unit.id()).param("q",search).param("size",size).param("offset",(long)page*size).query(WordRow.class).list();
        return new Page<>(hydrate(rows),page,size,total);
    }
    public Word word(String id) {
        var row=db.sql("SELECT "+WORD_COLUMNS+" FROM vocabulary.words w WHERE w.id=:id AND EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.word_id=w.id)")
            .param("id",id).query(WordRow.class).optional().orElseThrow(VocabularyQueryService::missing);
        return hydrate(List.of(row)).getFirst();
    }
    public List<Word> lookup(String term){
        if(term==null||term.isBlank()||term.length()>120)throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Lookup term must be1..120 characters.");
        String normalized=java.text.Normalizer.normalize(term,java.text.Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT);
        return hydrate(db.sql("SELECT "+WORD_COLUMNS+" FROM vocabulary.words w WHERE lower(trim(w.term))=:term AND EXISTS(SELECT 1 FROM vocabulary.unit_words u WHERE u.word_id=w.id) ORDER BY w.id LIMIT 10").param("term",normalized).query(WordRow.class).list());
    }
    public List<Word> hydrate(List<WordRow> rows) {
        if (rows.isEmpty()) return List.of();
        List<String> ids=rows.stream().map(WordRow::id).toList();
        Map<String,List<AdditionalMeaning>> meanings=new HashMap<>();
        db.sql("SELECT id,word_id,part_of_speech,meaning_vi FROM vocabulary.word_additional_meanings WHERE word_id IN (:ids) ORDER BY sort_order,id")
            .param("ids",ids).query((rs,i) -> { meanings.computeIfAbsent(rs.getString("word_id"),key -> new ArrayList<>()).add(new AdditionalMeaning(rs.getString("id"),rs.getString("part_of_speech"),rs.getString("meaning_vi"))); return true; }).list();
        Map<String,List<Audio>> audio=new HashMap<>();
        db.sql("SELECT id,word_id,audio_kind,locale,voice_gender,audio_url FROM vocabulary.word_audio WHERE word_id IN (:ids) ORDER BY audio_kind,locale,voice_gender,id")
            .param("ids",ids).query((rs,i) -> { audio.computeIfAbsent(rs.getString("word_id"),key -> new ArrayList<>()).add(new Audio(rs.getString("id"),rs.getString("audio_kind"),rs.getString("locale"),rs.getString("voice_gender"),rs.getString("audio_url"))); return true; }).list();
        return rows.stream().map(w -> new Word(w.id(),w.term(),w.part(),w.ipa(),w.meaning(),w.example(),w.translation(),w.imageUrl(),meanings.getOrDefault(w.id(),List.of()),audio.getOrDefault(w.id(),List.of()))).toList();
    }
    static String search(String query) {
        if (query==null) return "%";
        if (query.length()>120) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"Tìm kiếm tối đa 120 ký tự.");
        return "%"+query.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
    }
    static void paging(int page,int size) {
        if (page<0 || size<1 || size>200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"page >= 0; size từ 1 đến 200.");
    }
    static ResponseStatusException missing() { return new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy dữ liệu từ vựng."); }
}
