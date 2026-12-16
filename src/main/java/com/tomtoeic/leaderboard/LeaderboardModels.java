package com.tomtoeic.leaderboard;

import java.time.LocalDate;
import java.util.List;

public final class LeaderboardModels {
    private LeaderboardModels() {}
    public enum Kind {GRAMMAR_BOSS,GRAMMAR,VOCABULARY,VIDEO,EXAM,SPEAKING,WRITING}
    public record Entry(Long rank,String userId,String displayName,String avatarUrl,long totalPoints,long currentStreak) {}
    public record Board(String type,String timezone,LocalDate asOfDate,long totalParticipants,List<Entry> top,Entry me) {}
}
