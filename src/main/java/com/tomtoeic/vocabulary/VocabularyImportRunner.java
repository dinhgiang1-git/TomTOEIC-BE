package com.tomtoeic.vocabulary;

import java.nio.file.Path;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnProperty(name="app.vocabulary.import-file")
public class VocabularyImportRunner implements ApplicationRunner {
    private final VocabularyCatalogImporter importer;
    private final ConfigurableApplicationContext context;
    private final String file,source;
    private final boolean exit;
    public VocabularyImportRunner(VocabularyCatalogImporter importer,ConfigurableApplicationContext context,
        @Value("${app.vocabulary.import-file}") String file,
        @Value("${app.vocabulary.source-name:so-tay-tu-vung}") String source,
        @Value("${app.vocabulary.import-and-exit:false}") boolean exit) {
        this.importer=importer; this.context=context; this.file=file; this.source=source; this.exit=exit;
    }
    @Override public void run(ApplicationArguments args) throws Exception {
        if (args.containsOption("app.vocabulary.book-import-file")) throw new IllegalArgumentException("Use only one vocabulary import mode at a time");
        var result=importer.importFile(Path.of(file),source);
        LoggerFactory.getLogger(getClass()).info("Vocabulary import completed: {} books, {} units, {} declared items (no word content in catalog), {} shared notebooks; {} grammar resources preserved in snapshot",
            result.books(),result.units(),result.sourceItemCount(),result.sharedNotebooks(),result.grammarResourcesPreserved());
        if (exit) context.close();
    }
}
