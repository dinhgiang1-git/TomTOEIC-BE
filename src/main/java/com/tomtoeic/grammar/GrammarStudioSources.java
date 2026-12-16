package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
public class GrammarStudioSources {
    private final JdbcClient db;private final ObjectMapper json;private final GrammarQueryService queries;
    public GrammarStudioSources(JdbcClient db,ObjectMapper json,GrammarQueryService queries){this.db=db;this.json=json.copy().setSerializationInclusion(com.fasterxml.jackson.annotation.JsonInclude.Include.ALWAYS);this.queries=queries;}
    public record Parent(String book,String lesson,String pattern,String lessonId) {}
    public Parent parent(String pattern){return db.sql("SELECT b.slug AS book,l.slug AS lesson,p.slug AS pattern,l.id AS lesson_id FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id JOIN grammar.books b ON b.id=l.book_id WHERE p.id=:id").param("id",pattern).query(Parent.class).optional().orElseThrow(()->GrammarStudioValidator.error(404,"Pattern not found."));}
    public JsonNode lesson(String book,String lesson){
        var out=json.createObjectNode();var b=queries.book(book);out.put("schemaVersion",1);out.set("book",json.createObjectNode().put("id",b.id()).put("slug",b.slug()).put("title",b.title()).put("level",b.level()));
        out.set("lesson",json.valueToTree(queries.lesson(book,lesson)));var patterns=out.putArray("patterns");
        for(var p:queries.patterns(book,lesson))patterns.add(pattern(book,lesson,p.slug()));
        return out;
    }
    public JsonNode pattern(String id){var p=parent(id);return pattern(p.book(),p.lesson(),p.pattern());}
    private JsonNode pattern(String book,String lesson,String pattern){
        var out=json.createObjectNode();out.set("pattern",json.valueToTree(queries.pattern(book,lesson,pattern)));out.set("examples",json.valueToTree(queries.examples(book,lesson,pattern)));
        var exercises=out.putArray("exercises");for(int page=0;;page++){var result=queries.exercises(book,lesson,pattern,page,200,null);result.items().forEach(x->exercises.add(json.valueToTree(x)));if((long)(page+1)*200>=result.total())break;}
        return out;
    }
    public static String hash(JsonNode node){return GrammarFolderParser.hash(node.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));}
    public static String sentence(JsonNode pattern,JsonNode document){
        String example=document.path("exampleId").asText(""),exercise=document.path("exerciseId").asText("");
        GrammarStudioValidator.require(example.isEmpty()!=exercise.isEmpty(),"Choose exactly one exampleId or exerciseId.");
        for(JsonNode row:pattern.path(example.isEmpty()?"exercises":"examples"))if(row.path("id").asText().equals(example.isEmpty()?exercise:example))return row.path(example.isEmpty()?"sentenceEn":"exampleEn").asText();
        throw GrammarStudioValidator.error(400,"Source ID does not belong to this pattern.");
    }
}
