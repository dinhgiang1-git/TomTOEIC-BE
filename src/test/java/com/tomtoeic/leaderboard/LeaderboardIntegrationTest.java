package com.tomtoeic.leaderboard;

import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.time.*;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;
import static com.tomtoeic.leaderboard.LeaderboardModels.Kind;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql({"/vocabulary-api-test.sql","/grammar-api-test.sql","/leaderboard-test.sql"}) @Transactional
class LeaderboardIntegrationTest {
    @Autowired MockMvc mvc;@Autowired JdbcClient db;@Autowired ObjectMapper json;
    @Autowired LearningRewards rewards;@Autowired LeaderboardService boards;
    @MockitoBean(name="leaderboardClock") Clock clock;
    String user,word,unit,exercise,c,b,gb,gl,gp;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    void now(String instant) {when(clock.instant()).thenReturn(Instant.parse(instant));}
    String user(String name) {
        String id=id();db.sql("INSERT INTO auth.users(id,email,display_name,password_hash) VALUES(:id,:email,:name,'test-only')")
            .param("id",id).param("email",UUID.randomUUID()+"@example.com").param("name",name).update();return id;
    }
    @BeforeEach void seed() {
        now("2026-12-08T17:00:01Z");user=user("Learner");word=id();unit=id();exercise=id();
        c=id();b=id();gb=id();gl=id();gp=id();
        db.sql("INSERT INTO vocabulary.collections(id,code,title) VALUES(:id,'TOEIC','TOEIC')").param("id",c).update();
        db.sql("INSERT INTO vocabulary.books(id,collection_id,slug,title,level_code) VALUES(:id,:c,:slug,'A1','A1')").param("id",b).param("c",c).param("slug",id()).update();
        db.sql("INSERT INTO vocabulary.units(id,book_id,slug,title) VALUES(:id,:b,'people','People')").param("id",unit).param("b",b).update();
        db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi,example_en,example_vi) VALUES(:id,'friend','bạn bè','My friend is here.','Bạn tôi ở đây.')").param("id",word).update();
        db.sql("INSERT INTO vocabulary.unit_words(id,unit_id,word_id,sort_order) VALUES(:id,:unit,:word,0)").param("id",id()).param("unit",unit).param("word",word).update();
        db.sql("INSERT INTO vocabulary.word_audio(id,word_id,audio_kind,locale,voice_gender,audio_url) VALUES(:id,:word,'EXAMPLE','und','UNKNOWN','https://example.com/a.mp3')").param("id",id()).param("word",word).update();
        db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:slug,'A1','A1',1,false,1)").param("id",gb).param("slug",id()).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,position,source_pattern_count) VALUES(:id,:b,'be','Be',1,1)").param("id",gl).param("b",gb).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,structure,details_loaded) VALUES(:id,:l,'be',1,'S + be',true)").param("id",gp).param("l",gl).update();
        db.sql("INSERT INTO grammar.exercises(id,pattern_id,direction,position,sentence_en,sentence_vi) VALUES(:id,:p,'en_to_vi',1,'My friend is here.','Bạn tôi ở đây.')").param("id",exercise).param("p",gp).update();
    }
    String checkPath() {return "/api/vocabulary/words/"+word+"/check";}
    ResultActions check(String mode,String answer) throws Exception {
        return mvc.perform(post(checkPath()).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("mode",mode,"answer",answer))));
    }
    @Test void startsEmptyWithNoFakeParticipantsAndZeroMe() throws Exception {
        mvc.perform(get("/api/leaderboard")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.totalParticipants").value(0)).andExpect(jsonPath("$.top.length()").value(0)).andExpect(jsonPath("$.me").doesNotExist());
        mvc.perform(get("/api/leaderboard").with(jwt().jwt(j -> j.subject(user)))).andExpect(jsonPath("$.me.totalPoints").value(0)).andExpect(jsonPath("$.me.rank").doesNotExist());
        mvc.perform(get("/api/leaderboard").param("type","fake")).andExpect(status().isBadRequest());
    }
    @Test void serverChecksVocabularyAndDeduplicatesAllModes() throws Exception {
        mvc.perform(post(checkPath()).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"typing\",\"answer\":\"friend\"}")).andExpect(status().isUnauthorized());
        check("typing","not friend").andExpect(jsonPath("$.correct").value(false)).andExpect(jsonPath("$.pointsAwarded").value(0));
        check("typing","FRIEND").andExpect(jsonPath("$.correct").value(true)).andExpect(jsonPath("$.pointsAwarded").value(1));
        check("choice","bạn bè").andExpect(jsonPath("$.pointsAwarded").value(0));
        check("fill","friend").andExpect(jsonPath("$.pointsAwarded").value(0));
        check("dictation","My friend is here!").andExpect(jsonPath("$.correct").value(true)).andExpect(jsonPath("$.pointsAwarded").value(0));
        var board=boards.board("points",user);assertThat(board.me().totalPoints()).isEqualTo(1);assertThat(board.me().currentStreak()).isEqualTo(1);
        assertThat(db.sql("SELECT count(*) FROM leaderboard.activity_days WHERE user_id=:id").param("id",user).query(Long.class).single()).isEqualTo(1);
    }
    @Test void onlyServerCorrectGrammarAwardsAndGuestDoesNot() throws Exception {
        String path="/api/grammar/exercises/"+exercise+"/grade";
        String answer=json.writeValueAsString(Map.of("answer","Bạn tôi ở đây.","language","vi"));
        mvc.perform(post(path).contentType(MediaType.APPLICATION_JSON).content(answer)).andExpect(status().isOk());
        assertThat(boards.board("points",user).me().totalPoints()).isZero();
        for (int i=0;i<2;i++) mvc.perform(post(path).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(answer)).andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("correct"));
        mvc.perform(post(path).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(Map.of("answer","Something different","language","vi"))))
            .andExpect(jsonPath("$.verdict").value("unavailable"));
        assertThat(boards.board("points",user).me().totalPoints()).isEqualTo(1);
    }
    @Test void listeningAndVocabularyDoNotDoubleCountSameWord() throws Exception {
        JsonNode lesson=json.readTree(mvc.perform(get("/api/listening/lessons/"+unit)).andReturn().getResponse().getContentAsString());
        String payload=json.writeValueAsString(Map.of("contentVersion",lesson.path("contentVersion").asText(),"answer","My friend is here."));
        String path="/api/listening/lessons/"+unit+"/segments/"+word+"/check";
        mvc.perform(post(path).with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content(payload)).andExpect(jsonPath("$.correct").value(true));
        check("typing","friend").andExpect(jsonPath("$.pointsAwarded").value(0));
        assertThat(boards.board("points",user).me().totalPoints()).isEqualTo(1);
    }
    @Test void respectsVietnamMidnightReviewDaysAndBrokenStreak() {
        now("2026-12-08T16:59:59Z");assertThat(rewards.verifiedCorrect(user,Kind.GRAMMAR,exercise)).isEqualTo(1);
        now("2026-12-08T17:00:01Z");assertThat(rewards.verifiedCorrect(user,Kind.GRAMMAR,exercise)).isZero();
        var board=boards.board("streak",user);assertThat(board.asOfDate()).isEqualTo(LocalDate.of(2026,12,9));assertThat(board.me().currentStreak()).isEqualTo(2);assertThat(board.me().totalPoints()).isEqualTo(1);
        now("2026-12-09T17:00:01Z");assertThat(boards.board("streak",user).me().currentStreak()).isEqualTo(2);
        now("2026-12-10T17:00:01Z");assertThat(boards.board("streak",user).me().currentStreak()).isZero();
        rewards.verifiedCorrect(user,Kind.GRAMMAR,exercise);assertThat(boards.board("streak",user).me().currentStreak()).isEqualTo(1);
    }
    @Test void ranksAcrossAllParticipantsTopFifteenAndExcludesInactiveUsers() throws Exception {
        for (int i=1;i<=17;i++) {
            String other=user("Learner "+i);for (int score=0;score<i;score++) rewards.verifiedCorrect(other,Kind.GRAMMAR,id());
        }
        rewards.verifiedCorrect(user,Kind.GRAMMAR,exercise);
        var board=boards.board("points",user);assertThat(board.top()).hasSize(15);assertThat(board.totalParticipants()).isEqualTo(18);assertThat(board.top().getFirst().totalPoints()).isEqualTo(17);assertThat(board.me().rank()).isGreaterThan(15);
        String winner=board.top().getFirst().userId();db.sql("UPDATE auth.users SET deactivated_at=CURRENT_TIMESTAMP WHERE id=:id").param("id",winner).update();
        assertThat(boards.board("points",user).totalParticipants()).isEqualTo(17);
        var result=mvc.perform(get("/api/leaderboard").with(jwt().jwt(j -> j.subject(user)))).andExpect(status().isOk()).andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("email","password","googleSubject");
    }
    @Test void validatesModesAndRefusesPrivateWordsAndUnsupportedFill() throws Exception {
        check("matching","friend").andExpect(status().isBadRequest());check("typing"," ").andExpect(status().isBadRequest());
        String privateWord=id();db.sql("INSERT INTO vocabulary.words(id,term,meaning_vi) VALUES(:id,'private','riêng')").param("id",privateWord).update();
        mvc.perform(post("/api/vocabulary/words/"+privateWord+"/check").with(jwt().jwt(j -> j.subject(user))).contentType(MediaType.APPLICATION_JSON).content("{\"mode\":\"typing\",\"answer\":\"private\"}")).andExpect(status().isNotFound());
        db.sql("UPDATE vocabulary.words SET example_en='She is here.' WHERE id=:id").param("id",word).update();check("fill","friend").andExpect(status().isBadRequest());
        assertThat(boards.board("points",user).me().totalPoints()).isZero();
    }
    @Test void streakOrderDiffersFromPointOrderAndTieOrderIsStable() {
        String other=user("Other");now("2026-12-07T17:00:01Z");rewards.verifiedCorrect(user,Kind.GRAMMAR,exercise);
        now("2026-12-08T17:00:01Z");rewards.verifiedCorrect(user,Kind.GRAMMAR,exercise);
        for (int i=0;i<3;i++) rewards.verifiedCorrect(other,Kind.GRAMMAR,id());
        assertThat(boards.board("points",user).top().getFirst().userId()).isEqualTo(other);
        assertThat(boards.board("streak",user).top().getFirst().userId()).isEqualTo(user);
        assertThat(boards.board("streak",user).top()).isEqualTo(boards.board("streak",user).top());
    }
    @Test @Transactional(propagation=Propagation.NOT_SUPPORTED)
    void concurrentRetriesAwardOnceAndDoNotDuplicateDay() throws Exception {
        // This method runs after seed outside a test transaction; explicitly clean its fixtures.
        ExecutorService pool=Executors.newFixedThreadPool(4);
        try {
            List<Future<Integer>> futures=new ArrayList<>();for (int i=0;i<4;i++) futures.add(pool.submit(() -> rewards.verifiedCorrect(user,Kind.VOCABULARY,word)));
            int sum=0;for (Future<Integer> f : futures) sum+=f.get(10,TimeUnit.SECONDS);assertThat(sum).isEqualTo(1);
            assertThat(db.sql("SELECT count(*) FROM leaderboard.activity_days WHERE user_id=:id").param("id",user).query(Long.class).single()).isEqualTo(1);
        } finally {
            pool.shutdownNow();
            db.sql("DELETE FROM leaderboard.activity_days WHERE user_id=:id").param("id",user).update();db.sql("DELETE FROM leaderboard.awards WHERE user_id=:id").param("id",user).update();
            db.sql("DELETE FROM auth.users WHERE id=:id").param("id",user).update();
            db.sql("DELETE FROM vocabulary.word_audio WHERE word_id=:id").param("id",word).update();
            db.sql("DELETE FROM vocabulary.unit_words WHERE unit_id=:id").param("id",unit).update();
            db.sql("DELETE FROM vocabulary.units WHERE id=:id").param("id",unit).update();
            db.sql("DELETE FROM vocabulary.words WHERE id=:id").param("id",word).update();
            db.sql("DELETE FROM vocabulary.books WHERE id=:id").param("id",b).update();
            db.sql("DELETE FROM vocabulary.collections WHERE id=:id").param("id",c).update();
            db.sql("DELETE FROM grammar.exercises WHERE id=:id").param("id",exercise).update();
            db.sql("DELETE FROM grammar.patterns WHERE id=:id").param("id",gp).update();
            db.sql("DELETE FROM grammar.lessons WHERE id=:id").param("id",gl).update();
            db.sql("DELETE FROM grammar.books WHERE id=:id").param("id",gb).update();
        }
    }
}
