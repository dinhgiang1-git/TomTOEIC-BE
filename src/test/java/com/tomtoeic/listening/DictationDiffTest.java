package com.tomtoeic.listening;

import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class DictationDiffTest {
    @Test void normalizesCaseUnicodePunctuationAndApostrophes() {
        assertThat(DictationDiff.tokens("Ｉ’m HERE!" )).containsExactly("i'm","here");
        assertThat(DictationDiff.compare("I'm here.","I’m HERE!")).allMatch(t -> t.operation().equals("equal"));
        assertThat(DictationDiff.tokens("twenty-one")).containsExactly("twenty","one");
    }
    @Test void reportsReplacementMissingAndExtraTokens() {
        assertThat(DictationDiff.compare("I am here","I was here")).anyMatch(t -> t.operation().equals("replace") && t.expected().equals("am") && t.actual().equals("was"));
        assertThat(DictationDiff.compare("I am here","")).hasSize(3).allMatch(t -> t.operation().equals("delete"));
        assertThat(DictationDiff.compare("I am here","I am right here")).anyMatch(t -> t.operation().equals("insert") && t.actual().equals("right"));
        assertThat(DictationDiff.compare("I am here","I'm here")).anyMatch(t -> !t.operation().equals("equal"));
    }
}
