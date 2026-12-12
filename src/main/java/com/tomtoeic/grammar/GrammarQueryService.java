package com.tomtoeic.grammar;

import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.grammar.GrammarModels.*;

@Service
@Transactional(readOnly=true)
public class GrammarQueryService {
    private final JdbcClient db;
    public GrammarQueryService(JdbcClient db) {this.db=db;}
    private static final String BOOK_SQL="""
        SELECT id,slug,title,subtitle,level_code AS level,description,position,cover_url,premium,free_lesson_slug,
               source_lesson_count,loaded_lesson_count AS lesson_count,loaded_pattern_count AS pattern_count,detailed_pattern_count
        FROM grammar.book_catalog
        """;
    private static final String LESSON_SQL="""
        SELECT l.id,l.book_id,l.slug,l.title_vi,l.title_en,l.topic_vi,l.available,l.position,l.source_pattern_count,
               (SELECT count(*) FROM grammar.patterns p WHERE p.lesson_id=l.id) AS pattern_count,
               (SELECT count(*) FROM grammar.patterns p WHERE p.lesson_id=l.id AND p.details_loaded) AS detailed_pattern_count
        FROM grammar.lessons l JOIN grammar.books b ON b.id=l.book_id
        """;
    private static final String PATTERN_SQL="""
        SELECT p.id,p.lesson_id,p.slug,p.position,p.structure,p.short_meaning,p.definition,p.scope,p.note,p.details_loaded,
               (SELECT count(*) FROM grammar.examples e WHERE e.pattern_id=p.id) AS example_count,
               (SELECT count(*) FROM grammar.exercises e WHERE e.pattern_id=p.id) AS exercise_count,p.first_example_id
        FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id JOIN grammar.books b ON b.id=l.book_id
        """;
    private static final String EXAMPLE_SQL="SELECT id,pattern_id,position,example_en,example_vi,audio_url,audio_url_female FROM grammar.examples";
    public List<Book> books() {return hydrateBooks(db.sql(BOOK_SQL+" ORDER BY position,id").query(BookRow.class).list());}
    public Book book(String slug) {return hydrateBooks(List.of(db.sql(BOOK_SQL+" WHERE slug=:slug").param("slug",slug).query(BookRow.class).optional().orElseThrow(GrammarQueryService::missing))).getFirst();}
    private List<Book> hydrateBooks(List<BookRow> rows) {
        if(rows.isEmpty()) return List.of();
        Map<String,List<ProgressLesson>> metadata=new HashMap<>();
        db.sql("""
            SELECT l.book_id,l.id,count(p.id) AS pattern_count
            FROM grammar.lessons l LEFT JOIN grammar.patterns p ON p.lesson_id=l.id
            WHERE l.book_id IN (:books)
            GROUP BY l.id,l.book_id,l.position ORDER BY l.position,l.id
            """).param("books",rows.stream().map(BookRow::id).toList()).query((rs,i)->{
                metadata.computeIfAbsent(rs.getString("book_id"),key->new ArrayList<>())
                    .add(new ProgressLesson(rs.getString("id"),rs.getLong("pattern_count")));
                return true;
            }).list();
        return rows.stream().map(b->new Book(b.id(),b.slug(),b.title(),b.subtitle(),b.level(),b.description(),b.position(),
            b.coverUrl(),b.premium(),b.freeLessonSlug(),b.sourceLessonCount(),b.lessonCount(),b.patternCount(),b.detailedPatternCount(),
            List.copyOf(metadata.getOrDefault(b.id(),List.of())))).toList();
    }
    public List<Lesson> lessons(String book) {
        book(book);
        return db.sql(LESSON_SQL+" WHERE b.slug=:book ORDER BY l.position,l.id").param("book",book).query(Lesson.class).list();
    }
    public Lesson lesson(String book,String slug) {
        return db.sql(LESSON_SQL+" WHERE b.slug=:book AND l.slug=:slug").param("book",book).param("slug",slug).query(Lesson.class).optional().orElseThrow(GrammarQueryService::missing);
    }
    public List<Pattern> patterns(String book,String lesson) {
        lesson(book,lesson);
        return hydrate(db.sql(PATTERN_SQL+" WHERE b.slug=:book AND l.slug=:lesson ORDER BY p.position,p.id").param("book",book).param("lesson",lesson).query(PatternRow.class).list());
    }
    public Pattern pattern(String book,String lesson,String slug) {return hydrate(List.of(patternRow(book,lesson,slug))).getFirst();}
    private PatternRow patternRow(String book,String lesson,String slug) {
        return db.sql(PATTERN_SQL+" WHERE b.slug=:book AND l.slug=:lesson AND p.slug=:slug")
            .param("book",book).param("lesson",lesson).param("slug",slug).query(PatternRow.class).optional().orElseThrow(GrammarQueryService::missing);
    }
    private List<Pattern> hydrate(List<PatternRow> rows) {
        if (rows.isEmpty()) return List.of();
        List<String> ids=rows.stream().map(PatternRow::firstExampleId).filter(Objects::nonNull).toList();
        Map<String,Example> examples=new HashMap<>();
        if (!ids.isEmpty()) db.sql(EXAMPLE_SQL+" WHERE id IN (:ids)").param("ids",ids).query(Example.class).list().forEach(e -> examples.put(e.id(),e));
        return rows.stream().map(p -> new Pattern(p.id(),p.lessonId(),p.slug(),p.position(),p.structure(),p.shortMeaning(),p.definition(),p.scope(),p.note(),p.detailsLoaded(),p.exampleCount(),p.exerciseCount(),examples.get(p.firstExampleId()))).toList();
    }
    public List<Example> examples(String book,String lesson,String pattern) {
        PatternRow row=patternRow(book,lesson,pattern);
        return db.sql(EXAMPLE_SQL+" WHERE pattern_id=:id ORDER BY position,id").param("id",row.id()).query(Example.class).list();
    }
    public Page<Exercise> exercises(String book,String lesson,String pattern,int page,int size,String direction) {
        if (page<0 || size<1 || size>200) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"page >= 0; size từ 1 đến 200.");
        if (direction!=null && !Set.of("en_to_vi","vi_to_en").contains(direction)) throw new ResponseStatusException(HttpStatus.BAD_REQUEST,"direction phải là en_to_vi hoặc vi_to_en.");
        PatternRow row=patternRow(book,lesson,pattern);
        String from=" FROM grammar.exercises WHERE pattern_id=:id"+(direction==null ? "" : " AND direction=:direction");
        JdbcClient.StatementSpec count=db.sql("SELECT count(*)"+from).param("id",row.id());
        JdbcClient.StatementSpec query=db.sql("SELECT id,pattern_id,direction,position,sentence_en,sentence_vi,hint"+from+" ORDER BY direction,position,id LIMIT :size OFFSET :offset")
            .param("id",row.id()).param("size",size).param("offset",(long)page*size);
        if (direction!=null) {count.param("direction",direction);query.param("direction",direction);}
        return new Page<>(query.query(Exercise.class).list(),page,size,count.query(Long.class).single());
    }
    private static ResponseStatusException missing() {return new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy nội dung ngữ pháp.");}
}
