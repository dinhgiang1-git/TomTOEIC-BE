package com.tomtoeic.exam;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.tomtoeic.assessment.AssessmentJson;
import java.nio.file.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.assertj.core.api.Assertions.*;
class ExamContentToolsTest {
 @Test void standaloneCanonicalValidatorNeedsNoDatabase() throws Exception {
  var mapper=new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);var raw=ExamImportRunner.read(Path.of("content/exams/toeic-full-test-01/exam.draft.json"),mapper);var normalized=new ExamBundleValidator(new AssessmentJson(mapper)).normalize(raw);int total=0;for(var group:normalized.path("groups"))total+=group.path("questions").size();assertThat(total).isEqualTo(200);assertThat(normalized.path("published").asBoolean()).isFalse();assertThat(normalized.path("mediaReviewed").asBoolean()).isFalse();
 }
 @Test void duplicateJsonFieldsAreRejected(@TempDir Path folder) throws Exception {
  var input=folder.resolve("duplicate.json");Files.writeString(input,"{\"slug\":\"first\",\"slug\":\"second\"}");assertThatThrownBy(()->ExamImportRunner.read(input,new ObjectMapper().enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION))).isInstanceOf(com.fasterxml.jackson.core.JsonProcessingException.class);
 }
 @Test void missingFileIsRejectedBeforeAnyDatabaseConfiguration(@TempDir Path folder) {
  assertThatThrownBy(()->ExamImportRunner.read(folder.resolve("absent.json"),new ObjectMapper())).isInstanceOf(IllegalArgumentException.class);
 }
}
