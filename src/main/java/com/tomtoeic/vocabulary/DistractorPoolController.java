package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import jakarta.servlet.http.HttpServletResponse;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@RestController
@RequestMapping("/api/vocabulary")
public class DistractorPoolController {
    private final Pool pool;
    public DistractorPoolController(Pool pool) {this.pool=pool;}
    @GetMapping("/books/{book}/units/{unit}/distractor-pool")
    public List<Candidate> candidates(@PathVariable String book,@PathVariable String unit,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");return pool.candidates(book,unit);
    }
    public record Confusion(String wordId,String confusedWordId,long count) {}
    @GetMapping("/me/units/{unit}/confusions")
    public List<Confusion> confusions(@PathVariable String unit,@org.springframework.security.core.annotation.AuthenticationPrincipal org.springframework.security.oauth2.jwt.Jwt jwt,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");return pool.confusions(jwt.getSubject(),unit);
    }
    public record Row(String id,String term,String part,String ipa,String meaning,String bookId) {}
    public record Candidate(String id,String term,String part,String ipa,String meaning,List<AdditionalMeaning> additionalMeanings) {}
    @Service @Transactional(readOnly=true)
    public static class Pool {
        private final JdbcClient db;private final VocabularyQueryService queries;private final ObjectMapper json;
        @Autowired public Pool(JdbcClient db,VocabularyQueryService queries,ObjectMapper json) {this.db=db;this.queries=queries;this.json=json;}
        public Pool(JdbcClient db,VocabularyQueryService queries) {this(db,queries,new ObjectMapper());}
        public List<Candidate> candidates(String slug,String unitSlug) {
            var book=queries.book(slug);var unit=queries.unit(slug,unitSlug);
            var levels=List.of("A1","A2","B1","B2","C1","C2");int level=levels.indexOf(book.level());
            List<String> adjacent=level<0?List.of(book.level()):levels.subList(Math.max(0,level-1),Math.min(levels.size(),level+2));
            // Public catalog only. Exclude target membership even if a word also belongs to another unit.
            var rows=db.sql("""
                SELECT DISTINCT w.id,w.term,w.part_of_speech AS part,coalesce(w.reading,w.ipa_us,w.ipa_uk) AS ipa,w.meaning_vi AS meaning,b.id AS book_id
                FROM vocabulary.words w JOIN vocabulary.unit_words uw ON uw.word_id=w.id
                JOIN vocabulary.units u ON u.id=uw.unit_id JOIN vocabulary.books b ON b.id=u.book_id
                JOIN vocabulary.collections c ON c.id=b.collection_id
                WHERE c.code=:collection AND (b.id=:book OR b.level_code IN (:levels))
                AND NOT EXISTS(SELECT 1 FROM vocabulary.unit_words target WHERE target.word_id=w.id AND target.unit_id=:unit)
                AND trim(w.term)<>'' AND trim(w.meaning_vi)<>''
                ORDER BY b.id,w.id
                """).param("collection",book.collection()).param("book",book.id()).param("levels",adjacent).param("unit",unit.id()).query(Row.class).list();
            Map<String,List<Row>> same=new TreeMap<>(),near=new TreeMap<>();Set<String> seen=new HashSet<>();
            // Same-book candidates take precedence within each POS bucket; adjacent levels fill shortages.
            for(boolean local:List.of(true,false)) for(var row:rows) if(row.bookId().equals(book.id())==local && seen.add(row.id()))
                (local?same:near).computeIfAbsent(pos(row.part()),k -> new ArrayList<>()).add(row);
            Map<String,Deque<Row>> buckets=new TreeMap<>();Set<String> tags=new TreeSet<>(same.keySet());tags.addAll(near.keySet());
            for(String tag:tags) {
                var a=same.getOrDefault(tag,new ArrayList<>());var b=near.getOrDefault(tag,new ArrayList<>());
                Collections.shuffle(a,new Random((unit.id()+tag).hashCode()));Collections.shuffle(b,new Random((unit.id()+tag+"near").hashCode()));
                var queue=new ArrayDeque<Row>();queue.addAll(a);queue.addAll(b);buckets.put(tag,queue);
            }
            List<Row> chosen=new ArrayList<>();boolean added=true;
            while(chosen.size()<120 && added) {added=false;for(var bucket:buckets.values()) if(!bucket.isEmpty() && chosen.size()<120) {chosen.add(bucket.removeFirst());added=true;}}
            if(chosen.isEmpty()) return List.of();
            Map<String,List<AdditionalMeaning>> meanings=new HashMap<>();
            db.sql("SELECT id,word_id,part_of_speech,meaning_vi FROM vocabulary.word_additional_meanings WHERE word_id IN (:ids) ORDER BY sort_order,id")
                .param("ids",chosen.stream().map(Row::id).toList()).query((rs,i) -> {meanings.computeIfAbsent(rs.getString("word_id"),k -> new ArrayList<>()).add(new AdditionalMeaning(rs.getString("id"),rs.getString("part_of_speech"),rs.getString("meaning_vi")));return true;}).list();
            return chosen.stream().map(w -> new Candidate(w.id(),w.term(),w.part(),w.ipa(),w.meaning(),meanings.getOrDefault(w.id(),List.of()))).toList();
        }
        public List<Confusion> confusions(String user,String unit) {
            if(db.sql("SELECT count(*) FROM vocabulary.units WHERE id=:unit").param("unit",unit).query(Long.class).single()==0) throw VocabularyQueryService.missing();
            record Event(String contentId,String payload) {}
            var events=db.sql("""
                SELECT e.content_id,CAST(e.payload AS text) AS payload FROM analytics.learning_events e
                WHERE e.user_id=:user AND e.domain='VOCABULARY' AND e.is_correct=false
                AND EXISTS(SELECT 1 FROM vocabulary.unit_words uw WHERE uw.unit_id=:unit AND uw.word_id=e.content_id)
                ORDER BY e.occurred_at DESC,e.id DESC LIMIT 2000
                """).param("user",user).param("unit",unit).query(Event.class).list();
            Map<String,Long> counts=new TreeMap<>();
            for(var event:events) try {
                var payload=json.readTree(event.payload());if(payload.isTextual())payload=json.readTree(payload.asText());
                String id=payload.path("selectedOptionId").asText("");
                if(id.matches("[0-7][0-9A-HJKMNP-TV-Z]{25}") && !id.equals(event.contentId())) counts.merge(event.contentId()+":"+id,1L,Long::sum);
            } catch(com.fasterxml.jackson.core.JsonProcessingException ignored) { /* Old malformed telemetry is not a learner error. */ }
            return counts.entrySet().stream().map(e -> new Confusion(e.getKey().split(":")[0],e.getKey().split(":")[1],e.getValue()))
                .sorted(Comparator.comparingLong(Confusion::count).reversed().thenComparing(Confusion::wordId).thenComparing(Confusion::confusedWordId)).limit(240).toList();
        }
        static String pos(String raw) {
            if(raw==null)return "OTHER";String value=raw.toLowerCase(Locale.ROOT).replace(".","").split("[,;/]",2)[0].strip();
            return switch(value) {
                case "n","noun","danh từ" -> "NOUN";case "v","verb","động từ" -> "VERB";
                case "adj","adjective","tính từ" -> "ADJ";case "adv","adverb","trạng từ" -> "ADV";
                case "prep","preposition","giới từ" -> "PREP";case "conj","conjunction","liên từ" -> "CONJ";
                case "pron","pronoun","đại từ" -> "PRON";case "det","determiner","từ hạn định" -> "DET";
                case "phrv","phrasal verb","cụm động từ" -> "PHRASAL_VERB";case "idiom","thành ngữ" -> "IDIOM";
                case "interj","interjection","thán từ" -> "INTERJ";default -> "OTHER";
            };
        }
    }
}
