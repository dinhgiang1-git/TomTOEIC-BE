package com.tomtoeic.grammar;

import com.fasterxml.jackson.databind.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import com.tomtoeic.common.DatabaseDialect;
import static com.tomtoeic.grammar.GrammarStudioValidator.*;

@Service
public class GrammarStudioStore {
    private final JdbcClient db;private final ObjectMapper json;private final GrammarStudioSources sources;private final DatabaseDialect dialect;
    public GrammarStudioStore(JdbcClient db,ObjectMapper json,GrammarStudioSources sources,DatabaseDialect dialect){this.db=db;this.json=json;this.sources=sources;this.dialect=dialect;}
    public record Save(String id,long revision,JsonNode document,boolean published,boolean reviewed,String origin,Integer difficulty,String sourceKey){}
    public record Stored(String id,String patternId,long revision,JsonNode document,boolean published,String origin,int difficulty,String sourceSha256){}
    record Row(String id,String patternId,long revision,String document,boolean published,String origin,int difficulty,String sourceSha256){}
    JsonNode read(String document){try{return json.readTree(document);}catch(Exception e){throw error(500,"Invalid stored Studio content.");}}
    Stored dto(Row r){return new Stored(r.id(),r.patternId(),r.revision(),read(r.document()),r.published(),r.origin(),r.difficulty(),r.sourceSha256());}
    public Optional<Stored> blueprint(String pattern){return db.sql("SELECT pattern_id AS id,pattern_id,revision,blueprint AS document,published,origin,2 AS difficulty,source_sha256 FROM grammar.pattern_blueprints WHERE pattern_id=:id").param("id",pattern).query(Row.class).optional().map(this::dto);}
    public List<Stored> errors(String pattern){return db.sql("SELECT id,pattern_id,revision,document,published,origin,difficulty,source_sha256 FROM grammar.error_spot_questions WHERE pattern_id=:id ORDER BY id LIMIT 200").param("id",pattern).query(Row.class).list().stream().map(this::dto).toList();}
    public Stored findError(String id){return db.sql("SELECT id,pattern_id,revision,document,published,origin,difficulty,source_sha256 FROM grammar.error_spot_questions WHERE id=:id").param("id",id).query(Row.class).optional().map(this::dto).orElseThrow(()->error(404,"Question not found."));}
    public boolean current(Stored row){return row.sourceSha256().equals(GrammarStudioSources.hash(sources.pattern(row.patternId())));}
    private void input(Save in){require(in!=null&&in.document()!=null&&in.document().isObject()&&in.document().toString().length()<=60000,"Invalid content document.");require(in.revision()>=0,"Invalid revision.");require(in.origin()!=null&&Set.of("manual","pack").contains(in.origin()),"Invalid origin.");require(!in.published()||in.reviewed(),"Publishing requires editorial verification.");require(in.difficulty()==null||in.difficulty()>=1&&in.difficulty()<=3,"Invalid difficulty.");if(in.sourceKey()!=null)require(in.sourceKey().matches("[A-Za-z0-9:_.-]{1,120}"),"Invalid sourceKey.");if(in.id()!=null)require(in.id().matches("[0-7][0-9A-HJKMNP-TV-Z]{25}"),"Invalid ID.");}
    public void validate(String kind,String pattern,Save in){input(in);var source=sources.pattern(pattern);if(kind.equals("blueprint"))GrammarStudioValidator.blueprint(in.document(),source);else GrammarStudioValidator.errorSpot(in.document(),source);}
    void lock(String pattern){db.sql("SELECT id FROM grammar.patterns WHERE id=:id"+(dialect.postgres()?" FOR SHARE":" FOR UPDATE")).param("id",pattern).query(String.class).optional().orElseThrow(()->error(404,"Pattern not found."));}
    @Transactional public Stored saveBlueprint(String pattern,Save in){
        lock(pattern);validate("blueprint",pattern,in);String sha=GrammarStudioSources.hash(sources.pattern(pattern));var old=blueprint(pattern);if(old.isPresent()&&old.get().revision()!=in.revision()||old.isEmpty()&&in.revision()!=0)throw error(409,"Blueprint changed; reload.");
        if(old.isPresent()&&old.get().document().equals(in.document())&&old.get().published()==in.published()&&old.get().sourceSha256().equals(sha)&&old.get().origin().equals(in.origin()))return old.get();
        String cast=dialect.postgres()?"CAST(:document AS jsonb)":":document";
        if(old.isEmpty())db.sql("INSERT INTO grammar.pattern_blueprints(pattern_id,source_key,blueprint,source_sha256,origin,verified,published) VALUES(:id,:key,"+cast+",:sha,:origin,:verified,:published)")
            .param("id",pattern).param("key",in.sourceKey()==null?pattern+":blueprint":in.sourceKey()).param("document",in.document().toString()).param("sha",sha).param("origin",in.origin()).param("verified",in.reviewed()).param("published",in.published()).update();
        else if(db.sql("UPDATE grammar.pattern_blueprints SET blueprint="+cast+",source_sha256=:sha,origin=:origin,verified=:verified,published=:published,revision=revision+1,updated_at=now() WHERE pattern_id=:id AND revision=:revision")
            .param("document",in.document().toString()).param("sha",sha).param("origin",in.origin()).param("verified",in.reviewed()).param("published",in.published()).param("id",pattern).param("revision",in.revision()).update()!=1)throw error(409,"Blueprint changed; reload.");
        return blueprint(pattern).orElseThrow();
    }
    @Transactional public Stored saveError(String pattern,Save in){
        lock(pattern);validate("error",pattern,in);String sha=GrammarStudioSources.hash(sources.pattern(pattern));int difficulty=in.difficulty()==null?2:in.difficulty();Stored old=in.id()==null?null:findError(in.id());
        if(old!=null&&(!old.patternId().equals(pattern)||old.revision()!=in.revision())||old==null&&in.revision()!=0)throw error(409,"Question changed; reload.");
        if(old!=null&&old.document().equals(in.document())&&old.published()==in.published()&&old.sourceSha256().equals(sha)&&old.origin().equals(in.origin())&&old.difficulty()==difficulty)return old;
        String id=old==null?UlidCreator.getMonotonicUlid().toString():old.id(),example=in.document().path("exampleId").asText(null),exercise=in.document().path("exerciseId").asText(null),sentence=GrammarStudioSources.sentence(sources.pattern(pattern),in.document());
        if(old==null)db.sql("INSERT INTO grammar.error_spot_questions(id,pattern_id,example_id,exercise_id,source_key,source_sentence,document,source_sha256,origin,difficulty,verified,published) VALUES(:id,:pattern,:example,:exercise,:key,:source,:document,:sha,:origin,:difficulty,:verified,:published)")
            .param("id",id).param("pattern",pattern).param("example",example,java.sql.Types.VARCHAR).param("exercise",exercise,java.sql.Types.VARCHAR).param("key",in.sourceKey()==null?id:in.sourceKey()).param("source",sentence).param("document",in.document().toString()).param("sha",sha).param("origin",in.origin()).param("difficulty",difficulty).param("verified",in.reviewed()).param("published",in.published()).update();
        else if(db.sql("UPDATE grammar.error_spot_questions SET example_id=:example,exercise_id=:exercise,source_sentence=:source,document=:document,source_sha256=:sha,origin=:origin,difficulty=:difficulty,verified=:verified,published=:published,revision=revision+1,updated_at=now() WHERE id=:id AND revision=:revision")
            .param("example",example,java.sql.Types.VARCHAR).param("exercise",exercise,java.sql.Types.VARCHAR).param("source",sentence).param("document",in.document().toString()).param("sha",sha).param("origin",in.origin()).param("difficulty",difficulty).param("verified",in.reviewed()).param("published",in.published()).param("id",id).param("revision",in.revision()).update()!=1)throw error(409,"Question changed; reload.");
        return findError(id);
    }
}
