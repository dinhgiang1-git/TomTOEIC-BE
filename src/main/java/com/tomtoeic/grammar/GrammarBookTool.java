package com.tomtoeic.grammar;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.*;
import org.springframework.transaction.support.TransactionTemplate;

/** Offline JDBC CLI; no Spring Boot, Flyway, HTTP listener, workers or provider calls. */
public final class GrammarBookTool {
    public static void main(String[] args) throws Exception {
        if(args.length!=1 || !Set.of("inspect","verify","import").contains(args[0])) throw new IllegalArgumentException("Use inspect, verify or import");
        var json=new ObjectMapper().findAndRegisterModules().disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);var parser=new GrammarFolderParser(json);
        String slug=System.getenv("APP_GRAMMAR_BOOK_SLUG"),file=System.getenv("APP_GRAMMAR_IMPORT_FILE"),folder=System.getenv("APP_GRAMMAR_IMPORT_FOLDER");GrammarFolderParser.Content content;
        if(file!=null && !file.isBlank()){String catalog=System.getenv("APP_GRAMMAR_CATALOG_FILE");if(slug==null || catalog==null)throw new IllegalArgumentException("File requires slug and catalog");content=parser.readBookFile(Path.of(file),Path.of(catalog),slug);}else{if(folder==null)throw new IllegalArgumentException("File or folder required");content=parser.read(Path.of(folder));slug=content.book().path("slug").asText();}
        var out=json.createObjectNode().put("book",slug).put("lessons",content.lessons().size()).put("patterns",0).put("details",0).put("examples",0).put("exercises",0).put("duplicateDetails",content.duplicateDetails());var files=out.putArray("sourceFiles");for(var f:content.files())files.addObject().put("name",f.name()).put("sha256",f.sha256());
        for(var l:content.lessons())for(var p:l.patterns())out.put("patterns",out.path("patterns").asInt()+1).put("details",out.path("details").asInt()+(p.detail()!=null?1:0)).put("examples",out.path("examples").asInt()+p.examples().size()).put("exercises",out.path("exercises").asInt()+p.exercises().size());
        if(!args[0].equals("inspect")){
            Properties settings=new Properties();if(Files.isRegularFile(Path.of(".env.local")))try(var r=Files.newBufferedReader(Path.of(".env.local"),StandardCharsets.UTF_8)){settings.load(r);}
            String url=setting(settings,"DB_URL","jdbc:postgresql://localhost:5432/TomTOEIC"),user=setting(settings,"DB_USERNAME","postgres"),password=setting(settings,"DB_PASSWORD",null);if(!url.startsWith("jdbc:postgresql:")||password==null)throw new IllegalArgumentException("PostgreSQL configuration required");
            var ds=new DriverManagerDataSource(url,user,password);var db=JdbcClient.create(ds);var tx=new TransactionTemplate(new DataSourceTransactionManager(ds));
            if(args[0].equals("import")){var importer=new GrammarFolderImporter(db,parser);out.set("imported",json.valueToTree(tx.execute(status->importer.importContent(content))));}
            tx.setReadOnly(true);tx.setIsolationLevel(org.springframework.transaction.TransactionDefinition.ISOLATION_REPEATABLE_READ);final String bookSlug=slug;
            tx.execute(status->{var q=new GrammarQueryService(db);out.set("allBooks",json.valueToTree(q.books()));if(db.sql("SELECT count(*) FROM grammar.books WHERE slug=:slug").param("slug",bookSlug).query(Long.class).single()==0){out.put("exists",false);return null;}
                out.put("exists",true);out.set("bookDto",json.valueToTree(q.book(bookSlug)));var lessons=out.putArray("lessonDtos");int examples=0,exercises=0;
                for(var lesson:q.lessons(bookSlug)){var row=lessons.addObject();row.set("lesson",json.valueToTree(lesson));var patterns=row.putArray("patterns");for(var p:q.patterns(bookSlug,lesson.slug())){var pattern=patterns.addObject();pattern.set("pattern",json.valueToTree(p));var es=q.examples(bookSlug,lesson.slug(),p.slug());examples+=es.size();pattern.set("examples",json.valueToTree(es));var items=pattern.putArray("exercises");for(int page=0;;page++){var batch=q.exercises(bookSlug,lesson.slug(),p.slug(),page,200,null);for(var e:batch.items())items.add(json.valueToTree(e));if((long)(page+1)*200>=batch.total())break;}exercises+=items.size();}}
                out.put("loadedExamples",examples).put("loadedExercises",exercises);
                var ids=db.sql("SELECT 'book:'||b.id AS id FROM grammar.books b WHERE b.slug=:slug UNION ALL SELECT 'lesson:'||l.id FROM grammar.lessons l JOIN grammar.books b ON b.id=l.book_id WHERE b.slug=:slug UNION ALL SELECT 'pattern:'||p.id FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id JOIN grammar.books b ON b.id=l.book_id WHERE b.slug=:slug UNION ALL SELECT 'example:'||e.id FROM grammar.examples e JOIN grammar.patterns p ON p.id=e.pattern_id JOIN grammar.lessons l ON l.id=p.lesson_id JOIN grammar.books b ON b.id=l.book_id WHERE b.slug=:slug UNION ALL SELECT 'exercise:'||e.id FROM grammar.exercises e JOIN grammar.patterns p ON p.id=e.pattern_id JOIN grammar.lessons l ON l.id=p.lesson_id JOIN grammar.books b ON b.id=l.book_id WHERE b.slug=:slug ORDER BY id").param("slug",bookSlug).query(String.class).list();
                try{out.put("identitySha256",HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(String.join("\n",ids).getBytes(StandardCharsets.UTF_8))));}catch(Exception e){throw new IllegalStateException(e);}
                var snapshots=out.putArray("storedSourceFiles");db.sql("SELECT f.file_name,f.sha256 FROM grammar.source_files f JOIN grammar.import_sources s ON s.id=f.import_source_id WHERE s.source_name=:name ORDER BY f.file_name").param("name","grammar-book-"+bookSlug).query((rs,i)->json.createObjectNode().put("name",rs.getString("file_name")).put("sha256",rs.getString("sha256"))).list().forEach(snapshots::add);return null;
            });
        }
        if(!slug.matches("[a-z0-9-]{1,150}"))throw new IllegalArgumentException("Invalid slug");Files.createDirectories(Path.of("target"));Path output=Path.of("target/grammar-book-"+slug+"-verification.json");Files.writeString(output,json.writerWithDefaultPrettyPrinter().writeValueAsString(out),StandardCharsets.UTF_8);System.out.println(json.writeValueAsString(out.deepCopy().remove(List.of("lessonDtos","allBooks"))));System.out.println("Verification: "+output);
    }
    private static String setting(Properties p,String key,String fallback){String value=System.getenv(key);return value==null?p.getProperty(key,fallback):value;}
}
