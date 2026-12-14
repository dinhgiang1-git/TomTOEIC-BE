package com.tomtoeic.dictionary;
import java.util.*;
import jakarta.validation.constraints.*;
public final class DictionaryModels {
 private DictionaryModels(){}
 public record Entry(String id,String wordId,String source,String term,String ipaUs,String ipaUk,String partOfSpeech,String meaningVi,List<?> additionalMeanings,String exampleEn,String exampleVi,List<?> audio,String cefrLevel,String collection,Boolean inNotebook,Boolean known,String sourceName,String sourceUrl,String license){}
 public record Lookup(String query,String lemma,String direction,List<Entry> matches){}
 public record TranslateInput(@NotBlank @Size(max=500)String text,@NotBlank @Pattern(regexp="en_to_vi|vi_to_en")String direction,@Size(max=500)String contextSentence){}
 public record Keyword(String term,String ipa,String meaningVi,String wordId){}
 public record Translation(String translation,String contextNote,List<Keyword> keywords,String source,String reason){}
 public record SaveInput(@NotBlank @Pattern(regexp="tomtoeic|dict")String source,@NotBlank @Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}")String entryId,@NotBlank @Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}")String notebookId,@NotBlank @Size(max=36)String requestId){}
 public record Saved(String wordId,String notebookId,boolean reviewQueued,boolean inNotebook){}
}
