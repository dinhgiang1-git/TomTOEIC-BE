package com.tomtoeic.billing;

import java.time.*;
import java.util.*;
import org.springframework.beans.factory.annotation.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class LearningPolicy {
    @Autowired private com.tomtoeic.dictionary.DictionaryAi dictionary;
    @Autowired private com.tomtoeic.grammar.GrammarTranslationAi grammar;

    public boolean dictionaryAvailable() { return dictionary.available(); }
    public boolean studyAvailable() { return grammar.available(); }

    private final JdbcClient db;
    private final Clock clock;
    private final EntitlementService entitlements;

    @Value("${billing.sell-v2:false}") boolean sellNew;
    @Value("${billing.enforce-v2:false}") boolean enforce;
    @Value("${billing.credits-v3:false}") boolean creditsV3;
    @Value("${billing.cohort-from:9999-01-01T00:00:00Z}") String from;
    @Value("${billing.cohort-percent:0}") int percent;

    static final ZoneId VN = ZoneId.of("Asia/Ho_Chi_Minh");

    public static final int FREE_CREDITS_DAILY = 15;
    public static final int PREMIUM_CREDITS_DAILY = 180;
    public static final int PREMIUM_CREDITS_PER_DAY_RATE = 60; // 60 * 30 = 1800/30d, 60 * 7 = 420/7d, 60 * 5 = 300/5d

    public LearningPolicy(JdbcClient db, @Qualifier("learningClock") Clock clock, EntitlementService entitlements) {
        this.db = db;
        this.clock = clock;
        this.entitlements = entitlements;
    }

    public static int featurePoints(String feature) {
        if (feature == null) return 1;
        return switch (feature.toUpperCase(Locale.ROOT)) {
            case "GRAMMAR", "VOCAB_SENTENCE" -> 1;
            case "TRANSLATE" -> 2;
            case "TUTOR", "SPEAKING", "TOMWORK" -> 3;
            case "WRITING" -> 4;
            default -> 1;
        };
    }

    public static Map<String, Integer> creditWeights() {
        Map<String, Integer> map = new LinkedHashMap<>();
        map.put("grammar", 1);
        map.put("translate", 2);
        map.put("tutor", 3);
        map.put("speaking", 3);
        map.put("workplace", 3);
        map.put("writing", 4);
        return Collections.unmodifiableMap(map);
    }

    public record Terms(
        int policyVersion,
        int studyDaily,
        int translationDaily,
        Integer studyPeriod,
        Integer translationPeriod,
        int periodDays,
        int creditDaily,
        Integer creditPeriod
    ) {}

    public record Balance(
        int dailyLimit,
        int dailyUsed,
        Integer periodLimit,
        int periodUsed,
        int remaining,
        Instant nextResetAt
    ) {}

    public record CreditBalance(
        int dailyLimit,
        int dailyUsed,
        Integer periodLimit,
        int periodUsed,
        int topupRemaining,
        int allowanceRemaining,
        int remaining,
        Instant nextResetAt,
        Map<String, Integer> weights
    ) {}

    public record Usage(
        String planCode,
        int policyVersion,
        Instant activeUntil,
        Instant paidThrough,
        Instant dayResetAt,
        Instant periodResetAt,
        Balance study,
        Balance translation,
        boolean dictionaryAvailable,
        boolean studyAvailable,
        CreditBalance credits
    ) {}

    record Period(String key, Instant start, Instant end, int days) {}

    record Context(
        Usage usage,
        String key,
        boolean studyPreview,
        boolean translationPreview,
        boolean creditsMode
    ) {}

    private record Sub(String id, Instant start, Instant end, String code, int version, int daily) {}

    public Terms offer(String code, int daily) {
        return offer(code, daily, 30);
    }

    public Terms offer(String code, int daily, int durationDays) {
        int windowDays = Math.min(30, Math.max(1, durationDays));
        if (creditsV3) {
            return creditTerms(code, daily, windowDays);
        }
        return terms(code, daily, sellNew && enforce, windowDays);
    }

    static Terms creditTerms(String code, int daily, int days) {
        if ("FREE".equals(code)) {
            return new Terms(3, daily, 3, null, null, 0, FREE_CREDITS_DAILY, null);
        }
        int periodCap = PREMIUM_CREDITS_PER_DAY_RATE * Math.max(1, days);
        int translate = switch (code) {
            case "PREMIUM_SPRINT_7D", "PREMIUM_MONTHLY" -> 10;
            case "PREMIUM_QUARTERLY", "SQUAD_QUARTERLY_3" -> 15;
            case "PREMIUM_YEARLY", "SQUAD_YEARLY_3" -> 20;
            default -> 10;
        };
        return new Terms(
            3,
            daily,
            translate,
            20 * days,
            translate * 18 * days / 30,
            days,
            PREMIUM_CREDITS_DAILY,
            periodCap
        );
    }

    static Terms terms(String code, int daily, boolean v2, int days) {
        int translate = switch (code) {
            case "PREMIUM_SPRINT_7D" -> 10;
            case "PREMIUM_MONTHLY" -> 10;
            case "PREMIUM_QUARTERLY" -> 15;
            case "PREMIUM_YEARLY" -> 20;
            default -> 0;
        };
        int creditDaily = "FREE".equals(code) ? FREE_CREDITS_DAILY : PREMIUM_CREDITS_DAILY;
        Integer creditPeriod = "FREE".equals(code) ? null : PREMIUM_CREDITS_PER_DAY_RATE * Math.max(1, days);
        if (v2 && "FREE".equals(code)) {
            return new Terms(2, daily, 3, null, null, 0, creditDaily, null);
        }
        if (!v2 || translate == 0) {
            return new Terms(1, daily, Math.max(80, Math.min(800, daily)), null, null, 0, creditDaily, creditPeriod);
        }
        return new Terms(2, daily, translate, 20 * days, translate * 18 * days / 30, days, creditDaily, creditPeriod);
    }

    static Period period(String id, Instant start, Instant end, Instant now) {
        long index = Duration.between(start, now).toDays() / 30;
        Instant first = start.plus(Duration.ofDays(index * 30));
        Instant until = first.plus(Duration.ofDays(30));
        if (until.isAfter(end)) until = end;
        return new Period(id + "-" + index, first, until, (int) Duration.between(first, until).toDays());
    }

    public boolean cohort(String user) {
        if (user == null || percent <= 0 || Math.floorMod(user.hashCode(), 100) >= percent) return false;
        return db.sql("SELECT count(*) FROM auth.users WHERE id=:u AND created_at>=:since AND role='USER'")
            .param("u", user)
            .param("since", Instant.parse(from).atOffset(ZoneOffset.UTC))
            .query(Integer.class)
            .single() > 0;
    }

    public Usage usage(String user) {
        return context(user, clock.instant()).usage();
    }

    Context context(String user, Instant now) {
        var rows = db.sql("""
            SELECT s.id,s.starts_at,s.ends_at,COALESCE(p.plan_code,o.plan_code,'GRANT'),
                   COALESCE(p.version,1),s.ai_daily_limit
            FROM billing.subscriptions s LEFT JOIN billing.orders o ON o.id=s.order_id
            LEFT JOIN billing.order_policy p ON p.order_id=s.order_id
            WHERE s.user_id=:u AND s.status='ACTIVE' AND s.ends_at>:now
            ORDER BY s.ai_daily_limit DESC,s.ends_at DESC,s.id
            """).param("u", user).param("now", now.atOffset(ZoneOffset.UTC))
            .query((r, i) -> new Sub(
                r.getString(1),
                r.getObject(2, OffsetDateTime.class).toInstant(),
                r.getObject(3, OffsetDateTime.class).toInstant(),
                r.getString(4),
                r.getInt(5),
                r.getInt(6)
            )).list();

        var active = rows.stream().filter(s -> !s.start().isAfter(now)).toList();
        Sub sub = active.isEmpty() ? null : active.getFirst();
        String code = sub == null ? "FREE" : sub.code();
        int daily = sub == null ? entitlements.of(null).aiDailyLimit() : sub.daily();
        Period period = sub == null ? new Period("FREE", now, null, 0) : period(sub.id(), sub.start(), sub.end(), now);

        boolean v3 = creditsV3 && (sub == null || sub.version() >= 3 || sub.version() == 1);
        boolean v2 = !v3 && enforce && (sub == null ? cohort(user) : active.size() == 1 && sub.version() == 2);

        Terms live = v3 ? creditTerms(code, daily, period.days()) : terms(code, daily, v2, period.days());
        Terms preview = terms(code, daily, true, period.days());

        var today = now.atZone(VN).toLocalDate();
        Instant midnight = today.atStartOfDay(VN).toInstant();
        Instant reset = today.plusDays(1).atStartOfDay(VN).toInstant();

        int[] counts = new int[4];
        int[] creditUsed = new int[2]; // [0]=daily points (non-wallet), [1]=period points (non-wallet)
        db.sql("""
            SELECT bucket,
                SUM(CASE WHEN started_at>=:midnight AND wallet_id IS NULL THEN 1 ELSE 0 END),
                SUM(CASE WHEN period_key=:period AND wallet_id IS NULL THEN 1 ELSE 0 END),
                COALESCE(SUM(CASE WHEN started_at>=:midnight AND wallet_id IS NULL THEN points ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN period_key=:period AND wallet_id IS NULL THEN points ELSE 0 END), 0)
            FROM billing.ai_usage
            WHERE user_id=:u AND started_at>=:since AND (state='USED' OR (state='HELD' AND expires_at>:now))
            GROUP BY bucket
            """)
            .param("u", user)
            .param("since", (period.start().isBefore(midnight) ? period.start() : midnight).atOffset(ZoneOffset.UTC))
            .param("period", period.key())
            .param("midnight", midnight.atOffset(ZoneOffset.UTC))
            .param("now", now.atOffset(ZoneOffset.UTC))
            .query((r, i) -> {
                int k = "STUDY".equals(r.getString(1)) ? 0 : 2;
                counts[k] = r.getInt(2);
                counts[k + 1] = r.getInt(3);
                creditUsed[0] += r.getInt(4);
                creditUsed[1] += r.getInt(5);
                return true;
            }).list();

        int topupRemaining = db.sql("""
            SELECT COALESCE(SUM(remaining_points), 0)
            FROM billing.ai_credit_wallets
            WHERE user_id=:u AND remaining_points > 0 AND expires_at > :now
            """).param("u", user).param("now", now.atOffset(ZoneOffset.UTC))
            .query(Integer.class).single();

        Instant until = active.stream().map(Sub::end).max(Instant::compareTo).orElse(null);
        Instant paidThrough = rows.stream().map(Sub::end).max(Instant::compareTo).orElse(null);

        CreditBalance credits = creditBalance(
            live.creditDaily(),
            live.creditPeriod(),
            creditUsed[0],
            creditUsed[1],
            topupRemaining,
            reset,
            period.end()
        );

        var usage = new Usage(
            code,
            live.policyVersion(),
            until,
            paidThrough,
            reset,
            live.periodDays() > 0 ? period.end() : null,
            balance(live.studyDaily(), live.studyPeriod(), counts[0], counts[1], reset, period.end()),
            balance(live.translationDaily(), live.translationPeriod(), counts[2], counts[3], reset, period.end()),
            dictionaryAvailable(),
            studyAvailable(),
            credits
        );

        return new Context(
            usage,
            period.key(),
            counts[0] >= daily || (preview.studyPeriod() != null && counts[1] >= preview.studyPeriod()),
            counts[2] >= preview.translationDaily() || (preview.translationPeriod() != null && counts[3] >= preview.translationPeriod()),
            v3
        );
    }

    static Balance balance(int daily, Integer cap, int used, int periodUsed, Instant day, Instant end) {
        int left = Math.max(0, Math.min(daily - used, cap == null ? Integer.MAX_VALUE : cap - periodUsed));
        Instant reset = day;
        if (cap != null && periodUsed >= cap && (used < daily || (end != null && end.isAfter(day)))) reset = end;
        return new Balance(daily, used, cap, cap == null ? 0 : periodUsed, left, reset);
    }

    static CreditBalance creditBalance(
        int daily,
        Integer cap,
        int dailyUsed,
        int periodUsed,
        int topupRemaining,
        Instant day,
        Instant end
    ) {
        int allowanceLeft = Math.max(0, Math.min(daily - dailyUsed, cap == null ? Integer.MAX_VALUE : cap - periodUsed));
        Instant reset = day;
        if (cap != null && periodUsed >= cap && (dailyUsed < daily || (end != null && end.isAfter(day)))) reset = end;
        return new CreditBalance(
            daily,
            dailyUsed,
            cap,
            cap == null ? 0 : periodUsed,
            topupRemaining,
            allowanceLeft,
            allowanceLeft + topupRemaining,
            reset,
            creditWeights()
        );
    }
}
