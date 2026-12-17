package com.tomtoeic.billing;

import com.tomtoeic.analytics.LearningEventModels.WeakSkill;
import java.util.*;
import org.springframework.stereotype.Component;

/** Rank recent practice using a Beta(2,2) prior to temper very small samples. */
@Component
public class StudyCoach {
    public record Advice(String domain,String skill,long correct,long attempts,Integer target,int retest) {}

    public Advice analyse(List<WeakSkill> skills,Integer goal) {
        var focus=skills.stream().min(Comparator.comparingDouble(
            (WeakSkill skill)->(skill.correctCount()+2.0)/(skill.gradedCount()+4.0))
            .thenComparing(Comparator.comparingLong(WeakSkill::gradedCount).reversed())).orElseThrow();
        int retest=Math.min(10,(int)Math.floor(10.0*focus.correctCount()/focus.gradedCount())+1);
        return new Advice(focus.domain(),focus.skillTag(),focus.correctCount(),focus.gradedCount(),goal,retest);
    }
}
