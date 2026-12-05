package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class VocabularyCatalogParserTest {
    private final ObjectMapper json=new ObjectMapper();
    private final VocabularyCatalogParser parser=new VocabularyCatalogParser();
    private static final String INPUT="""
        [
          {"success":true,"code":200,"data":{"resources":[{"slug":"a1","title":"Ngữ pháp A1"}]}},
          {"success":true,"code":200,"data":{"resource":{"data":[{"id":"9","type":"shared_vocab_set","attributes":{"id":9,"name":"Sample shared set","author_name":"Source author","items_count":4,"shared_at":"2026-11-10T13:55:15.479+07:00","updated_at":"2026-11-10T14:08:50.851+07:00"}}]}}},
          {"success":true,"code":200,"data":{"resource":{"data":[{"id":"toeic-a1","type":"vocab_book","attributes":{
            "slug":"toeic-a1","title":"A1","subtitle":null,"description":null,"level":"A1","position":0,"cover":"https://example.com/cover.webp","premium":false,"units_count":2,"items_count":3,"free_unit_slug":"people","updated_at":"2026-11-30T22:01:32.178+07:00",
            "units":[{"id":1,"slug":"people","title":"People","position":1,"items_count":2},{"id":2,"slug":"work","title":"Work","position":2,"items_count":1}]
          }}]}}}
        ]
        """;
    @Test void separatesCatalogMetadataAndPreservesSourceIdentity() throws Exception {
        var catalog=parser.parse(json.readTree(INPUT));
        assertThat(catalog.books()).hasSize(1);
        assertThat(catalog.books().getFirst().collection()).isEqualTo("TOEIC");
        assertThat(catalog.books().getFirst().units()).hasSize(2);
        assertThat(catalog.books().getFirst().units().getFirst().sourceId()).isEqualTo("1");
        assertThat(catalog.notebooks()).hasSize(1);
        assertThat(catalog.notebooks().getFirst().sourceId()).isEqualTo("9");
        assertThat(catalog.grammarResourceCount()).isEqualTo(1);
        assertThat(catalog.snapshot()).isEqualTo(json.readTree(INPUT));
    }
    @Test void rejectsMismatchedCountsAndMissingFreeUnit() throws Exception {
        for (String field : new String[]{"units_count","items_count","free_unit_slug"}) {
            var root=json.readTree(INPUT);
            var attributes=(ObjectNode)root.get(2).path("data").path("resource").path("data").get(0).path("attributes");
            if (field.equals("free_unit_slug")) attributes.put(field,"unknown"); else attributes.put(field,99);
            assertThatThrownBy(() -> parser.parse(root)).isInstanceOf(IllegalArgumentException.class);
        }
    }
    @Test void rejectsDuplicateUnitSlugsAndSourceIds() throws Exception {
        for (String field : new String[]{"slug","id"}) {
            var root=json.readTree(INPUT);
            var units=root.get(2).path("data").path("resource").path("data").get(0).path("attributes").path("units");
            ((ObjectNode)units.get(1)).set(field,units.get(0).path(field));
            assertThatThrownBy(() -> parser.parse(root)).isInstanceOf(IllegalArgumentException.class).hasMessageContaining("Duplicate unit");
        }
    }
    @Test void rejectsUnsupportedResourcesAndUnsuccessfulResponses() throws Exception {
        assertThatThrownBy(() -> parser.parse(json.readTree(INPUT.replace("shared_vocab_set","unknown_type")))).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> parser.parse(json.readTree(INPUT.replace("\"success\":true","\"success\":false")))).isInstanceOf(IllegalArgumentException.class);
    }
}
