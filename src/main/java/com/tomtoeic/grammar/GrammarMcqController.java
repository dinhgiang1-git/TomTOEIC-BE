package com.tomtoeic.grammar;

import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;

@RestController
public class GrammarMcqController {
    public enum Trap {WORD_FAMILY,SV_AGREEMENT,TENSE_VOICE,PRONOUN_CASE,DETERMINER,PREPOSITION,CONJ_VS_PREP,RELATIVE_CLAUSE}
    public record Input(String id,@Min(0) long revision,@NotBlank @jakarta.validation.constraints.Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String patternId,@jakarta.validation.constraints.Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}") String exampleId,
        @Min(0) int blankStart,@Min(1) int blankEnd,@NotNull @Size(min=4,max=4) List<@NotBlank @Size(max=150) String> options,
        @Min(0) @Max(3) int correctIndex,@NotNull @Size(min=4,max=4) List<@NotBlank @Size(max=1000) String> explanations,
        @NotNull Trap trap,boolean published,boolean reviewed,String exerciseId,String sourceKey) {
        public Input(String id,long revision,String patternId,String exampleId,int blankStart,int blankEnd,List<String> options,int correctIndex,List<String> explanations,Trap trap,boolean published,boolean reviewed) {
            this(id,revision,patternId,exampleId,blankStart,blankEnd,options,correctIndex,explanations,trap,published,reviewed,null,null);
        }
    }
    public record Option(int index,String text) {}
    public record Question(String id,String patternId,long revision,String before,String after,List<Option> options,Trap trap) {}
    public record Check(@Min(0) long revision,@Min(0) @Max(3) int selectedIndex) {}
    public record Result(boolean correct,int correctIndex,List<String> explanations) {}
    public record Stored(String id,String patternId,String exampleId,String sourceSentence,String document,long revision,boolean published) {}
    private final JdbcClient db;private final ObjectMapper json;
    public GrammarMcqController(JdbcClient db,ObjectMapper json) {this.db=db;this.json=json;}
    @ModelAttribute public void noStore(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    private Stored find(String id) {
        return db.sql("SELECT id,pattern_id,example_id,source_sentence,document,revision,published FROM grammar.mcq_questions WHERE id=:id")
            .param("id",id).query(Stored.class).optional().orElseThrow(() -> error(404,"Không tìm thấy câu hỏi."));
    }
    private Input data(Stored row) {try {return json.readValue(row.document(),Input.class);}catch(Exception e) {throw error(500,"Không đọc được câu hỏi.");}}
    private String source(String pattern,String example) {
        return db.sql("SELECT example_en FROM grammar.examples WHERE id=:id AND pattern_id=:pattern").param("id",example).param("pattern",pattern)
            .query(String.class).optional().orElseThrow(() -> error(404,"Ví dụ không thuộc mẫu ngữ pháp."));
    }
    private boolean current(Stored row) {
        if(row.exampleId()!=null) return source(row.patternId(),row.exampleId()).equals(row.sourceSentence());
        return db.sql("SELECT count(*) FROM grammar.mcq_questions q JOIN grammar.exercises e ON e.id=q.exercise_id AND e.pattern_id=q.pattern_id WHERE q.id=:id AND q.source_sentence=e.sentence_en")
            .param("id",row.id()).query(Long.class).single()==1;
    }
    @GetMapping("/api/grammar/patterns/{pattern}/mcq")
    public List<Question> list(@PathVariable String pattern) {
        if(db.sql("SELECT count(*) FROM grammar.patterns WHERE id=:id").param("id",pattern).query(Long.class).single()==0)throw error(404,"Không tìm thấy mẫu.");
        return db.sql("SELECT q.id,q.pattern_id,q.example_id,q.source_sentence,q.document,q.revision,q.published FROM grammar.mcq_questions q LEFT JOIN grammar.examples e ON e.id=q.example_id AND e.pattern_id=q.pattern_id LEFT JOIN grammar.exercises x ON x.id=q.exercise_id AND x.pattern_id=q.pattern_id WHERE q.pattern_id=:pattern AND q.published=true AND (q.source_sentence=e.example_en OR q.source_sentence=x.sentence_en) ORDER BY q.id LIMIT 200")
            .param("pattern",pattern).query(Stored.class).list().stream().map(row -> {var d=data(row);return new Question(row.id(),row.patternId(),row.revision(),row.sourceSentence().substring(0,d.blankStart()),row.sourceSentence().substring(d.blankEnd()),java.util.stream.IntStream.range(0,4).mapToObj(i -> new Option(i,d.options().get(i))).toList(),d.trap());}).toList();
    }
    @PostMapping("/api/grammar/mcq/{id}/check")
    public Result check(@PathVariable String id,@Valid @RequestBody Check input) {
        var row=find(id);if(!row.published())throw error(404,"Không tìm thấy câu hỏi.");
        if(row.revision()!=input.revision() || !current(row))throw error(409,"Câu hỏi đã thay đổi. Hãy tải lại.");
        var d=data(row);return new Result(input.selectedIndex()==d.correctIndex(),d.correctIndex(),d.explanations());
    }
    @GetMapping("/api/admin/grammar/mcq")
    public List<Stored> admin(@RequestParam String patternId) {
        return db.sql("SELECT id,pattern_id,example_id,source_sentence,document,revision,published FROM grammar.mcq_questions WHERE pattern_id=:pattern ORDER BY id LIMIT 200")
            .param("pattern",patternId).query(Stored.class).list();
    }
    @GetMapping("/api/admin/grammar/mcq/suggestions")
    public List<Input> suggestions(@RequestParam String patternId) {
        if(db.sql("SELECT count(*) FROM grammar.patterns WHERE id=:id").param("id",patternId).query(Long.class).single()==0)throw error(404,"Không tìm thấy mẫu.");
        record Example(String id,String exampleEn) {}
        var examples=db.sql("SELECT id,example_en FROM grammar.examples WHERE pattern_id=:pattern ORDER BY position,id LIMIT 100").param("pattern",patternId).query(Example.class).list();
        var rule=java.util.regex.Pattern.compile("(?i)\\b(I|you|we|they|he|she|it)\\s+(am|is|are)\\b");
        List<Input> result=new ArrayList<>();
        for(var example:examples) {
            String sentence=example.exampleEn();
            if(java.util.regex.Pattern.compile("(?i)\\b(if|that|wish|suggest|request|recommend|insist|whether|should|may|can|would)\\b").matcher(sentence).find())continue;
            var match=rule.matcher(sentence);if(!match.find())continue;
            String subject=match.group(1).toLowerCase(Locale.ROOT),surface=match.group(2);
            String expected=subject.equals("i")?"am":Set.of("he","she","it").contains(subject)?"is":"are";
            if(!surface.equalsIgnoreCase(expected))continue;
            List<String> options=new ArrayList<>();options.add(surface);
            for(String option:List.of("am","is","are","be")) if(!option.equals(expected)) options.add(Character.isUpperCase(surface.charAt(0))?option.toUpperCase(Locale.ROOT):option);
            List<String> explanations=new ArrayList<>();
            for(String option:options) explanations.add(option.equals(surface)?"Ở câu hiện tại này, chủ ngữ "+match.group(1)+" đi với "+surface+".":switch(option.toLowerCase(Locale.ROOT)) {
                case "am" -> "Am đi với chủ ngữ I.";case "is" -> "Is đi với he, she, it hoặc danh từ số ít.";case "are" -> "Are đi với you, we, they hoặc danh từ số nhiều.";default -> "Be là dạng nguyên thể, không phải dạng chia hiện tại ở chỗ trống này.";
            });
            result.add(new Input(null,0,patternId,example.id(),match.start(2),match.end(2),options,0,explanations,Trap.SV_AGREEMENT,false,false));
            if(result.size()==50)break;
        }
        return result;
    }
    @PostMapping("/api/admin/grammar/mcq/validate")
    public Map<String,Object> validate(@Valid @RequestBody Input input) {validateInput(input);return Map.of("valid",true,"linguisticUniqueness","requires_human_review");}
    String validateInput(Input input) {
        if((input.exampleId()==null)==(input.exerciseId()==null))throw error(400,"Choose exactly one exampleId or exerciseId.");
        String sentence=input.exampleId()!=null?source(input.patternId(),input.exampleId()):db.sql("SELECT sentence_en FROM grammar.exercises WHERE id=:id AND pattern_id=:pattern")
            .param("id",input.exerciseId()).param("pattern",input.patternId()).query(String.class).optional().orElseThrow(()->error(404,"Exercise does not belong to pattern."));
        if(input.blankStart()>=input.blankEnd() || input.blankEnd()>sentence.length())throw error(400,"Vị trí chỗ trống không hợp lệ.");
        if((input.blankStart()>0 && Character.isLetterOrDigit(sentence.charAt(input.blankStart()-1))) || (input.blankEnd()<sentence.length() && Character.isLetterOrDigit(sentence.charAt(input.blankEnd()))))throw error(400,"Chỗ trống phải bao trọn từ hoặc cụm từ.");
        if(input.id()!=null && !input.id().matches("[0-7][0-9A-HJKMNP-TV-Z]{25}"))throw error(400,"ID không hợp lệ.");
        if(input.options().stream().map(s -> java.text.Normalizer.normalize(s,java.text.Normalizer.Form.NFKC).strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ")).distinct().count()!=4)throw error(400,"Cần bốn đáp án khác nhau.");
        if(!sentence.substring(input.blankStart(),input.blankEnd()).equals(input.options().get(input.correctIndex())))throw error(400,"Đáp án đúng phải tái tạo nguyên văn câu nguồn.");
        // A structural validator cannot prove unique linguistic correctness. Publishing is an explicit reviewer assertion.
        if(input.published() && !input.reviewed())throw error(400,"Phải xác nhận đã duyệt tính duy nhất của đáp án trước khi xuất bản.");
        return sentence;
    }
    @PostMapping("/api/admin/grammar/mcq") @Transactional
    public Stored save(@Valid @RequestBody Input input,@AuthenticationPrincipal Jwt jwt) {
        if(input.exerciseId()!=null || input.sourceKey()!=null)throw error(400,"Use Studio pack import for exercise-backed content.");
        String sentence=validateInput(input);String document;
        try {document=json.writeValueAsString(input);}catch(Exception e) {throw error(400,"Nội dung không hợp lệ.");}
        String id=input.id();
        if(id==null) {
            if(input.revision()!=0)throw error(400,"Câu mới phải có revision=0.");id=UlidCreator.getMonotonicUlid().toString();
            db.sql("INSERT INTO grammar.mcq_questions(id,pattern_id,example_id,source_sentence,document,published,reviewer_id) VALUES(:id,:pattern,:example,:source,:document,:published,:reviewer)")
                .param("id",id).param("pattern",input.patternId()).param("example",input.exampleId()).param("source",sentence).param("document",document).param("published",input.published()).param("reviewer",jwt.getSubject()).update();
        } else {
            if(db.sql("UPDATE grammar.mcq_questions SET pattern_id=:pattern,example_id=:example,source_sentence=:source,document=:document,published=:published,reviewer_id=:reviewer,origin='manual',pack_validated=false,revision=revision+1,updated_at=now() WHERE id=:id AND revision=:revision")
                .param("id",id).param("pattern",input.patternId()).param("example",input.exampleId()).param("source",sentence).param("document",document).param("published",input.published()).param("reviewer",jwt.getSubject()).param("revision",input.revision()).update()!=1)throw error(409,"Câu hỏi đã thay đổi hoặc bị xóa.");
        }
        return find(id);
    }
    private static ResponseStatusException error(int status,String message) {return new ResponseStatusException(HttpStatus.valueOf(status),message);}
}
