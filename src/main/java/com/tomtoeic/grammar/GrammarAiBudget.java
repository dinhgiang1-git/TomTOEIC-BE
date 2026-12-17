package com.tomtoeic.grammar;

import com.tomtoeic.billing.EntitlementService;
import java.time.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

@Component
public class GrammarAiBudget {
    @Autowired(required = false)
    private com.tomtoeic.billing.AiUsage ledger;

    public com.tomtoeic.billing.AiUsage.Ticket reserve(String user, String feature, String key, boolean enabled) {
        if (!enabled) return com.tomtoeic.billing.AiUsage.Ticket.denied();
        if (ledger == null) return com.tomtoeic.billing.AiUsage.Ticket.unmetered();
        if (user == null) return ledger.guest();
        return ledger.reserve(user, feature, key);
    }

    public Optional<com.tomtoeic.billing.AiUsage.CachedGrade> cached(String user, String key) {
        return ledger == null || user == null ? Optional.empty() : ledger.grade(user, key);
    }

    // Priority concurrency lanes so Free/Guest bursts never starve paying Premium learners.
    private final Semaphore premiumLane = new Semaphore(12, true);
    private final Semaphore standardLane = new Semaphore(4, true);
    private final ThreadLocal<Deque<Semaphore>> heldLanes = ThreadLocal.withInitial(ArrayDeque::new);

    private final EntitlementService entitlements;
    private final Map<String, Window> clients = new HashMap<>();
    private final Map<String, Integer> userDailyCounts = new HashMap<>();
    private long minute = -1;
    private LocalDate day;
    private int globalCount, dailyCount;

    private record Window(long minute, int count) {}

    public GrammarAiBudget() {
        this(null);
    }

    @Autowired
    public GrammarAiBudget(EntitlementService entitlements) {
        this.entitlements = entitlements;
    }

    private boolean isPremium(String identity, boolean signedIn) {
        if (!signedIn || entitlements == null || identity == null || !identity.startsWith("user:")) {
            return false;
        }
        String userId = identity.substring("user:".length());
        return entitlements.of(userId).canAccessPremiumExams();
    }

    public boolean enter(String identity, boolean signedIn) {
        boolean premium = isPremium(identity, signedIn);
        Semaphore lane = premium ? premiumLane : standardLane;
        long waitMs = premium ? 3000L : 800L;
        boolean acquired;
        try {
            acquired = lane.tryAcquire(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return false;
        }
        if (!acquired) return false;
        if (!allow(identity, signedIn, premium, Instant.now())) {
            lane.release();
            return false;
        }
        heldLanes.get().push(lane);
        return true;
    }

    public void exit() {
        Deque<Semaphore> stack = heldLanes.get();
        if (!stack.isEmpty()) {
            stack.pop().release();
            if (stack.isEmpty()) heldLanes.remove();
        }
    }

    synchronized boolean allow(String identity, boolean signedIn, Instant now) {
        return allow(identity, signedIn, isPremium(identity, signedIn), now);
    }

    synchronized boolean allow(String identity, boolean signedIn, boolean premium, Instant now) {
        long current = now.getEpochSecond() / 60;
        LocalDate date = now.atZone(ZoneId.of("Asia/Ho_Chi_Minh")).toLocalDate();
        if (minute != current) {
            minute = current;
            globalCount = 0;
            clients.clear();
        }
        if (!date.equals(day)) {
            day = date;
            dailyCount = 0;
            userDailyCounts.clear();
        }
        Window old = clients.get(identity);
        int count = old == null ? 0 : old.count();
        int perMinuteLimit = premium ? 25 : (signedIn ? 15 : 5);
        int globalMinuteCap = entitlements == null ? 60 : 120;
        int globalDailyCap = entitlements == null ? 200 : 10000;
        if (count >= perMinuteLimit || globalCount >= globalMinuteCap || dailyCount >= globalDailyCap
                || (old == null && clients.size() >= 5000)) {
            return false;
        }
        boolean trackUserDaily = ledger == null && signedIn && entitlements != null && identity != null && identity.startsWith("user:");
        int userDailyUsed = 0;
        if (trackUserDaily) {
            String userId = identity.substring("user:".length());
            int userLimit = entitlements.of(userId).aiDailyLimit();
            userDailyUsed = userDailyCounts.getOrDefault(identity, 0);
            if (userDailyUsed >= userLimit || (userDailyUsed == 0 && userDailyCounts.size() >= 50000)) return false;
        }
        clients.put(identity, new Window(current, count + 1));
        globalCount++;
        dailyCount++;
        if (trackUserDaily) userDailyCounts.put(identity, userDailyUsed + 1);
        return true;
    }
}
