package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import java.io.IOException;
import java.net.URI;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class GrammarFolderParser {
    public record SourceFile(String name,String sha256,JsonNode payload) {}
    public record Pattern(JsonNode header,JsonNode detail,List<JsonNode> examples,List<JsonNode> exercises) {}
    public record Lesson(JsonNode header,List<Pattern> patterns) {}
    public record Content(JsonNode book,List<Lesson> lessons,List<SourceFile> files,int duplicateDetails) {}
    private final ObjectMapper json;
    public GrammarFolderParser(ObjectMapper json) { this.json=json; }
    public Content read(Path folder) throws IOException {
        require(Files.isDirectory(folder),"Input must be a folder");
        List<Path> paths;
        try (var stream=Files.list(folder)) { paths=stream.filter(p -> p.getFileName().toString().endsWith(".json")).sorted().toList(); }
        require(!paths.isEmpty() && paths.size()<=500,"Expected 1..500 JSON files");
        List<SourceFile> files=new ArrayList<>(); long total=0;
        for (Path path : paths) {
            require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS),"Expected regular file: "+path.getFileName());
            long size=Files.size(path); total+=size;
            require(size<=10*1024*1024 && total<=64*1024*1024,"Grammar input exceeds size limit");
            byte[] bytes=Files.readAllBytes(path);
            files.add(new SourceFile(path.getFileName().toString(),hash(bytes),json.readTree(bytes)));
        }
        return parse(files);
    }
    /** Read a standalone lesson/detail bundle using real book metadata from the supplied catalog. */
    public Content readBookFile(Path file,Path catalogFile,String bookSlug) throws IOException {
        require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) && Files.size(file)<=10*1024*1024,"Invalid grammar file or size");
        require(Files.isRegularFile(catalogFile,LinkOption.NOFOLLOW_LINKS) && Files.size(catalogFile)<=10*1024*1024,"Invalid catalog file or size");
        byte[] bytes=Files.readAllBytes(file),catalogBytes=Files.readAllBytes(catalogFile);
        return parseStandalone(new SourceFile(file.getFileName().toString(),hash(bytes),json.readTree(bytes)),
            new SourceFile("catalog-"+catalogFile.getFileName(),hash(catalogBytes),json.readTree(catalogBytes)),bookSlug);
    }
    public Content parseStandalone(SourceFile input,SourceFile catalog,String bookSlug) {
        require(input.payload()!=null && input.payload().isArray(),"Standalone grammar file must be an array");
        require(catalog.payload()!=null && catalog.payload().isArray(),"Catalog must be an array");JsonNode metadata=null;
        for(JsonNode response:catalog.payload()) {
            require(response.path("success").asBoolean(false) && response.path("code").asInt()==200,"Failed catalog response");
            for(JsonNode resource:response.path("data").path("resources")) if(resource.path("slug").asText().equals(bookSlug)) {
                require(metadata==null,"Duplicate catalog book metadata");metadata=resource;
            }
        }
        require(metadata!=null,"Book metadata absent from catalog: "+bookSlug);
        var book=metadata.deepCopy();require(book.isObject(),"Invalid catalog book metadata");
        var summaries=json.createArrayNode();boolean hasHeader=false;Map<String,JsonNode> standaloneLessons=new LinkedHashMap<>();
        for(JsonNode response:input.payload()) {
            JsonNode resource=response.path("data").path("resource");if(resource.has("lessons")) hasHeader=true;
            if(!resource.has("patterns")) continue;
            require(resource.path("slug").asText().startsWith(bookSlug+"-"),"Lesson does not belong to selected book");
            JsonNode previous=standaloneLessons.putIfAbsent(resource.path("slug").asText(),resource);
            if(previous!=null){require(previous.equals(resource),"Conflicting duplicate lesson: "+resource.path("slug").asText());continue;}
            var summary=json.createObjectNode();for(String field:List.of("slug","position","titleVi","titleEn","topicVi","available","patternCount")) if(resource.has(field)) summary.set(field,resource.get(field));
            var structures=summary.putArray("structures");for(JsonNode pattern:resource.path("patterns")) structures.add(pattern.path("structure"));summaries.add(summary);
        }
        require(integer(metadata,"lessonCount")==summaries.size(),"Standalone lesson count differs from catalog");
        ((com.fasterxml.jackson.databind.node.ObjectNode)book).set("lessons",summaries);
        var envelope=json.createObjectNode().put("success",true).put("code",200);envelope.putObject("data").set("resource",book);
        var derived=new SourceFile("derived-book-catalog.json",hash(envelope.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)),envelope);
        var parsed=parse(hasHeader?List.of(input):List.of(input,derived));
        require(parsed.book().path("slug").asText().equals(bookSlug) && parsed.book().path("level").equals(metadata.path("level")),"Book metadata mismatch");
        return new Content(parsed.book(),parsed.lessons(),hasHeader?List.of(input,catalog):List.of(input,catalog,derived),parsed.duplicateDetails());
    }
    public Content parse(List<SourceFile> files) {
        JsonNode book=null;
        Map<String,JsonNode> lessons=new LinkedHashMap<>(),details=new LinkedHashMap<>();
        int duplicates=0;
        for (SourceFile file : files) {
            JsonNode root=file.payload();
            require(root!=null && (root.isArray() || root.isObject()),"Invalid JSON root: "+file.name());
            List<JsonNode> responses=new ArrayList<>();
            if (root.isArray()) root.forEach(responses::add); else responses.add(root);
            for (JsonNode response : responses) {
                require(response.path("success").asBoolean(false) && response.path("code").asInt()==200,"Failed response: "+file.name());
                JsonNode r=response.path("data").path("resource"); require(r.isObject(),"Missing resource: "+file.name());
                if (r.has("lessons")) { require(book==null,"Duplicate book header");book=r; }
                else if (r.has("patterns")) { String slug=text(r,"slug",150);JsonNode old=lessons.putIfAbsent(slug,r);require(old==null || old.equals(r),"Conflicting duplicate lesson: "+slug); }
                else if (r.has("examples") && r.has("exercises")) {
                    String id=external(r); JsonNode old=details.putIfAbsent(id,r);
                    if (old!=null) {require(old.equals(r),"Conflicting duplicate pattern: "+id);duplicates++;}
                } else throw new IllegalArgumentException("Unknown grammar resource in "+file.name());
            }
        }
        require(book!=null,"Missing book catalog");
        text(book,"slug",150);text(book,"title",250);String level=text(book,"level",2);
        require(Set.of("A1","A2","B1","B2","C1","C2").contains(level),"Invalid level");
        position(book);bool(book,"premium");url(book,"cover");optional(book,"subtitle",10000);optional(book,"description",50000);
        JsonNode declared=book.path("lessons");require(declared.isArray() && declared.size()==lessons.size(),"Lesson coverage mismatch");
        Set<String> seenLessons=new HashSet<>(),patternIds=new HashSet<>();Set<Integer> lessonPositions=new HashSet<>();
        List<Lesson> result=new ArrayList<>();
        for (JsonNode summary : declared) {
            String slug=text(summary,"slug",150); require(seenLessons.add(slug),"Duplicate declared lesson");
            JsonNode lesson=lessons.get(slug);require(lesson!=null,"Missing lesson: "+slug);
            for (String field : List.of("slug","position","titleVi","titleEn","topicVi","available","patternCount")) require(summary.path(field).equals(lesson.path(field)),"Lesson summary mismatch: "+slug+"/"+field);
            require(lessonPositions.add(position(lesson)),"Duplicate lesson position");text(lesson,"titleVi",10000);optional(lesson,"titleEn",10000);optional(lesson,"topicVi",10000);bool(lesson,"available");
            JsonNode headers=lesson.path("patterns");require(headers.isArray() && integer(lesson,"patternCount")==headers.size(),"Pattern count mismatch: "+slug);
            JsonNode structures=summary.path("structures");require(structures.isArray() && structures.size()==headers.size(),"Structure count mismatch: "+slug);
            List<Pattern> patterns=new ArrayList<>();Set<String> slugs=new HashSet<>();Set<Integer> positions=new HashSet<>();
            for (int index=0;index<headers.size();index++) {
                JsonNode header=headers.get(index);String sourceId=external(header);require(patternIds.add(sourceId),"Pattern source ID belongs to multiple lessons: "+sourceId);
                require(slugs.add(text(header,"slug",150)) && positions.add(position(header)),"Duplicate pattern slug/position in "+slug);
                String structure=text(header,"structure",50000); require(structures.get(index).isTextual() && structures.get(index).asText().equals(structure),"Structure summary mismatch");
                text(header,"shortMeaning",50000);text(header,"definition",100000);
                JsonNode detail=details.get(sourceId);
                if (detail!=null) for (String field : List.of("id","slug","position","structure","shortMeaning","definition","firstExample")) require(header.path(field).equals(detail.path(field)),"Pattern summary mismatch: "+sourceId+"/"+field);
                List<JsonNode> examples=new ArrayList<>(),exercises=new ArrayList<>();
                if (detail==null) examples.add(header.path("firstExample"));
                else {
                    optional(detail,"scope",100000);optional(detail,"note",100000);
                    require(detail.path("examples").isArray(),"Invalid examples");detail.path("examples").forEach(examples::add);
                    JsonNode first=header.path("firstExample");require(examples.stream().anyMatch(first::equals),"First example absent from details");
                    JsonNode grouped=detail.path("exercises");require(grouped.isObject() && grouped.size()==2 && grouped.has("enToVi") && grouped.has("viToEn"),"Unknown exercise groups");
                    for (String group : List.of("enToVi","viToEn")) {
                        JsonNode entries=grouped.path(group);require(entries.isArray(),"Exercise group must be an array");
                        Set<Integer> exercisePositions=new HashSet<>();
                        for (JsonNode entry : entries) {
                            require(entry.path("direction").asText().equals(group.equals("enToVi") ? "en_to_vi" : "vi_to_en"),"Exercise direction mismatch");
                            require(exercisePositions.add(position(entry)),"Duplicate exercise position");text(entry,"exeEn",50000);text(entry,"exeVi",50000);optional(entry,"hint",50000);exercises.add(entry);
                        }
                    }
                }
                Set<String> exampleIds=new HashSet<>(),exerciseIds=new HashSet<>();Set<Integer> examplePositions=new HashSet<>();
                for (JsonNode example : examples) {
                    require(exampleIds.add(external(example)) && examplePositions.add(position(example)),"Duplicate example ID/position");
                    text(example,"examEn",50000);text(example,"examVi",50000);url(example,"audioUrl");url(example,"audioUrlFemale");
                }
                for (JsonNode exercise : exercises) require(exerciseIds.add(external(exercise)),"Duplicate exercise ID");
                patterns.add(new Pattern(header,detail,List.copyOf(examples),List.copyOf(exercises)));
            }
            result.add(new Lesson(lesson,List.copyOf(patterns)));
        }
        require(patternIds.containsAll(details.keySet()),"Orphan pattern details");
        String free=optional(book,"freeLessonSlug",150);require(free==null || seenLessons.contains(free),"Unknown free lesson");
        result.sort(Comparator.comparingInt(lesson -> position(lesson.header())));
        return new Content(book,List.copyOf(result),List.copyOf(files),duplicates);
    }
    static String external(JsonNode node) { JsonNode id=node.path("id");require(id.isIntegralNumber() && id.canConvertToLong() && id.longValue()>0,"Invalid source ID");return id.asText(); }
    static int position(JsonNode node) { return integer(node,"position"); }
    static int integer(JsonNode node,String key) {JsonNode value=node.path(key);require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue()>=0,"Invalid "+key);return value.intValue();}
    static void bool(JsonNode node,String key) {require(node.path(key).isBoolean(),"Invalid "+key);}
    static String text(JsonNode node,String key,int max) {String value=optional(node,key,max);require(value!=null && !value.isBlank(),"Missing "+key);return value;}
    static String optional(JsonNode node,String key,int max) {JsonNode value=node.path(key);if (value.isNull() || value.isMissingNode()) return null;require(value.isTextual() && value.asText().length()<=max,"Invalid "+key);return value.asText();}
    static String url(JsonNode node,String key) {String value=optional(node,key,8192);if (value==null) return null;URI uri=URI.create(value);require(("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) && uri.getHost()!=null && uri.getUserInfo()==null,"Invalid media URL");return value;}
    static String hash(byte[] bytes) {try {return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));} catch (NoSuchAlgorithmException e) {throw new IllegalStateException(e);}}
    static void require(boolean condition,String message) {if (!condition) throw new IllegalArgumentException(message);}
}
