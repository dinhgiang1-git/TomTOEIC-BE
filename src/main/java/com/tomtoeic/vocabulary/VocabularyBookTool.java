package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/** Offline CLI: no Spring Boot, HTTP server, Flyway, background jobs or remote media fetches. */
public final class VocabularyBookTool {
    public static void main(String[] args) throws Exception {
        if(args.length!=1 || !Set.of("inspect","verify","import").contains(args[0])) throw new IllegalArgumentException("Use inspect, verify or import; file supplied via APP_VOCABULARY_BOOK_IMPORT_FILE");
        var json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);
        String file=System.getenv("APP_VOCABULARY_BOOK_IMPORT_FILE");if(file==null || file.isBlank()) throw new IllegalArgumentException("APP_VOCABULARY_BOOK_IMPORT_FILE required");Path path=Path.of(file);if(Files.size(path)>64*1024*1024) throw new IllegalArgumentException("Book input exceeds64MiB");
        var parser=new VocabularyBookParser(new VocabularyCatalogParser());var content=parser.parse(json.readTree(Files.readAllBytes(path)));String slug=content.book().slug();
        var report=json.createObjectNode().put("book",slug).put("units",content.units().size()).put("words",content.units().stream().mapToInt(u->u.words().size()).sum()).put("sourceSha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(path))));
        if(args[0].equals("inspect")) {System.out.println(json.writeValueAsString(report));return;}
        Properties settings=new Properties();Path env=Path.of(".env.local");if(Files.isRegularFile(env)) try(var reader=Files.newBufferedReader(env,StandardCharsets.UTF_8)) {settings.load(reader);}
        String url=setting(settings,"DB_URL","jdbc:postgresql://localhost:5432/TomTOEIC"),user=setting(settings,"DB_USERNAME","postgres"),password=setting(settings,"DB_PASSWORD",null);if(!url.startsWith("jdbc:postgresql:") || password==null) throw new IllegalArgumentException("PostgreSQL DB_URL/DB_USERNAME/DB_PASSWORD required");
        var ds=new DriverManagerDataSource(url,user,password);var db=JdbcClient.create(ds);var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
        if(args[0].equals("import")) {var importer=new VocabularyBookImporter(db,json,parser);var imported=tx.execute(status->{try {return importer.importFile(path);}catch(IOException e){throw new UncheckedIOException(e);}});report.set("imported",json.valueToTree(imported));}
        // A read-only consistent snapshot of actual DTOs verifies pagination, hydration and cross-book totals.
        tx.setReadOnly(true);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);
        tx.execute(status->{var queries=new VocabularyQueryService(db);var book=queries.book(slug);report.set("bookDto",json.valueToTree(book));var unitDtos=queries.units(slug);report.set("unitDtos",json.valueToTree(unitDtos));var pages=report.putArray("pages");int count=0;
            for(var unit:unitDtos) {int unitCount=0;for(int page=0;;page++) {var result=queries.words(slug,unit.slug(),page,200,"");var node=json.valueToTree(result);pages.addObject().put("unitSlug",unit.slug()).set("page",node);unitCount+=result.items().size();if(unitCount>=result.total()) break;}
                if(args[0].equals("import") && unitCount!=unit.sourceWordCount()) throw new IllegalStateException("Imported unit count mismatch: "+unit.slug());count+=unitCount;
            }
            report.put("loadedWords",count);
            report.put("storedSourceSha256",db.sql("SELECT sha256 FROM vocabulary.import_sources WHERE source_name=:name").param("name","vocabulary-book-"+slug).query(String.class).optional().orElse(null));
            var stats=report.putObject("mediaStats");String words="SELECT uw.word_id FROM vocabulary.unit_words uw JOIN vocabulary.units u ON u.id=uw.unit_id JOIN vocabulary.books b ON b.id=u.book_id WHERE b.slug=:slug";
            stats.put("additionalMeanings",db.sql("SELECT count(*) FROM vocabulary.word_additional_meanings WHERE word_id IN ("+words+")").param("slug",slug).query(Long.class).single());
            stats.put("audio",db.sql("SELECT count(*) FROM vocabulary.word_audio WHERE word_id IN ("+words+")").param("slug",slug).query(Long.class).single());
            stats.put("waveforms80",db.sql("SELECT count(*) FROM vocabulary.word_audio WHERE word_id IN ("+words+") AND jsonb_array_length(waveform)=80").param("slug",slug).query(Long.class).single());
            report.set("allCollections",json.valueToTree(queries.collections()));
            var ids=db.sql("SELECT 'word:'||w.id AS id FROM vocabulary.words w JOIN vocabulary.unit_words uw ON uw.word_id=w.id JOIN vocabulary.units u ON u.id=uw.unit_id JOIN vocabulary.books b ON b.id=u.book_id WHERE b.slug=:slug UNION ALL SELECT 'membership:'||uw.id FROM vocabulary.unit_words uw JOIN vocabulary.units u ON u.id=uw.unit_id JOIN vocabulary.books b ON b.id=u.book_id WHERE b.slug=:slug UNION ALL SELECT 'meaning:'||m.id FROM vocabulary.word_additional_meanings m JOIN vocabulary.unit_words uw ON uw.word_id=m.word_id JOIN vocabulary.units u ON u.id=uw.unit_id JOIN vocabulary.books b ON b.id=u.book_id WHERE b.slug=:slug UNION ALL SELECT 'audio:'||a.id FROM vocabulary.word_audio a JOIN vocabulary.unit_words uw ON uw.word_id=a.word_id JOIN vocabulary.units u ON u.id=uw.unit_id JOIN vocabulary.books b ON b.id=u.book_id WHERE b.slug=:slug ORDER BY id").param("slug",slug).query(String.class).list();
            try {report.put("identitySha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join("\n",ids).getBytes(StandardCharsets.UTF_8))));}catch(Exception e){throw new IllegalStateException(e);}return null;
        });
        Files.createDirectories(Path.of("target"));Path output=Path.of("target/vocabulary-book-"+slug+"-verification.json");Files.writeString(output,json.writerWithDefaultPrettyPrinter().writeValueAsString(report),StandardCharsets.UTF_8);System.out.println(json.writeValueAsString(report.deepCopy().remove(List.of("pages","unitDtos","allCollections")))) ;System.out.println("Verification: "+output);
    }
    private static String setting(Properties p,String key,String fallback) {String value=System.getenv(key);return value==null?p.getProperty(key,fallback):value;}
}
