package com.tomtoeic.vocabulary;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.f4b6a3.ulid.UlidCreator;
import java.io.IOException;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import static com.tomtoeic.vocabulary.VocabularyCatalogParser.*;

@Service
public class VocabularyCatalogImporter {
    private final JdbcClient db;
    private final ObjectMapper json;
    private final VocabularyCatalogParser parser;
    public record ImportResult(int books, int units, long sourceItemCount, int sharedNotebooks, int grammarResourcesPreserved) {}
    public VocabularyCatalogImporter(JdbcClient db,ObjectMapper json,VocabularyCatalogParser parser) { this.db=db; this.json=json; this.parser=parser; }

    @Transactional
    public ImportResult importFile(Path path,String sourceName) throws IOException {
        if (sourceName == null || !sourceName.matches("[a-z0-9][a-z0-9.-]{0,99}")) throw new IllegalArgumentException("Invalid source name");
        if (Files.size(path) > 10 * 1024 * 1024) throw new IllegalArgumentException("Catalog input exceeds 10 MiB");
        byte[] bytes=Files.readAllBytes(path);
        Catalog catalog=parser.parse(json.readTree(bytes));
        String sourceId=db.sql("""
            INSERT INTO vocabulary.import_sources(id,source_name,file_name,sha256,snapshot)
            VALUES(:id,:name,:file,:sha,CAST(:snapshot AS jsonb))
            ON CONFLICT(source_name) DO UPDATE SET file_name=EXCLUDED.file_name,sha256=EXCLUDED.sha256,
                snapshot=EXCLUDED.snapshot,imported_at=now()
            RETURNING id
            """).param("id",id()).param("name",sourceName).param("file",path.getFileName().toString()).param("sha",sha256(bytes)).param("snapshot",catalog.snapshot().toString()).query(String.class).single();
        Map<String,String> collections=new HashMap<>();
        int unitCount=0; long itemCount=0;
        for (Book book : catalog.books()) {
            String collectionId=collections.computeIfAbsent(book.collection(),code -> db.sql("""
                INSERT INTO vocabulary.collections(id,code,title,sort_order) VALUES(:id,:code,:code,:position)
                ON CONFLICT(code) DO UPDATE SET updated_at=now() RETURNING id
                """).param("id",id()).param("code",code).param("position",code.equals("TOEIC") ? 0 : 1).query(String.class).single());
            String bookId=db.sql("""
                INSERT INTO vocabulary.books(id,collection_id,slug,title,subtitle,description,level_code,cover_url,premium,
                    sort_order,source_position,source_unit_count,source_item_count,source_id,import_source_id,source_updated_at)
                VALUES(:id,:collection,:slug,:title,:subtitle,:description,:level,:cover,:premium,:order,:position,:units,:items,:external,:source,:updated)
                ON CONFLICT(slug) DO UPDATE SET collection_id=EXCLUDED.collection_id,title=EXCLUDED.title,subtitle=EXCLUDED.subtitle,
                    description=EXCLUDED.description,level_code=EXCLUDED.level_code,cover_url=EXCLUDED.cover_url,premium=EXCLUDED.premium,
                    sort_order=EXCLUDED.sort_order,source_position=EXCLUDED.source_position,source_unit_count=EXCLUDED.source_unit_count,
                    source_item_count=EXCLUDED.source_item_count,source_id=EXCLUDED.source_id,source_updated_at=EXCLUDED.source_updated_at,updated_at=now()
                WHERE vocabulary.books.import_source_id=EXCLUDED.import_source_id
                RETURNING id
                """).param("id",id()).param("collection",collectionId).param("slug",book.slug()).param("title",book.title())
                .param("subtitle",book.subtitle(),java.sql.Types.VARCHAR).param("description",book.description(),java.sql.Types.VARCHAR)
                .param("level",book.level()).param("cover",book.cover(),java.sql.Types.VARCHAR).param("premium",book.premium())
                .param("order",book.sortOrder()).param("position",book.sourcePosition()).param("units",book.unitCount()).param("items",book.itemCount())
                .param("external",book.sourceId()).param("source",sourceId).param("updated",book.updatedAt(),java.sql.Types.TIMESTAMP_WITH_TIMEZONE).query(String.class).single();
            String freeUnit=null;
            for (Unit unit : book.units()) {
                String unitId=db.sql("""
                    INSERT INTO vocabulary.units(id,book_id,slug,title,cover_url,sort_order,source_item_count,source_id,source_updated_at)
                    VALUES(:id,:book,:slug,:title,:cover,:order,:count,:external,:updated)
                    ON CONFLICT(book_id,slug) DO UPDATE SET title=EXCLUDED.title,cover_url=EXCLUDED.cover_url,sort_order=EXCLUDED.sort_order,
                        source_item_count=EXCLUDED.source_item_count,source_id=EXCLUDED.source_id,source_updated_at=EXCLUDED.source_updated_at,updated_at=now()
                    RETURNING id
                    """).param("id",id()).param("book",bookId).param("slug",unit.slug()).param("title",unit.title())
                    .param("cover",unit.cover(),java.sql.Types.VARCHAR).param("order",unit.position()).param("count",unit.itemCount())
                    .param("external",unit.sourceId()).param("updated",unit.updatedAt(),java.sql.Types.TIMESTAMP_WITH_TIMEZONE).query(String.class).single();
                if (unit.slug().equals(book.freeUnitSlug())) freeUnit=unitId;
                unitCount++;
            }
            db.sql("UPDATE vocabulary.books SET free_unit_id=:unit WHERE id=:id").param("unit",freeUnit,java.sql.Types.VARCHAR).param("id",bookId).update();
            itemCount+=book.itemCount();
        }
        for (SharedNotebook notebook : catalog.notebooks()) {
            db.sql("""
                INSERT INTO vocabulary.notebooks(id,title,visibility,author_display_name,source_id,import_source_id,source_item_count,source_shared_at,source_updated_at)
                VALUES(:id,:title,'PUBLIC',:author,:external,:source,:count,:shared,:updated)
                ON CONFLICT(import_source_id,source_id) DO UPDATE SET title=EXCLUDED.title,author_display_name=EXCLUDED.author_display_name,
                    source_item_count=EXCLUDED.source_item_count,source_shared_at=EXCLUDED.source_shared_at,source_updated_at=EXCLUDED.source_updated_at,updated_at=now()
                """).param("id",id()).param("title",notebook.title()).param("author",notebook.author()).param("external",notebook.sourceId()).param("source",sourceId)
                .param("count",notebook.itemCount()).param("shared",notebook.sharedAt(),java.sql.Types.TIMESTAMP_WITH_TIMEZONE).param("updated",notebook.updatedAt(),java.sql.Types.TIMESTAMP_WITH_TIMEZONE).update();
        }
        return new ImportResult(catalog.books().size(),unitCount,itemCount,catalog.notebooks().size(),catalog.grammarResourceCount());
    }
    private static String id() { return UlidCreator.getMonotonicUlid().toString(); }
    private static String sha256(byte[] bytes) {
        try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)); }
        catch (NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
    }
}
