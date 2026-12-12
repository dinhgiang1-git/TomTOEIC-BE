package com.tomtoeic.vocabulary;

import java.time.*;

/** FSRS-4.5 (17 parameters), retention .9; deterministic learning-step policy, no interval fuzz. */
public final class FsrsScheduler {
    public enum State {NEW,LEARNING,REVIEW,RELEARNING}
    public record CardState(State state,double stability,double difficulty,int reps,int lapses,Instant lastReviewedAt) {}
    public record NextSchedule(State state,double stability,double difficulty,int elapsedDays,int scheduledDays,Instant dueAt,int reps,int lapses) {}
    private static final double[] W={0.4872,1.4003,3.7145,13.8206,5.1618,1.2298,0.8975,0.031,1.6474,0.1367,1.0461,2.1072,0.0793,0.3246,1.587,0.2272,2.8755};
    private static final double FACTOR=19.0/81,DECAY=-0.5,RETENTION=.9;
    public static final int MAXIMUM_INTERVAL=36500;
    public NextSchedule schedule(CardState current,int rating,Instant now) {
        if(current==null || current.state()==null || now==null || rating<1 || rating>4 || current.reps()<0 || current.lapses()<0 ||
            !Double.isFinite(current.stability()) || !Double.isFinite(current.difficulty()) || current.stability()<0 || current.difficulty()<1 || current.difficulty()>10 ||
            (current.state()!=State.NEW && (current.lastReviewedAt()==null || current.stability()<=0))) throw new IllegalArgumentException("Invalid FSRS card/rating/time");
        int elapsed=current.lastReviewedAt()==null?0:Math.toIntExact(Math.min(Integer.MAX_VALUE,Math.max(0L,Duration.between(current.lastReviewedAt(),now).toDays())));
        double s,d;int lapses=current.lapses();State next;long seconds;int days=0;
        if(current.state()==State.NEW) {
            s=W[rating-1];d=clamp(W[4]-(rating-3)*W[5],1,10);
            if(rating==4) {next=State.REVIEW;days=interval(s);seconds=days*86400L;}
            else {next=State.LEARNING;seconds=step(rating);}
        } else {
            d=clamp(W[7]*(W[4]-W[5])+(1-W[7])*(current.difficulty()-W[6]*(rating-3)),1,10);
            s=current.stability();
            if(current.state()==State.REVIEW) {
                double r=retrievability(elapsed,s);
                if(rating==1) {
                    s=clamp(Math.min(s,W[11]*Math.pow(current.difficulty(),-W[12])*(Math.pow(s+1,W[13])-1)*Math.exp(W[14]*(1-r))),.01,MAXIMUM_INTERVAL);
                    next=State.RELEARNING;seconds=60;lapses=Math.addExact(lapses,1);
                } else {
                    s=recall(current.difficulty(),s,r,rating);next=State.REVIEW;days=interval(s);seconds=days*86400L;
                }
            } else if(rating<=2) {next=current.state();seconds=step(rating);}
            else {
                next=State.REVIEW;
                if(rating==4) {
                    int goodDays=interval(s);
                    s=clamp(s*W[16],.01,MAXIMUM_INTERVAL);
                    days=Math.max(interval(s),Math.min(MAXIMUM_INTERVAL,goodDays+1));
                } else {
                    days=interval(s);
                }
                seconds=days*86400L;
            }
        }
        return new NextSchedule(next,s,d,elapsed,days,now.plusSeconds(seconds),Math.addExact(current.reps(),1),lapses);
    }
    private static long step(int rating) {return rating==1?60:rating==2?300:600;}
    private static double recall(double d,double s,double r,int rating) {
        double factor=rating==2?W[15]:rating==4?W[16]:1;
        return clamp(s*(1+Math.exp(W[8])*(11-d)*Math.pow(s,-W[9])*(Math.exp(W[10]*(1-r))-1)*factor),.01,MAXIMUM_INTERVAL);
    }
    public static double retrievability(double elapsedDays,double stability) {
        if(!Double.isFinite(elapsedDays) || elapsedDays<0 || !Double.isFinite(stability) || stability<=0) throw new IllegalArgumentException("Invalid FSRS elapsed/stability");
        return Math.pow(1+FACTOR*elapsedDays/stability,DECAY);
    }
    private static int interval(double s) {return (int)Math.max(1,Math.min(MAXIMUM_INTERVAL,Math.round(s/FACTOR*(Math.pow(RETENTION,1/DECAY)-1))));}
    private static double clamp(double n,double min,double max) {return Math.max(min,Math.min(max,n));}
}
