package com.tomtoeic.listening;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.BadSqlGrammarException;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.listening.ListeningContentService.*;

@RestController
@RequestMapping("/api/listening")
@Transactional(readOnly=true,isolation=org.springframework.transaction.annotation.Isolation.REPEATABLE_READ)
public class ListeningStudioController {
    private final ListeningContentService audio;private final VideoContentService video;private final JdbcClient db;
    public ListeningStudioController(ListeningContentService audio,VideoContentService video,JdbcClient db){this.audio=audio;this.video=video;this.db=db;}
    @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
    @ExceptionHandler(BadSqlGrammarException.class) public org.springframework.http.ResponseEntity<Map<String,String>> unavailable(){return org.springframework.http.ResponseEntity.status(503).body(Map.of("detail","Listening Studio storage unavailable; apply V29 first."));}
    public record FlagInput(@NotBlank @Pattern(regexp="[0-9a-f]{64}")String contentVersion,@NotBlank @Pattern(regexp="[0-7][0-9A-HJKMNP-TV-Z]{25}")String cueId){}
    public record Flags(String id,String contentVersion,List<String> cueIds){}
    @GetMapping("/videos/{id}/transcript") public Map<String,Object> videoTranscript(@PathVariable String id,@RequestParam(required=false)String contentVersion){var c=video.content(id);if(contentVersion!=null)VideoContentService.version(c,contentVersion);if(!c.metadata().path("captions").path("timingVerified").asBoolean()||c.cues().isEmpty())throw new org.springframework.web.server.ResponseStatusException(org.springframework.http.HttpStatus.UNPROCESSABLE_ENTITY,"Video has no reviewed timed transcript.");List<Map<String,Object>> cues=new ArrayList<>();for(var cue:c.cues()){var row=new LinkedHashMap<String,Object>();row.put("id",cue.id());row.put("position",cue.position());row.put("startMs",cue.startMs());row.put("endMs",cue.endMs());row.put("textEn",cue.textEn());row.put("textVi",cue.textVi());row.put("words",video.words(cue));cues.add(row);}var out=new LinkedHashMap<String,Object>();out.put("id",id);out.put("contentVersion",c.row().contentVersion());out.put("media",Map.of("kind","youtube"));if(c.metadata().hasNonNull("durationMs"))out.put("durationMs",c.metadata().path("durationMs").asInt());out.put("capabilities",c.metadata().path("capabilities"));out.put("cues",cues);return out;}
    @GetMapping("/lessons/{id}/transcript") public Map<String,Object> audioTranscript(@PathVariable String id,@RequestParam(required=false)String contentVersion){var c=audio.content(id);if(contentVersion!=null)ListeningContentService.version(c,contentVersion);List<Map<String,Object>> cues=new ArrayList<>();for(int i=0;i<c.rows().size();i++){var s=c.rows().get(i);var row=new LinkedHashMap<String,Object>();row.put("id",s.id());row.put("position",i);row.put("textEn",s.textEn());row.put("textVi",s.textVi());row.put("words",audio.words(s));row.put("audio",c.segments().get(i).audio());cues.add(row);}return Map.of("id",id,"contentVersion",c.version(),"media",Map.of("kind","audio_sentence"),"capabilities",audio.summary(c).capabilities(),"cues",cues);}
    public record Hint(String contentVersion,int position,String nextWord){}
    static Hint hint(String version,String source,String answer){var expected=DictationDiff.tokens(source);var actual=DictationDiff.tokens(answer);if(expected.size()>400||actual.size()>400)throw bad("Sentence exceeds token comparison limit");int p=0;while(p<expected.size()&&p<actual.size()&&expected.get(p).equals(actual.get(p)))p++;return new Hint(version,p,p<expected.size()?expected.get(p):null);}
    @PostMapping("/videos/{id}/cues/{cue}/hint") public Hint videoHint(@PathVariable String id,@PathVariable String cue,@Valid @RequestBody ListeningModels.CheckInput input){var c=video.content(id);VideoContentService.version(c,input.contentVersion());return hint(c.row().contentVersion(),VideoContentService.cue(c,cue).textEn(),input.answer());}
    @PostMapping("/lessons/{id}/segments/{cue}/hint") public Hint audioHint(@PathVariable String id,@PathVariable String cue,@Valid @RequestBody ListeningModels.CheckInput input){var c=audio.content(id);ListeningContentService.version(c,input.contentVersion());return hint(c.version(),ListeningContentService.segment(c,cue).textEn(),input.answer());}
    String validate(String kind,String id,FlagInput input){if(kind.equals("videos")){var c=video.content(id);if(input!=null){VideoContentService.version(c,input.contentVersion());VideoContentService.cue(c,input.cueId());}return c.row().contentVersion();}var c=audio.content(id);if(input!=null){ListeningContentService.version(c,input.contentVersion());ListeningContentService.segment(c,input.cueId());}return c.version();}
    @GetMapping("/me/{kind:videos|lessons}/{id}/flags") public Flags flags(@PathVariable String kind,@PathVariable String id,@AuthenticationPrincipal Jwt jwt){String version=validate(kind,id,null);String sql=kind.equals("videos")?"SELECT f.cue_id FROM listening.video_cue_flags f JOIN listening.video_cues c ON c.id=f.cue_id AND c.video_id=f.video_id WHERE f.user_id=:user AND f.video_id=:id AND c.active=true ORDER BY c.position,c.id":"SELECT f.cue_id FROM listening.audio_cue_flags f JOIN vocabulary.unit_words u ON u.unit_id=f.lesson_id AND u.word_id=f.cue_id JOIN vocabulary.words w ON w.id=u.word_id WHERE f.user_id=:user AND f.lesson_id=:id AND length(trim(coalesce(w.example_en,'')))>0 AND EXISTS(SELECT 1 FROM vocabulary.word_audio a WHERE a.word_id=w.id AND a.audio_kind='EXAMPLE' AND length(trim(a.audio_url))>0) ORDER BY u.sort_order,u.id";return new Flags(id,version,db.sql(sql).param("user",jwt.getSubject()).param("id",id).query(String.class).list());}
    @RequestMapping(value="/me/{kind:videos|lessons}/{id}/flags",method={RequestMethod.PUT,RequestMethod.DELETE}) @Transactional public Flags flag(@PathVariable String kind,@PathVariable String id,@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody FlagInput input,jakarta.servlet.http.HttpServletRequest request){
        // User lock serializes idempotent upserts; content version and membership remain server validated.
        db.sql("SELECT id FROM auth.users WHERE id=:user FOR UPDATE").param("user",jwt.getSubject()).query(String.class).optional().orElseThrow(ListeningContentService::missing);validate(kind,id,input);
        String table=kind.equals("videos")?"listening.video_cue_flags":"listening.audio_cue_flags",parent=kind.equals("videos")?"video_id":"lesson_id";
        if(request.getMethod().equals("DELETE"))db.sql("DELETE FROM "+table+" WHERE user_id=:user AND "+parent+"=:id AND cue_id=:cue").param("user",jwt.getSubject()).param("id",id).param("cue",input.cueId()).update();
        else if(db.sql("SELECT count(*) FROM "+table+" WHERE user_id=:user AND "+parent+"=:id AND cue_id=:cue").param("user",jwt.getSubject()).param("id",id).param("cue",input.cueId()).query(Long.class).single()==0)db.sql("INSERT INTO "+table+"(user_id,"+parent+",cue_id) VALUES(:user,:id,:cue)").param("user",jwt.getSubject()).param("id",id).param("cue",input.cueId()).update();return flags(kind,id,jwt);
    }
}
