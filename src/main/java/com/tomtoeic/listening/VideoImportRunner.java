package com.tomtoeic.listening;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;
import org.slf4j.LoggerFactory;

@Component
@ConditionalOnProperty(name="app.listening.video-import-file")
public class VideoImportRunner implements ApplicationRunner {
    private final VideoImporter importer;private final ObjectMapper json;private final ConfigurableApplicationContext context;private final String file;private final boolean exit;private final boolean replaceCatalog;
    public VideoImportRunner(VideoImporter importer,ObjectMapper json,ConfigurableApplicationContext context,
        @Value("${app.listening.video-import-file}") String file,@Value("${app.listening.import-and-exit:false}") boolean exit,
        @Value("${app.listening.replace-catalog:false}") boolean replaceCatalog) {
        this.importer=importer;this.json=json;this.context=context;this.file=file;this.exit=exit;this.replaceCatalog=replaceCatalog;
    }
    @Override public void run(ApplicationArguments args) throws Exception {
        Path source=Path.of(file);
        int count=importer.importBundle(VideoBundleFiles.read(source,json),replaceCatalog);
        LoggerFactory.getLogger(getClass()).info("Imported {} curated listening videos (replaceCatalog={})",count,replaceCatalog);if(exit) context.close();
    }
}
