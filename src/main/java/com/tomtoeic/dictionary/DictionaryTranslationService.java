package com.tomtoeic.dictionary;
import com.fasterxml.jackson.databind.*;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.jdbc.core.simple.JdbcClient;
import static com.tomtoeic.dictionary.DictionaryModels.*;
@Service
public class DictionaryTranslationService {
 private final DictionaryLookupService lookup;private final DictionaryAi ai;private final DictionaryBudget budget;private final JdbcClient db;private final ObjectMapper json;private final Clock clock;
 private final java.util.concurrent.locks.ReentrantLock[] locks=new java.util.concurrent.locks.ReentrantLock[64];private final Semaphore active=new Semaphore(2);
 public DictionaryTranslationService(DictionaryLookupService lookup,DictionaryAi ai,DictionaryBudget budget,JdbcClient db,ObjectMapper json,@Qualifier("learningClock")Clock clock){this.lookup=lookup;this.ai=ai;this.budget=budget;this.db=db;this.json=json;this.clock=clock;Arrays.setAll(locks,i->new java.util.concurrent.locks.ReentrantLock());}
 List<Keyword> keywords(TranslateInput input){List<Keyword> keys=new ArrayList<>();int examined=0;long deadline=System.nanoTime()+500_000_000L;for(String token:new LinkedHashSet<>(Arrays.asList(EnglishCandidates.normalize(input.text()).split("\\s+")))){if(++examined>16||System.nanoTime()>deadline)break;if(token.length()<2||token.length()>160)continue;var matches=lookup.lookup(token,input.direction(),1,null).matches();if(!matches.isEmpty()){var e=matches.getFirst();if(input.direction().equals("en_to_vi")&&!EnglishCandidates.normalize(e.term()).equals(token))continue;if(keys.stream().noneMatch(k->k.term().equals(e.term())))keys.add(new Keyword(e.term(),e.ipaUs(),e.meaningVi(),e.wordId()));}if(keys.size()==4)break;}return keys;}
 Translation unavailable(String reason,List<Keyword> keys){return new Translation(null,null,keys,"unavailable",reason);}
 public Translation translate(TranslateInput input,DictionaryIdentity.Identity who){String text=input.text().strip();String ctx=Objects.toString(input.contextSentence(),"").strip();
  List<Keyword> keys=List.of();try{if(text.length()<=160&&ctx.isEmpty()&&(!input.direction().equals("vi_to_en")||EnglishCandidates.normalize(text).length()>=2)){var exact=lookup.lookup(text,input.direction(),8,null).matches().stream().filter(e->input.direction().equals("en_to_vi")?EnglishCandidates.normalize(e.term()).equals(EnglishCandidates.normalize(text)):EnglishCandidates.normalize(e.meaningVi()).equals(EnglishCandidates.normalize(text))).findFirst();if(exact.isPresent()){var e=exact.get();return new Translation(input.direction().equals("en_to_vi")?e.meaningVi():e.term(),null,List.of(new Keyword(e.term(),e.ipaUs(),e.meaningVi(),e.wordId())),"dictionary",null);}}
   keys=keywords(input);
   // Exact input bytes retained in keyed hash: punctuation/case/context can alter translation. Never store raw input.
   String key=DictionaryIdentity.hash(who.scope()+"|dictionary-v1|"+input.direction()+"|"+text.length()+":"+text+"|"+ctx);
   var lock=locks[(key.hashCode()&Integer.MAX_VALUE)%locks.length];if(!lock.tryLock(100,java.util.concurrent.TimeUnit.MILLISECONDS))return unavailable("busy",keys);try{var cached=db.sql("SELECT result_json FROM dictionary.translation_cache WHERE cache_key=:k AND scope_hash=:s AND expires_at>:now").param("k",key).param("s",who.scope()).param("now",clock.instant().atOffset(ZoneOffset.UTC)).query(String.class).optional();
    if(cached.isPresent()){JsonNode node=json.readTree(cached.get());if(node.isTextual())node=json.readTree(node.asText());var c=json.treeToValue(node,Translation.class);if(c.translation()!=null)return new Translation(c.translation(),c.contextNote(),c.keywords(),"cache",null);}
    if(!ai.available())return unavailable("disabled",keys);if(!active.tryAcquire())return unavailable("busy",keys);
    try(var ticket=budget.ticket(who,key)){if(!ticket.allowed() || !budget.reserveProvider(who))return unavailable("quota",keys);var answer=ai.translate(input);if(answer.isEmpty())return unavailable("provider",keys);var result=answer.get();
     // Optional word identities are server resolved, never accepted from model output.
     List<Keyword> verified=new ArrayList<>();for(var k:result.keywords()){var e=lookup.lookup(k.term(),"en_to_vi",1,null).matches().stream().filter(v->EnglishCandidates.normalize(v.term()).equals(EnglishCandidates.normalize(k.term()))).findFirst();verified.add(new Keyword(k.term(),e.map(Entry::ipaUs).orElse(null),k.meaningVi(),e.map(Entry::wordId).orElse(null)));}
     var safe=new Translation(result.translation(),result.contextNote(),verified,"ai",null);try{db.sql("DELETE FROM dictionary.translation_cache WHERE expires_at<=:now OR cache_key IN (SELECT cache_key FROM dictionary.translation_cache WHERE scope_hash=:s ORDER BY created_at DESC OFFSET 99 ROWS)").param("now",clock.instant().atOffset(ZoneOffset.UTC)).param("s",who.scope()).update();db.sql("INSERT INTO dictionary.translation_cache(cache_key,scope_hash,result_json,expires_at) VALUES(:k,:s,CAST(:result AS jsonb),:expiry)").param("k",key).param("s",who.scope()).param("result",json.writeValueAsString(safe)).param("expiry",clock.instant().plus(Duration.ofDays(7)).atOffset(ZoneOffset.UTC)).update();}catch(Exception ignored){/* Cache failures never invent or destroy a valid provider result. */}ticket.complete("ai");return safe;
    }finally{active.release();}
   }finally{lock.unlock();}
  }catch(InterruptedException e){Thread.currentThread().interrupt();return unavailable("busy",keys);}catch(Exception e){return unavailable("storage",keys);}
 }
}
