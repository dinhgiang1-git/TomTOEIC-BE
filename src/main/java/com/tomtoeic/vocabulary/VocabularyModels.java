package com.tomtoeic.vocabulary;

import jakarta.validation.constraints.*;
import java.time.OffsetDateTime;
import java.util.List;

public final class VocabularyModels {
    private VocabularyModels() {}
    public record Page<T>(List<T> items, int page, int size, long total) {}
    public record Book(String id,String slug,String title,String level,String collection,String coverUrl,
                       boolean premium,long topicCount,long wordCount,Integer sourceTopicCount,Integer sourceWordCount) {}
    public record Collection(String id,String code,String title,List<Book> books) {}
    public record CollectionRow(String id,String code,String title) {}
    public record Unit(String id,String bookId,String slug,String title,String coverUrl,int position,long wordCount,Integer sourceWordCount) {}
    public record AdditionalMeaning(String id,String part,String meaning) {}
    public record Audio(String id,String kind,String locale,String gender,String url) {}
    public record WordRow(String id,String term,String part,String ipa,String meaning,String example,String translation,String imageUrl) {}
    public record Word(String id,String term,String part,String ipa,String meaning,String example,String translation,String imageUrl,
                       List<AdditionalMeaning> additionalMeanings,List<Audio> audio) {}
    public record State(@NotNull Boolean known,@NotNull Boolean flagged) {}
    public record WordState(String unitId,String wordId,boolean known,boolean flagged,OffsetDateTime updatedAt) {}
    public record BookProgress(String bookId,String bookSlug,long wordCount,long knownCount,long flaggedCount,long topicCount,long completedTopicCount) {}
    public record UnitProgress(String unitId,long wordCount,long knownCount,long flaggedCount) {}
    public record Notebook(String id,String title,String description,long wordCount) {}
    public record NotebookInput(@NotBlank @Size(max=250) String title,@Size(max=5000) String description) {}
    public record WordInput(@NotBlank @Size(max=120) String term,@NotBlank @Size(max=250) String meaning,
                            @Size(max=100) String ipa,@Size(max=70) String part,
                            @Size(max=500) String example,@Size(max=500) String translation) {}
}
