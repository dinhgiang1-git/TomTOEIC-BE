package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import com.tomtoeic.dictionary.DictionaryIdentity;
import java.util.*;
import java.nio.charset.StandardCharsets;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.grammar.GrammarStudioValidator.*;

@RestController
@Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class GrammarBossController {
    private static final String KEY_DOMAIN = "tomtoeic:hmac-key:v1:grammar-boss";
    private final com.tomtoeic.billing.ContentAccess access;
    private final JdbcClient db;
    private final ObjectMapper json;
    private final GrammarStudioController studio;
    private final GrammarStudioSources sources;
    private final GrammarMcqController mcq;
    private final GrammarBossProgress progress;
    private final SecretKeySpec key;

    @Autowired
    public GrammarBossController(
        JdbcClient db,
        ObjectMapper json,
        GrammarStudioController studio,
        GrammarStudioSources sources,
        GrammarMcqController mcq,
        GrammarBossProgress progress,
        SecretKeySpec jwtKey,
        ObjectProvider<com.tomtoeic.billing.ContentAccess> accessProvider,
        @Value("${app.security.hmac-secret:}") String hmacSecret
    ) {
        this.db = db;
        this.json = json;
        this.studio = studio;
        this.sources = sources;
        this.mcq = mcq;
        this.progress = progress;
        this.access = accessProvider.getIfAvailable();
        byte[] baseSecret = (hmacSecret != null && !hmacSecret.isBlank())
            ? hmacSecret.getBytes(StandardCharsets.UTF_8)
            : jwtKey.getEncoded();
        this.key = DictionaryIdentity.deriveKey(baseSecret, KEY_DOMAIN);
    }

    /** Standalone offline audit constructor (GrammarMixedAudit, GrammarStudioTool). */
    public GrammarBossController(JdbcClient db, ObjectMapper json, GrammarStudioController studio, GrammarStudioSources sources) {
        this.db = db;
        this.json = json;
        this.studio = studio;
        this.sources = sources;
        this.mcq = new GrammarMcqController(db, json);
        this.progress = null;
        this.access = null;
        // Standalone offline audit instances never issue reusable app sessions.
        this.key = new SecretKeySpec(UUID.randomUUID().toString().getBytes(StandardCharsets.UTF_8), "HmacSHA256");
    }
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    @ExceptionHandler(BadSqlGrammarException.class) public org.springframework.http.ResponseEntity<Map<String,String>> unavailable(){return org.springframework.http.ResponseEntity.status(503).body(Map.of("detail","Grammar Studio is not available yet."));}
    public record Item(String id,String kind,Object question){}
    public record Coverage(int patternCount,int coveredPatternCount,int itemsPerPattern,List<String> missingPatternIds){}
    public record Quiz(String lessonId,boolean available,String version,Coverage coverage,List<Item> items,String mode,String reviewSessionId,Map<String,Long> questionMix){}
    public record Tile(String id,String text){}
    public record TileQuestion(String id,int revision,String promptVi,List<Tile> tokens){}
    record Pattern(String id,String lessonId,String lessonSlug,String patternSlug,String structure,String definition){}
    record Entry(Item item,Pattern pattern,String canonical,String trap,String source){}
    record Bank(Quiz quiz,List<Entry> entries){}
    record Spec(String scope,String mode,String seed,List<String> ids,String trap,int count){}
    record Detail(String id,String patternId,String kind,boolean correct,String userAnswerDisplay,String correctAnswerDisplay,String referenceSentence,String explanationVi,String trap,String lessonId,String patternName,String lessonSlug,String patternSlug){}
    private static final String SELECT="""
        SELECT p.id,l.id AS lesson_id,l.slug AS lesson_slug,p.slug AS pattern_slug,p.structure,p.definition
        FROM grammar.patterns p JOIN grammar.lessons l ON p.lesson_id=l.id JOIN grammar.books b ON b.id=l.book_id
        """;
    private String sign(String value){
        try{
            Mac mac=Mac.getInstance("HmacSHA256");mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal(("boss:v1:"+value).getBytes(StandardCharsets.UTF_8)));
        }catch(Exception ex){throw new IllegalStateException(ex);}
    }
    private String session(Spec spec,String user){
        String payload=Base64.getUrlEncoder().withoutPadding().encodeToString(json.valueToTree(spec).toString().getBytes(StandardCharsets.UTF_8));
        return payload+"."+sign(payload+("weak".equals(spec.mode())?":"+user:""));
    }
    private Spec parse(String token,String scope,boolean book,String user){
        try{
            String payload=token.split("\\.",2)[0];
            if(!token.equals(payload+"."+sign(payload))&&!token.equals(payload+"."+sign(payload+":"+user)))throw new IllegalArgumentException();
            Spec s=json.readValue(Base64.getUrlDecoder().decode(payload),Spec.class);
            if(!s.scope().equals(scope)||book!=Set.of("weak","mixed","trap").contains(s.mode())||!session(s,user).equals(token))throw new IllegalArgumentException();
            return s;
        }catch(Exception ex){throw error(409,"Invalid review session.");}
    }
    private String seed(String seed){
        require(seed.matches("[a-zA-Z0-9_-]{0,64}"),"Invalid attemptSeed.");return seed;
    }
    private List<Pattern> patterns(String where,String id){
        return db.sql(SELECT+where+" ORDER BY l.position,l.id,p.position,p.id").param("id",id).query(Pattern.class).list();
    }
    private static final Map<String,String> DISTRACTORS=Map.ofEntries(
        Map.entry("is","are"),Map.entry("are","is"),Map.entry("am","are"),Map.entry("was","were"),Map.entry("were","was"),
        Map.entry("do","does"),Map.entry("does","do"),Map.entry("has","have"),Map.entry("have","has"),
        Map.entry("in","on"),Map.entry("at","in"),Map.entry("on","at"),Map.entry("to","for"),Map.entry("for","to"),
        Map.entry("a","an"),Map.entry("an","a"),Map.entry("the","a"),Map.entry("he","him"),Map.entry("she","her"),
        Map.entry("they","them"),Map.entry("we","us"),Map.entry("I","me"),Map.entry("will","would"));
    private Entry tiles(Pattern p,JsonNode row,Random rng){
        String id=row.path("id").asText(),sentence=row.path("sentenceEn").asText(row.path("exampleEn").asText());
        List<String> words=new ArrayList<>(List.of(sentence.strip().split("\\s+")));
        var added=new LinkedHashSet<String>();
        for(String word:words){
            String lower=word.toLowerCase(Locale.ROOT);
            String alt=DISTRACTORS.get(lower.equals("i")?"I":lower);
            if(alt!=null&&words.stream().noneMatch(alt::equalsIgnoreCase))added.add(Character.isUpperCase(word.charAt(0))?Character.toUpperCase(alt.charAt(0))+alt.substring(1):alt);
            if(added.size()==2)break;
        }
        if(added.isEmpty())for(String alt:List.of("did","does","was","were"))if(words.stream().noneMatch(alt::equalsIgnoreCase)){added.add(alt);break;}
        words.addAll(added);
        var tiles=new ArrayList<Tile>();
        for(int n=0;n<words.size();n++)tiles.add(new Tile(sign(id+":"+n+":"+sentence).substring(0,24),words.get(n)));
        Collections.shuffle(tiles,rng);
        var q=new TileQuestion(id,0,row.path("sentenceVi").asText(row.path("exampleVi").asText()),tiles);
        return new Entry(new Item("tiles:"+id,"tiles",q),p,sentence,"SENTENCE_ORDER",id);
    }
    private List<Entry> pool(Pattern p,Spec s,List<String> manifest){
        String id=p.id();
        Random rng=new Random((id+s.seed()).hashCode());
        List<Entry> result=new ArrayList<>();
        boolean rotate=!s.seed().isEmpty();
        if(!"SENTENCE_ORDER".equals(s.trap()) && db.sql("""
                SELECT EXISTS(SELECT 1 FROM grammar.mcq_questions WHERE pattern_id=:p AND published=true)
                    OR EXISTS(SELECT 1 FROM grammar.error_spot_questions WHERE pattern_id=:p AND published=true)
                """).param("p",id).query(Boolean.class).single()){
            var mcqs=new ArrayList<>(mcq.list(id));
            var errors=new ArrayList<>(studio.errors(id));
            if(rotate){Collections.shuffle(mcqs,rng);Collections.shuffle(errors,rng);}
            for(var q:mcqs){
                var row=studio.mcq(q.id());
                boolean cloze=rotate&&rng.nextInt(3)==0;
                Object question=cloze?new GrammarStudioController.Cloze(q.id(),id,q.revision(),q.before(),q.after(),q.trap().name()):q;
                result.add(new Entry(new Item((cloze?"cloze:":"mcq:")+q.id(),cloze?"cloze":"mcq",question),p,row.sourceSentence(),q.trap().name(),row.exampleId()!=null?row.exampleId():row.exerciseId()));
            }
            int idx=0;
            for(var q:errors){
                var row=db.sql("SELECT source_sentence,coalesce(example_id,exercise_id) AS src FROM grammar.error_spot_questions WHERE id=:id").param("id",q.id()).query().singleRow();
                result.add(Math.min(1+idx++,result.size()),new Entry(new Item("error:"+q.id(),"error_spot",q),p,row.get("source_sentence").toString(),q.trap(),row.get("src").toString()));
            }
        }
        if(manifest!=null){
            result.removeIf(e->!manifest.contains(e.item().id()));return result;
        }
        if(s.trap()!=null)result.removeIf(e->!s.trap().equals(e.trap()));
        if((s.trap()==null||s.trap().equals("SENTENCE_ORDER"))&&result.size()<3){
            List<JsonNode> candidates=new ArrayList<>();
            var rows=db.sql("""
                SELECT id,sentence_en,sentence_vi,0 AS priority,position FROM grammar.exercises
                WHERE pattern_id=:id AND direction='vi_to_en'
                UNION ALL
                SELECT id,example_en,example_vi,1 AS priority,position FROM grammar.examples
                WHERE pattern_id=:id AND trim(example_vi)<>''
                ORDER BY priority,position,id
                """).param("id",id).query((rs,i)->json.createObjectNode().put("id",rs.getString(1))
                    .put("sentenceEn",rs.getString(2)).put("sentenceVi",rs.getString(3))).list();
            candidates.addAll(rows);
            if(rotate)Collections.shuffle(candidates,rng);
            for(var row:candidates){
                Entry tile=tiles(p,row,rng);
                if(result.stream().noneMatch(e->e.source().equals(tile.source())))result.add(tile);
                if(result.size()>=3)break;
            }
        }
        return result;
    }
    private Map<String,List<String>> manifest(String lesson){
        record Manifest(String document,String sourceSha256,String book,String slug){}
        var row=db.sql("SELECT m.document,m.source_sha256,b.slug AS book,l.slug FROM grammar.lesson_boss_blueprints m JOIN grammar.lessons l ON l.id=m.lesson_id JOIN grammar.books b ON b.id=l.book_id WHERE m.lesson_id=:id")
            .param("id",lesson).query(Manifest.class).optional();
        if(row.isEmpty())return null;
        var m=row.get();Map<String,List<String>> selected=new HashMap<>();
        if(!m.sourceSha256().equals(GrammarStudioSources.hash(sources.lesson(m.book(),m.slug()))))return selected;
        for(JsonNode item:studio.document(m.document()).path("items")){
            boolean mcq=item.path("kind").asText().equals("mcq");
            String pattern=item.path("patternId").asText();
            String table=mcq?"grammar.mcq_questions":"grammar.error_spot_questions";
            db.sql("SELECT id FROM "+table+" WHERE pattern_id=:pattern AND source_key=:key").param("pattern",pattern).param("key",item.path("sourceKey").asText()).query(String.class).optional()
                .ifPresent(id->selected.computeIfAbsent(pattern,k->new ArrayList<>()).add((mcq?"mcq:":"error:")+id));
        }
        return selected;
    }
    private Bank bank(Spec s,String user){
        boolean book=Set.of("mixed","weak","trap").contains(s.mode());
        var all=patterns(book?" WHERE b.slug=:id":" WHERE l.id=:id",s.scope());
        if(all.isEmpty())throw error(404,"Unknown lesson or book.");
        boolean filtered=book||s.mode().equals("drill");
        List<Pattern> chosen=all;
        if(filtered){
            Map<String,Pattern> index=new HashMap<>();all.forEach(p->index.put(p.id(),p));
            require(index.keySet().containsAll(s.ids()),"Unknown or foreign patterns.");
            chosen=s.ids().stream().map(index::get).toList();
        }
        var manifest=book?null:manifest(s.scope());
        int per=book?0:s.mode().equals("quick")?1:2;
        List<Entry> entries=new ArrayList<>(),extras=new ArrayList<>();
        List<String> missing=new ArrayList<>();
        for(var p:chosen){
            List<String> fixed=manifest==null?null:manifest.getOrDefault(p.id(),List.of());
            if(fixed!=null&&fixed.size()!=2){missing.add(p.id());continue;}
            var pool=pool(p,s,s.seed().isEmpty()?fixed:null);
            Set<String> seen=new HashSet<>();
            pool.removeIf(e->!seen.add(e.source()));
            if(book){if(!pool.isEmpty()){entries.add(pool.removeFirst());extras.addAll(pool);}continue;}
            if(pool.size()<per)missing.add(p.id());else entries.addAll(pool.subList(0,per));
        }
        if(book)entries.addAll(extras.subList(0,Math.min(extras.size(),s.count()-entries.size())));
        String token=session(s,user);
        var fingerprint=json.createArrayNode().add(token);
        for(var e:entries)fingerprint.add(json.valueToTree(e).toString());
        String version=GrammarStudioSources.hash(fingerprint);
        Collections.shuffle(entries,new Random(version.hashCode()));
        boolean available=!entries.isEmpty()&&missing.isEmpty();
        Map<String,Long> mix=new LinkedHashMap<>();
        for(String kind:List.of("mcq","error_spot","cloze","tiles"))mix.put(kind.equals("error_spot")?"errorSpot":kind,entries.stream().filter(e->e.item().kind().equals(kind)).count());
        int size=book?(int)entries.stream().map(Entry::pattern).distinct().count():chosen.size();
        var quiz=new Quiz(s.scope(),available,version,new Coverage(size,size-missing.size(),per,missing),available?entries.stream().map(Entry::item).toList():List.of(),s.mode(),token,mix);
        return new Bank(quiz,entries);
    }
    public Quiz quiz(String lesson){return lessonQuiz(lesson,"full","");}
    @GetMapping("/api/grammar/lessons/{lesson}/boss-quiz")
    public Quiz lessonQuiz(@PathVariable String lesson,@RequestParam(defaultValue="full") String mode,@RequestParam(defaultValue="")String attemptSeed){
        require(Set.of("quick","full").contains(mode),"Invalid lesson mode.");
        if(mode.equals("quick"))require(patterns(" WHERE l.id=:id",lesson).size()>=10,"Quick review requires ten patterns.");
        return bank(new Spec(lesson,mode,seed(attemptSeed),List.of(),null,0),null).quiz();
    }
    @PostMapping("/api/grammar/lessons/{lesson}/weak-drill")
    public Quiz drill(@PathVariable String lesson,@RequestBody JsonNode input){
        var ids=input.path("patternIds");require(ids.isArray()&&!ids.isEmpty()&&ids.size()<=100,"Choose patterns.");
        Set<String> selected=new LinkedHashSet<>();
        for(var id:ids)require(id.isTextual()&&selected.add(id.asText()),"Duplicate pattern.");
        return bank(new Spec(lesson,"drill",seed(input.path("attemptSeed").asText(UUID.randomUUID().toString())),List.copyOf(selected),null,0),null).quiz();
    }
    @PostMapping("/api/grammar/books/{book}/review-quiz")
    public Quiz book(@PathVariable String book,@RequestBody JsonNode input,@AuthenticationPrincipal Jwt jwt){
        String mode=text(input,"mode",10),user=jwt==null?null:jwt.getSubject();
        require(Set.of("weak","mixed","trap").contains(mode),"Invalid book mode.");
        int count=number(input,"count",10,20);require(count%5==0,"Invalid question count.");
        String trap=mode.equals("trap")?text(input,"trap",40):null;
        String seed=seed(input.path("attemptSeed").asText(UUID.randomUUID().toString()));
        List<String> ids=new ArrayList<>();
        if(mode.equals("weak")){
            if(user==null)throw error(401,"Sign in to review weak patterns.");
            ids.addAll(progress.weak(user,book));
        }else{
            var allowed=trap==null||trap.equals("SENTENCE_ORDER")?null:progress.traps(book).get(trap);
            if(trap!=null&&!trap.equals("SENTENCE_ORDER")){
                require(Arrays.stream(GrammarMcqController.Trap.values()).anyMatch(t->t.name().equals(trap)),"Unknown trap.");
                if(allowed==null)allowed=Set.of();
            }
            for(var p:patterns(" WHERE b.slug=:id",book))if(allowed==null||allowed.contains(p.id()))ids.add(p.id());
            Collections.shuffle(ids,new Random(seed.hashCode()));
        }
        if(access!=null) {
            var locked=access.locked(user,"grammar");
            if(!locked.isEmpty()) {
                var allowed=patterns(" WHERE b.slug=:id",book).stream().filter(p->!locked.contains(p.lessonId()))
                    .map(Pattern::id).collect(java.util.stream.Collectors.toSet());
                ids.removeIf(id->!allowed.contains(id));
            }
        }
        return bank(new Spec(book,mode,seed,ids.stream().limit(count).toList(),trap,count),user).quiz();
    }
    @GetMapping("/api/grammar/me/boss-status")
    public Object status(@RequestParam String book,@AuthenticationPrincipal Jwt jwt){return progress.status(jwt.getSubject(),book);}

    private Detail grade(Entry e,JsonNode a){
        var item=e.item();var p=e.pattern();
        String mine,expected,explanation;boolean ok;
        switch(item.kind()){
            case "mcq" -> {
                var q=(GrammarMcqController.Question)item.question();int i=number(a,"selectedIndex",0,3);
                var r=mcq.check(q.id(),new GrammarMcqController.Check(q.revision(),i));
                ok=r.correct();mine=q.options().get(i).text();expected=q.options().get(r.correctIndex()).text();
                explanation=r.explanations().get(i)+(ok?"":" "+r.explanations().get(r.correctIndex()));
            }
            case "error_spot" -> {
                var q=(GrammarStudioController.ErrorQuestion)item.question();int i=number(a,"selectedIndex",0,2);
                int start=number(a,"errorTokenStart",0,q.tokens().size()-1),end=number(a,"errorTokenEnd",1,q.tokens().size());
                var r=studio.checkError(q.id(),new GrammarStudioController.ErrorInput(q.revision(),start,end,i));
                ok=r.correct();mine=String.join(" ",q.tokens().subList(start,end))+" → "+q.correctionOptions().get(i).text();
                expected=String.join(" ",q.tokens().subList(r.correctTokenStart(),r.correctTokenEnd()))+" → "+q.correctionOptions().get(r.correctIndex()).text();
                explanation=r.explanationVi();
            }
            case "cloze" -> {
                var q=(GrammarStudioController.Cloze)item.question();mine=text(a,"answer",300);
                var r=studio.checkCloze(q.id(),new GrammarStudioController.ClozeInput(q.revision(),mine));
                ok=r.correct();expected=r.referenceAnswer();explanation=r.explanationVi();
            }
            default -> {
                mine=text(a,"answer",3000);expected=e.canonical();ok=answer(mine).equals(answer(expected));
                explanation="Đối chiếu trật tự từ theo mẫu "+p.structure()+". "+p.definition();
            }
        }
        return new Detail(item.id(),p.id(),item.kind(),ok,mine,expected,e.canonical(),explanation,e.trap(),p.lessonId(),p.structure(),p.lessonSlug(),p.patternSlug());
    }
    static List<Map<String,Object>> breakdown(List<Detail> items,String key,java.util.function.Function<Detail,String> group){
        Map<String,int[]> counts=new LinkedHashMap<>();
        for(var item:items){var n=counts.computeIfAbsent(group.apply(item),k->new int[2]);n[1]++;if(item.correct())n[0]++;}
        List<Map<String,Object>> result=new ArrayList<>();
        counts.forEach((id,c)->result.add(Map.of(key,id,"correct",c[0],"total",c[1])));
        return result;
    }
    public Map<String,Object> check(String lesson,JsonNode input){return submit(lesson,input,null,false);}
    @Transactional @PostMapping("/api/grammar/lessons/{lesson}/boss-quiz/check")
    public Map<String,Object> gradeLesson(@PathVariable String lesson,@RequestBody JsonNode input,@AuthenticationPrincipal Jwt jwt){return submit(lesson,input,jwt,false);}
    @Transactional @PostMapping("/api/grammar/books/{book}/review-quiz/check")
    public Map<String,Object> gradeBook(@PathVariable String book,@RequestBody JsonNode input,@AuthenticationPrincipal Jwt jwt){return submit(book,input,jwt,true);}
    private Map<String,Object> submit(String scope,JsonNode input,Jwt jwt,boolean book){
        require(input.isObject(),"Expected an answer object.");
        String user=jwt==null?null:jwt.getSubject();
        Spec spec=!book&&!input.has("reviewSessionId")?new Spec(scope,"full","",List.of(),null,0):parse(text(input,"reviewSessionId",8192),scope,book,user);
        Integer duration=input.hasNonNull("durationMs")?number(input,"durationMs",0,7200000):null;
        var bank=bank(spec,user);
        if(!bank.quiz().available()||!bank.quiz().version().equals(input.path("version").asText()))throw error(409,"Quiz changed; reload.");
        var answers=input.path("answers");
        require(answers.isArray()&&answers.size()==bank.entries().size()&&answers.size()<=200,"Submit every quiz item exactly once.");
        Map<String,JsonNode> byId=new HashMap<>();
        for(JsonNode a:answers){
            String id=text(a,"id",80);require(byId.putIfAbsent(id,a)==null,"Duplicate answer ID.");
            a.fieldNames().forEachRemaining(k->require(Set.of("id","selectedIndex","errorTokenStart","errorTokenEnd","answer").contains(k),"Unexpected answer field."));
        }
        List<Detail> items=new ArrayList<>();
        for(var e:bank.entries()){
            var a=byId.remove(e.item().id());require(a!=null,"Missing quiz item.");items.add(grade(e,a));
        }
        int correct=(int)items.stream().filter(Detail::correct).count(),total=items.size();
        boolean passed=correct*5>=total*4,crown=passed&&spec.mode().equals("full");
        var byPattern=breakdown(items,"patternId",Detail::patternId);
        Map<String,Object> result=new LinkedHashMap<>();
        result.put("lessonId",scope);result.put("version",bank.quiz().version());result.put("complete",true);
        result.put("passed",passed);result.put("crownAwarded",crown);result.put("correct",correct);result.put("total",total);
        result.put("byPattern",byPattern);result.put("items",items);
        result.put("byLesson",breakdown(items,"lessonId",Detail::lessonId));result.put("byTrap",breakdown(items,"trap",Detail::trap));
        int points=user==null?0:progress.save(user,spec,input,items,byPattern,correct,passed,crown,duration);
        result.put("pointsAwarded",points);return result;
    }
}
