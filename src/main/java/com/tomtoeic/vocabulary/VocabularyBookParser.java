package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.text.Normalizer;
import java.util.*;
import org.springframework.stereotype.Component;
import static com.tomtoeic.vocabulary.VocabularyCatalogParser.*;

@Component
public class VocabularyBookParser {
    public record Meaning(String part, String meaning, int position) {}
    public record Audio(String field, String kind, String gender, String url, JsonNode waveform) {}
    public record Word(String sourceKey, String term, String part, String meaning, String reading, String image,
                       String example, String exampleMeaning, int position, List<Meaning> additionalMeanings, List<Audio> audio) {}
    public record UnitContent(Unit metadata, List<Word> words) {}
    public record BookContent(Book book, List<UnitContent> units, JsonNode snapshot) {}
    private final VocabularyCatalogParser catalogParser;
    public VocabularyBookParser(VocabularyCatalogParser catalogParser) { this.catalogParser=catalogParser; }

    public BookContent parse(JsonNode root) {
        require(root != null && root.isArray(),"Book file must be an array");
        ObjectNode header=null;
        List<JsonNode> unitPayloads=new ArrayList<>();
        for (JsonNode response : root) {
            require(response.path("success").asBoolean(false) && response.path("code").asInt()==200,"Unsuccessful response");
            JsonNode resource=response.path("data").path("resource").path("data");
            require(resource.isObject(),"Each book response must contain one resource object");
            String type=text(resource,"type",100);
            if (type.equals("vocab_book")) {
                require(header==null,"Multiple book headers in one input"); header=(ObjectNode)response.deepCopy();
            } else if (type.equals("vocab_book_unit")) unitPayloads.add(resource);
            else throw new IllegalArgumentException("Unexpected book resource type: "+type);
        }
        require(header!=null,"Missing book header");
        // Reuse catalog validation, adapting the singular detail response to the catalog envelope.
        ObjectNode normalized=header.deepCopy();
        JsonNode bookResource=normalized.path("data").path("resource").path("data");
        ((ObjectNode)normalized.path("data").path("resource")).set("data",JsonNodeFactory.instance.arrayNode().add(bookResource));
        Book book=catalogParser.parse(JsonNodeFactory.instance.arrayNode().add(normalized)).books().getFirst();
        Map<String,Unit> declared=new HashMap<>();
        book.units().forEach(unit -> declared.put(unit.slug(),unit));
        Set<String> seen=new HashSet<>();
        List<UnitContent> result=new ArrayList<>();
        for (JsonNode resource : unitPayloads) {
            JsonNode a=resource.path("attributes");
            String slug=text(a,"slug",150), sourceId=resource.path("id").asText();
            Unit unit=declared.get(slug);
            require(unit!=null && seen.add(slug),"Unknown or duplicate unit: "+slug);
            require(sourceId.equals(unit.sourceId()) && a.path("id").asText().equals(sourceId),"Unit source id mismatch: "+slug);
            require(a.path("book").path("slug").asText().equals(book.slug()),"Unit belongs to another book: "+slug);
            require(a.path("book").path("level").asText().equals(book.level()),"Unit book level mismatch: "+slug);
            require(a.path("position").isIntegralNumber() && a.path("position").intValue()==unit.position(),"Unit position mismatch: "+slug);
            require(text(a,"title",250).equals(unit.title()),"Unit title mismatch: "+slug);
            JsonNode items=a.path("items");
            require(items.isArray() && items.size()==unit.itemCount() && a.path("items_count").isIntegralNumber() && a.path("items_count").intValue()==items.size(),"Unit item count mismatch: "+slug);
            List<Word> words=new ArrayList<>(); Set<String> sourceKeys=new HashSet<>();
            for (JsonNode item : items) {
                String term=text(item,"word",250), part=optional(item,"pos",100);
                String sourceKey="unit/"+unit.sourceId()+"/"+fingerprint(normalize(term)+"\u0000"+normalize(Objects.toString(part,"")));
                require(sourceKeys.add(sourceKey),"Ambiguous duplicate word and part of speech in "+slug+": "+term);
                List<Meaning> meanings=new ArrayList<>();
                JsonNode extra=item.path("extra_meanings");
                require(extra.isMissingNode() || extra.isNull() || extra.isArray(),"extra_meanings must be an array");
                if (extra.isArray()) for (JsonNode meaning : extra) meanings.add(new Meaning(optional(meaning,"pos",100),text(meaning,"meaning",10000),meanings.size()));
                List<Audio> audio=new ArrayList<>();
                for (String field : List.of("audio","audio_female","audio_example","audio_example_female")) {
                    String url=url(item,field);
                    String waveformField=switch(field) { case "audio" -> "audio_waveform"; case "audio_female" -> "audio_waveform_female"; case "audio_example" -> "audio_example_waveform"; default -> "audio_example_waveform_female"; };
                    JsonNode waveform=item.path(waveformField);
                    if (waveform.isMissingNode() || waveform.isNull()) waveform=null;
                    if (waveform!=null) {
                        require(waveform.isArray() && waveform.size()<=4096,"Invalid waveform: "+field);
                        for (JsonNode sample : waveform) require(sample.isNumber() && Double.isFinite(sample.doubleValue()) && sample.doubleValue()>=0 && sample.doubleValue()<=1,"Invalid waveform sample");
                    }
                    require(url!=null || waveform==null,"Waveform without audio URL");
                    if (url!=null) audio.add(new Audio(field,field.contains("example") ? "EXAMPLE" : "WORD",field.endsWith("female") ? "FEMALE" : "UNKNOWN",url,waveform));
                }
                words.add(new Word(sourceKey,term,part,text(item,"meaning",10000),optional(item,"reading",250),url(item,"image"),optional(item,"example",20000),optional(item,"example_meaning",20000),words.size(),List.copyOf(meanings),List.copyOf(audio)));
            }
            result.add(new UnitContent(unit,List.copyOf(words)));
        }
        require(seen.size()==declared.size(),"Book is missing one or more unit payloads");
        result.sort(Comparator.comparingInt(unit -> unit.metadata().position()));
        return new BookContent(book,List.copyOf(result),root.deepCopy());
    }
    private static String text(JsonNode n,String key,int max) { String value=optional(n,key,max); require(value!=null && !value.isBlank(),"Missing "+key); return value; }
    private static String optional(JsonNode n,String key,int max) {
        JsonNode value=n.path(key); if (value.isMissingNode() || value.isNull()) return null;
        require(value.isTextual() && value.textValue().length()<=max,"Invalid "+key); return value.textValue();
    }
    private static String url(JsonNode n,String field) {
        String value=optional(n,field,8192); if (value==null || value.isBlank()) return null;
        URI uri=URI.create(value); require(("https".equals(uri.getScheme()) || "http".equals(uri.getScheme())) && uri.getHost()!=null && uri.getUserInfo()==null,"Invalid media URL"); return value;
    }
    private static String normalize(String value) { return Normalizer.normalize(value,Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT); }
    private static String fingerprint(String value) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8))); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
    private static void require(boolean condition,String message) { if (!condition) throw new IllegalArgumentException(message); }
}
