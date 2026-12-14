package com.tomtoeic.listening;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ArrayNode;
import java.nio.file.*;
import java.util.*;
/** Bounded local batch reader; validates every source before any transaction mutates content. */
public final class VideoBundleFiles {
 public static ArrayNode read(Path source,ObjectMapper mapper)throws Exception {
  if(Files.isSymbolicLink(source))throw new IllegalArgumentException("Symlink bundle paths are not allowed");List<Path> files;
  if(Files.isDirectory(source)){try(var stream=Files.list(source)){files=stream.filter(p->p.getFileName().toString().endsWith(".json")).sorted().toList();}}else files=List.of(source);
  if(files.isEmpty()||files.size()>100)throw new IllegalArgumentException("Expected1..100 JSON files");long total=0;var json=mapper.copy().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);var all=json.createArrayNode();
  for(var file:files){if(Files.isSymbolicLink(file)||!Files.isRegularFile(file)||Files.size(file)>10000000)throw new IllegalArgumentException("Regular bundle files <=10MB required");total+=Files.size(file);if(total>50000000)throw new IllegalArgumentException("Batch exceeds50MB");var document=json.readTree(Files.readAllBytes(file));if(!document.isArray())throw new IllegalArgumentException("Each file must contain video array");for(var video:document){if(all.size()>=500)throw new IllegalArgumentException("Batch exceeds500 videos");all.add(video);}}
  VideoImporter.validateBundle(all,json);return all;
 }
}
