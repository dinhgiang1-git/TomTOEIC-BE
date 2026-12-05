package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class VocabularyBookParserTest {
    private final ObjectMapper json=new ObjectMapper();
    private final VocabularyBookParser parser=new VocabularyBookParser(new VocabularyCatalogParser());
    private ArrayNode input() throws Exception {
        ArrayNode root=(ArrayNode)json.readTree("""
            [{"success":true,"code":200,"data":{"resource":{"data":{"id":"toeic-a1","type":"vocab_book","attributes":{
              "slug":"toeic-a1","title":"A1","level":"A1","position":0,"premium":false,"units_count":2,"items_count":3,"free_unit_slug":"people",
              "units":[{"id":1,"slug":"people","title":"People","position":1,"items_count":2},{"id":2,"slug":"work","title":"Work","position":2,"items_count":1}]
            }}}}},
            {"success":true,"code":200,"data":{"resource":{"data":{"id":"2","type":"vocab_book_unit","attributes":{"id":2,"slug":"work","title":"Work","position":2,"items_count":1,"book":{"slug":"toeic-a1","level":"A1"},"items":[]}}}}},
            {"success":true,"code":200,"data":{"resource":{"data":{"id":"1","type":"vocab_book_unit","attributes":{"id":1,"slug":"people","title":"People","position":1,"items_count":2,"book":{"slug":"toeic-a1","level":"A1"},"items":[]}}}}}]
            """);
        ((ArrayNode)attributes(root,1).path("items")).add(word("work"));
        ((ArrayNode)attributes(root,2).path("items")).add(word("friend")).add(word("family"));
        return root;
    }
    private ObjectNode word(String term) throws Exception {
        ObjectNode word=(ObjectNode)json.readTree("""
            {"word":"test","pos":"n.","meaning":"nghĩa thử","reading":"/test/","example":"An example.","example_meaning":"Một ví dụ.","image":"https://example.com/image.webp",
             "audio":"https://example.com/word.mp3","audio_female":"https://example.com/word-f.mp3","audio_example":"https://example.com/example.mp3","audio_example_female":"https://example.com/example-f.mp3",
             "audio_waveform":[0,0.5,1],"audio_waveform_female":[0,1,0],"audio_example_waveform":[0.1,0.2],"audio_example_waveform_female":[0.3,0.4],
             "extra_meanings":[{"pos":"v.","meaning":"nghĩa phụ"}]}
            """);
        word.put("word",term); return word;
    }
    private static ObjectNode attributes(JsonNode root,int index) { return (ObjectNode)root.get(index).path("data").path("resource").path("data").path("attributes"); }
    @Test void mapsBookUnitWordsMeaningsAndAudioWithoutGuessingDialect() throws Exception {
        var content=parser.parse(input());
        assertThat(content.book().slug()).isEqualTo("toeic-a1");
        assertThat(content.units()).hasSize(2);
        assertThat(content.units().getFirst().metadata().slug()).isEqualTo("people");
        var word=content.units().getFirst().words().getFirst();
        assertThat(word.term()).isEqualTo("friend"); assertThat(word.reading()).isEqualTo("/test/");
        assertThat(word.additionalMeanings()).hasSize(1); assertThat(word.audio()).hasSize(4);
        assertThat(word.audio()).extracting(VocabularyBookParser.Audio::gender).containsExactly("UNKNOWN","FEMALE","UNKNOWN","FEMALE");
        assertThat(word.audio().getFirst().waveform().size()).isEqualTo(3);
    }
    @Test void acceptsWordsWithoutSpecifiedPartOfSpeech() throws Exception {
        var root=input(); ((ObjectNode)attributes(root,1).path("items").get(0)).put("pos", "");
        assertThat(parser.parse(root).units().get(1).words().getFirst().part()).isEmpty();
    }
    @Test void sourceIdentitySurvivesMeaningChanges() throws Exception {
        var input=input(); var before=parser.parse(input()).units().getFirst().words().getFirst();
        ((ObjectNode)attributes(input,2).path("items").get(0)).put("meaning","updated meaning");
        var after=parser.parse(input).units().getFirst().words().getFirst();
        assertThat(after.sourceKey()).isEqualTo(before.sourceKey());
        assertThat(after.meaning()).isEqualTo("updated meaning");
    }
    @Test void rejectsMissingUnitsAndForeignBookReferences() throws Exception {
        var missing=input(); missing.remove(1);
        assertThatThrownBy(() -> parser.parse(missing)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("missing");
        var foreign=input(); ((ObjectNode)attributes(foreign,1).path("book")).put("slug","ielts-a1");
        assertThatThrownBy(() -> parser.parse(foreign)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("another book");
    }
    @Test void rejectsInvalidMediaAndWaveform() throws Exception {
        var bad=input(); ((ObjectNode)attributes(bad,1).path("items").get(0)).put("image","javascript:alert(1)");
        assertThatThrownBy(() -> parser.parse(bad)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("media URL");
        var waveform=input(); ((ObjectNode)attributes(waveform,1).path("items").get(0)).set("audio_waveform",json.readTree("[2]"));
        assertThatThrownBy(() -> parser.parse(waveform)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("waveform sample");
    }
    @Test void rejectsAmbiguousDuplicateWordAndPart() throws Exception {
        var root=input(); var unit=attributes(root,2);
        ((ArrayNode)unit.path("items")).add(word("friend")); unit.put("items_count",3);
        attributes(root,0).put("items_count",4);
        ((ObjectNode)attributes(root,0).path("units").get(0)).put("items_count",3);
        assertThatThrownBy(() -> parser.parse(root)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Ambiguous duplicate");
    }
}
