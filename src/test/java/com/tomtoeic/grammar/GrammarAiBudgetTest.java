package com.tomtoeic.grammar;

import java.time.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;

class GrammarAiBudgetTest {
    @Test void boundsGuestUserGlobalAndDailyUsage() {
        Instant now=Instant.parse("2026-12-08T00:00:00Z");var budget=new GrammarAiBudget();
        for (int i=0;i<5;i++) assertThat(budget.allow("guest",false,now)).isTrue();
        assertThat(budget.allow("guest",false,now)).isFalse();
        for (int i=0;i<15;i++) assertThat(budget.allow("user",true,now)).isTrue();
        assertThat(budget.allow("user",true,now)).isFalse();
        for (int i=0;i<40;i++) assertThat(budget.allow("other"+i,false,now)).isTrue();
        assertThat(budget.allow("extra",false,now)).isFalse();
        int daily=60;
        for (int minute=1;minute<=3;minute++) for (int i=0;i<60 && daily<200;i++,daily++) assertThat(budget.allow("guest"+i,false,now.plusSeconds(60L*minute))).isTrue();
        assertThat(budget.allow("another",false,now.plusSeconds(600))).isFalse();
        assertThat(budget.allow("another",false,now.plusSeconds(86400))).isTrue();
    }
    @Test void limitsConcurrentRequests() {
        var budget=new GrammarAiBudget();
        assertThat(budget.enter("one",true)).isTrue();
        assertThat(budget.enter("two",true)).isTrue();
        assertThat(budget.enter("three",true)).isTrue();
        assertThat(budget.enter("four",true)).isTrue();
        assertThat(budget.enter("five",true)).isFalse();
        budget.exit();
        assertThat(budget.enter("five",true)).isTrue();
        for (int i=0;i<4;i++) budget.exit();
    }
}
