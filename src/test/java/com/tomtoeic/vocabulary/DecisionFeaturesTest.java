package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import com.tomtoeic.common.DecisionClient;
import com.tomtoeic.writing.WritingAiGrader;
import com.tomtoeic.speaking.SpeakingAiGrader;
import com.tomtoeic.speaking.SpeakingModels.*;
import com.tomtoeic.workplace.WorkplaceAiEngine;
import com.tomtoeic.workplace.WorkplaceModels.*;
import com.tomtoeic.exam.SampleCommentsController;
import com.tomtoeic.grammar.GrammarAiBudget;
import com.tomtoeic.billing.AiUsage;
import java.net.*;
import java.time.Duration;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.server.ResponseStatusException;
import static org.mockito.Mockito.*;
import static org.assertj.core.api.Assertions.*;

class DecisionFeaturesTest {
    final ObjectMapper json=new ObjectMapper();
    final String provider="gemini-decision", model="gemini-decision-2";
    DecisionClient client;
    HttpServer server;
    volatile String request;
    volatile double score=3.2;
    volatile double probability=0.99;

    @BeforeEach void start() throws Exception {
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/decisions", exchange -> {
            try(exchange) {
                request=new String(exchange.getRequestBody().readAllBytes(),java.nio.charset.StandardCharsets.UTF_8);
                var answers=json.createObjectNode();
                json.readTree(request).path("questions").fields().forEachRemaining(q -> {
                    String type=q.getValue().path("type").asText();
                    answers.putObject(q.getKey()).put("type",type).put(type,type.equals("score")?score:probability);
                });
                var response=json.writeValueAsBytes(Map.of("answers",answers));
                exchange.sendResponseHeaders(200,response.length);
                exchange.getResponseBody().write(response);
            }
        });
        server.start();
        client=new DecisionClient(json,true,"fake",URI.create("http://127.0.0.1:"+server.getAddress().getPort()+"/decisions"),Duration.ofSeconds(3));
    }
    @AfterEach void stop() {server.stop(0);}
    @Test void writingSendsPhotoAndFallsBackOnMalformedScore() throws Exception {
        var grader=new WritingAiGrader(json,true,provider,"","fake",model);
        ReflectionTestUtils.setField(grader,"decisions",client);
        var prompt=new WritingAiGrader.PromptContext("office","PHOTO_SENTENCE","Office","Describe the scene",5,40,
            "Some staff are talking.","https://images.unsplash.com/photo-1234?auto=format");
        String answer="A team of colleagues is discussing the project.";
        assertThat(grader.grade(prompt,answer,"vi",false).gradingMode()).isEqualTo("heuristic");
        assertThat(request).isNull();
        var result=grader.grade(prompt,answer,"vi",true);
        assertThat(result.gradingMode()).isEqualTo("ai");
        assertThat(result.grammarScore()).isEqualTo(80);
        assertThat(json.readTree(request).at("/input/1/type").asText()).isEqualTo("image");
        assertThat(json.readTree(request).path("questions").size()).isEqualTo(4);
        score=5;
        assertThat(grader.grade(prompt,answer,"vi",true).gradingMode()).isEqualTo("heuristic");
    }
    @Test void speakingGradesTranscript() {
        var grader=new SpeakingAiGrader(json,true,provider,"","fake",model);
        ReflectionTestUtils.setField(grader,"decisions",client);
        var prompt=new PromptRecord("id","slug",TaskType.EXPRESS_OPINION,"Title","Tiêu đề","Why travel?","Vì sao?",
            "I love nature.",List.of("travel"),10,30,"",null,"A2");
        var result=grader.grade(prompt,"I travel to explore new places and meet people.",10,54,true);
        assertThat(result.coherenceScore()).isEqualTo(80);
        assertThat(result.gradingMode()).isEqualTo("ai");
        assertThat(request).contains("Why travel?","I travel");
    }
    @Test void workplaceScoresFinalGoal() {
        var engine=new WorkplaceAiEngine(json,true,provider,"","fake",model);
        ReflectionTestUtils.setField(engine,"decisions",client);
        var scenario=new ScenarioView("id","slug","IT","B1","Meeting","Họp","Manager","Staff",
            "Schedule meeting","When can we meet?",List.of("Friday"),"Agree on time");
        var result=engine.evaluateAndReply(scenario,List.of(),"Friday at 9 works for me.",1,true,true);
        assertThat(result.feedbackVi()).contains("80/100");
        assertThat(request).contains("Agree on time","Friday at 9");
        assertThat(ReflectionTestUtils.getField(engine,"model")).isEqualTo("gemini-2.5-flash-lite");
    }
    @Test void vocabularyChargesOnlyConclusiveResults() {
        var db=mock(JdbcClient.class,RETURNS_DEEP_STUBS);
        when(db.sql(anyString()).param("id","word").query(VocabularySentenceController.Target.class).optional())
            .thenReturn(Optional.of(new VocabularySentenceController.Target("review","xem xét")));
        var budget=mock(GrammarAiBudget.class);
        var ticket=mock(AiUsage.Ticket.class);
        when(budget.reserve(eq("u"),eq("VOCAB_SENTENCE"),anyString(),eq(true))).thenReturn(ticket);
        when(ticket.allowed()).thenReturn(true);
        when(budget.enter("user:u",true)).thenReturn(true);
        var jwt=mock(Jwt.class);
        when(jwt.getSubject()).thenReturn("u");
        var controller=new VocabularySentenceController(client,budget,db);
        var draft=new VocabularySentenceController.Draft("Please review these notes.");
        assertThat(controller.check("word",draft,jwt).verdict()).isEqualTo("correct");
        probability=0.5;
        assertThat(controller.check("word",draft,jwt).verdict()).isEqualTo("uncertain");
        verify(ticket).complete("ai");
        verify(ticket,times(2)).close();
        verify(budget,times(2)).exit();
    }
    @Test void moderationBlocksClearAbuseBeforeInsert() {
        var db=mock(JdbcClient.class,RETURNS_DEEP_STUBS);
        var user=mock(Jwt.class);
        when(user.getSubject()).thenReturn("u");
        var draft=new SampleCommentsController.Draft(UUID.randomUUID(),null,"spam",null);
        when(db.sql(anyString()).param("u","u").param("r",draft.requestId().toString()).query(Long.class).single()).thenReturn(0L);
        var controller=new SampleCommentsController(db,client);
        assertThatThrownBy(()->controller.post(1,user,draft)).isInstanceOfSatisfying(ResponseStatusException.class,
            ex -> assertThat(ex.getStatusCode().value()).isEqualTo(422));
        verify(db,never()).sql(startsWith("INSERT"));
    }
}
