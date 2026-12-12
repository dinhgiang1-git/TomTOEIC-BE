package com.tomtoeic.exam;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.*;
import org.springframework.http.HttpStatus;
@RestController @RequestMapping("/api/admin/exams")
public class AdminExamController {
    private final ExamStore store;
    public AdminExamController(ExamStore store) {this.store=store;}
    @ModelAttribute public void cache(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping public ObjectNode list(@RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="30") int size) {return store.list(page,size);}
    @GetMapping("/{id}") public ObjectNode get(@PathVariable String id) {return store.get(id);}
    @PostMapping @ResponseStatus(HttpStatus.CREATED) public ObjectNode create(@RequestBody JsonNode input) {return store.create(input);}
    @PutMapping("/{id}") public ObjectNode update(@PathVariable String id,@RequestBody JsonNode input) {return store.update(id,input);}
    @DeleteMapping("/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void archive(@PathVariable String id) {store.archive(id);}
    @PostMapping("/import") public ObjectNode imports(@RequestBody JsonNode input) {return store.imports(input);}
}
