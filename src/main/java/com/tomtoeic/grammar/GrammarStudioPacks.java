package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.tomtoeic.common.DatabaseDialect;
import static com.tomtoeic.grammar.GrammarStudioValidator.*;

/** Plain JDBC pack engine. The caller owns the atomic transaction and read/write policy. */
public final class GrammarStudioPacks {
    private final JdbcClient db;private final ObjectMapper json;private final GrammarStudioSources sources;private final GrammarStudioStore store;
    public GrammarStudioPacks(JdbcClient db,ObjectMapper json,DatabaseDialect dialect){this.db=db;this.json=json;this.sources=new GrammarStudioSources(db,json,new GrammarQueryService(db));this.store=new GrammarStudioStore(db,json,sources,dialect);}
    public JsonNode export(String book,String lesson){var result=(ObjectNode)sources.lesson(book,lesson);result.put("sourceSha256",GrammarStudioSources.hash(result));return result;}
    public void validate(JsonNode pack){
        require(pack.isObject()&&pack.toString().length()<=5_000_000,"Invalid pack size.");require(pack.path("schemaVersion").asInt()==1,"Unsupported pack version.");String book=text(pack,"bookSlug",150),lesson=text(pack,"lessonSlug",150);var source=sources.lesson(book,lesson);
        require(text(pack,"lessonId",26).equals(source.path("lesson").path("id").asText()),"Pack lesson ID mismatch.");require(text(pack,"sourceSha256",64).equals(GrammarStudioSources.hash(source)),"Pack source snapshot changed; export again.");
        var byId=new HashMap<String,JsonNode>();source.path("patterns").forEach(p->byId.put(p.path("pattern").path("id").asText(),p));var seen=new HashSet<String>();var patterns=pack.path("patterns");require(patterns.isArray()&&patterns.size()==byId.size(),"Pack must cover every current pattern in the lesson.");
        boolean published=pack.path("published").asBoolean();require(!published||pack.path("verified").asBoolean(),"Published packs need an explicit editorial verification assertion.");
        for(JsonNode row:patterns){String id=text(row,"patternId",26);require(seen.add(id)&&byId.containsKey(id),"Duplicate or foreign pattern ID.");var keys=new HashSet<String>();var src=byId.get(id);GrammarStudioValidator.blueprint(row.path("blueprint"),src);
            for(String kind:List.of("mcq","errorSpots")){var questions=row.path(kind);require(questions.isArray()&&questions.size()<=50,"Invalid question list.");var content=new HashSet<String>();for(JsonNode q:questions){String key=text(q,"sourceKey",120);require(key.matches("[A-Za-z0-9:_.-]{1,120}")&&keys.add(key),"Duplicate or invalid sourceKey.");int difficulty=q.has("difficulty")?number(q,"difficulty",1,3):2;if(kind.equals("mcq"))GrammarStudioValidator.mcq(q,src);else GrammarStudioValidator.errorSpot(q,src);var canonical=q.deepCopy();((ObjectNode)canonical).remove(List.of("sourceKey","difficulty"));require(content.add(canonical.toString()),"Duplicate question content.");}}
        }
        var boss=pack.path("bossQuiz");if(!boss.isMissingNode()&&!boss.isNull()){var items=boss.path("items");require(items.isArray(),"Invalid boss manifest.");Map<String,Integer> coverage=new HashMap<>();var used=new HashSet<String>();var origins=new HashSet<String>();for(JsonNode item:items){String p=text(item,"patternId",26),key=text(item,"sourceKey",120),kind=text(item,"kind",20);require(Set.of("mcq","error_spot").contains(kind),"Unknown boss kind.");require(used.add(p+":"+kind+":"+key),"Duplicate boss item.");JsonNode row=null;for(JsonNode r:patterns)if(r.path("patternId").asText().equals(p))row=r;require(row!=null,"Boss pattern not in pack.");boolean found=false;for(JsonNode q:row.path(kind.equals("mcq")?"mcq":"errorSpots"))if(q.path("sourceKey").asText().equals(key)){
                found=true;
                String sourceId=q.path("exampleId").asText(q.path("exerciseId").asText());
                require(origins.add(p+":"+sourceId),"Boss items must use different sources.");
            }require(found,"Boss question key missing from pack.");coverage.merge(p,1,Integer::sum);}require(coverage.size()==byId.size()&&coverage.values().stream().allMatch(n->n==2),"Boss manifest must cover each pattern exactly twice.");}
    }
    public Map<String,Object> importPack(JsonNode pack){
        validate(pack);
        require(!"draft_only".equals(pack.path("editorialReview").path("kind").asText()),"Unreviewed mixed-review candidates cannot be imported.");
        String lesson=pack.path("lessonId").asText();
        // Shared parent locks keep reconciliation from replacing source sentences mid-import.
        db.sql("SELECT id FROM grammar.patterns WHERE lesson_id=:lesson ORDER BY id FOR SHARE").param("lesson",lesson).query(String.class).list();validate(pack);
        int mcqs=0,errors=0;boolean published=pack.path("published").asBoolean(),verified=pack.path("verified").asBoolean();
        for(JsonNode row:pack.path("patterns")){String pattern=row.path("patternId").asText();long revision=store.blueprint(pattern).map(GrammarStudioStore.Stored::revision).orElse(0L);store.saveBlueprint(pattern,new GrammarStudioStore.Save(null,revision,row.path("blueprint"),published,verified,"pack",2,pattern+":blueprint"));
            for(JsonNode q:row.path("mcq")){saveMcq(pattern,q,published);mcqs++;}
            for(JsonNode q:row.path("errorSpots")){String key=q.path("sourceKey").asText();var existing=db.sql("SELECT id FROM grammar.error_spot_questions WHERE pattern_id=:pattern AND source_key=:key").param("pattern",pattern).param("key",key).query(String.class).optional();var old=existing.map(store::findError);store.saveError(pattern,new GrammarStudioStore.Save(existing.orElse(null),old.map(GrammarStudioStore.Stored::revision).orElse(0L),q,published,verified,"pack",q.path("difficulty").asInt(2),key));errors++;}
        }
        if(pack.hasNonNull("bossQuiz")){String doc=pack.path("bossQuiz").toString(),sha=pack.path("sourceSha256").asText();var old=db.sql("SELECT document FROM grammar.lesson_boss_blueprints WHERE lesson_id=:id").param("id",lesson).query(String.class).optional();if(old.isEmpty())db.sql("INSERT INTO grammar.lesson_boss_blueprints(lesson_id,document,source_sha256) VALUES(:id,:doc,:sha)").param("id",lesson).param("doc",doc).param("sha",sha).update();else if(!read(old.get()).equals(pack.path("bossQuiz"))||!db.sql("SELECT source_sha256 FROM grammar.lesson_boss_blueprints WHERE lesson_id=:id").param("id",lesson).query(String.class).single().equals(sha))db.sql("UPDATE grammar.lesson_boss_blueprints SET document=:doc,source_sha256=:sha,revision=revision+1,updated_at=now() WHERE lesson_id=:id").param("doc",doc).param("sha",sha).param("id",lesson).update();}
        return Map.of("lessonId",lesson,"patterns",pack.path("patterns").size(),"mcq",mcqs,"errorSpots",errors,"published",published);
    }
    JsonNode read(String value){try{return json.readTree(value);}catch(Exception e){throw new IllegalStateException("Invalid saved JSON",e);}}
    private void saveMcq(String pattern,JsonNode q,boolean published){
        String key=q.path("sourceKey").asText(),sentence=GrammarStudioValidator.mcq(q,sources.pattern(pattern)),document=q.toString();
        record Existing(String id,String document,String sourceSentence,boolean published,int difficulty){}
        var old=db.sql("SELECT id,document,source_sentence,published,difficulty FROM grammar.mcq_questions WHERE pattern_id=:pattern AND source_key=:key FOR UPDATE").param("pattern",pattern).param("key",key).query(Existing.class).optional();
        if(old.isPresent()&&read(old.get().document()).equals(q)&&old.get().sourceSentence().equals(sentence)&&old.get().published()==published&&old.get().difficulty()==q.path("difficulty").asInt(2))return;
        var normalized=((ObjectNode)q.deepCopy()).put("patternId",pattern).put("revision",0).put("published",published).put("reviewed",true);normalized.remove(List.of("difficulty"));document=normalized.toString();
        // Store canonical MCQ Input only; origin/difficulty/sourceKey are database provenance.
        if(old.isEmpty())db.sql("INSERT INTO grammar.mcq_questions(id,pattern_id,example_id,exercise_id,source_key,source_sentence,document,published,origin,difficulty,pack_validated) VALUES(:id,:pattern,:example,:exercise,:key,:source,:doc,:published,'pack',:difficulty,true)")
            .param("id",com.github.f4b6a3.ulid.UlidCreator.getMonotonicUlid().toString()).param("pattern",pattern).param("example",q.path("exampleId").asText(null),java.sql.Types.VARCHAR).param("exercise",q.path("exerciseId").asText(null),java.sql.Types.VARCHAR).param("key",key).param("source",sentence).param("doc",document).param("published",published).param("difficulty",q.path("difficulty").asInt(2)).update();
        else {
            var r=old.get();if(read(r.document()).equals(normalized)&&r.sourceSentence().equals(sentence)&&r.published()==published&&r.difficulty()==q.path("difficulty").asInt(2))return;
            db.sql("UPDATE grammar.mcq_questions SET example_id=:example,exercise_id=:exercise,source_sentence=:source,document=:doc,published=:published,origin='pack',difficulty=:difficulty,pack_validated=true,revision=revision+1,updated_at=now() WHERE id=:id")
                .param("example",q.path("exampleId").asText(null),java.sql.Types.VARCHAR).param("exercise",q.path("exerciseId").asText(null),java.sql.Types.VARCHAR).param("source",sentence).param("doc",document).param("published",published).param("difficulty",q.path("difficulty").asInt(2)).param("id",r.id()).update();
        }
    }
    public List<Map<String,Object>> status(String book){
        var output=new ArrayList<Map<String,Object>>();for(var b:new GrammarQueryService(db).books()){if(book!=null&&!b.slug().equals(book))continue;var counts=db.sql("SELECT count(DISTINCT p.id) AS patterns,count(DISTINCT bp.pattern_id) AS blueprints,count(DISTINCT q.id) AS mcq,count(DISTINCT e.id) AS errors FROM grammar.patterns p JOIN grammar.lessons l ON l.id=p.lesson_id LEFT JOIN grammar.pattern_blueprints bp ON bp.pattern_id=p.id LEFT JOIN grammar.mcq_questions q ON q.pattern_id=p.id LEFT JOIN grammar.error_spot_questions e ON e.pattern_id=p.id WHERE l.book_id=:id").param("id",b.id()).query().singleRow();var row=new LinkedHashMap<String,Object>();row.put("book",b.slug());row.put("lessonCount",b.lessonCount());row.putAll(counts);row.put("bossLessons",db.sql("SELECT count(*) FROM grammar.lesson_boss_blueprints x JOIN grammar.lessons l ON l.id=x.lesson_id WHERE l.book_id=:id").param("id",b.id()).query(Long.class).single());output.add(row);}return output;
    }
}
