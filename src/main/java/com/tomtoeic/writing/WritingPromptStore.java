package com.tomtoeic.writing;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.tomtoeic.assessment.AssessmentJson;
import com.tomtoeic.common.DatabaseDialect;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.*;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.assessment.AssessmentJson.*;

@Service
@Transactional
public class WritingPromptStore {
    public static final int DEFAULT_PAGE_SIZE = 20;
    public static final int MAX_PAGE_SIZE = 100;

    private final JdbcClient db;
    private final AssessmentJson json;
    private final boolean postgres;

    public WritingPromptStore(JdbcClient db, AssessmentJson json, DatabaseDialect dialect) {
        this.db = db;
        this.json = json;
        this.postgres = dialect.postgres();
    }

    public ObjectNode normalize(JsonNode in) {
        require(in != null && in.isObject(), "Đề viết phải là object.");
        var n = json.object();
        String slug = text(in, "slug", 120, true);
        String type = text(in, "taskType", 24, true);
        require(slug.matches("[a-z0-9-]+") && Set.of("PHOTO_SENTENCE", "EMAIL_REPLY", "OPINION").contains(type),
            "slug hoặc taskType không hợp lệ.");
        n.put("slug", slug)
            .put("taskType", type)
            .put("title", text(in, "title", 200, true))
            .put("instructions", text(in, "instructions", 10000, true))
            .put("minWords", integer(in, "minWords", 0, 1000))
            .put("maxWords", integer(in, "maxWords", 1, 1000))
            .put("timeLimitSeconds", integer(in, "timeLimitSeconds", 30, 3600))
            .put("published", bool(in, "published"));
        require(n.path("minWords").asInt() <= n.path("maxWords").asInt(), "minWords không được lớn hơn maxWords.");
        n.put("imageUrl", text(in, "imageUrl", 500, false))
            .put("sourceUrl", text(in, "sourceUrl", 1000, false))
            .put("rightsNote", text(in, "rightsNote", 2000, false));
        url(n.path("imageUrl").asText(null));
        url(n.path("sourceUrl").asText(null));
        String sampleAnswer = text(in, "sampleAnswer", 5000, false);
        if (sampleAnswer != null && !sampleAnswer.isBlank()) {
            n.put("sampleAnswer", sampleAnswer);
        }
        var rubric = in.path("rubric");
        require(rubric.isArray() && rubric.size() >= 1 && rubric.size() <= 8, "Rubric cần 1–8 tiêu chí.");
        Set<String> keys = new HashSet<>();
        int weight = 0;
        var rows = n.putArray("rubric");
        for (var criterion : rubric) {
            String key = text(criterion, "key", 64, true);
            require(key.matches("[a-z0-9_]+") && keys.add(key), "Rubric key bị trùng hoặc không hợp lệ.");
            int w = integer(criterion, "weight", 1, 100);
            weight += w;
            rows.addObject()
                .put("key", key)
                .put("label", text(criterion, "label", 100, true))
                .put("weight", w)
                .put("description", text(criterion, "description", 2000, true));
        }
        require(weight == 100, "Tổng trọng số rubric phải bằng 100.");
        if (n.path("published").asBoolean()) {
            require(!n.path("sourceUrl").asText("").isBlank() && !n.path("rightsNote").asText("").isBlank(),
                "Xuất bản cần nguồn và xác nhận quyền dùng.");
            if (type.equals("PHOTO_SENTENCE")) {
                require(!n.path("imageUrl").asText("").isBlank(), "Bài viết theo ảnh cần imageUrl.");
            }
        }
        return n;
    }

    private ObjectNode mapPromptRow(ResultSet rs, int rowNum) throws SQLException {
        var n = (ObjectNode) json.parse(rs.getString("content"));
        return n.put("id", rs.getString("id"))
            .put("version", rs.getLong("version"))
            .put("contentVersion", rs.getString("content_version"))
            .put("createdAt", rs.getObject("created_at", OffsetDateTime.class).toString())
            .put("updatedAt", rs.getObject("updated_at", OffsetDateTime.class).toString());
    }

    public ObjectNode get(String id) {
        return db.sql("""
                SELECT id, version, content_version, content, created_at, updated_at
                FROM writing.prompts
                WHERE id = :id AND archived_at IS NULL
                """)
            .param("id", id)
            .query(this::mapPromptRow)
            .optional()
            .orElseThrow(AssessmentJson::missing);
    }

    public ObjectNode list() {
        return list(0, DEFAULT_PAGE_SIZE);
    }

    public ObjectNode list(Integer pageParam, Integer sizeParam) {
        int page = pageParam == null ? 0 : Math.max(0, pageParam);
        int size = sizeParam == null ? DEFAULT_PAGE_SIZE : Math.clamp(sizeParam, 1, MAX_PAGE_SIZE);
        int offset = page * size;

        long total = db.sql("SELECT count(*) FROM writing.prompts WHERE archived_at IS NULL")
            .query(Long.class)
            .single();

        var items = db.sql("""
                SELECT id, version, content_version, content, created_at, updated_at
                FROM writing.prompts
                WHERE archived_at IS NULL
                ORDER BY updated_at DESC, id DESC
                LIMIT :limit OFFSET :offset
                """)
            .param("limit", size)
            .param("offset", offset)
            .query(this::mapPromptRow)
            .list();

        var out = json.object();
        var rows = out.putArray("items");
        items.forEach(rows::add);
        out.put("page", page).put("size", size).put("total", total);
        return out;
    }

