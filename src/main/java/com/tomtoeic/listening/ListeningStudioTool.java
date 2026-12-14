package com.tomtoeic.listening;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Offline prepare/export/import. No application, media fetch, AI or migration. */
public final class ListeningStudioTool {
    public static void main(String[] args)throws Exception{
        if(args.length<2||!Set.of("export","validate-audio","import-audio").contains(args[0]))throw new IllegalArgumentException("Use export outputFolder | validate-audio file | import-audio file.");
        var props=new Properties();try(var r=Files.newBufferedReader(Path.of(".env.local"),StandardCharsets.UTF_8)){props.load(r);}var ds=new DriverManagerDataSource(setting(props,"DB_URL"),setting(props,"DB_USERNAME"),setting(props,"DB_PASSWORD"));var db=JdbcClient.create(ds);var json=new ObjectMapper();var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));tx.setReadOnly(!args[0].equals("import-audio"));tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.execute(status->{try{
            if(args[0].equals("export")){
                Path out=Path.of(args[1]);Files.createDirectories(out);var lexicon=json.createObjectNode();lexicon.putObject("provenance").put("source","local vocabulary.words public book membership; existing imported source references").put("license","Existing project data; external upstream rights not re-verified. No CMU data included.");var entries=lexicon.putArray("entries");
                db.sql("SELECT w.term,w.ipa_us,w.ipa_uk,coalesce(w.ipa_us,w.ipa_uk,w.reading) AS ipa FROM vocabulary.words w WHERE EXISTS(SELECT 1 FROM vocabulary.unit_words u WHERE u.word_id=w.id) ORDER BY w.id").query((rs,i)->{String ipa=rs.getString("ipa");if(ipa!=null&&!ipa.isBlank())entries.addObject().put("term",rs.getString("term")).put("ipa",ipa).put("ipaUs",rs.getString("ipa_us")).put("ipaUk",rs.getString("ipa_uk"));return true;}).list();
                var source=json.createObjectNode().put("schemaVersion",1);var segments=source.putArray("segments");db.sql("SELECT w.id,w.example_en FROM vocabulary.words w WHERE EXISTS(SELECT 1 FROM vocabulary.unit_words u WHERE u.word_id=w.id) AND length(trim(coalesce(w.example_en,'')))>0 AND length(w.example_en)<=2000 AND EXISTS(SELECT 1 FROM vocabulary.word_audio a WHERE a.word_id=w.id AND a.audio_kind='EXAMPLE' AND length(trim(a.audio_url))>0) ORDER BY w.id").query((rs,i)->{segments.addObject().put("id",rs.getString("id")).put("textEn",rs.getString("example_en"));return true;}).list();
                Files.writeString(out.resolve("lexicon.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(lexicon),StandardCharsets.UTF_8);Files.writeString(out.resolve("audio.source.json"),json.writerWithDefaultPrettyPrinter().writeValueAsString(source),StandardCharsets.UTF_8);long lessons=db.sql("SELECT count(DISTINCT u.unit_id) FROM vocabulary.unit_words u JOIN vocabulary.words w ON w.id=u.word_id WHERE length(trim(coalesce(w.example_en,'')))>0 AND length(w.example_en)<=2000 AND EXISTS(SELECT 1 FROM vocabulary.word_audio a WHERE a.word_id=w.id AND a.audio_kind='EXAMPLE' AND length(trim(a.audio_url))>0)").query(Long.class).single();
                var report=json.createObjectNode().put("eligibleLessons",lessons).put("uniqueSegments",segments.size()).put("lexiconEntries",entries.size());Files.writeString(out.resolve("export-report.json"),report.toPrettyString(),StandardCharsets.UTF_8);System.out.println(report);
            }else{
                Path file=Path.of(args[1]);if(Files.size(file)>50_000_000)throw new IllegalArgumentException("Audio bundle too large");var bundle=json.readTree(Files.readAllBytes(file));var segments=bundle.path("segments");if(!segments.isArray()||segments.size()>50000)throw new IllegalArgumentException("Invalid audio bundle");var validator=new ListeningWords(json);Set<String> seen=new HashSet<>();for(var s:segments){String id=s.path("id").asText();if(!id.matches("[0-7][0-9A-HJKMNP-TV-Z]{25}")||!seen.add(id))throw new IllegalArgumentException("Invalid/duplicate segment ID");String current=db.sql("SELECT w.example_en FROM vocabulary.words w WHERE w.id=:id AND EXISTS(SELECT 1 FROM vocabulary.unit_words u WHERE u.word_id=w.id)").param("id",id).query(String.class).optional().orElseThrow();if(!current.equals(s.path("textEn").asText()))throw new IllegalArgumentException("Stale segment text");validator.validate(current,s.path("words"),null,null);if(!s.path("provenance").isObject()||s.path("provenance").path("source").path("license").asText().isBlank())throw new IllegalArgumentException("Provenance/license statement required");}
                if(args[0].equals("import-audio"))for(var s:segments)db.sql("INSERT INTO listening.audio_segment_words(word_id,source_text,words_json,provenance) VALUES(:id,:text,CAST(:words AS jsonb),CAST(:provenance AS jsonb)) ON CONFLICT(word_id) DO UPDATE SET source_text=EXCLUDED.source_text,words_json=EXCLUDED.words_json,provenance=EXCLUDED.provenance,updated_at=now() WHERE listening.audio_segment_words.source_text<>EXCLUDED.source_text OR listening.audio_segment_words.words_json<>EXCLUDED.words_json OR listening.audio_segment_words.provenance<>EXCLUDED.provenance")
                    .param("id",s.path("id").asText()).param("text",s.path("textEn").asText()).param("words",s.path("words").toString()).param("provenance",s.path("provenance").toString()).update();System.out.println(args[0]+": "+segments.size()+" valid segments");
            }return true;
        }catch(Exception e){throw new IllegalStateException("Studio tool failed: "+e.getMessage(),e);}});
    }
    private static String setting(Properties p,String key){String value=System.getenv(key);return value==null?p.getProperty(key):value;}
}
