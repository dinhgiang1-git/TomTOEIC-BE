package com.tomtoeic;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class SiteSettingsService {
    private static final Logger log = LoggerFactory.getLogger(SiteSettingsService.class);
    private static final String SNOW_KEY = "winter_snow";
    private static final String GUARD_KEY = "devtools_guard";
    private static final Set<String> VALID_DENSITIES = Set.of("gentle", "medium", "festive");
    private static final Set<String> VALID_STYLES = Set.of("mixed", "flakes", "dots");
    private static final SnowConfig DEFAULT_SNOW = new SnowConfig(true, "gentle", "dots");
    private static final GuardConfig DEFAULT_GUARD = new GuardConfig(true);

    private final JdbcClient db;
    private final ObjectMapper json;
    private volatile SnowConfig cachedSnow;
    private volatile GuardConfig cachedGuard;

    public SiteSettingsService(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public record SnowConfig(boolean enabled, String density, String style) {}
    public record GuardConfig(boolean enabled) {}

    public SnowConfig snowConfig() {
        SnowConfig cached = this.cachedSnow;
        if (cached != null) return cached;
        SnowConfig loaded = loadSnowFromDb();
        this.cachedSnow = loaded;
        return loaded;
    }

    public GuardConfig guardConfig() {
        GuardConfig cached = this.cachedGuard;
        if (cached != null) return cached;
        GuardConfig loaded = loadGuardFromDb();
        this.cachedGuard = loaded;
        return loaded;
    }

    public GuardConfig updateGuardConfig(GuardConfig input, String actorId) {
        GuardConfig normalized = input == null ? DEFAULT_GUARD : new GuardConfig(input.enabled());
        try {
            String serialized = json.writeValueAsString(normalized);
            db.sql("""
                INSERT INTO auth.site_settings (setting_key, value_json, updated_at, updated_by)
                VALUES (:key, :val, CURRENT_TIMESTAMP, :actorId)
                ON CONFLICT (setting_key) DO UPDATE SET
                    value_json = EXCLUDED.value_json,
                    updated_at = CURRENT_TIMESTAMP,
                    updated_by = EXCLUDED.updated_by
                """)
                .param("key", GUARD_KEY)
                .param("val", serialized)
                .param("actorId", actorId)
                .update();
            this.cachedGuard = normalized;
            log.info("site_settings.devtools_guard.updated actorId={} enabled={}", actorId, normalized.enabled());
            return normalized;
        } catch (Exception ex) {
            log.warn("site_settings.devtools_guard.update_failed actorId={} reason={}", actorId, ex.getMessage());
            throw new IllegalStateException("Failed to persist devtools guard config", ex);
        }
    }

    public SnowConfig updateSnowConfig(SnowConfig input, String actorId) {
        SnowConfig normalized = normalize(input);
        try {
            String serialized = json.writeValueAsString(normalized);
            db.sql("""
                INSERT INTO auth.site_settings (setting_key, value_json, updated_at, updated_by)
                VALUES (:key, :val, CURRENT_TIMESTAMP, :actorId)
                ON CONFLICT (setting_key) DO UPDATE SET
                    value_json = EXCLUDED.value_json,
                    updated_at = CURRENT_TIMESTAMP,
                    updated_by = EXCLUDED.updated_by
                """)
                .param("key", SNOW_KEY)
                .param("val", serialized)
                .param("actorId", actorId)
                .update();
            this.cachedSnow = normalized;
            return normalized;
        } catch (Exception ex) {
            log.warn("site_settings.snow.update_failed actorId={} reason={}", actorId, ex.getMessage());
            throw new IllegalStateException("Failed to persist snow config", ex);
        }
    }

    private SnowConfig loadSnowFromDb() {
        try {
            var rows = db.sql("SELECT value_json FROM auth.site_settings WHERE setting_key = :key")
                .param("key", SNOW_KEY)
                .query(String.class)
                .list();
            if (rows.isEmpty()) return DEFAULT_SNOW;
            SnowConfig parsed = json.readValue(rows.getFirst(), SnowConfig.class);
            return normalize(parsed);
        } catch (Exception ex) {
            log.warn("site_settings.snow.load_failed reason={}", ex.getMessage());
            return DEFAULT_SNOW;
        }
    }

    private GuardConfig loadGuardFromDb() {
        try {
            var rows = db.sql("SELECT value_json FROM auth.site_settings WHERE setting_key = :key")
                .param("key", GUARD_KEY)
                .query(String.class)
                .list();
            if (rows.isEmpty()) return DEFAULT_GUARD;
            GuardConfig parsed = json.readValue(rows.getFirst(), GuardConfig.class);
            return parsed == null ? DEFAULT_GUARD : parsed;
        } catch (Exception ex) {
            log.warn("site_settings.devtools_guard.load_failed reason={}", ex.getMessage());
            return DEFAULT_GUARD;
        }
    }

    private static SnowConfig normalize(SnowConfig raw) {
        if (raw == null) return DEFAULT_SNOW;
        String density = raw.density() != null && VALID_DENSITIES.contains(raw.density())
            ? raw.density()
            : DEFAULT_SNOW.density();
        String style = raw.style() != null && VALID_STYLES.contains(raw.style())
            ? raw.style()
            : DEFAULT_SNOW.style();
        return new SnowConfig(raw.enabled(), density, style);
    }
}
