package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class GrammarFolderParserTest {
    private final ObjectMapper json=new ObjectMapper();
    private final GrammarFolderParser parser=new GrammarFolderParser(json);
    ObjectNode response(JsonNode resource) {return json.createObjectNode().put("success",true).put("code",200).set("data",json.createObjectNode().set("resource",resource));}
    List<GrammarFolderParser.SourceFile> files() throws Exception {
        ObjectNode example=(ObjectNode)json.readTree("""
            {"id":11,"position":1,"examEn":"I am here.","examVi":"Tôi ở đây.","audioUrl":"https://example.com/a.mp3","audioUrlFemale":"https://example.com/f.mp3"}
            """);
        ObjectNode header=(ObjectNode)json.readTree("""
            {"id":1,"slug":"be","position":1,"structure":"S + be","shortMeaning":"là","definition":"Dùng be."}
            """);
        header.set("firstExample",example);
        ObjectNode second=header.deepCopy().put("id",2).put("slug","be-not").put("position",2);
        ((ObjectNode)second.path("firstExample")).put("id",12);
        ObjectNode lesson=(ObjectNode)json.readTree("""
            {"slug":"a1-be","position":1,"titleVi":"Động từ be","titleEn":"Be","topicVi":"Be","available":true,"patternCount":2}
            """);
        lesson.set("patterns",json.createArrayNode().add(header).add(second));
        ObjectNode summary=lesson.deepCopy();summary.remove("patterns");summary.set("structures",json.createArrayNode().add("S + be").add("S + be"));
        ObjectNode book=(ObjectNode)json.readTree("""
            {"slug":"a1","title":"Ngữ pháp A1","level":"A1","position":1,"premium":false,"freeLessonSlug":"a1-be"}
            """);book.set("lessons",json.createArrayNode().add(summary));
        ObjectNode detail=header.deepCopy();detail.put("scope","Hiện tại").put("note","Lưu ý").set("examples",json.createArrayNode().add(example.deepCopy()));
        ObjectNode exercise=(ObjectNode)json.readTree("""
            {"id":101,"direction":"en_to_vi","position":1,"exeEn":"I am here.","exeVi":"Tôi ở đây.","hint":null}
            """);
        detail.set("exercises",json.createObjectNode().set("enToVi",json.createArrayNode().add(exercise)));
        ((ObjectNode)detail.path("exercises")).set("viToEn",json.createArrayNode().add(exercise.deepCopy().put("id",102).put("direction","vi_to_en")));
        return List.of(file("catalog.json",response(book)),file("lesson.json",response(lesson)),file("detail.json",json.createArrayNode().add(response(detail)).add(response(detail.deepCopy()))));
    }
    GrammarFolderParser.SourceFile file(String name,JsonNode payload) {return new GrammarFolderParser.SourceFile(name,"0".repeat(64),payload);}
    @Test void deduplicatesExactDetailAndKeepsPreviewOnlyPatterns() throws Exception {
        var parsed=parser.parse(files());
        assertThat(parsed.lessons()).hasSize(1);assertThat(parsed.duplicateDetails()).isEqualTo(1);
        var patterns=parsed.lessons().getFirst().patterns();assertThat(patterns).hasSize(2);
        assertThat(patterns.getFirst().exercises()).hasSize(2);
        assertThat(patterns.get(1).detail()).isNull();assertThat(patterns.get(1).examples()).hasSize(1);
        assertThat(patterns.get(1).exercises()).isEmpty();
    }
    @Test void rejectsConflictingDuplicateDetails() throws Exception {
        var files=files();((ObjectNode)files.get(2).payload().get(1).path("data").path("resource")).put("note","different");
        assertThatThrownBy(() -> parser.parse(files)).hasMessageContaining("Conflicting duplicate");
    }
    @Test void rejectsMissingLessonAndWrongDirection() throws Exception {
        var files=files();assertThatThrownBy(() -> parser.parse(List.of(files.get(0),files.get(2)))).hasMessageContaining("coverage");
        var directionFiles=files();
        for (JsonNode response : directionFiles.get(2).payload()) ((ObjectNode)response.path("data").path("resource").path("exercises").path("enToVi").get(0)).put("direction","vi_to_en");
        assertThatThrownBy(() -> parser.parse(directionFiles)).hasMessageContaining("direction mismatch");
    }
    @Test void rejectsDetailMismatchAndInvalidAudio() throws Exception {
        var files=files();for (JsonNode response : files.get(2).payload()) ((ObjectNode)response.path("data").path("resource")).put("structure","changed");
        assertThatThrownBy(() -> parser.parse(files)).hasMessageContaining("summary mismatch");
        var audioFiles=files();((ObjectNode)audioFiles.get(1).payload().path("data").path("resource").path("patterns").get(1).path("firstExample")).put("audioUrl","javascript:bad");
        assertThatThrownBy(() -> parser.parse(audioFiles)).hasMessageContaining("media URL");
    }
    @Test void rejectsFirstExampleOutsideItsPattern() throws Exception {
        var files=files();for (JsonNode response : files.get(2).payload()) ((ObjectNode)response.path("data").path("resource").path("examples").get(0)).put("id",999);
        assertThatThrownBy(() -> parser.parse(files)).hasMessageContaining("First example absent");
    }
    @Test void standaloneBundleUsesActualCatalogMetadataAndPreservesSources() throws Exception {
        var original=files();var bundle=json.createArrayNode().add(original.get(1).payload());original.get(2).payload().forEach(bundle::add);
        var metadata=(ObjectNode)original.get(0).payload().path("data").path("resource").deepCopy();metadata.remove("lessons");metadata.put("lessonCount",1);
        var catalog=json.createArrayNode();var response=catalog.addObject().put("success",true).put("code",200);response.putObject("data").putArray("resources").add(metadata);
        var result=parser.parseStandalone(file("A1.json",bundle),file("catalog.json",catalog),"a1");
        assertThat(result.book().path("title").asText()).isEqualTo("Ngữ pháp A1");assertThat(result.lessons()).hasSize(1);assertThat(result.lessons().getFirst().patterns()).hasSize(2);assertThat(result.duplicateDetails()).isEqualTo(1);assertThat(result.files()).extracting(GrammarFolderParser.SourceFile::name).containsExactly("A1.json","catalog.json","derived-book-catalog.json");
        assertThat(result.files().getFirst().payload()).isEqualTo(bundle);assertThat(result.lessons().getFirst().patterns().getFirst().exercises()).hasSize(2);
    }
    @Test void standaloneRejectsMissingMetadataWrongBookAndCatalogCoverageMismatch() throws Exception {
        var original=files();var bundle=json.createArrayNode().add(original.get(1).payload());original.get(2).payload().forEach(bundle::add);
        var metadata=(ObjectNode)original.get(0).payload().path("data").path("resource").deepCopy();metadata.remove("lessons");metadata.put("lessonCount",2);var catalog=json.createArrayNode();catalog.addObject().put("success",true).put("code",200).putObject("data").putArray("resources").add(metadata);
        assertThatThrownBy(()->parser.parseStandalone(file("data.json",bundle),file("catalog.json",catalog),"a2")).hasMessageContaining("absent");
        assertThatThrownBy(()->parser.parseStandalone(file("data.json",bundle),file("catalog.json",catalog),"a1")).hasMessageContaining("count differs");metadata.put("slug","a2").put("level","A2").put("lessonCount",1);
        assertThatThrownBy(()->parser.parseStandalone(file("data.json",bundle),file("catalog.json",catalog),"a2")).hasMessageContaining("does not belong");
    }

    @Test void standaloneDeduplicatesIdenticalLessonHeadersWithoutChangingRawSource() throws Exception {
        var original=files();var bundle=json.createArrayNode().add(original.get(1).payload()).add(original.get(1).payload().deepCopy());original.get(2).payload().forEach(bundle::add);
        var metadata=(ObjectNode)original.get(0).payload().path("data").path("resource").deepCopy();metadata.remove("lessons");metadata.put("lessonCount",1);
        var catalog=json.createArrayNode();catalog.addObject().put("success",true).put("code",200).putObject("data").putArray("resources").add(metadata);
        var result=parser.parseStandalone(file("B2.json",bundle),file("catalog.json",catalog),"a1");
        assertThat(result.lessons()).hasSize(1);assertThat(result.lessons().getFirst().patterns()).hasSize(2);
        assertThat(result.files().getFirst().payload()).isEqualTo(bundle);assertThat(result.files().getFirst().payload()).hasSize(4);
        var folder=new ArrayList<>(original);folder.add(file("repeated.json",original.get(1).payload().deepCopy()));assertThat(parser.parse(folder).lessons()).hasSize(1);
    }
    @Test void rejectsConflictingDuplicateLessonHeadersInFolderAndStandalone() throws Exception {
        var original=files();var changed=original.get(1).payload().deepCopy();((ObjectNode)changed.path("data").path("resource")).put("titleVi","Conflicting title");
        var folder=new ArrayList<>(original);folder.add(file("conflicting.json",changed));
        assertThatThrownBy(()->parser.parse(folder)).hasMessageContaining("Conflicting duplicate lesson");
        var bundle=json.createArrayNode().add(original.get(1).payload()).add(changed);original.get(2).payload().forEach(bundle::add);
        var metadata=(ObjectNode)original.get(0).payload().path("data").path("resource").deepCopy();metadata.remove("lessons");metadata.put("lessonCount",1);
        var catalog=json.createArrayNode();catalog.addObject().put("success",true).put("code",200).putObject("data").putArray("resources").add(metadata);
        assertThatThrownBy(()->parser.parseStandalone(file("B2.json",bundle),file("catalog.json",catalog),"a1")).hasMessageContaining("Conflicting duplicate lesson");
    }

}
