package com.tomtoeic.vocabulary;

import jakarta.validation.Valid;
import jakarta.servlet.http.HttpServletResponse;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.*;
import static com.tomtoeic.vocabulary.VocabularyModels.*;

@RestController
@RequestMapping("/api/vocabulary")
public class VocabularyController {
    private final VocabularyQueryService queries;
    private final VocabularyLearningService learning;
    private final VocabularyNotebookService notebooks;
    public VocabularyController(VocabularyQueryService queries,VocabularyLearningService learning,VocabularyNotebookService notebooks) {
        this.queries=queries;this.learning=learning;this.notebooks=notebooks;
    }
    @ModelAttribute public void cachePolicy(HttpServletResponse response) { response.setHeader("Cache-Control","no-store"); }
    @GetMapping("/collections") public List<Collection> collections() { return queries.collections(); }
    @GetMapping("/books/{book}") public Book book(@PathVariable String book) { return queries.book(book); }
    @GetMapping("/books/{book}/units") public List<Unit> units(@PathVariable String book) { return queries.units(book); }
    @GetMapping("/books/{book}/units/{unit}") public Unit unit(@PathVariable String book,@PathVariable String unit) { return queries.unit(book,unit); }
    @GetMapping("/books/{book}/units/{unit}/words") public Page<Word> words(@PathVariable String book,@PathVariable String unit,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,@RequestParam(defaultValue="") String q) { return queries.words(book,unit,page,size,q); }
    @GetMapping("/lookup") public List<Word> lookup(@RequestParam String term){return queries.lookup(term);}
    @GetMapping("/words/{id}") public Word word(@PathVariable String id) { return queries.word(id); }
    @GetMapping("/me/books/progress") public List<BookProgress> booksProgress(@AuthenticationPrincipal Jwt jwt) { return learning.booksProgress(jwt.getSubject()); }
    @GetMapping("/me/books/{book}/progress") public List<UnitProgress> progress(@AuthenticationPrincipal Jwt jwt,@PathVariable String book) { return learning.progress(jwt.getSubject(),book); }
    @GetMapping("/me/units/{unit}/states") public List<WordState> states(@AuthenticationPrincipal Jwt jwt,@PathVariable String unit) { return learning.states(jwt.getSubject(),unit); }
    @PutMapping("/me/units/{unit}/words/{word}/state") public WordState state(@AuthenticationPrincipal Jwt jwt,@PathVariable String unit,@PathVariable String word,@Valid @RequestBody State input) {
        return learning.state(jwt.getSubject(),unit,word,input);
    }
    @GetMapping("/me/notebooks") public List<Notebook> notebooks(@AuthenticationPrincipal Jwt jwt) { return notebooks.list(jwt.getSubject()); }
    @PostMapping("/me/notebooks") @ResponseStatus(HttpStatus.CREATED) public Notebook create(@AuthenticationPrincipal Jwt jwt,@Valid @RequestBody NotebookInput input) { return notebooks.create(jwt.getSubject(),input); }
    @GetMapping("/me/notebooks/{id}") public Notebook notebook(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) { return notebooks.get(jwt.getSubject(),id); }
    @PutMapping("/me/notebooks/{id}") public Notebook update(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@Valid @RequestBody NotebookInput input) { return notebooks.update(jwt.getSubject(),id,input); }
    @DeleteMapping("/me/notebooks/{id}") @ResponseStatus(HttpStatus.NO_CONTENT) public void delete(@AuthenticationPrincipal Jwt jwt,@PathVariable String id) { notebooks.delete(jwt.getSubject(),id); }
    @GetMapping("/me/notebooks/{id}/words") public Page<Word> notebookWords(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,
        @RequestParam(defaultValue="0") int page,@RequestParam(defaultValue="50") int size,@RequestParam(defaultValue="") String q) { return notebooks.words(jwt.getSubject(),id,page,size,q); }
    @PostMapping("/me/notebooks/{id}/words") @ResponseStatus(HttpStatus.CREATED) public Word add(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@Valid @RequestBody WordInput input) { return notebooks.add(jwt.getSubject(),id,input); }
    @PostMapping("/me/notebooks/{id}/words/{word}/copy") @ResponseStatus(HttpStatus.CREATED) public Word copy(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@PathVariable String word) { return notebooks.copy(jwt.getSubject(),id,word); }
    @PutMapping("/me/notebooks/{id}/words/{word}") public Word edit(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@PathVariable String word,@Valid @RequestBody WordInput input) { return notebooks.edit(jwt.getSubject(),id,word,input); }
    @DeleteMapping("/me/notebooks/{id}/words/{word}") @ResponseStatus(HttpStatus.NO_CONTENT) public void remove(@AuthenticationPrincipal Jwt jwt,@PathVariable String id,@PathVariable String word) { notebooks.remove(jwt.getSubject(),id,word); }
}
