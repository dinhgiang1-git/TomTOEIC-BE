package com.tomtoeic.analytics;

import java.time.Clock;
import org.springframework.context.annotation.*;

@Configuration
public class LearningClockConfig {
    @Bean("learningClock") Clock learningClock() {return Clock.systemUTC();}
}
