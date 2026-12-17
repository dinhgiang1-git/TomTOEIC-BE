package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.github.f4b6a3.ulid.UlidCreator;
import java.net.URI;
import java.time.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Offline, trusted-editor ingestion only. Never exposed as a public HTTP endpoint. */
@Service
public class VideoImporter {
    private final JdbcClient db;private final ObjectMapper json;private final VideoContentService content;
    public VideoImporter(JdbcClient db,ObjectMapper json,VideoContentService content) {this.db=db;this.json=json;this.content=content;}
    private static String id() {return UlidCreator.getMonotonicUlid().toString();}
    private static void require(boolean ok,String message) {if(!ok) throw new IllegalArgumentException(message);}
    private static String text(JsonNode n,String key,int max) {String value=n.path(key).asText("").trim();require(!value.isEmpty() && value.length()<=max,"Invalid "+key);return value;}
    private static void url(String value) {URI uri=URI.create(value);require("https".equals(uri.getScheme()) && uri.getHost()!=null && uri.getUserInfo()==null,"HTTPS source required");}
    static final Map<String, List<String>> CHANNELS = Map.of(
        "voa-learning-english", List.of("VOA Learning English", "https://www.youtube.com/@voalearningenglish"),
        "elia-english-podcast", List.of("Elia English · Hội thoại nền tảng", "https://www.youtube.com/@EliaEnglishChannel"),
        "thirty-minute-everyday", List.of("30-Minute Everyday · Giao tiếp thực tế", "https://www.youtube.com/@30-minuteeveryday"),
        "twenty-five-minute-everyday", List.of("25-Minute Everyday · Hội thoại nâng cao", "https://www.youtube.com/@25-minute-everyday"),
        "workplace-office", List.of("Tiếng Anh công sở", "https://www.youtube.com/@bbclearningenglish"),
        "everyday-conversations", List.of("Giao tiếp hằng ngày", "https://www.youtube.com/@bbclearningenglish"),
        "bbc-6-minute-english", List.of("BBC 6 Minute English", "https://www.youtube.com/@bbclearningenglish"),
        "ted-ed-ideas", List.of("TED-Ed · Khoa học & Tư duy", "https://www.youtube.com/@TEDEd")
    );
    private static void validate(JsonNode n,ObjectMapper json) {
        String yt=text(n,"youtubeId",11);require(yt.matches("[A-Za-z0-9_-]{11}"),"Invalid youtubeId");
        require(text(n,"slug",120).matches("[a-z0-9-]+"),"Invalid slug");text(n,"title",240);text(n,"description",2000);
        require(CHANNELS.containsKey(text(n,"channel",80)),"Unsupported channel");
        if(n.has("catalogActive"))require(n.path("catalogActive").isBoolean(),"catalogActive must be boolean");
        if(n.hasNonNull("author"))text(n,"author",120);
        if(n.hasNonNull("channelTitle"))text(n,"channelTitle",120);
        if(n.hasNonNull("channelUrl"))url(text(n,"channelUrl",500));
        require(Set.of("A1","A2","B1","B2","C1","C2").contains(text(n,"level",8)),"Invalid level");
        url(text(n,"sourceUrl",1500));require(text(n,"verificationUrl",1500).equals("https://www.youtube.com/watch?v="+yt),"Verification must refer to this YouTube video");
        text(n,"attribution",500);text(n.path("license"),"label",300);url(text(n.path("license"),"sourceUrl",1500));
        LocalDate verified=LocalDate.parse(text(n,"verifiedOn",10));require(!verified.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1)),"Future verification date");
        if(n.hasNonNull("durationMs"))require(n.path("durationMs").isInt()&&n.path("durationMs").asInt()>0&&n.path("durationMs").asInt()<=86400000,"Invalid measured duration.");
        JsonNode cues=n.path("cues");require(cues.isArray() && cues.size()<=2000,"Invalid cues array");
        if(!cues.isEmpty()) {
            var cap=n.path("captions");require(cap.path("timingVerified").asBoolean(false),"Timing must be reviewed");
            require(text(cap,"youtubeId",11).equals(yt),"Caption video mismatch");url(text(cap,"sourceUrl",1500));
            require(Set.of("publisher_timed","editor_manual").contains(text(cap,"provenance",80)),"Unknown timing provenance");
            text(cap,"reviewer",120);LocalDate reviewed=LocalDate.parse(text(cap,"reviewedOn",10));
            require(!reviewed.isAfter(LocalDate.now(ZoneOffset.UTC).plusDays(1)),"Future review date");
            text(cap,"evidence",1000000);
            Set<String> keys=new HashSet<>();int end=0;
            for(var cue:cues) {
                require(keys.add(text(cue,"key",120)),"Duplicate cue key");
                require(cue.path("startMs").isIntegralNumber() && cue.path("endMs").isIntegralNumber() && cue.path("startMs").canConvertToInt() && cue.path("endMs").canConvertToInt(),"Integer timing required");
                int start=cue.path("startMs").asInt(),next=cue.path("endMs").asInt();
                require(start>=end && next>start && next<=86400000,"Invalid, overlapping or unordered cue timing");end=next;require(!n.hasNonNull("durationMs")||next<=n.path("durationMs").asInt(),"Cue exceeds video duration.");
                if(cue.hasNonNull("words"))new ListeningWords(json).validate(cue.path("textEn").asText(),cue.path("words"),start,next);
                var tokens=DictationDiff.tokens(text(cue,"textEn",2000));require(!tokens.isEmpty() && tokens.size()<=400,"Expected 1..400 sentence tokens");require(cue.path("textVi").asText("").length()<=2000,"Translation too long");
            }
        }
    }
    public static void validateBundle(JsonNode bundle,ObjectMapper json) {
        require(bundle!=null && bundle.isArray() && !bundle.isEmpty() && bundle.size()<=500,"Expected 1..500 curated videos");Set<String> youtube=new HashSet<>(),slugs=new HashSet<>();
        for(var n:bundle){validate(n,json);require(youtube.add(n.path("youtubeId").asText()) && slugs.add(n.path("slug").asText()),"Duplicate video/slug");}
    }
    @Transactional public int importBundle(JsonNode bundle) {
        return importBundle(bundle, false);
    }
    @Transactional public int importBundle(JsonNode bundle, boolean replaceCatalog) {
        require(bundle.isArray() && !bundle.isEmpty() && bundle.size()<=500,"Expected 1..500 curated videos");
        Set<String> youtube=new HashSet<>(),slugs=new HashSet<>();
        validateBundle(bundle,json);for(var n:bundle)youtube.add(n.path("youtubeId").asText());
        // One editor import at a time, and serialize against existing content readers holding row locks.
        db.sql("SELECT id FROM listening.videos ORDER BY id FOR UPDATE").query(String.class).list();
        if (replaceCatalog) {
            var obsolete = db.sql("SELECT id FROM listening.videos WHERE youtube_id NOT IN (:keep)").param("keep", youtube).query(String.class).list();
            if (!obsolete.isEmpty()) {
                db.sql("DELETE FROM listening.video_progress WHERE video_id IN (:ids)").param("ids", obsolete).update();
                db.sql("DELETE FROM listening.video_cue_flags WHERE video_id IN (:ids)").param("ids", obsolete).update();
                db.sql("DELETE FROM listening.video_cues WHERE video_id IN (:ids)").param("ids", obsolete).update();
                db.sql("DELETE FROM listening.video_sources WHERE video_id IN (:ids)").param("ids", obsolete).update();
                db.sql("DELETE FROM listening.videos WHERE id IN (:ids)").param("ids", obsolete).update();
            }
        }
        for(var n:bundle) importOne(n);
        return bundle.size();
    }
    private void importOne(JsonNode n) {
        String yt=n.path("youtubeId").asText();var old=db.sql("SELECT id FROM listening.videos WHERE youtube_id=:yt").param("yt",yt).query(String.class).optional();
        // Retirement is a catalog operation, not an edit of the old lesson. A stale metadata
        // stub must never deactivate reviewed cues, replace the source, or invalidate checkpoints.
        if(old.isPresent() && !n.path("catalogActive").asBoolean(true)) {db.sql("UPDATE listening.videos SET catalog_active=false WHERE id=:id").param("id",old.get()).update();return;}
        String video=old.orElseGet(VideoImporter::id),version=content.hash(n);
        ObjectNode out=json.createObjectNode();
        for(String key:List.of("slug","title","description","level","sourceUrl","verificationUrl","attribution")) out.set(key,n.get(key));
        out.put("levelSource","curated_beginner_mapping");out.set("license",n.get("license"));
        String channelCode = n.path("channel").asText();
        List<String> channelMeta = CHANNELS.get(channelCode);
        String channelTitle = n.hasNonNull("channelTitle") ? n.path("channelTitle").asText().trim() : channelMeta.get(0);
        String channelUrl = n.hasNonNull("channelUrl") ? n.path("channelUrl").asText().trim() : channelMeta.get(1);
        out.putObject("channel").put("code", channelCode).put("title", channelTitle).put("url", channelUrl);
        if (n.hasNonNull("author")) out.put("author", n.path("author").asText().trim());
        out.putObject("media").put("kind","youtube").put("youtubeId",yt).put("watchUrl","https://www.youtube.com/watch?v="+yt).put("embedUrl","https://www.youtube-nocookie.com/embed/"+yt);
        out.put("thumbnailUrl","https://i.ytimg.com/vi/"+yt+"/hqdefault.jpg");
        boolean timed=!n.path("cues").isEmpty();var cap=out.putObject("captions");cap.put("status",timed?"verified_timed":"not_available").put("timingVerified",timed);
        if(timed) for(String key:List.of("sourceUrl","provenance","reviewer","reviewedOn")) cap.set(key,n.path("captions").get(key));
        out.put("cueCount",n.path("cues").size());if(n.hasNonNull("durationMs"))out.set("durationMs",n.get("durationMs"));
        out.putObject("capabilities").put("timedTranscript",timed).put("dictation",timed).put("shadowing",true).put("recordingUpload",false);
        if(old.isEmpty()) db.sql("INSERT INTO listening.videos(id,youtube_id,slug,title,channel,level,metadata,content_version,duration_ms,catalog_active) VALUES(:id,:yt,:slug,:title,:channel,:level,:meta,:version,:duration,:catalogActive)")
            .param("id",video).param("yt",yt).param("slug",n.path("slug").asText()).param("title",n.path("title").asText()).param("channel",n.path("channel").asText()).param("level",n.path("level").asText()).param("meta",out.toString()).param("version",version).param("duration",n.hasNonNull("durationMs")?n.path("durationMs").asInt():null,java.sql.Types.INTEGER).param("catalogActive",n.path("catalogActive").asBoolean(true)).update();
        else db.sql("UPDATE listening.videos SET slug=:slug,title=:title,channel=:channel,level=:level,metadata=:meta,content_version=:version,duration_ms=:duration,catalog_active=:catalogActive,updated_at=now() WHERE id=:id")
            .param("id",video).param("slug",n.path("slug").asText()).param("title",n.path("title").asText()).param("channel",n.path("channel").asText()).param("level",n.path("level").asText()).param("meta",out.toString()).param("version",version).param("duration",n.hasNonNull("durationMs")?n.path("durationMs").asInt():null,java.sql.Types.INTEGER).param("catalogActive",n.path("catalogActive").asBoolean(true)).update();
        // Retain old IDs/reward history; retired cues cannot be revealed/graded.
        db.sql("UPDATE listening.video_cues SET active=false WHERE video_id=:id").param("id",video).update();int position=0;
        for(var cue:n.path("cues")) {
            String key=cue.path("key").asText();var existing=db.sql("SELECT id FROM listening.video_cues WHERE video_id=:id AND source_key=:key").param("id",video).param("key",key).query(String.class).optional();
            String sql=existing.isPresent()?"UPDATE listening.video_cues SET position=:position,start_ms=:start,end_ms=:end,text_en=:en,text_vi=:vi,words_json=CAST(:words AS jsonb),active=true WHERE id=:cue AND video_id=:video AND source_key=:key":
                "INSERT INTO listening.video_cues(id,video_id,source_key,position,start_ms,end_ms,text_en,text_vi,words_json,active) VALUES(:cue,:video,:key,:position,:start,:end,:en,:vi,CAST(:words AS jsonb),true)";
            db.sql(sql).param("cue",existing.orElseGet(VideoImporter::id)).param("video",video).param("key",key).param("position",position++)
                .param("start",cue.path("startMs").asInt()).param("end",cue.path("endMs").asInt()).param("en",cue.path("textEn").asText()).param("vi",cue.path("textVi").asText(null),java.sql.Types.VARCHAR).param("words",cue.hasNonNull("words")?cue.path("words").toString():null,java.sql.Types.VARCHAR).update();
        }
        if(db.sql("SELECT count(*) FROM listening.video_sources WHERE video_id=:id AND checksum=:hash").param("id",video).param("hash",version).query(Long.class).single()==0)
            db.sql("INSERT INTO listening.video_sources(id,video_id,checksum,snapshot) VALUES(:id,:video,:hash,:snapshot)").param("id",id()).param("video",video).param("hash",version).param("snapshot",n.toString()).update();
    }
}
