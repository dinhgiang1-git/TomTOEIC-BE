package com.tomtoeic.grammar;

import com.github.f4b6a3.ulid.UlidCreator;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@SpringBootTest @AutoConfigureMockMvc @ActiveProfiles("test")
@Sql("/grammar-api-test.sql") @Transactional
class GrammarApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcClient db;
    String slug,book,lesson,partialLesson,pattern,partialPattern,example;
    static String id() {return UlidCreator.getMonotonicUlid().toString();}
    String path() {return "/api/grammar/books/"+slug;}
    String patternPath() {return path()+"/lessons/complete/patterns/shared-slug";}
    @BeforeEach void seed() {
        slug="test-"+UUID.randomUUID();book=id();lesson=id();partialLesson=id();pattern=id();partialPattern=id();example=id();
        db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position,premium,source_lesson_count,free_lesson_slug) VALUES(:id,:slug,'Ngữ pháp A1','A1',1,false,3,'complete')")
            .param("id",book).param("slug",slug).update();
        for (boolean complete : new boolean[]{false,true}) {
            String lessonId=complete ? lesson : partialLesson,patternId=complete ? pattern : partialPattern;
            String exampleId=complete ? example : id();
            db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,title_en,topic_vi,available,position,source_pattern_count) VALUES(:id,:book,:slug,:title,'Be','Động từ',true,:position,1)")
                .param("id",lessonId).param("book",book).param("slug",complete ? "complete" : "partial").param("title",complete ? "Bài đủ" : "Bài thiếu").param("position",complete ? 1 : 2).update();
            db.sql("INSERT INTO grammar.patterns(id,lesson_id,slug,position,structure,short_meaning,definition,scope,note,details_loaded,first_example_id) VALUES(:id,:lesson,'shared-slug',1,'S + be','là','Định nghĩa','Hiện tại','Ghi chú',:complete,:example)")
                .param("id",patternId).param("lesson",lessonId).param("complete",complete).param("example",exampleId).update();
            db.sql("INSERT INTO grammar.examples(id,pattern_id,position,example_en,example_vi,audio_url,audio_url_female) VALUES(:id,:pattern,1,'I am here.','Tôi ở đây.','https://example.com/a.mp3','https://example.com/f.mp3')")
                .param("id",exampleId).param("pattern",patternId).update();
        }
        for (String direction : new String[]{"en_to_vi","vi_to_en"}) db.sql("INSERT INTO grammar.exercises(id,pattern_id,direction,position,sentence_en,sentence_vi,hint) VALUES(:id,:pattern,:direction,1,'I am here.','Tôi ở đây.','be')")
            .param("id",id()).param("pattern",pattern).param("direction",direction).update();
    }
    @Test void readsBooksAndOrderedLessonsWithActualCounts() throws Exception {
        mvc.perform(get("/api/grammar/books")).andExpect(status().isOk());
        mvc.perform(get(path())).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$.id").value(book)).andExpect(jsonPath("$.sourceLessonCount").value(3)).andExpect(jsonPath("$.lessonCount").value(2))
            .andExpect(jsonPath("$.patternCount").value(2)).andExpect(jsonPath("$.detailedPatternCount").value(1));
        mvc.perform(get(path()+"/lessons")).andExpect(status().isOk()).andExpect(jsonPath("$[0].id").value(lesson)).andExpect(jsonPath("$[1].id").value(partialLesson));
        mvc.perform(get(path()+"/lessons/complete")).andExpect(status().isOk()).andExpect(jsonPath("$.titleVi").value("Bài đủ"));
    }
    @Test void readsPatternDetailsFirstExampleAndAudio() throws Exception {
        mvc.perform(get(patternPath())).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(pattern))
            .andExpect(jsonPath("$.detailsLoaded").value(true)).andExpect(jsonPath("$.exampleCount").value(1)).andExpect(jsonPath("$.exerciseCount").value(2))
            .andExpect(jsonPath("$.scope").value("Hiện tại")).andExpect(jsonPath("$.firstExample.id").value(example))
            .andExpect(jsonPath("$.firstExample.audioUrlFemale").value("https://example.com/f.mp3"));
        mvc.perform(get(patternPath()+"/examples")).andExpect(status().isOk()).andExpect(jsonPath("$[0].patternId").value(pattern));
        mvc.perform(get(path()+"/lessons/complete/patterns")).andExpect(status().isOk()).andExpect(jsonPath("$[0].firstExample.id").value(example));
    }
    @Test void keepsSamePatternSlugsSeparateByParentAndMarksMissingDetails() throws Exception {
        String partial=path()+"/lessons/partial/patterns/shared-slug";
        mvc.perform(get(partial)).andExpect(status().isOk()).andExpect(jsonPath("$.id").value(partialPattern))
            .andExpect(jsonPath("$.detailsLoaded").value(false)).andExpect(jsonPath("$.exampleCount").value(1)).andExpect(jsonPath("$.exerciseCount").value(0));
        mvc.perform(get(partial+"/exercises")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(0)).andExpect(jsonPath("$.items.length()").value(0));
        mvc.perform(get(path()+"/lessons/partial/patterns")).andExpect(jsonPath("$[0].id").value(partialPattern));
    }
    @Test void filtersDirectionsAndPaginatesWithoutMixingPatterns() throws Exception {
        mvc.perform(get(patternPath()+"/exercises").param("size","1")).andExpect(status().isOk())
            .andExpect(jsonPath("$.total").value(2)).andExpect(jsonPath("$.items.length()").value(1)).andExpect(jsonPath("$.items[0].direction").value("en_to_vi"));
        mvc.perform(get(patternPath()+"/exercises").param("size","1").param("page","1")).andExpect(jsonPath("$.items[0].direction").value("vi_to_en"));
        mvc.perform(get(patternPath()+"/exercises").param("direction","vi_to_en")).andExpect(status().isOk()).andExpect(jsonPath("$.total").value(1))
            .andExpect(jsonPath("$.items[0].sentenceEn").value("I am here.")).andExpect(jsonPath("$.items[0].hint").value("be"));
        mvc.perform(get(patternPath()+"/exercises").param("page","99")).andExpect(status().isOk()).andExpect(jsonPath("$.items.length()").value(0));
    }
    @Test void rejectsInvalidParametersAndMissingHierarchy() throws Exception {
        for (String size : new String[]{"0","201","abc"}) mvc.perform(get(patternPath()+"/exercises").param("size",size)).andExpect(status().isBadRequest());
        mvc.perform(get(patternPath()+"/exercises").param("page","-1")).andExpect(status().isBadRequest());
        mvc.perform(get(patternPath()+"/exercises").param("direction","wrong")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/grammar/books/missing/lessons/complete/patterns/shared-slug/examples")).andExpect(status().isNotFound());
        mvc.perform(get(path()+"/lessons/missing/patterns")).andExpect(status().isNotFound());
        mvc.perform(get(patternPath().replace("shared-slug","missing"))).andExpect(status().isNotFound());
        mvc.perform(get(path()+"/lessons/' OR 1=1 --/patterns")).andExpect(status().isNotFound());
    }
    @Test void permitsOnlyReadRequestsPubliclyAndPreservesCors() throws Exception {
        mvc.perform(get(path()).header("Origin","http://localhost:3000")).andExpect(status().isOk()).andExpect(header().string("Access-Control-Allow-Origin","http://localhost:3000"));
        mvc.perform(post(path())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/vocabulary/me/notebooks")).andExpect(status().isUnauthorized());
    }

    @Test @Sql("/grammar-mcq-test.sql") void reviewedMcqRequiresAdminAndHumanReviewHidesAnswersAndRejectsStaleSource() throws Exception {
        String admin=id();db.sql("INSERT INTO auth.users(id,email,display_name,role) VALUES(:id,:email,'Editor','ADMIN')").param("id",admin).param("email",admin+"@example.com").update();
        var mapper=new com.fasterxml.jackson.databind.ObjectMapper();
        var input=new GrammarMcqController.Input(null,0,pattern,example,2,4,java.util.List.of("am","is","are","be"),0,java.util.List.of("I đi với am","is đi với he/she/it","are đi với you/we/they","be chưa chia"),GrammarMcqController.Trap.SV_AGREEMENT,true,false);
        String endpoint="/api/admin/grammar/mcq";
        var duplicate=new GrammarMcqController.Input(null,0,pattern,example,2,4,java.util.List.of("am","ａｍ","are","be"),0,input.explanations(),input.trap(),false,false);
        mvc.perform(post(endpoint+"/validate").with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j -> j.subject(admin)))
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(duplicate))).andExpect(status().isBadRequest());

        mvc.perform(get(endpoint+"/suggestions").param("patternId",pattern)).andExpect(status().isUnauthorized());
        mvc.perform(get(endpoint+"/suggestions").param("patternId",pattern).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j -> j.subject(id())))).andExpect(status().isForbidden());
        mvc.perform(get(endpoint+"/suggestions").param("patternId",pattern).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j -> j.subject(admin))))
            .andExpect(status().isOk()).andExpect(jsonPath("$[0].options[0]").value("am")).andExpect(jsonPath("$[0].reviewed").value(false)).andExpect(jsonPath("$[0].published").value(false));

        mvc.perform(post(endpoint).contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(input))).andExpect(status().isUnauthorized());
        mvc.perform(post(endpoint).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j -> j.subject(admin)))
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(input))).andExpect(status().isBadRequest());
        input=new GrammarMcqController.Input(null,0,pattern,example,2,4,input.options(),0,input.explanations(),input.trap(),true,true);
        var saved=mapper.readTree(mvc.perform(post(endpoint).with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt().jwt(j -> j.subject(admin)))
            .contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(input))).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        String id=saved.path("id").asText();String list="/api/grammar/patterns/"+pattern+"/mcq";
        mvc.perform(get(list)).andExpect(status().isOk()).andExpect(jsonPath("$[0].before").value("I ")).andExpect(jsonPath("$[0].correctIndex").doesNotExist()).andExpect(jsonPath("$[0].explanations").doesNotExist());
        mvc.perform(post("/api/grammar/mcq/"+id+"/check").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(java.util.Map.of("revision",0,"selectedIndex",1))))
            .andExpect(status().isOk()).andExpect(jsonPath("$.correct").value(false)).andExpect(jsonPath("$.correctIndex").value(0));
        mvc.perform(post("/api/grammar/mcq/"+id+"/check").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(java.util.Map.of("revision",1,"selectedIndex",0)))).andExpect(status().isConflict());
        db.sql("UPDATE grammar.examples SET example_en='I am elsewhere.' WHERE id=:id").param("id",example).update();
        mvc.perform(get(list)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post("/api/grammar/mcq/"+id+"/check").contentType(org.springframework.http.MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(java.util.Map.of("revision",0,"selectedIndex",0)))).andExpect(status().isConflict());
    }
    @Test void batchesCurrentProgressLessonsWithActualCountsAndEmptyBooks() throws Exception {
        String emptyBook=id(),emptyLesson=id();db.sql("INSERT INTO grammar.books(id,slug,title,level_code,position,premium,source_lesson_count) VALUES(:id,:slug,'Empty','B2',2,false,100)")
            .param("id",emptyBook).param("slug",slug+"-empty").update();
        db.sql("INSERT INTO grammar.lessons(id,book_id,slug,title_vi,available,position,source_pattern_count) VALUES(:id,:book,'empty','Empty',true,3,99)")
            .param("id",emptyLesson).param("book",book).update();
        mvc.perform(get(path())).andExpect(status().isOk()).andExpect(jsonPath("$.progressLessons.length()").value(3))
            .andExpect(jsonPath("$.progressLessons[0].id").value(lesson)).andExpect(jsonPath("$.progressLessons[0].patternCount").value(1))
            .andExpect(jsonPath("$.progressLessons[1].id").value(partialLesson)).andExpect(jsonPath("$.progressLessons[2].id").value(emptyLesson))
            .andExpect(jsonPath("$.progressLessons[2].patternCount").value(0));
        mvc.perform(get("/api/grammar/books")).andExpect(status().isOk()).andExpect(header().string("Cache-Control","no-store"))
            .andExpect(jsonPath("$[0].progressLessons.length()").value(3)).andExpect(jsonPath("$[1].progressLessons.length()").value(0));
        // Removing catalog patterns changes denominator immediately; old local records cannot supply IDs.
        db.sql("DELETE FROM grammar.exercises WHERE pattern_id=:id").param("id",pattern).update();
        db.sql("DELETE FROM grammar.examples WHERE pattern_id=:id").param("id",pattern).update();
        db.sql("DELETE FROM grammar.patterns WHERE id=:id").param("id",pattern).update();
        mvc.perform(get(path())).andExpect(jsonPath("$.patternCount").value(1)).andExpect(jsonPath("$.progressLessons[0].patternCount").value(0));
    }

}
