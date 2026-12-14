package com.tomtoeic.dictionary;
import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import com.tomtoeic.common.DatabaseDialect;
import java.nio.file.*;
import java.util.*;
import java.net.URI;
import org.springframework.stereotype.Service;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
@Service
public class DictionaryCorpusImporter {
 private final JdbcClient db;private final JdbcTemplate jdbc;private final ObjectMapper json;private final boolean pg;
 public DictionaryCorpusImporter(JdbcClient db,javax.sql.DataSource ds,ObjectMapper json,DatabaseDialect dialect){this.db=db;this.jdbc=ds==null?null:new JdbcTemplate(ds);this.json=json;this.pg=dialect!=null&&dialect.postgres();}
 static String text(JsonNode n,String key,int max,boolean required){var v=n.get(key);if(v==null||v.isNull()){if(required)throw new IllegalArgumentException("Missing "+key);return null;}if(!v.isTextual()||v.asText().length()>max||required&&v.asText().isBlank()||v.asText().contains("<")||v.asText().contains(">"))throw new IllegalArgumentException("Invalid "+key);return v.asText().strip();}
 static String url(JsonNode n,String key){String v=text(n,key,1000,true);URI u=URI.create(v);if(!"https".equals(u.getScheme())||u.getHost()==null||u.getUserInfo()!=null)throw new IllegalArgumentException("HTTPS source URL required");return v;}
 public JsonNode validate(Path file)throws Exception{if(Files.size(file)>150000000)throw new IllegalArgumentException("Corpus exceeds150MB");var n=json.readTree(Files.readAllBytes(file));validate(n);return n;}
 public void validate(JsonNode n){if(n.path("schemaVersion").asInt()!=1)throw new IllegalArgumentException("schemaVersion1 required");text(n,"sourceName",120,true);url(n,"sourceUrl");text(n,"license",160,true);text(n,"attribution",3000,true);if(!n.path("sourceChecksum").asText().matches("[0-9a-f]{64}"))throw new IllegalArgumentException("Source SHA256 required");var entries=n.path("entries");if(!entries.isArray()||entries.isEmpty()||entries.size()>150000)throw new IllegalArgumentException("entries1..150000 required");Set<String> seen=new HashSet<>();for(var e:entries){String word=text(e,"headword",120,true),pos=text(e,"partOfSpeech",70,true);text(e,"meaningVi",250,true);text(e,"ipaUs",100,false);text(e,"ipaUk",100,false);text(e,"exampleEn",500,false);text(e,"exampleVi",500,false);url(e,"sourceUrl");if(!seen.add(EnglishCandidates.normalize(word)+"|"+pos))throw new IllegalArgumentException("Duplicate headword/POS");}}
 @Transactional public int importBundle(JsonNode n){validate(n);String source=n.path("sourceName").asText(),license=n.path("license").asText(),hash=n.path("sourceChecksum").asText();List<Object[]> batch=new ArrayList<>();for(var e:n.path("entries")){String word=e.path("headword").asText(),lower=EnglishCandidates.normalize(word),pos=e.path("partOfSpeech").asText();Object[] row={UlidCreator.getMonotonicUlid().toString(),word,lower,text(e,"ipaUs",100,false),text(e,"ipaUk",100,false),pos,e.path("meaningVi").asText(),text(e,"exampleEn",500,false),text(e,"exampleVi",500,false),source,e.path("sourceUrl").asText(),license,hash};batch.add(row);}
  if(pg){String sql="INSERT INTO dictionary.entries(id,headword,headword_lower,ipa_us,ipa_uk,part_of_speech,meaning_vi,example_en,example_vi,source_name,source_url,license,source_checksum) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?) ON CONFLICT(source_name,headword_lower,part_of_speech) DO UPDATE SET headword=EXCLUDED.headword,ipa_us=EXCLUDED.ipa_us,ipa_uk=EXCLUDED.ipa_uk,meaning_vi=EXCLUDED.meaning_vi,example_en=EXCLUDED.example_en,example_vi=EXCLUDED.example_vi,source_url=EXCLUDED.source_url,license=EXCLUDED.license,source_checksum=EXCLUDED.source_checksum";for(int i=0;i<batch.size();i+=500)jdbc.batchUpdate(sql,batch.subList(i,Math.min(i+500,batch.size())));}
  else for(var a:batch){var old=db.sql("SELECT id FROM dictionary.entries WHERE source_name=:s AND headword_lower=:h AND part_of_speech=:p").param("s",source).param("h",a[2]).param("p",a[5]).query(String.class).optional();if(old.isPresent()){jdbc.update("UPDATE dictionary.entries SET headword=?,meaning_vi=?,ipa_us=?,ipa_uk=?,example_en=?,example_vi=?,source_url=?,license=?,source_checksum=? WHERE id=?",a[1],a[6],a[3],a[4],a[7],a[8],a[10],a[11],a[12],old.get());}else jdbc.update("INSERT INTO dictionary.entries(id,headword,headword_lower,ipa_us,ipa_uk,part_of_speech,meaning_vi,example_en,example_vi,source_name,source_url,license,source_checksum) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",a);}
  return batch.size();
 }
}
