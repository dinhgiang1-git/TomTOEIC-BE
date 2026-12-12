package com.tomtoeic.vocabulary;

import java.time.*;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.*;
import static com.tomtoeic.vocabulary.FsrsScheduler.*;

class FsrsSchedulerTest {
    final FsrsScheduler scheduler=new FsrsScheduler();final Instant now=Instant.parse("2026-12-09T00:00:00Z");
    CardState fresh() {return new CardState(State.NEW,0,5,0,0,null);}
    @Test void newCardUsesVersion45WeightsAndExplicitLearningSteps() {
        assertThat(scheduler.schedule(fresh(),1,now).stability()).isEqualTo(.4872);
        assertThat(scheduler.schedule(fresh(),2,now).stability()).isEqualTo(1.4003);
        var good=scheduler.schedule(fresh(),3,now);assertThat(good.stability()).isEqualTo(3.7145);assertThat(good.state()).isEqualTo(State.LEARNING);assertThat(good.dueAt()).isEqualTo(now.plusSeconds(600));
        var easy=scheduler.schedule(fresh(),4,now);assertThat(easy.stability()).isEqualTo(13.8206);assertThat(easy.scheduledDays()).isEqualTo(14);assertThat(easy.state()).isEqualTo(State.REVIEW);
        assertThat(scheduler.schedule(fresh(),1,now).dueAt()).isEqualTo(now.plusSeconds(60));assertThat(scheduler.schedule(fresh(),2,now).dueAt()).isEqualTo(now.plusSeconds(300));
    }
    @Test void forgettingCurveHasNinetyPercentRecallAtStability() {assertThat(retrievability(4,4)).isCloseTo(.9,within(1e-12));assertThat(retrievability(0,4)).isEqualTo(1);assertThat(retrievability(20,4)).isLessThan(.9);}
    @Test void matureLapseReducesStabilityAndReschedulesShortWithoutLosingReviewHistory() {
        var current=new CardState(State.REVIEW,30,5,7,2,now.minusSeconds(30*86400));var next=scheduler.schedule(current,1,now);
        assertThat(next.state()).isEqualTo(State.RELEARNING);assertThat(next.lapses()).isEqualTo(3);assertThat(next.reps()).isEqualTo(8);assertThat(next.stability()).isLessThan(30);assertThat(next.scheduledDays()).isZero();assertThat(next.dueAt()).isEqualTo(now.plusSeconds(60));
    }
    @Test void successfulReviewGrowsStabilityWithHardGoodEasyOrderingAndDifficultyBounds() {
        var current=new CardState(State.REVIEW,4,5.1618,4,0,now.minusSeconds(4*86400));var hard=scheduler.schedule(current,2,now);var good=scheduler.schedule(current,3,now);var easy=scheduler.schedule(current,4,now);
        assertThat(hard.stability()).isGreaterThan(4);assertThat(good.stability()).isGreaterThan(hard.stability());assertThat(easy.stability()).isGreaterThan(good.stability());assertThat(easy.scheduledDays()).isGreaterThan(good.scheduledDays());
        assertThat(scheduler.schedule(new CardState(State.REVIEW,100,10,5,0,now.minusSeconds(100*86400)),1,now).difficulty()).isLessThanOrEqualTo(10);
        assertThat(scheduler.schedule(new CardState(State.REVIEW,100,1,5,0,now.minusSeconds(100*86400)),4,now).difficulty()).isGreaterThanOrEqualTo(1);
    }
    @Test void learningAndRelearningGraduateWithoutRepeatedlyAddingLapses() {
        var current=new CardState(State.RELEARNING,.5,6,8,3,now.minusSeconds(60));assertThat(scheduler.schedule(current,1,now).lapses()).isEqualTo(3);
        var good=scheduler.schedule(current,3,now);assertThat(good.state()).isEqualTo(State.REVIEW);assertThat(good.scheduledDays()).isEqualTo(1);
        var easy=scheduler.schedule(current,4,now);assertThat(easy.scheduledDays()).isGreaterThan(good.scheduledDays());assertThat(easy.stability()).isGreaterThan(current.stability());
    }
    @Test void rejectsInvalidInputsClampsNegativeClockSkewAndUsesFsrs45MeanReversion() {
        assertThatThrownBy(() -> scheduler.schedule(fresh(),0,now)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> scheduler.schedule(new CardState(State.REVIEW,0,5,1,0,now),3,now)).isInstanceOf(IllegalArgumentException.class);
        var skewed=scheduler.schedule(new CardState(State.REVIEW,4,5,1,0,now.plusSeconds(30)),3,now);
        assertThat(skewed.elapsedDays()).isZero();assertThat(skewed.state()).isEqualTo(State.REVIEW);
        // FSRS-4.5 mean reversion target is D0(4) = W[4] - W[5] (~3.932), so rating Good on D=5.1618 reverts downward.
        var reverted=scheduler.schedule(new CardState(State.REVIEW,4,5.1618,1,0,now.minusSeconds(4*86400)),3,now);
        assertThat(reverted.difficulty()).isLessThan(5.1618);
        assertThat(scheduler.schedule(new CardState(State.REVIEW,36500,1,100,0,Instant.parse("1900-01-01T00:00:00Z")),4,now).scheduledDays()).isLessThanOrEqualTo(MAXIMUM_INTERVAL);
    }
}
