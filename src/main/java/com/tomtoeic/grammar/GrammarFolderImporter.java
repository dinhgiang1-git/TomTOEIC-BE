package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.JsonNode;
import com.github.f4b6a3.ulid.UlidCreator;
import java.io.IOException;
import java.nio.file.Path;
import java.sql.Types;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.grammar.GrammarFolderParser.*;

@Service
public class GrammarFolderImporter {
    private final JdbcClient db;
    private final GrammarFolderParser parser;
    public record Result(String book,int files,int lessons,int patterns,int details,int examples,int exercises,int duplicates) {}
    public GrammarFolderImporter(JdbcClient db,GrammarFolderParser parser) {this.db=db;this.parser=parser;}
    @Transactional
    public Result importFolder(Path folder) throws IOException {
        return importContent(parser.read(folder));
    }
    @Transactional
    public Result importContent(Content content) {
        JsonNode b=content.book();
        String source=db.sql("""
            INSERT INTO grammar.import_sources(id,source_name) VALUES(:id,:name)
            ON CONFLICT(source_name) DO UPDATE SET imported_at=now() RETURNING id
            """).param("id",id()).param("name","grammar-book-"+b.path("slug").asText()).query(String.class).single();
        for (SourceFile file : content.files()) db.sql("""
            INSERT INTO grammar.source_files(id,import_source_id,file_name,sha256,payload) VALUES(:id,:source,:file,:sha,CAST(:payload AS jsonb))
            ON CONFLICT(import_source_id,file_name) DO UPDATE SET sha256=EXCLUDED.sha256,payload=EXCLUDED.payload
            """).param("id",id()).param("source",source).param("file",file.name()).param("sha",file.sha256()).param("payload",file.payload().toString()).update();
        String book=db.sql("""
            INSERT INTO grammar.books(id,import_source_id,slug,title,subtitle,level_code,description,position,cover_url,premium,source_lesson_count,free_lesson_slug)
            VALUES(:id,:source,:slug,:title,:subtitle,:level,:description,:position,:cover,:premium,:count,:free)
            ON CONFLICT(slug) DO UPDATE SET title=EXCLUDED.title,subtitle=EXCLUDED.subtitle,level_code=EXCLUDED.level_code,
                description=EXCLUDED.description,position=EXCLUDED.position,cover_url=EXCLUDED.cover_url,premium=EXCLUDED.premium,
                source_lesson_count=EXCLUDED.source_lesson_count,free_lesson_slug=EXCLUDED.free_lesson_slug,updated_at=now()
            WHERE grammar.books.import_source_id=EXCLUDED.import_source_id RETURNING id
            """).param("id",id()).param("source",source).param("slug",b.path("slug").asText()).param("title",b.path("title").asText())
            .param("subtitle",optional(b,"subtitle",10000),Types.VARCHAR).param("level",b.path("level").asText()).param("description",optional(b,"description",50000),Types.VARCHAR)
            .param("position",position(b)).param("cover",url(b,"cover"),Types.VARCHAR).param("premium",b.path("premium").asBoolean())
            .param("count",content.lessons().size()).param("free",optional(b,"freeLessonSlug",150),Types.VARCHAR).query(String.class).single();
        int patterns=0,details=0,examples=0,exercises=0;
        for (Lesson lesson : content.lessons()) {
            JsonNode l=lesson.header();
            String lessonId=db.sql("""
                INSERT INTO grammar.lessons(id,book_id,slug,title_vi,title_en,topic_vi,available,position,source_pattern_count)
                VALUES(:id,:book,:slug,:vi,:en,:topic,:available,:position,:count)
                ON CONFLICT(book_id,slug) DO UPDATE SET title_vi=EXCLUDED.title_vi,title_en=EXCLUDED.title_en,topic_vi=EXCLUDED.topic_vi,
                    available=EXCLUDED.available,position=EXCLUDED.position,source_pattern_count=EXCLUDED.source_pattern_count,updated_at=now()
                RETURNING id
                """).param("id",id()).param("book",book).param("slug",l.path("slug").asText()).param("vi",l.path("titleVi").asText())
                .param("en",optional(l,"titleEn",10000),Types.VARCHAR).param("topic",optional(l,"topicVi",10000),Types.VARCHAR)
                .param("available",l.path("available").asBoolean()).param("position",position(l)).param("count",lesson.patterns().size()).query(String.class).single();
            for (Pattern pattern : lesson.patterns()) {
                JsonNode p=pattern.header(),detail=pattern.detail();boolean complete=detail!=null;
                String patternId=db.sql("""
                    INSERT INTO grammar.patterns(id,lesson_id,source_id,slug,position,structure,short_meaning,definition,scope,note,details_loaded)
                    VALUES(:id,:lesson,:external,:slug,:position,:structure,:meaning,:definition,:scope,:note,:complete)
                    ON CONFLICT(lesson_id,source_id) DO UPDATE SET slug=EXCLUDED.slug,position=EXCLUDED.position,structure=EXCLUDED.structure,
                        short_meaning=EXCLUDED.short_meaning,definition=EXCLUDED.definition,
                        scope=CASE WHEN EXCLUDED.details_loaded THEN EXCLUDED.scope ELSE grammar.patterns.scope END,
                        note=CASE WHEN EXCLUDED.details_loaded THEN EXCLUDED.note ELSE grammar.patterns.note END,
                        details_loaded=grammar.patterns.details_loaded OR EXCLUDED.details_loaded,updated_at=now() RETURNING id
                    """).param("id",id()).param("lesson",lessonId).param("external",external(p)).param("slug",p.path("slug").asText()).param("position",position(p))
                    .param("structure",p.path("structure").asText()).param("meaning",p.path("shortMeaning").asText()).param("definition",p.path("definition").asText())
                    .param("scope",complete ? optional(detail,"scope",100000) : null,Types.VARCHAR).param("note",complete ? optional(detail,"note",100000) : null,Types.VARCHAR)
                    .param("complete",complete).query(String.class).single();
                String first=null;
                for (JsonNode example : pattern.examples()) {
                    String exampleId=db.sql("""
                        INSERT INTO grammar.examples(id,pattern_id,source_id,position,example_en,example_vi,audio_url,audio_url_female)
                        VALUES(:id,:pattern,:external,:position,:en,:vi,:audio,:female)
                        ON CONFLICT(pattern_id,source_id) DO UPDATE SET position=EXCLUDED.position,example_en=EXCLUDED.example_en,
                            example_vi=EXCLUDED.example_vi,audio_url=EXCLUDED.audio_url,audio_url_female=EXCLUDED.audio_url_female RETURNING id
                        """).param("id",id()).param("pattern",patternId).param("external",external(example)).param("position",position(example))
                        .param("en",example.path("examEn").asText()).param("vi",example.path("examVi").asText())
                        .param("audio",url(example,"audioUrl"),Types.VARCHAR).param("female",url(example,"audioUrlFemale"),Types.VARCHAR).query(String.class).single();
                    if (external(example).equals(external(p.path("firstExample")))) first=exampleId;
                    examples++;
                }
                require(first!=null,"First example was not imported");
                db.sql("UPDATE grammar.patterns SET first_example_id=:first WHERE id=:id").param("first",first).param("id",patternId).update();
                for (JsonNode exercise : pattern.exercises()) {
                    db.sql("""
                        INSERT INTO grammar.exercises(id,pattern_id,source_id,direction,position,sentence_en,sentence_vi,hint)
                        VALUES(:id,:pattern,:external,:direction,:position,:en,:vi,:hint)
                        ON CONFLICT(pattern_id,source_id) DO UPDATE SET direction=EXCLUDED.direction,position=EXCLUDED.position,
                            sentence_en=EXCLUDED.sentence_en,sentence_vi=EXCLUDED.sentence_vi,hint=EXCLUDED.hint
                        """).param("id",id()).param("pattern",patternId).param("external",external(exercise)).param("direction",exercise.path("direction").asText())
                        .param("position",position(exercise)).param("en",exercise.path("exeEn").asText()).param("vi",exercise.path("exeVi").asText())
                        .param("hint",optional(exercise,"hint",50000),Types.VARCHAR).update();exercises++;
                }
                patterns++;if (complete) details++;
            }
        }
        return new Result(b.path("slug").asText(),content.files().size(),content.lessons().size(),patterns,details,examples,exercises,content.duplicateDetails());
    }
    private static String id() {return UlidCreator.getMonotonicUlid().toString();}
}
