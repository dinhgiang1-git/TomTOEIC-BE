package com.tomtoeic.grammar;

import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.grammar.GrammarModels.*;

@RestController
@RequestMapping("/api/grammar/books")
public class GrammarController {
    private final GrammarQueryService queries;
    public GrammarController(GrammarQueryService queries) {this.queries=queries;}
    @ModelAttribute public void cachePolicy(HttpServletResponse response) {response.setHeader("Cache-Control","no-store");}
    @GetMapping public List<Book> books() {return queries.books();}
    @GetMapping("/{book}") public Book book(@PathVariable String book) {return queries.book(book);}
    @GetMapping("/{book}/lessons") public List<Lesson> lessons(@PathVariable String book) {return queries.lessons(book);}
    @GetMapping("/{book}/lessons/{lesson}") public Lesson lesson(@PathVariable String book,@PathVariable String lesson) {return queries.lesson(book,lesson);}
    @GetMapping("/{book}/lessons/{lesson}/patterns") public List<Pattern> patterns(@PathVariable String book,@PathVariable String lesson) {return queries.patterns(book,lesson);}
    @GetMapping("/{book}/lessons/{lesson}/patterns/{pattern}") public Pattern pattern(@PathVariable String book,@PathVariable String lesson,@PathVariable String pattern) {return queries.pattern(book,lesson,pattern);}
    @GetMapping("/{book}/lessons/{lesson}/patterns/{pattern}/examples") public List<Example> examples(@PathVariable String book,@PathVariable String lesson,@PathVariable String pattern) {return queries.examples(book,lesson,pattern);}
    @GetMapping("/{book}/lessons/{lesson}/patterns/{pattern}/exercises") public Page<Exercise> exercises(@PathVariable String book,@PathVariable String lesson,@PathVariable String pattern,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,@RequestParam(required=false) String direction) {return queries.exercises(book,lesson,pattern,page,size,direction);}
}
