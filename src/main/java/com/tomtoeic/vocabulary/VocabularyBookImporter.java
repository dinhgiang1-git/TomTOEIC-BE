package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.vocabulary.VocabularyBookParser.*;

@Service
public class VocabularyBookImporter {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final VocabularyBookParser parser;
    public record ImportResult(String book,int units,int words,int additionalMeanings,int audio) {}
    public record StoredBook(String id,String levelCode,String collectionCode,Integer sourceItemCount) {}
    public record StoredUnit(String id,String slug,String sourceId,Integer sourceItemCount) {}
    public VocabularyBookImporter(JdbcClient db,ObjectMapper json,VocabularyBookParser parser) { this.db=db;this.json=json;this.parser=parser; }

    @Transactional
    public ImportResult importFile(Path path) throws IOException {
        if (Files.size(path)>64*1024*1024) throw new IllegalArgumentException("Book input exceeds 64 MiB");
        byte[] bytes=Files.readAllBytes(path);
        BookContent content=parser.parse(json.readTree(bytes));
        var book=content.book();
        StoredBook stored=db.sql("SELECT b.id,b.level_code,c.code AS collection_code,b.source_item_count FROM vocabulary.books b JOIN vocabulary.collections c ON c.id=b.collection_id WHERE b.slug=:slug FOR UPDATE OF b")
            .param("slug",book.slug()).query(StoredBook.class).optional().orElseThrow(() -> new IllegalArgumentException("Import the catalog first: "+book.slug()));
        require(stored.levelCode().equals(book.level()) && stored.collectionCode().equals(book.collection()) && Objects.equals(stored.sourceItemCount(),book.itemCount()),"Book metadata differs from stored catalog");
        Map<String,StoredUnit> units=new HashMap<>();
        db.sql("SELECT id,slug,source_id,source_item_count FROM vocabulary.units WHERE book_id=:book").param("book",stored.id()).query(StoredUnit.class).list().forEach(unit -> units.put(unit.slug(),unit));
        require(units.size()==content.units().size(),"Unit coverage differs from stored catalog");
        for (UnitContent unit : content.units()) {
            StoredUnit match=units.get(unit.metadata().slug());
            require(match!=null && Objects.equals(match.sourceId(),unit.metadata().sourceId()) && Objects.equals(match.sourceItemCount(),unit.words().size()),"Unit metadata differs from stored catalog: "+unit.metadata().slug());
        }
        String sourceName="vocabulary-book-"+book.slug();
        require(sourceName.length()<=100,"Book source name exceeds maximum length");
        String source=db.sql("""
            INSERT INTO vocabulary.import_sources(id,source_name,file_name,sha256,snapshot)
            VALUES(:id,:name,:file,:sha,CAST(:snapshot AS jsonb))
            ON CONFLICT(source_name) DO UPDATE SET file_name=EXCLUDED.file_name,sha256=EXCLUDED.sha256,snapshot=EXCLUDED.snapshot,imported_at=now()
            RETURNING id
            """).param("id",id()).param("name",sourceName).param("file",path.getFileName().toString()).param("sha",hash(bytes)).param("snapshot",content.snapshot().toString()).query(String.class).single();
        int wordCount=0,meaningCount=0,audioCount=0;
        for (UnitContent unit : content.units()) {
            String unitId=units.get(unit.metadata().slug()).id();
            List<String> importedWords=new ArrayList<>();
            for (Word word : unit.words()) {
                String wordId=db.sql("""
                    INSERT INTO vocabulary.words(id,term,part_of_speech,meaning_vi,reading,image_url,example_en,example_vi,source_id,import_source_id)
                    VALUES(:id,:term,:part,:meaning,:reading,:image,:example,:translation,:external,:source)
                    ON CONFLICT(import_source_id,source_id) DO UPDATE SET term=EXCLUDED.term,part_of_speech=EXCLUDED.part_of_speech,
                        meaning_vi=EXCLUDED.meaning_vi,reading=EXCLUDED.reading,image_url=EXCLUDED.image_url,example_en=EXCLUDED.example_en,example_vi=EXCLUDED.example_vi,updated_at=now()
                    RETURNING id
                    """).param("id",id()).param("term",word.term()).param("part",word.part(),java.sql.Types.VARCHAR).param("meaning",word.meaning())
                    .param("reading",word.reading(),java.sql.Types.VARCHAR).param("image",word.image(),java.sql.Types.VARCHAR)
                    .param("example",word.example(),java.sql.Types.VARCHAR).param("translation",word.exampleMeaning(),java.sql.Types.VARCHAR)
                    .param("external",word.sourceKey()).param("source",source).query(String.class).single();
                importedWords.add(wordId);
                db.sql("""
                    INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order,import_source_id) VALUES(:id,:unit,:word,:position,:source)
                    ON CONFLICT(unit_id,word_id) DO UPDATE SET sort_order=EXCLUDED.sort_order,import_source_id=EXCLUDED.import_source_id
                    """).param("id",id()).param("unit",unitId).param("word",wordId).param("position",word.position()).param("source",source).update();
                for (Meaning meaning : word.additionalMeanings()) {
                    db.sql("""
                        INSERT INTO vocabulary.word_additional_meanings(id,word_id,part_of_speech,meaning_vi,sort_order) VALUES(:id,:word,:part,:meaning,:position)
                        ON CONFLICT(word_id,sort_order) DO UPDATE SET part_of_speech=EXCLUDED.part_of_speech,meaning_vi=EXCLUDED.meaning_vi
                        """).param("id",id()).param("word",wordId).param("part",meaning.part(),java.sql.Types.VARCHAR).param("meaning",meaning.meaning()).param("position",meaning.position()).update();
                    meaningCount++;
                }
                db.sql("DELETE FROM vocabulary.word_additional_meanings WHERE word_id=:word AND sort_order>=:count").param("word",wordId).param("count",word.additionalMeanings().size()).update();
                List<String> audioFields=new ArrayList<>();
                for (Audio audio : word.audio()) {
                    db.sql("""
                        INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url,waveform,source_field)
                        VALUES(:id,:word,:kind,'und',:gender,:url,CAST(:waveform AS jsonb),:field)
                        ON CONFLICT(word_id,audio_kind,locale,voice_gender) DO UPDATE SET audio_url=EXCLUDED.audio_url,waveform=EXCLUDED.waveform,source_field=EXCLUDED.source_field
                        """).param("id",id()).param("word",wordId).param("kind",audio.kind()).param("gender",audio.gender()).param("url",audio.url())
                        .param("waveform",audio.waveform()==null ? null : audio.waveform().toString(),java.sql.Types.VARCHAR).param("field",audio.field()).update();
                    audioFields.add(audio.field()); audioCount++;
                }
                if (audioFields.isEmpty()) db.sql("DELETE FROM vocabulary.word_audio WHERE word_id=:word AND source_field IS NOT NULL").param("word",wordId).update();
                else db.sql("DELETE FROM vocabulary.word_audio WHERE word_id=:word AND source_field IS NOT NULL AND source_field NOT IN (:fields)").param("word",wordId).param("fields",audioFields).update();
                wordCount++;
            }
            // Only reconcile memberships belonging to this import; keep word rows referenced elsewhere.
            if (importedWords.isEmpty()) db.sql("DELETE FROM vocabulary.unit_words WHERE unit_id=:unit AND import_source_id=:source").param("unit",unitId).param("source",source).update();
            else db.sql("DELETE FROM vocabulary.unit_words WHERE unit_id=:unit AND import_source_id=:source AND word_id NOT IN (:words)").param("unit",unitId).param("source",source).param("words",importedWords).update();
        }
        return new ImportResult(book.slug(),content.units().size(),wordCount,meaningCount,audioCount);
    }
    private static String id() { return UlidCreator.getMonotonicUlid().toString(); }
    private static String hash(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private static void require(boolean condition,String message) { if (!condition) throw new IllegalArgumentException(message); }
}
