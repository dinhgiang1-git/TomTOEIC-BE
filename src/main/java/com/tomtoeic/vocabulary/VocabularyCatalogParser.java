package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.JsonNode;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.stereotype.Component;

@Component
public class VocabularyCatalogParser {
    public record Unit(String sourceId, String slug, String title, String cover, int position, int itemCount, OffsetDateTime updatedAt) {}
    public record Book(String sourceId, String slug, String collection, String title, String subtitle, String description,
                       String level, String cover, boolean premium, int sourcePosition, int sortOrder, int unitCount,
                       int itemCount, String freeUnitSlug, OffsetDateTime updatedAt, List<Unit> units) {}
    public record SharedNotebook(String sourceId, String title, String author, int itemCount, OffsetDateTime sharedAt, OffsetDateTime updatedAt) {}
    public record Catalog(List<Book> books, List<SharedNotebook> notebooks, int grammarResourceCount, JsonNode snapshot) {}

    public Catalog parse(JsonNode root) {
        require(root != null && root.isArray(), "Root must be an array of API responses");
        List<Book> books = new ArrayList<>();
        List<SharedNotebook> notebooks = new ArrayList<>();
        Set<String> bookSlugs = new HashSet<>(), notebookIds = new HashSet<>();
        Map<String,Integer> collectionPositions = new HashMap<>();
        int grammarCount = 0;
        for (JsonNode response : root) {
            require(response.path("success").asBoolean(false) && response.path("code").asInt() == 200, "Response must be successful");
            JsonNode data = response.path("data");
            if (data.has("resources")) {
                require(data.path("resources").isArray(), "resources must be an array");
                // This separate payload contains grammar catalog metadata, not vocabulary words.
                for (JsonNode grammar : data.path("resources")) {
                    require(text(grammar,"title",250).startsWith("Ngữ pháp"), "Unexpected resources payload");
                    grammarCount++;
                }
                continue;
            }
            JsonNode resources = data.path("resource").path("data");
            require(resources.isArray(), "data.resource.data must be an array");
            for (JsonNode resource : resources) {
                String type = text(resource,"type",100), sourceId = key(resource,"id");
                JsonNode attributes = resource.path("attributes");
                require(attributes.isObject(), "Resource attributes must be an object");
                if (type.equals("vocab_book")) {
                    String slug = text(attributes,"slug",150);
                    require(sourceId.equals(slug), "Book id and slug differ: " + sourceId);
                    require(bookSlugs.add(slug), "Duplicate book slug: " + slug);
                    String collection = slug.startsWith("toeic-") ? "TOEIC" : slug.startsWith("ielts-") ? "IELTS" : null;
                    require(collection != null, "Unknown vocabulary collection: " + slug);
                    String level = text(attributes,"level",2);
                    require(Set.of("A1","A2","B1","B2","C1","C2").contains(level), "Invalid CEFR level: " + slug);
                    require(attributes.path("premium").isBoolean(), "premium must be boolean: " + slug);
                    JsonNode unitNodes = attributes.path("units");
                    require(unitNodes.isArray(), "units must be an array: " + slug);
                    List<Unit> units = new ArrayList<>();
                    Set<String> slugs = new HashSet<>(), ids = new HashSet<>();
                    long total = 0;
                    for (JsonNode unit : unitNodes) {
                        String unitSlug = text(unit,"slug",150), unitId = key(unit,"id");
                        require(slugs.add(unitSlug) && ids.add(unitId), "Duplicate unit in " + slug);
                        int count = integer(unit,"items_count"); total += count;
                        units.add(new Unit(unitId,unitSlug,text(unit,"title",250),optional(unit,"cover"),integer(unit,"position"),count,time(unit,"updated_at")));
                    }
                    int unitCount = integer(attributes,"units_count"), itemCount = integer(attributes,"items_count");
                    require(units.size() == unitCount, "Unit count mismatch: " + slug);
                    require(total == itemCount, "Item count mismatch: " + slug);
                    String free = optional(attributes,"free_unit_slug");
                    require(free == null || slugs.contains(free), "Free unit does not belong to book: " + slug);
                    int sortOrder = collectionPositions.merge(collection,1,Integer::sum) - 1;
                    books.add(new Book(sourceId,slug,collection,text(attributes,"title",250),optional(attributes,"subtitle"),optional(attributes,"description"),
                        level,optional(attributes,"cover"),attributes.path("premium").booleanValue(),integer(attributes,"position"),sortOrder,unitCount,itemCount,free,time(attributes,"updated_at"),List.copyOf(units)));
                } else if (type.equals("shared_vocab_set")) {
                    require(sourceId.equals(key(attributes,"id")), "Shared set id mismatch: " + sourceId);
                    require(notebookIds.add(sourceId), "Duplicate shared set: " + sourceId);
                    notebooks.add(new SharedNotebook(sourceId,text(attributes,"name",250),text(attributes,"author_name",250),integer(attributes,"items_count"),time(attributes,"shared_at"),time(attributes,"updated_at")));
                } else throw new IllegalArgumentException("Unsupported resource type: " + type);
            }
        }
        require(!books.isEmpty(), "No vocabulary books in input");
        return new Catalog(List.copyOf(books),List.copyOf(notebooks),grammarCount,root.deepCopy());
    }
    private static String text(JsonNode node, String name, int max) {
        JsonNode value=node.path(name);
        require(value.isTextual() && !value.textValue().isBlank() && value.textValue().length() <= max, "Invalid " + name);
        return value.textValue();
    }
    private static String key(JsonNode node, String name) {
        JsonNode value=node.path(name);
        require(value.isTextual() || value.isIntegralNumber(), "Invalid source id");
        String result=value.asText(); require(!result.isBlank() && result.length() <= 150, "Invalid source id"); return result;
    }
    private static String optional(JsonNode node, String name) {
        JsonNode value=node.path(name);
        if (value.isMissingNode() || value.isNull()) return null;
        require(value.isTextual(), "Invalid " + name); return value.textValue();
    }
    private static int integer(JsonNode node, String name) {
        JsonNode value=node.path(name);
        require(value.isIntegralNumber() && value.canConvertToInt() && value.intValue() >= 0, "Invalid " + name); return value.intValue();
    }
    private static OffsetDateTime time(JsonNode node, String name) {
        String value=optional(node,name); return value == null ? null : OffsetDateTime.parse(value);
    }
    private static void require(boolean condition, String message) { if (!condition) throw new IllegalArgumentException(message); }
}
