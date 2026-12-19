package com.tomtoeic.exam;

import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.core.io.ClassPathResource;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/**
 * Serves the 10 built-in sample TOEIC papers from backend resources instead of shipping plaintext JSON
 * inside frontend JS chunks. Responses flow through PayloadEncryptionFilter automatically.
 */
@RestController
@RequestMapping("/api/exams/samples")
public class SampleExamController {
    private static final int MIN_ID = 1;
    private static final int MAX_ID = 10;
    private final ConcurrentHashMap<Integer, byte[]> cache = new ConcurrentHashMap<>();

    @GetMapping(value = "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<byte[]> getSample(@PathVariable int id) {
        if (id < MIN_ID || id > MAX_ID) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy đề thi mẫu.");
        }
        byte[] payload = cache.computeIfAbsent(id, this::loadSample);
        return ResponseEntity.ok()
            .cacheControl(CacheControl.noStore())
            .contentType(MediaType.APPLICATION_JSON)
            .body(payload);
    }

    private byte[] loadSample(int id) {
        ClassPathResource resource = new ClassPathResource("sample-exams/sample-toeic-" + id + ".json");
        if (!resource.exists()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Không tìm thấy dữ liệu đề thi mẫu.");
        }
        try (InputStream in = resource.getInputStream()) {
            return in.readAllBytes();
        } catch (IOException ex) {
            throw new ResponseStatusException(
                HttpStatus.INTERNAL_SERVER_ERROR,
                "Không đọc được đề thi mẫu.",
                ex
            );
        }
    }
}