    public List<ObjectNode> listPublished() {
        return db.sql("""
                SELECT id, version, content_version, content, created_at, updated_at
                FROM writing.prompts
                WHERE published = true AND archived_at IS NULL
                ORDER BY updated_at DESC, id DESC
                """)
            .query(this::mapPromptRow)
            .list();
    }

    public ObjectNode published(String slug) {
        return db.sql("""
                SELECT id, version, content_version, content, created_at, updated_at
                FROM writing.prompts
                WHERE slug = :slug AND published = true AND archived_at IS NULL
                """)
            .param("slug", slug)
            .query(this::mapPromptRow)
            .optional()
            .orElseThrow(AssessmentJson::missing);
    }

    public String sampleAnswer(String promptId) {
        return db.sql("SELECT content FROM writing.prompts WHERE id = :id")
            .param("id", promptId)
            .query(String.class)
            .optional()
            .map(raw -> {
                JsonNode node = json.parse(raw).path("sampleAnswer");
                return node.isTextual() && !node.asText().isBlank() ? node.asText().strip() : null;
            })
            .orElse(null);
    }

    public ObjectNode safe(JsonNode prompt) {
        var n = json.object();
        for (String key : List.of("id", "slug", "title", "taskType", "instructions", "imageUrl",
            "minWords", "maxWords", "timeLimitSeconds", "rubric", "version")) {
            n.set(key, prompt.path(key));
        }
        return n;
    }

    public ObjectNode create(JsonNode input) {
        var n = normalize(input);
        String slug = n.path("slug").asText();
        long exists = db.sql("SELECT count(*) FROM writing.prompts WHERE slug = :slug")
            .param("slug", slug)
            .query(Long.class)
            .single();
        if (exists > 0) {
            throw conflict("Slug đề viết đã tồn tại. Hãy chọn slug khác.");
        }
        try {
            return save(null, n, 0);
        } catch (DataIntegrityViolationException ex) {
            throw conflict("Slug đề viết đã tồn tại. Hãy chọn slug khác.");
        }
    }

    public ObjectNode update(String id, JsonNode input) {
        var old = get(id);
        var n = normalize(input);
        require(old.path("slug").asText().equals(n.path("slug").asText()), "Không thay đổi slug của đề đã tạo.");
        return save(old, n, revision(input, "expectedVersion"));
    }

    private ObjectNode save(ObjectNode old, ObjectNode n, long expected) {
        String id = old == null ? id() : old.path("id").asText();
        String hash = json.hash(n);
        String cast = postgres ? "CAST(:content AS jsonb)" : ":content";
        String sql = old == null
            ? "INSERT INTO writing.prompts(id,slug,content,content_version,published) VALUES(:id,:slug," + cast + ",:hash,:published)"
            : "UPDATE writing.prompts SET content=" + cast + ",content_version=:hash,published=:published,version=version+1,updated_at=now() WHERE id=:id AND slug=:slug AND version=:expected AND archived_at IS NULL";
        var stmt = db.sql(sql)
            .param("id", id)
            .param("slug", n.path("slug").asText())
            .param("content", n.toString())
            .param("hash", hash)
            .param("published", n.path("published").asBoolean());
        if (old != null) {
            stmt.param("expected", expected);
        }
        if (stmt.update() != 1) {
            throw conflict("Đề viết đã thay đổi. Tải lại trước khi lưu.");
        }
        return get(id);
    }

    public ObjectNode imports(JsonNode input) {
        var n = normalize(input);
        var old = db.sql("SELECT id, archived_at FROM writing.prompts WHERE slug = :slug FOR UPDATE")
            .param("slug", n.path("slug").asText())
            .query((rs, i) -> new String[]{rs.getString("id"), rs.getString("archived_at")})
            .optional();
        ObjectNode prompt;
        String outcome;
        if (old.isEmpty()) {
            prompt = save(null, n, 0);
            outcome = "inserted";
        } else {
            require(old.get()[1] == null, "slug đã được lưu trữ, không tái sử dụng.");
            prompt = get(old.get()[0]);
            if (prompt.path("contentVersion").asText().equals(json.hash(n))) {
                outcome = "unchanged";
            } else {
                prompt = save(prompt, n, revision(input, "expectedVersion"));
                outcome = "updated";
            }
        }
        var result = json.object().put("outcome", outcome);
        result.set("prompt", prompt);
        return result;
    }

    public void archive(String id) {
        get(id);
        db.sql("UPDATE writing.prompts SET archived_at=now(),published=false,version=version+1,updated_at=now() WHERE id=:id")
            .param("id", id)
            .update();
    }
}
