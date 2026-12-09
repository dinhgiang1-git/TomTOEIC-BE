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
    private final VideoImporter importer;private final ObjectMapper json;private final ConfigurableApplicationContext context;private final String file;private final boolean exit;
    public VideoImportRunner(VideoImporter importer,ObjectMapper json,ConfigurableApplicationContext context,
        @Value("${app.listening.video-import-file}") String file,@Value("${app.listening.import-and-exit:false}") boolean exit) {
        this.importer=importer;this.json=json;this.context=context;this.file=file;this.exit=exit;
    }
    @Override public void run(ApplicationArguments args) throws Exception {
        Path source=Path.of(file);if(Files.size(source)>10000000) throw new IllegalArgumentException("Bundle exceeds 10 MB");
        int count=importer.importBundle(json.readTree(Files.readString(source)));
        LoggerFactory.getLogger(getClass()).info("Imported {} curated listening videos",count);if(exit) context.close();
    }
}
