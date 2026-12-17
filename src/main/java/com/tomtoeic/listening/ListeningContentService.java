package com.tomtoeic.listening;

import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.listening.ListeningModels.*;

@Service
@Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class ListeningContentService {
    private final JdbcClient db;
    private final ObjectMapper json;
    public ListeningContentService(JdbcClient db,ObjectMapper json) {this.db=db;this.json=json;}
    // Only published book membership with real example text and example audio is eligible.
    private static final String ELIGIBLE="""
        EXISTS(SELECT 1 FROM vocabulary.unit_words uw JOIN vocabulary.words w ON w.id=uw.word_id
        JOIN vocabulary.word_audio a ON a.word_id=w.id AND a.audio_kind='EXAMPLE'
        WHERE uw.unit_id=u.id AND length(trim(coalesce(w.example_en,'')))>0
        AND length(w.example_en)<=2000 AND length(trim(a.audio_url))>0)
        """;
    public List<Channel> channels() {
        return db.sql("""
            SELECT c.id,c.code,c.title,(SELECT count(*) FROM vocabulary.units u JOIN vocabulary.books b ON b.id=u.book_id
            WHERE b.collection_id=c.id AND
            """+ELIGIBLE+"""
            ) AS lesson_count FROM vocabulary.collections c WHERE EXISTS(SELECT 1 FROM vocabulary.books b
            JOIN vocabulary.units u ON u.book_id=b.id WHERE b.collection_id=c.id AND
            """+ELIGIBLE+") ORDER BY c.sort_order,c.id").query(Channel.class).list();
    }
    public Page<Lesson> lessons(String channel,String level,String q,int page,int size) {
        if (page<0 || size<1 || size>100 || q.length()>120) throw bad("page >= 0; size 1..100; q tối đa 120 ký tự.");
        if (channel!=null && !Set.of("TOEIC","IELTS").contains(channel)) throw bad("channel phải là TOEIC hoặc IELTS.");
        if (level!=null && !Set.of("A1","A2","B1","B2","C1","C2").contains(level)) throw bad("Cấp độ không hợp lệ.");
        String from=" FROM vocabulary.units u JOIN vocabulary.books b ON b.id=u.book_id JOIN vocabulary.collections c ON c.id=b.collection_id WHERE "+ELIGIBLE;
        if (channel!=null) from+=" AND c.code=:channel";
        if (level!=null) from+=" AND b.level_code=:level";
        from+=" AND lower(u.title) LIKE :q ESCAPE '!'";
        String search="%"+q.strip().toLowerCase(Locale.ROOT).replace("!","!!").replace("%","!%").replace("_","!_")+"%";
        var count=db.sql("SELECT count(*)"+from).param("q",search);
        var query=db.sql("SELECT u.id,u.slug,u.title,c.code AS channel,b.level_code AS level,b.slug AS book_slug"+from+" ORDER BY c.sort_order,b.sort_order,u.sort_order,u.id LIMIT :size OFFSET :offset")
            .param("q",search).param("size",size).param("offset",(long)page*size);
        if (channel!=null) {count.param("channel",channel);query.param("channel",channel);}
        if (level!=null) {count.param("level",level);query.param("level",level);}
        long total = count.query(Long.class).single();
        List<LessonRow> lessonRows = query.query(LessonRow.class).list();
        if (lessonRows.isEmpty()) {
            return new Page<>(List.of(), page, size, total);
        }

        // Batch-fetch segments, audios, and prepared words across all lessons on the page (eliminates 4*N N+1 queries).
        List<String> unitIds = lessonRows.stream().map(LessonRow::id).toList();
        record UnitSegmentRow(String unitId, String id, int position, String textEn, String textVi) {}
        var allSegmentRows = db.sql("""
            SELECT uw.unit_id, w.id, uw.sort_order AS position, w.example_en AS text_en, w.example_vi AS text_vi
            FROM vocabulary.unit_words uw JOIN vocabulary.words w ON w.id=uw.word_id
            WHERE uw.unit_id IN (:unitIds) AND length(trim(coalesce(w.example_en,'')))>0 AND length(w.example_en)<=2000
            AND EXISTS(SELECT 1 FROM vocabulary.word_audio a WHERE a.word_id=w.id AND a.audio_kind='EXAMPLE' AND length(trim(a.audio_url))>0)
            ORDER BY uw.unit_id, uw.sort_order, uw.id
            """).param("unitIds", unitIds).query(UnitSegmentRow.class).list();

        Map<String, List<SegmentRow>> segmentsByUnit = new HashMap<>();
        Set<String> allWordIds = new LinkedHashSet<>();
        for (var r : allSegmentRows) {
            segmentsByUnit.computeIfAbsent(r.unitId(), k -> new ArrayList<>())
                .add(new SegmentRow(r.id(), r.position(), r.textEn(), r.textVi()));
            allWordIds.add(r.id());
        }

        Map<String, List<Audio>> audiosByWord = new HashMap<>();
        Map<String, List<List<String>>> preparedByWord = new HashMap<>();
        if (!allWordIds.isEmpty()) {
            List<String> wordIdList = List.copyOf(allWordIds);
            var audios = db.sql("SELECT word_id,id,audio_url AS url,voice_gender AS gender,locale FROM vocabulary.word_audio WHERE word_id IN (:ids) AND audio_kind='EXAMPLE' AND length(trim(audio_url))>0 ORDER BY word_id,voice_gender,locale,id")
                .param("ids", wordIdList).query(AudioRow.class).list();
            for (var a : audios) {
                audiosByWord.computeIfAbsent(a.wordId(), k -> new ArrayList<>())
                    .add(new Audio(a.id(), a.url(), a.gender(), a.locale()));
            }
            var preparedRows = db.sql("SELECT word_id,source_text,words_json FROM listening.audio_segment_words WHERE word_id IN (:ids) ORDER BY word_id")
                .param("ids", wordIdList)
                .query((rs, i) -> List.of(rs.getString("word_id"), rs.getString("source_text"), rs.getString("words_json")))
                .list();
            for (var p : preparedRows) {
                preparedByWord.computeIfAbsent(p.get(0), k -> new ArrayList<>()).add(p);
            }
        }

        List<Lesson> summaries = new ArrayList<>(lessonRows.size());
        for (LessonRow lesson : lessonRows) {
            List<SegmentRow> rows = segmentsByUnit.getOrDefault(lesson.id(), List.of());
            List<Segment> segments = new ArrayList<>(rows.size());
            TreeSet<String> lessonWordIds = new TreeSet<>();
            for (int i = 0; i < rows.size(); i++) {
                String wordId = rows.get(i).id();
                lessonWordIds.add(wordId);
                segments.add(new Segment(wordId, i, List.copyOf(audiosByWord.getOrDefault(wordId, List.of()))));
            }
            List<List<String>> prepared = new ArrayList<>();
            for (String wordId : lessonWordIds) {
                List<List<String>> entries = preparedByWord.get(wordId);
                if (entries != null) prepared.addAll(entries);
            }
            Content built = new Content(lesson, hash(List.of(rows, segments, prepared)), rows, List.copyOf(segments));
            summaries.add(summary(built));
        }
        return new Page<>(summaries, page, size, total);
    }
    public Content content(String id) {
        LessonRow lesson=db.sql("""
            SELECT u.id,u.slug,u.title,c.code AS channel,b.level_code AS level,b.slug AS book_slug
            FROM vocabulary.units u JOIN vocabulary.books b ON b.id=u.book_id JOIN vocabulary.collections c ON c.id=b.collection_id
            WHERE u.id=:id AND
            """+ELIGIBLE).param("id",id).query(LessonRow.class).optional().orElseThrow(ListeningContentService::missing);
        var rows=db.sql("""
            SELECT w.id,uw.sort_order AS position,w.example_en AS text_en,w.example_vi AS text_vi
            FROM vocabulary.unit_words uw JOIN vocabulary.words w ON w.id=uw.word_id
            WHERE uw.unit_id=:unit AND length(trim(coalesce(w.example_en,'')))>0 AND length(w.example_en)<=2000
            AND EXISTS(SELECT 1 FROM vocabulary.word_audio a WHERE a.word_id=w.id AND a.audio_kind='EXAMPLE' AND length(trim(a.audio_url))>0)
            ORDER BY uw.sort_order,uw.id
            """).param("unit",id).query(SegmentRow.class).list();
        List<String> ids=rows.stream().map(SegmentRow::id).toList();
        var audios=db.sql("SELECT word_id,id,audio_url AS url,voice_gender AS gender,locale FROM vocabulary.word_audio WHERE word_id IN (:ids) AND audio_kind='EXAMPLE' AND length(trim(audio_url))>0 ORDER BY word_id,voice_gender,locale,id")
            .param("ids",ids).query(AudioRow.class).list();
        Map<String,List<Audio>> grouped=new HashMap<>();
        audios.forEach(a -> grouped.computeIfAbsent(a.wordId(),key -> new ArrayList<>()).add(new Audio(a.id(),a.url(),a.gender(),a.locale())));
        List<Segment> segments=new ArrayList<>();
        for (int i=0;i<rows.size();i++) segments.add(new Segment(rows.get(i).id(),i,List.copyOf(grouped.get(rows.get(i).id()))));
        var prepared=db.sql("SELECT word_id,source_text,words_json FROM listening.audio_segment_words WHERE word_id IN (:ids) ORDER BY word_id").param("ids",ids).query((rs,i)->List.of(rs.getString("word_id"),rs.getString("source_text"),rs.getString("words_json"))).list();
        return new Content(lesson,hash(List.of(rows,segments,prepared)),rows,List.copyOf(segments));
    }
    public Lesson summary(Content c) {
        var l=c.lesson();return new Lesson(l.id(),l.slug(),l.title(),l.channel(),l.level(),l.bookSlug(),c.rows().size(),new Media("audio_sentence"),new Capabilities(false,true,true,false),c.version());
    }
    public Detail detail(String id) {
        Content c=content(id);var l=summary(c);return new Detail(l.id(),l.slug(),l.title(),l.channel(),l.level(),l.bookSlug(),l.segmentCount(),l.media(),l.capabilities(),l.contentVersion(),c.segments());
    }
    public Reveal reveal(String lesson,String segment,String version) {
        var c=content(lesson);version(c,version);var s=segment(c,segment);return new Reveal(c.version(),s.textEn(),s.textVi(),words(s));
    }
    public Check check(String lesson,String segment,CheckInput input) {
        var c=content(lesson);version(c,input.contentVersion());var s=segment(c,segment);
        List<Token> diff;
        try {diff=DictationDiff.compare(s.textEn(),input.answer());}
        catch (IllegalArgumentException e) {throw bad(e.getMessage());}
        return new Check(c.version(),diff.stream().allMatch(t -> t.operation().equals("equal")),s.textEn(),s.textVi(),diff,words(s));
    }
    public List<ListeningWords.Word> words(SegmentRow row){
        String stored=db.sql("SELECT words_json FROM listening.audio_segment_words WHERE word_id=:id AND source_text=:text").param("id",row.id()).param("text",row.textEn()).query(String.class).optional().orElse(null);
        return new ListeningWords(json).parse(row.textEn(),stored,null,null);
    }
    static SegmentRow segment(Content c,String id) {return c.rows().stream().filter(s -> s.id().equals(id)).findFirst().orElseThrow(ListeningContentService::missing);}
    static void version(Content c,String version) {if (!c.version().equals(version)) throw conflict("Nội dung bài đã thay đổi. Tải lại bài học.");}
    String hash(Object value) {
        try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsString(value).getBytes(StandardCharsets.UTF_8)));}
        catch (Exception e) {throw new IllegalStateException("Cannot compute content version",e);}
    }
    static ResponseStatusException missing() {return new ResponseStatusException(HttpStatus.NOT_FOUND,"Không tìm thấy bài nghe hoặc câu trong bài.");}
    static ResponseStatusException bad(String text) {return new ResponseStatusException(HttpStatus.BAD_REQUEST,text);}
    static ResponseStatusException conflict(String text) {return new ResponseStatusException(HttpStatus.CONFLICT,text);}
}
