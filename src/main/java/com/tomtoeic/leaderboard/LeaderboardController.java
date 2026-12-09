package com.tomtoeic.leaderboard;

import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import static com.tomtoeic.leaderboard.LeaderboardModels.*;

@RestController
public class LeaderboardController {
    private final LeaderboardService leaderboard;
    public LeaderboardController(LeaderboardService leaderboard) {this.leaderboard=leaderboard;}
    @GetMapping("/api/leaderboard") public Board board(@RequestParam(defaultValue="points") String type,@AuthenticationPrincipal Jwt jwt,HttpServletResponse response) {
        response.setHeader("Cache-Control","no-store");return leaderboard.board(type,jwt==null ? null : jwt.getSubject());
    }
}
