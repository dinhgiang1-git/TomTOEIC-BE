package com.tomtoeic.dictionary;
import org.springframework.web.bind.annotation.*;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import jakarta.validation.Valid;
import jakarta.servlet.http.*;
import static com.tomtoeic.dictionary.DictionaryModels.*;
@RestController @RequestMapping("/api/dictionary")
public class DictionaryController {
 private final DictionaryLookupService lookup;private final DictionaryTranslationService translate;private final DictionaryIdentity identities;private final DictionarySaveService saves;
 public DictionaryController(DictionaryLookupService lookup,DictionaryTranslationService translate,DictionaryIdentity identities,DictionarySaveService saves){this.lookup=lookup;this.translate=translate;this.identities=identities;this.saves=saves;}
 @ModelAttribute public void noStore(HttpServletResponse response){response.setHeader("Cache-Control","no-store");}
 @GetMapping("/lookup")public Lookup lookup(@RequestParam String q,@RequestParam(defaultValue="auto")String dir,@RequestParam(defaultValue="8")int limit,@AuthenticationPrincipal Jwt jwt){return lookup.lookup(q,dir,limit,jwt==null?null:jwt.getSubject());}
 @PostMapping("/translate")public Translation translate(@Valid @RequestBody TranslateInput input,@AuthenticationPrincipal Jwt jwt,HttpServletRequest request,HttpServletResponse response){return translate.translate(input,identities.resolve(jwt==null?null:jwt.getSubject(),request,response));}
 @PostMapping("/save")public Saved save(@Valid @RequestBody SaveInput input,@AuthenticationPrincipal Jwt jwt){return saves.save(jwt.getSubject(),input);}
 @ExceptionHandler(org.springframework.jdbc.BadSqlGrammarException.class)public org.springframework.http.ResponseEntity<java.util.Map<String,String>> storage(){return org.springframework.http.ResponseEntity.status(503).body(java.util.Map.of("detail","TomDict storage unavailable; apply V30 first."));}
}
