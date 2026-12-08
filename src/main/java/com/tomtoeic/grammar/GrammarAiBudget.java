package com.tomtoeic.grammar;

import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import org.springframework.stereotype.Component;

@Component
public class GrammarAiBudget {
    private final Semaphore active=new Semaphore(2);
    private final Map<String,Window> clients=new HashMap<>();
    private long minute=-1;
    private LocalDate day;
    private int globalCount,dailyCount;
    private record Window(long minute,int count) {}
    public boolean enter(String identity,boolean signedIn) {
        if (!active.tryAcquire()) return false;
        if (!allow(identity,signedIn,Instant.now())) {active.release();return false;}
        return true;
    }
    public void exit() {active.release();}
    synchronized boolean allow(String identity,boolean signedIn,Instant now) {
        long current=now.getEpochSecond()/60;LocalDate date=now.atOffset(ZoneOffset.UTC).toLocalDate();
        if (minute!=current) {minute=current;globalCount=0;clients.clear();}
        if (!date.equals(day)) {day=date;dailyCount=0;}
        Window old=clients.get(identity);int count=old==null ? 0 : old.count();
        if (count>=(signedIn ? 15 : 5) || globalCount>=60 || dailyCount>=200 || (old==null && clients.size()>=5000)) return false;
        clients.put(identity,new Window(current,count+1));globalCount++;dailyCount++;return true;
    }
}
