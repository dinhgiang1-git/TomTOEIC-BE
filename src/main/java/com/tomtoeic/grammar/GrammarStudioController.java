package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.grammar.GrammarStudioValidator.*;

@RestController
public class GrammarStudioController {
    private final GrammarStudioStore store;private final GrammarStudioSources sources;private final JdbcClient db;private final ObjectMapper json;
    public GrammarStudioController(GrammarStudioStore store,GrammarStudioSources sources,JdbcClient db,ObjectMapper json){this.store=store;this.sources=sources;this.db=db;this.json=json;}
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    @ExceptionHandler(BadSqlGrammarException.class) public org.springframework.http.ResponseEntity<Map<String,String>> schemaUnavailable(){return org.springframework.http.ResponseEntity.status(503).body(Map.of("detail","Grammar Studio storage is unavailable. Apply the Studio migration before using this feature."));}
    @ExceptionHandler(org.springframework.dao.DataIntegrityViolationException.class) public org.springframework.http.ResponseEntity<Map<String,String>> conflict(){return org.springframework.http.ResponseEntity.status(409).body(Map.of("detail","Content changed; reload before saving."));}
    public record Studio(String patternId,String availability,long revision,JsonNode blueprint){}
    public record Cloze(String id,String patternId,long revision,String before,String after,String trap){}
    public record ClozeInput(@Min(0)long revision,@NotBlank @Size(max=300)String answer){}
    public record ClozeResult(boolean correct,String referenceAnswer,String explanationVi){}
    public record Correction(int index,String text){}
    public record ErrorQuestion(String id,String patternId,long revision,List<String> tokens,List<Correction> correctionOptions,String trap){}
    public record ErrorInput(@Min(0)long revision,@Min(0)int errorTokenStart,@Min(1)int errorTokenEnd,@Min(0)@Max(2)int selectedIndex){}
    public record ErrorResult(boolean correct,int correctTokenStart,int correctTokenEnd,int correctIndex,String correctedSentence,String explanationVi){}
    @GetMapping("/api/grammar/patterns/{pattern}/studio") public Studio studio(@PathVariable String pattern){sources.parent(pattern);var row=store.blueprint(pattern);if(row.isEmpty()||!row.get().published())return new Studio(pattern,"absent",0,null);var r=row.get();return store.current(r)?new Studio(pattern,"ready",r.revision(),r.document()):new Studio(pattern,"stale",r.revision(),null);}
    record McqRow(String id,String patternId,String exampleId,String exerciseId,String sourceSentence,String document,long revision,boolean published){}
    McqRow mcq(String id){return db.sql("SELECT id,pattern_id,example_id,exercise_id,source_sentence,document,revision,published FROM grammar.mcq_questions WHERE id=:id").param("id",id).query(McqRow.class).optional().orElseThrow(()->error(404,"Question not found."));}
    JsonNode document(String text){try{return json.readTree(text);}catch(Exception e){throw error(500,"Stored question is invalid.");}}
    void current(McqRow r,long revision){if(!r.published())throw error(404,"Question not found.");var d=json.createObjectNode();if(r.exampleId()!=null)d.put("exampleId",r.exampleId());if(r.exerciseId()!=null)d.put("exerciseId",r.exerciseId());if(r.revision()!=revision||!GrammarStudioSources.sentence(sources.pattern(r.patternId()),d).equals(r.sourceSentence()))throw error(409,"Question changed; reload.");}
    @GetMapping("/api/grammar/patterns/{pattern}/cloze") public List<Cloze> cloze(@PathVariable String pattern){sources.parent(pattern);return new GrammarMcqController(db,json).list(pattern).stream().map(q->new Cloze(q.id(),q.patternId(),q.revision(),q.before(),q.after(),q.trap().name())).toList();}
    @PostMapping("/api/grammar/mcq/{id}/check-cloze") public ClozeResult checkCloze(@PathVariable String id,@Valid @RequestBody ClozeInput input){var row=mcq(id);current(row,input.revision());var d=document(row.document());String answer=d.path("options").get(d.path("correctIndex").asInt()).asText();return new ClozeResult(answer(input.answer()).equals(answer(answer)),answer,d.path("explanations").get(d.path("correctIndex").asInt()).asText());}
    ErrorQuestion safe(GrammarStudioStore.Stored r){var d=r.document();List<String> tokens=new ArrayList<>();d.path("tokens").forEach(x->tokens.add(x.asText()));List<Correction> options=new ArrayList<>();for(int i=0;i<3;i++)options.add(new Correction(i,d.path("correctionOptions").get(i).asText()));return new ErrorQuestion(r.id(),r.patternId(),r.revision(),tokens,options,d.path("trap").asText());}
    @GetMapping("/api/grammar/patterns/{pattern}/error-spots") public List<ErrorQuestion> errors(@PathVariable String pattern){sources.parent(pattern);String hash=GrammarStudioSources.hash(sources.pattern(pattern));return store.errors(pattern).stream().filter(r->r.published()&&r.sourceSha256().equals(hash)).map(this::safe).toList();}
    @PostMapping("/api/grammar/error-spots/{id}/check") public ErrorResult checkError(@PathVariable String id,@Valid @RequestBody ErrorInput input){var r=store.findError(id);if(!r.published())throw error(404,"Question not found.");if(r.revision()!=input.revision()||!store.current(r))throw error(409,"Question changed; reload.");var d=r.document();require(input.errorTokenStart()<input.errorTokenEnd()&&input.errorTokenEnd()<=d.path("tokens").size(),"Invalid selected token range.");int start=d.path("errorTokenStart").asInt(),end=d.path("errorTokenEnd").asInt(),correct=d.path("correctIndex").asInt();String source=GrammarStudioSources.sentence(sources.pattern(r.patternId()),d);return new ErrorResult(start==input.errorTokenStart()&&end==input.errorTokenEnd()&&correct==input.selectedIndex(),start,end,correct,source,d.path("explanationVi").asText());}
    @GetMapping("/api/admin/grammar/studio/patterns/{pattern}") public Map<String,Object> admin(@PathVariable String pattern){sources.parent(pattern);Map<String,Object> result=new LinkedHashMap<>();result.put("blueprint",store.blueprint(pattern).orElse(null));result.put("errorSpots",store.errors(pattern));return result;}
    @PostMapping("/api/admin/grammar/studio/patterns/{pattern}/{kind}/validate") public Map<String,Object> validate(@PathVariable String pattern,@PathVariable String kind,@RequestBody GrammarStudioStore.Save input){require(Set.of("blueprint","error-spots").contains(kind),"Unknown content kind.");store.validate(kind.equals("blueprint")?kind:"error",pattern,input);return Map.of("valid",true,"semanticUniqueness","requires_review");}
    @PostMapping("/api/admin/grammar/studio/patterns/{pattern}/blueprint") public GrammarStudioStore.Stored saveBlueprint(@PathVariable String pattern,@RequestBody GrammarStudioStore.Save input){return store.saveBlueprint(pattern,input);}
    @PostMapping("/api/admin/grammar/studio/patterns/{pattern}/error-spots") public GrammarStudioStore.Stored saveError(@PathVariable String pattern,@RequestBody GrammarStudioStore.Save input){return store.saveError(pattern,input);}
}
