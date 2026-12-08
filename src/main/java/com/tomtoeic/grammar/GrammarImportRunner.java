package com.tomtoeic.grammar;

import java.nio.file.Path;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;
import org.springframework.core.env.Environment;
import org.slf4j.LoggerFactory;

@Component
@ConditionalOnProperty(name="app.grammar.import-folder")
public class GrammarImportRunner implements ApplicationRunner {
    private final GrammarFolderImporter importer;
    private final ConfigurableApplicationContext context;
    private final Environment environment;
    private final String folder;
    private final boolean exit;
    public GrammarImportRunner(GrammarFolderImporter importer,ConfigurableApplicationContext context,Environment environment,
        @Value("${app.grammar.import-folder}") String folder,@Value("${app.grammar.import-and-exit:false}") boolean exit) {
        this.importer=importer;this.context=context;this.environment=environment;this.folder=folder;this.exit=exit;
    }
    @Override public void run(ApplicationArguments args) throws Exception {
        if (environment.containsProperty("app.vocabulary.import-file") || environment.containsProperty("app.vocabulary.book-import-file")) throw new IllegalArgumentException("Run one content importer at a time");
        var result=importer.importFolder(Path.of(folder));
        LoggerFactory.getLogger(getClass()).info("Grammar import completed: {}",result);
        if (exit) context.close();
    }
}
