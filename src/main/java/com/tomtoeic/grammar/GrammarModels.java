package com.tomtoeic.grammar;

import java.util.List;

public final class GrammarModels {
    private GrammarModels() {}
    public record Page<T>(List<T> items,int page,int size,long total) {}
    public record BookRow(String id,String slug,String title,String subtitle,String level,String description,int position,
                       String coverUrl,boolean premium,String freeLessonSlug,int sourceLessonCount,
                       long lessonCount,long patternCount,long detailedPatternCount) {}
    public record ProgressLesson(String id,long patternCount) {}
    public record Book(String id,String slug,String title,String subtitle,String level,String description,int position,
                       String coverUrl,boolean premium,String freeLessonSlug,int sourceLessonCount,
                       long lessonCount,long patternCount,long detailedPatternCount,List<ProgressLesson> progressLessons) {}
    public record Lesson(String id,String bookId,String slug,String titleVi,String titleEn,String topicVi,
                         boolean available,int position,int sourcePatternCount,long patternCount,long detailedPatternCount) {}
    public record Example(String id,String patternId,int position,String exampleEn,String exampleVi,String audioUrl,String audioUrlFemale) {}
    public record PatternRow(String id,String lessonId,String slug,int position,String structure,String shortMeaning,String definition,
                             String scope,String note,boolean detailsLoaded,long exampleCount,long exerciseCount,String firstExampleId) {}
    public record Pattern(String id,String lessonId,String slug,int position,String structure,String shortMeaning,String definition,
                          String scope,String note,boolean detailsLoaded,long exampleCount,long exerciseCount,Example firstExample) {}
    public record Exercise(String id,String patternId,String direction,int position,String sentenceEn,String sentenceVi,String hint) {}
}
