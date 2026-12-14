package com.tomtoeic.dictionary;
import java.util.*;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import org.springframework.http.HttpStatus;
import com.tomtoeic.vocabulary.VocabularyQueryService;
import static com.tomtoeic.dictionary.DictionaryModels.*;
@Service @Transactional(readOnly=true,timeout=2)
public class DictionaryLookupService {
 private final JdbcClient db;private final VocabularyQueryService words;
 public DictionaryLookupService(JdbcClient db,VocabularyQueryService words){this.db=db;this.words=words;}
 public record Row(String id,String term,String ipaUs,String ipaUk,String part,String meaning,String exampleEn,String exampleVi,String source,String level,String collection,String sourceName,String sourceUrl,String license){}
 static ResponseStatusException bad(String reason){return new ResponseStatusException(HttpStatus.BAD_REQUEST,reason);}
 static String escape(String v){return v.replace("!","!!").replace("%","!%").replace("_","!_");}
 private static String selectionSql(String direction,boolean prefix){
  boolean reverse=direction.equals("vi_to_en");String col=reverse?"meaning_lower":"term_lower";
  String publicWhere=reverse?"lower(w.meaning_vi) LIKE :pattern ESCAPE '!'":prefix?"lower(trim(w.term)) LIKE :pattern ESCAPE '!'":"lower(trim(w.term)) IN (:candidates)";
  String externalWhere=reverse?"lower(meaning_vi) LIKE :pattern ESCAPE '!'":prefix?"headword_lower LIKE :pattern ESCAPE '!'":"headword_lower IN (:candidates)";
  String sql="""
   SELECT id,term,ipa_us,ipa_uk,part,meaning,example_en,example_vi,source,level,collection,source_name,source_url,license FROM (
    SELECT w.id,w.term,coalesce(w.ipa_us,w.reading) AS ipa_us,w.ipa_uk,w.part_of_speech AS part,w.meaning_vi AS meaning,w.example_en,w.example_vi,'tomtoeic' AS source,
      CAST(NULL AS varchar) AS level,
      CAST(NULL AS varchar) AS collection,
      CAST(NULL AS varchar) AS source_name,CAST(NULL AS varchar) AS source_url,CAST(NULL AS varchar) AS license,lower(trim(w.term)) AS term_lower,lower(w.meaning_vi) AS meaning_lower
    FROM vocabulary.words w WHERE EXISTS(SELECT 1 FROM vocabulary.unit_words u WHERE u.word_id=w.id) AND (%s
    )
    UNION ALL
    SELECT id,headword,ipa_us,ipa_uk,part_of_speech,meaning_vi,example_en,example_vi,'dict',NULL,NULL,source_name,source_url,license,headword_lower,lower(meaning_vi) FROM dictionary.entries WHERE (%s
    )
   ) d ORDER BY CASE WHEN %s=:q THEN 0 WHEN term_lower IN (:candidates) THEN 1 ELSE 2 END,CASE WHEN source='tomtoeic' THEN 0 ELSE 1 END,length(term),term,id LIMIT :limit
   """.formatted(publicWhere,externalWhere,col);
  return sql;
 }
 private List<Row> selectRows(String q,List<String> candidates,String direction,int limit,boolean prefix){
  boolean reverse=direction.equals("vi_to_en");String sql=selectionSql(direction,prefix);
  return db.sql(sql).param("q",q).param("candidates",candidates).param("pattern",reverse?"%"+escape(q)+"%":escape(q)+"%").param("limit",limit).query(Row.class).list();
 }
 public Lookup lookup(String query,String dir,int limit,String user){
  if(query==null||query.isBlank()||query.length()>160||limit<1||limit>8||!Set.of("auto","en_to_vi","vi_to_en").contains(dir))throw bad("q1..160, dir auto/en_to_vi/vi_to_en, limit1..8 required.");
  String q=EnglishCandidates.normalize(query);String direction=dir.equals("auto")?(q.matches(".*[\\p{L}&&[^a-zA-Z]].*")?"vi_to_en":"en_to_vi"):dir;
  if(direction.equals("vi_to_en")&&q.length()<2)throw bad("Vietnamese reverse lookup needs at least 2 characters.");
  List<String> candidates=direction.equals("en_to_vi")?EnglishCandidates.of(q):List.of(q);
  var rows=selectRows(q,candidates,direction,limit,false);
  if(rows.isEmpty()&&direction.equals("en_to_vi"))rows=selectRows(q,candidates,direction,limit,true);
  record BookMeta(String wordId,String level,String collection){}
  Map<String,BookMeta> books=new HashMap<>();var publicIds=rows.stream().filter(r->r.source().equals("tomtoeic")).map(Row::id).toList();
  if(!publicIds.isEmpty())db.sql("SELECT u.word_id,b.level_code AS level,c.code AS collection FROM vocabulary.unit_words u JOIN vocabulary.units un ON un.id=u.unit_id JOIN vocabulary.books b ON b.id=un.book_id JOIN vocabulary.collections c ON c.id=b.collection_id WHERE u.word_id IN (:ids) ORDER BY u.word_id,b.level_code,c.code,b.id,u.unit_id,u.id").param("ids",publicIds).query(BookMeta.class).list().forEach(b->books.putIfAbsent(b.wordId(),b));
  List<Entry> entries=new ArrayList<>();for(var r:rows){var w=r.source().equals("tomtoeic")?words.word(r.id()):null;Boolean known=null,saved=null;
   if(user!=null){known=r.source().equals("tomtoeic")&&db.sql("SELECT count(*) FROM vocabulary.word_learning_state WHERE user_id=:u AND word_id=:w AND known=true").param("u",user).param("w",r.id()).query(Long.class).single()>0;
    saved=db.sql("SELECT count(*) FROM dictionary.save_receipts s JOIN vocabulary.notebook_words nw ON nw.notebook_id=s.notebook_id AND nw.word_id=s.word_id JOIN vocabulary.notebooks n ON n.id=nw.notebook_id WHERE s.user_id=:u AND n.owner_user_id=:u AND s.source=:source AND s.entry_id=:entry").param("u",user).param("source",r.source()).param("entry",r.id()).query(Long.class).single()>0;}
   entries.add(new Entry(r.id(),w==null?null:r.id(),r.source(),r.term(),r.ipaUs(),r.ipaUk(),r.part(),r.meaning(),w==null?List.of():w.additionalMeanings(),r.exampleEn(),r.exampleVi(),w==null?List.of():w.audio(),books.containsKey(r.id())?books.get(r.id()).level():null,books.containsKey(r.id())?books.get(r.id()).collection():null,saved,known,r.sourceName(),r.sourceUrl(),r.license()));}
  String lemma=rows.stream().anyMatch(r->EnglishCandidates.normalize(r.term()).equals(q))?null:rows.stream().map(Row::term).map(EnglishCandidates::normalize).filter(v->!v.equals(q)&&candidates.contains(v)).findFirst().orElse(null);
  return new Lookup(query,lemma,direction,entries);
 }
}
