package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.*;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;
import static org.mockito.Mockito.*;
import static org.mockito.ArgumentMatchers.*;
import static com.tomtoeic.grammar.GrammarGradingModels.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql("/grammar-api-test.sql") @Transactional
class GrammarGradingApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    @MockitoBean GrammarTranslationAi ai;
    String exercise;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    @BeforeEach void seed() {
        String b=id(),l=id(),p=id();exercise=id();
        db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:slug,'A1','A1',1,false,1)").param("id",b).param("slug","test-"+UUID.randomUUID()).update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,position,source_pattern_count) VALUES(:id,:b,'there-is','There is',1,1)").param("id",l).param("b",b).update();
        db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,structure,details_loaded) VALUES(:id,:l,'some-water',1,'There is some + N',true)").param("id",p).param("l",l).update();
        db.sql("INSERT INTO grammar.exercises(id,pattern_id,direction,position,sentence_en,sentence_vi) VALUES(:id,:p,'en_to_vi',1,'There is some water in the bottle.','Có một ít nước trong chai.')").param("id",exercise).param("p",p).update();
    }
    ResultActions request(String answer,String language) throws Exception {
        return mvc.perform(post("/api/grammar/exercises/"+exercise+"/grade").contentType(MediaType.APPLICATION_JSON)
            .content(json.writeValueAsString(Map.of("answer",answer,"language",language))));
    }
    @Test void exactMatchIsPublicAndDoesNotCallAi() throws Exception {
        request("CÓ MỘT ÍT NƯỚC TRONG CHAI!","vi").andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.verdict").value("correct")).andExpect(jsonPath("$.source").value("exact"));
        verifyNoInteractions(ai);
    }
    @Test void missingProviderIsUnavailableNotIncorrect() throws Exception {
        when(ai.available()).thenReturn(false);
        request("Trong chai có một ít nước.","vi").andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("unavailable"))
            .andExpect(jsonPath("$.source").value("unavailable")).andExpect(jsonPath("$.referenceTranslation").value("Có một ít nước trong chai."));
        verify(ai,never()).grade(any(),anyString(),anyString());
    }
    @Test void usesServerReferenceAndPreservesProviderVerdict() throws Exception {
        when(ai.available()).thenReturn(true);
        when(ai.grade(any(),anyString(),eq("vi"))).thenReturn(Optional.of(new Decision("correct","Bạn diễn đạt đúng và đủ ý rồi!")));
        request("Trong chai có một ít nước.","vi").andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("correct")).andExpect(jsonPath("$.source").value("ai"));
        verify(ai).grade(argThat(e -> e.sentenceEn().equals("There is some water in the bottle.") && e.sentenceVi().equals("Có một ít nước trong chai.")),eq("Trong chai có một ít nước."),eq("vi"));
        when(ai.grade(any(),anyString(),eq("vi"))).thenReturn(Optional.of(new Decision("partial","Bạn thử bổ sung nơi chốn nhé.")));
        request("Có một ít nước.","vi").andExpect(jsonPath("$.verdict").value("partial"));
        when(ai.grade(any(),anyString(),eq("vi"))).thenReturn(Optional.of(new Decision("incorrect","Câu này chưa đúng ý câu gốc, mình thử lại nhé.")));
        request("Không có nước ở ngoài sân.","vi").andExpect(jsonPath("$.verdict").value("incorrect"));
    }
    @Test void providerFailureDoesNotCountAsWrong() throws Exception {
        when(ai.available()).thenReturn(true);when(ai.grade(any(),anyString(),anyString())).thenReturn(Optional.empty());
        request("nước trong chai","vi").andExpect(status().isOk()).andExpect(jsonPath("$.verdict").value("unavailable"));
    }
    @Test void validatesInputLanguageAndExerciseMembership() throws Exception {
        request(" ","vi").andExpect(status().isBadRequest());
        request("x".repeat(2001),"vi").andExpect(status().isBadRequest());
        request("hello","en").andExpect(status().isBadRequest());
        request("bonjour","fr").andExpect(status().isBadRequest());
        mvc.perform(post("/api/grammar/exercises/"+id()+"/grade").contentType(MediaType.APPLICATION_JSON).content("{\"answer\":\"x\",\"language\":\"vi\"}"))
            .andExpect(status().isNotFound());
        verifyNoInteractions(ai);
    }
    @Test void acceptsEnglishTargetForReverseDirection() throws Exception {
        db.sql("UPDATE grammar.exercises SET direction='vi_to_en' WHERE id=:id").param("id",exercise).update();
        request("There is some water in the bottle!","en").andExpect(jsonPath("$.source").value("exact"));
        request("Có một ít nước trong chai.","vi").andExpect(status().isBadRequest());
    }
}
