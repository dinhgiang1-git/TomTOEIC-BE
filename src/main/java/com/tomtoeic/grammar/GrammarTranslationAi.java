package com.tomtoeic.grammar;

import java.util.Optional;
import static com.tomtoeic.grammar.GrammarGradingModels.*;

public interface GrammarTranslationAi {
    boolean available();
    default String cacheVersion() { return ""; }
    Optional<Decision> grade(Exercise exercise,String answer,String language);
}
