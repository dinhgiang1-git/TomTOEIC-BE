package com.tomtoeic.dictionary;
import java.time.*;
import org.springframework.stereotype.Service;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.jdbc.core.simple.JdbcClient;
import com.tomtoeic.common.DatabaseDialect;
import com.tomtoeic.billing.EntitlementService;
@Service
public class DictionaryBudget {
 @org.springframework.beans.factory.annotation.Autowired(required=false)
 private com.tomtoeic.billing.AiUsage ledger;
 public com.tomtoeic.billing.AiUsage.Ticket ticket(DictionaryIdentity.Identity who,String key) {
     if(ledger==null)return com.tomtoeic.billing.AiUsage.Ticket.unmetered();
     if(!who.signedIn())return ledger.guest();
     return ledger.reserve(who.user(),"TRANSLATE",key);
 }
 private final JdbcClient db;private final Clock clock;private final boolean pg;private final EntitlementService entitlements;
 public DictionaryBudget(JdbcClient db,@Qualifier("learningClock")Clock clock,DatabaseDialect dialect,EntitlementService entitlements){this.db=db;this.clock=clock;this.pg=dialect.postgres();this.entitlements=entitlements;}
 void create(String id,LocalDate day,long minute){String sql="INSERT INTO dictionary.ai_quota(identity_hash,quota_day,minute_epoch,minute_used,daily_used) "+(pg?"VALUES(:id,:day,:minute,0,0) ON CONFLICT DO NOTHING":"SELECT :id,:day,:minute,0,0 WHERE NOT EXISTS(SELECT 1 FROM dictionary.ai_quota WHERE identity_hash=:id AND quota_day=:day)");db.sql(sql).param("id",id).param("day",day).param("minute",minute).update();}
 record Counts(long minuteEpoch,int minuteUsed,int dailyUsed){}
 Counts lock(String id,LocalDate day){return db.sql("SELECT minute_epoch,minute_used,daily_used FROM dictionary.ai_quota WHERE identity_hash=:id AND quota_day=:day FOR UPDATE").param("id",id).param("day",day).query(Counts.class).single();}
 void increment(String id,LocalDate day,long minute,Counts c){db.sql("UPDATE dictionary.ai_quota SET minute_epoch=:minute,minute_used=:used,daily_used=daily_used+1 WHERE identity_hash=:id AND quota_day=:day").param("minute",minute).param("used",c.minuteEpoch()==minute?c.minuteUsed()+1:1).param("id",id).param("day",day).update();}
 @Transactional public boolean reserve(DictionaryIdentity.Identity who){return reserve(who,false);}
 @Transactional public boolean reserveProvider(DictionaryIdentity.Identity who){return ledger==null?reserve(who):reserve(who,true);}
 private boolean reserve(DictionaryIdentity.Identity who,boolean metered){var now=clock.instant();var day=now.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();long minute=now.getEpochSecond()/60;String global="0".repeat(64);create(global,day,minute);var all=lock(global,day);
  if(all.dailyUsed()>=1000||(all.minuteEpoch()==minute&&all.minuteUsed()>=60))return false;
  db.sql("DELETE FROM dictionary.ai_quota WHERE quota_day<:day").param("day",day.minusDays(2)).update();create(who.quota(),day,minute);var client=lock(who.quota(),day);int daily=who.signedIn()?80:20;
  if(who.signedIn() && metered)daily=Integer.MAX_VALUE;
  else if(who.signedIn()){var ent=entitlements.of(who.user());if(!ent.tier().equals("FREE"))daily=Math.max(80,Math.min(800,ent.aiDailyLimit()));}
  if(client.dailyUsed()>=daily||(client.minuteEpoch()==minute&&client.minuteUsed()>=(who.signedIn()?15:5)))return false;
  increment(global,day,minute,all);increment(who.quota(),day,minute,client);return true;
 }
}
