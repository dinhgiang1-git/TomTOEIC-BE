package com.tomtoeic.dictionary;
import java.util.Optional;
import static com.tomtoeic.dictionary.DictionaryModels.*;
public interface DictionaryAi {
 boolean available();
 Optional<Translation> translate(TranslateInput input);
}
