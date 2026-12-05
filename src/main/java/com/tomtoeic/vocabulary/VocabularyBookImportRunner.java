package com.tomtoeic.vocabulary;

import java.nio.file.Path;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="app.vocabulary.book-import-file")
public class VocabularyBookImportRunner implements ApplicationRunner {
    private final VocabularyBookImporter importer;
    private final ConfigurableApplicationContext context;
    private final String file;
    private final boolean exit;
    public VocabularyBookImportRunner(VocabularyBookImporter importer,ConfigurableApplicationContext context,
        @Value("${app.vocabulary.book-import-file}") String file,@Value("${app.vocabulary.import-and-exit:false}") boolean exit) {
        this.importer=importer;this.context=context;this.file=file;this.exit=exit;
    }
    @Override public void run(ApplicationArguments args) throws Exception {
        if (args.containsOption("app.vocabulary.import-file")) throw new IllegalArgumentException("Use only one vocabulary import mode at a time");
        var result=importer.importFile(Path.of(file));
        LoggerFactory.getLogger(getClass()).info("Vocabulary book import completed: book={}, units={}, words={}, additionalMeanings={}, audio={}",result.book(),result.units(),result.words(),result.additionalMeanings(),result.audio());
        if (exit) context.close();
    }
}
