package com.tomtoeic.speaking;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static com.tomtoeic.speaking.SpeakingModels.*;

@Service
public class SpeakingPromptService {
    private static final TypeReference<List<String>> STRING_LIST = new TypeReference<>() {};
    private final JdbcClient db;
    private final ObjectMapper json;

    public SpeakingPromptService(JdbcClient db, ObjectMapper json) {
        this.db = db;
        this.json = json;
    }

    public List<PromptSummary> listPublished(String taskTypeFilter) {
        String baseSql = """
            SELECT id, slug, task_type, title, title_vi, prompt_text, prompt_text_vi,
                   sample_answer, key_vocabulary, prep_seconds, speak_seconds, tip_vi,
                   image_url, difficulty
            FROM speaking.prompts
            WHERE published = true
            """;
        List<PromptRecord> rows;
        if (taskTypeFilter != null && !taskTypeFilter.isBlank()) {
            TaskType parsed = TaskType.parse(taskTypeFilter);
            rows = db.sql(baseSql + " AND task_type = :taskType ORDER BY sort_order ASC, id ASC")
                .param("taskType", parsed.name())
                .query(this::mapPrompt)
                .list();
        } else {
            rows = db.sql(baseSql + " ORDER BY sort_order ASC, id ASC")
                .query(this::mapPrompt)
                .list();
        }
        return rows.stream().map(this::toSummary).toList();
    }

    public PromptDetail getPublishedBySlug(String slug, boolean aiAvailable) {
        PromptRecord prompt = findPublishedRecord(slug);
        return new PromptDetail(
            prompt.id(),
            prompt.slug(),
            prompt.taskType().name(),
            prompt.title(),
            prompt.titleVi(),
            prompt.promptText(),
            prompt.promptTextVi(),
            prompt.sampleAnswer(),
            prompt.keyVocabulary(),
            prompt.prepSeconds(),
            prompt.speakSeconds(),
            prompt.tipVi(),
            prompt.imageUrl(),
            prompt.difficulty(),
            aiAvailable
        );
    }

    public PromptRecord findPublishedRecord(String slug) {
        if (slug == null || slug.isBlank() || slug.length() > 120) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "slug đề luyện nói không hợp lệ.");
        }
        return db.sql("""
            SELECT id, slug, task_type, title, title_vi, prompt_text, prompt_text_vi,
                   sample_answer, key_vocabulary, prep_seconds, speak_seconds, tip_vi,
                   image_url, difficulty
            FROM speaking.prompts
            WHERE slug = :slug AND published = true
            """)
            .param("slug", slug.trim())
            .query(this::mapPrompt)
            .optional()
            .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đề luyện nói."));
    }

    List<String> parseStringList(String rawJson) {
        if (rawJson == null || rawJson.isBlank()) return List.of();
        try {
            List<String> parsed = json.readValue(rawJson, STRING_LIST);
            return parsed == null ? List.of() : List.copyOf(parsed);
        } catch (Exception ex) {
            return List.of();
        }
    }

    private PromptRecord mapPrompt(ResultSet rs, int rowNum) throws SQLException {
        return new PromptRecord(
            rs.getString("id"),
            rs.getString("slug"),
            TaskType.valueOf(rs.getString("task_type")),
            rs.getString("title"),
            rs.getString("title_vi"),
            rs.getString("prompt_text"),
            rs.getString("prompt_text_vi"),
            rs.getString("sample_answer"),
            parseStringList(rs.getString("key_vocabulary")),
            rs.getInt("prep_seconds"),
            rs.getInt("speak_seconds"),
            rs.getString("tip_vi"),
            rs.getString("image_url"),
            rs.getString("difficulty")
        );
    }

    private PromptSummary toSummary(PromptRecord p) {
        return new PromptSummary(
            p.id(),
            p.slug(),
            p.taskType().name(),
            p.title(),
            p.titleVi(),
            p.promptText(),
            p.promptTextVi(),
            p.prepSeconds(),
            p.speakSeconds(),
            p.difficulty(),
            p.imageUrl(),
            p.keyVocabulary(),
            p.tipVi()
        );
    }
}
