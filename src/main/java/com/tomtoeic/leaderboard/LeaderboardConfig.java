package com.tomtoeic.leaderboard;

import java.time.Clock;
import org.springframework.context.annotation.*;

@Configuration
public class LeaderboardConfig {
    @Bean public Clock leaderboardClock() {return Clock.systemUTC();}
}
