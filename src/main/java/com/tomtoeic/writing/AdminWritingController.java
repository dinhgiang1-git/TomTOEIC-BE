package com.tomtoeic.writing;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/admin/writing/prompts")
public class AdminWritingController {
    private final WritingPromptStore store;

    public AdminWritingController(WritingPromptStore store) {
        this.store = store;
    }

    @ModelAttribute
    public void cache(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
    }

    @GetMapping
    public ObjectNode list(
        @RequestParam(required = false) Integer page,
        @RequestParam(required = false) Integer size
    ) {
        return store.list(page, size);
    }

    @GetMapping("/{id}")
    public ObjectNode get(@PathVariable String id) {
        return store.get(id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ObjectNode create(@RequestBody JsonNode input) {
        return store.create(input);
    }

    @PutMapping("/{id}")
    public ObjectNode update(@PathVariable String id, @RequestBody JsonNode input) {
        return store.update(id, input);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(@PathVariable String id) {
        store.archive(id);
    }

    @PostMapping("/import")
    public ObjectNode imports(@RequestBody JsonNode input) {
        return store.imports(input);
    }
}
