package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import java.util.*;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.grammar.GrammarStudioValidator.*;

@RestController
@org.springframework.transaction.annotation.Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class GrammarBossController {
    private final JdbcClient db;private final ObjectMapper json;private final GrammarStudioController studio;private final GrammarStudioSources sources;
    public GrammarBossController(JdbcClient db,ObjectMapper json,GrammarStudioController studio,GrammarStudioSources sources){this.db=db;this.json=json;this.studio=studio;this.sources=sources;}
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    @ExceptionHandler(BadSqlGrammarException.class) public org.springframework.http.ResponseEntity<Map<String,String>> unavailable(){return org.springframework.http.ResponseEntity.status(503).body(Map.of("detail","Grammar Studio is not available yet."));}
    public record Item(String id,String kind,Object question){}
    public record Coverage(int patternCount,int coveredPatternCount,int itemsPerPattern,List<String> missingPatternIds){}
    public record Quiz(String lessonId,boolean available,String version,Coverage coverage,List<Item> items){}
    public record Tile(String id,String text){}
    public record TileQuestion(String id,int revision,String promptVi,List<Tile> tokens){}
    record Entry(Item item,String pattern,String canonical,String fingerprint){}
    record Bank(Quiz quiz,List<Entry> entries){}
    Bank bank(String lesson){
        if(db.sql("SELECT count(*) FROM grammar.lessons WHERE id=:id").param("id",lesson).query(Long.class).single()==0)throw error(404,"Lesson not found.");
        var patterns=db.sql("SELECT id FROM grammar.patterns WHERE lesson_id=:id ORDER BY position,id").param("id",lesson).query(String.class).list();List<Entry> entries=new ArrayList<>();List<String> missing=new ArrayList<>();
        Map<String,List<String>> selected=new HashMap<>();
        record Manifest(String document,String sourceSha256){}
        var manifest=db.sql("SELECT document,source_sha256 FROM grammar.lesson_boss_blueprints WHERE lesson_id=:id").param("id",lesson).query(Manifest.class).optional();
        if(manifest.isPresent()){
            record Root(String book,String lesson){}
            var root=db.sql("SELECT b.slug AS book,l.slug AS lesson FROM grammar.lessons l JOIN grammar.books b ON b.id=l.book_id WHERE l.id=:id").param("id",lesson).query(Root.class).single();
            if(manifest.get().sourceSha256().equals(GrammarStudioSources.hash(sources.lesson(root.book(),root.lesson())))){
                JsonNode doc;try{doc=json.readTree(manifest.get().document());}catch(Exception e){throw error(500,"Invalid boss manifest.");}
                for(JsonNode item:doc.path("items")){String kind=item.path("kind").asText(),p=item.path("patternId").asText(),key=item.path("sourceKey").asText();String table=kind.equals("mcq")?"grammar.mcq_questions":"grammar.error_spot_questions";
                    String id=db.sql("SELECT id FROM "+table+" WHERE pattern_id=:pattern AND source_key=:key").param("pattern",p).param("key",key).query(String.class).optional().orElse("missing:"+key);
                    selected.computeIfAbsent(p,k->new ArrayList<>()).add((kind.equals("mcq")?"mcq:":"error:")+id);
                }
            } else return new Bank(new Quiz(lesson,false,GrammarStudioSources.hash(json.getNodeFactory().textNode("stale:"+manifest.get().sourceSha256())),new Coverage(patterns.size(),0,2,List.copyOf(patterns)),List.of()),List.of());
        }
        for(String pattern:patterns){var candidates=new ArrayList<Entry>();var mcqs=new GrammarMcqController(db,json).list(pattern);var errors=studio.errors(pattern);int i=0;
            if(!selected.isEmpty()){
                for(var q:mcqs)if(selected.getOrDefault(pattern,List.of()).contains("mcq:"+q.id()))candidates.add(new Entry(new Item("mcq:"+q.id(),"mcq",q),pattern,null,"mcq:"+q.id()+":"+q.revision()));
                for(var q:errors)if(selected.getOrDefault(pattern,List.of()).contains("error:"+q.id()))candidates.add(new Entry(new Item("error:"+q.id(),"error_spot",q),pattern,null,"error:"+q.id()+":"+q.revision()));
                if(candidates.size()!=2)missing.add(pattern);else entries.addAll(candidates);continue;
            }
            if(!mcqs.isEmpty()){var q=mcqs.get(i++);candidates.add(new Entry(new Item("mcq:"+q.id(),"mcq",q),pattern,null,"mcq:"+q.id()+":"+q.revision()));}
            if(!errors.isEmpty()){var q=errors.getFirst();candidates.add(new Entry(new Item("error:"+q.id(),"error_spot",q),pattern,null,"error:"+q.id()+":"+q.revision()));}
            if(candidates.size()<2&&mcqs.size()>i){var q=mcqs.get(i);candidates.add(new Entry(new Item("mcq:"+q.id(),"mcq",q),pattern,null,"mcq:"+q.id()+":"+q.revision()));}
            if(candidates.size()<2){JsonNode source=sources.pattern(pattern);for(JsonNode e:source.path("exercises")){if(!e.path("direction").asText().equals("vi_to_en"))continue;String id=e.path("id").asText(),sentence=e.path("sentenceEn").asText();List<Tile> tiles=new ArrayList<>();String[] words=sentence.split("\\s+");for(int n=0;n<words.length;n++)tiles.add(new Tile(GrammarFolderParser.hash(("boss-tile:"+id+":"+n+":"+sentence).getBytes(java.nio.charset.StandardCharsets.UTF_8)).substring(0,24),words[n]));Collections.shuffle(tiles,new Random(id.hashCode()));var question=new TileQuestion(id,0,e.path("sentenceVi").asText(),tiles);candidates.add(new Entry(new Item("tiles:"+id,"tiles",question),pattern,sentence,"tiles:"+id+":"+GrammarStudioSources.hash(e)));if(candidates.size()==2)break;}}
            if(candidates.size()<2)missing.add(pattern);else entries.addAll(candidates);
        }
        var fingerprint=json.createArrayNode();for(var e:entries){fingerprint.add(e.pattern()+":"+e.fingerprint());if(e.item().kind().equals("mcq")){var q=(GrammarMcqController.Question)e.item().question();fingerprint.add(studio.mcq(q.id()).sourceSentence());}}for(String id:missing)fingerprint.add("missing:"+id);
        String version=GrammarStudioSources.hash(fingerprint);Collections.shuffle(entries,new Random(version.hashCode()));boolean available=!patterns.isEmpty()&&missing.isEmpty();
        return new Bank(new Quiz(lesson,available,version,new Coverage(patterns.size(),patterns.size()-missing.size(),2,List.copyOf(missing)),available?entries.stream().map(Entry::item).toList():List.of()),entries);
    }
    @GetMapping("/api/grammar/lessons/{lesson}/boss-quiz") public Quiz quiz(@PathVariable String lesson){return bank(lesson).quiz();}
    @PostMapping("/api/grammar/lessons/{lesson}/boss-quiz/check") public Map<String,Object> check(@PathVariable String lesson,@RequestBody JsonNode input){
        require(input.isObject(),"Expected an answer object.");var bank=bank(lesson);if(!bank.quiz().available())throw error(409,"Full lesson coverage is unavailable.");if(!bank.quiz().version().equals(input.path("version").asText()))throw error(409,"Lesson quiz changed; reload.");
        var answers=input.path("answers");require(answers.isArray()&&answers.size()==bank.entries().size()&&answers.size()<=200,"Submit every quiz item exactly once.");Map<String,JsonNode> byId=new HashMap<>();for(JsonNode a:answers){require(a.isObject(),"Invalid answer.");String id=text(a,"id",80);require(byId.putIfAbsent(id,a)==null,"Duplicate answer ID.");a.fieldNames().forEachRemaining(k->require(Set.of("id","selectedIndex","errorTokenStart","errorTokenEnd","answer").contains(k),"Unexpected answer field."));}
        int correct=0;Map<String,int[]> counts=new LinkedHashMap<>();
        for(var e:bank.entries()){var a=byId.remove(e.item().id());require(a!=null,"Missing or unknown quiz item ID.");boolean ok;
            if(e.item().kind().equals("mcq")){var q=(GrammarMcqController.Question)e.item().question();ok=new GrammarMcqController(db,json).check(q.id(),new GrammarMcqController.Check(q.revision(),number(a,"selectedIndex",0,3))).correct();}
            else if(e.item().kind().equals("error_spot")){var q=(GrammarStudioController.ErrorQuestion)e.item().question();ok=studio.checkError(q.id(),new GrammarStudioController.ErrorInput(q.revision(),number(a,"errorTokenStart",0,q.tokens().size()-1),number(a,"errorTokenEnd",1,q.tokens().size()),number(a,"selectedIndex",0,2))).correct();}
            else ok=answer(text(a,"answer",3000)).equals(answer(e.canonical()));
            int[] c=counts.computeIfAbsent(e.pattern(),key->new int[2]);c[1]++;if(ok){correct++;c[0]++;}
        }
        require(byId.isEmpty(),"Unknown quiz item ID.");List<Map<String,Object>> breakdown=new ArrayList<>();counts.forEach((id,c)->breakdown.add(Map.of("patternId",id,"correct",c[0],"total",c[1])));int total=bank.entries().size();return Map.of("lessonId",lesson,"version",bank.quiz().version(),"complete",true,"passed",correct*100>=total*80,"correct",correct,"total",total,"byPattern",breakdown);
    }
}
