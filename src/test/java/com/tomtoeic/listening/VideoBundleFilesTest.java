package com.tomtoeic.listening;
import com.fasterxml.jackson.databind.*;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;
class VideoBundleFilesTest {
 ObjectMapper json=new ObjectMapper();
 @Test void actualBundleFilesValidateWithoutDatabaseAndContainExpectedActiveAndRetiredEntries()throws Exception {
  var all=VideoBundleFiles.read(Path.of("src/main/resources/listening/bundles"),json);assertThat(all.size()).isEqualTo(39);
  var active=java.util.stream.StreamSupport.stream(all.spliterator(),false).filter(n->n.path("catalogActive").asBoolean(true)).toList();
  var retired=java.util.stream.StreamSupport.stream(all.spliterator(),false).filter(n->!n.path("catalogActive").asBoolean(true)).toList();
  assertThat(active).hasSize(23);assertThat(retired).hasSize(16);
  var timed=active.stream().filter(n->n.path("cues").size()>0).toList();
  assertThat(timed).hasSize(23);
  assertThat(timed).allSatisfy(n->assertThat(n.path("captions").path("timingVerified").asBoolean()).isTrue());
  assertThat(retired).allSatisfy(n->assertThat(n.path("cues").size()).isZero());
 }
 @Test void duplicateIdentityAcrossFilesIsRejectedBeforeImport(@TempDir Path folder)throws Exception {
  String source=Files.readString(Path.of("src/main/resources/listening/curated-videos.json"));Files.writeString(folder.resolve("a.json"),source);Files.writeString(folder.resolve("b.json"),source);assertThatThrownBy(()->VideoBundleFiles.read(folder,json)).isInstanceOf(IllegalArgumentException.class);
 }
 @Test void candidateTimingCannotBeImportedByBatchReader(@TempDir Path folder)throws Exception {
  var n=(com.fasterxml.jackson.databind.node.ArrayNode)json.readTree(Path.of("src/main/resources/listening/curated-videos.json").toFile());((com.fasterxml.jackson.databind.node.ObjectNode)n.get(0)).putArray("cues").addObject().put("key","unverified").put("startMs",0).put("endMs",100).put("textEn","Test fixture only.");Files.writeString(folder.resolve("candidate.json"),n.toString());assertThatThrownBy(()->VideoBundleFiles.read(folder,json)).isInstanceOf(IllegalArgumentException.class);
 }
 @Test void emptyAndDuplicateJsonFieldInputsFail(@TempDir Path folder)throws Exception {
  assertThatThrownBy(()->VideoBundleFiles.read(folder,json)).isInstanceOf(IllegalArgumentException.class);Files.writeString(folder.resolve("bad.json"),"[{\"youtubeId\":\"first\",\"youtubeId\":\"second\"}]");assertThatThrownBy(()->VideoBundleFiles.read(folder,json)).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
 }
}
