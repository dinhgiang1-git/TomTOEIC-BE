package com.tomtoeic.grammar;

import com.tomtoeic.billing.EntitlementService;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class GrammarAiBudget {
    private final Semaphore active=new Semaphore(2);
    private final EntitlementService entitlements;
    private final Map<String,Window> clients=new HashMap<>();
    private final Map<String,Integer> userDailyCounts=new HashMap<>();
    private long minute=-1;
    private LocalDate day;
    private int globalCount,dailyCount;
    private record Window(long minute,int count) {}
    public GrammarAiBudget() {this(null);}
    @Autowired
    public GrammarAiBudget(EntitlementService entitlements) {this.entitlements=entitlements;}
    public boolean enter(String identity,boolean signedIn) {
        if (!active.tryAcquire()) return false;
        if (!allow(identity,signedIn,Instant.now())) {active.release();return false;}
        return true;
    }
    public void exit() {active.release();}
    synchronized boolean allow(String identity,boolean signedIn,Instant now) {
        long current=now.getEpochSecond()/60;LocalDate date=now.atOffset(ZoneOffset.UTC).toLocalDate();
        if (minute!=current) {minute=current;globalCount=0;clients.clear();}
        if (!date.equals(day)) {day=date;dailyCount=0;userDailyCounts.clear();}
        Window old=clients.get(identity);int count=old==null ? 0 : old.count();
        int globalDailyCap=entitlements==null ? 200 : 2000;
        if (count>=(signedIn ? 15 : 5) || globalCount>=60 || dailyCount>=globalDailyCap || (old==null && clients.size()>=5000)) return false;
        boolean trackUserDaily=signedIn && entitlements!=null && identity!=null && identity.startsWith("user:");
        int userDailyUsed=0;
        if (trackUserDaily) {
            String userId=identity.substring("user:".length());
            int userLimit=entitlements.of(userId).aiDailyLimit();
            userDailyUsed=userDailyCounts.getOrDefault(identity,0);
            if (userDailyUsed>=userLimit || (userDailyUsed==0 && userDailyCounts.size()>=50000)) return false;
        }
        clients.put(identity,new Window(current,count+1));globalCount++;dailyCount++;
        if (trackUserDaily) userDailyCounts.put(identity,userDailyUsed+1);
        return true;
    }
}
