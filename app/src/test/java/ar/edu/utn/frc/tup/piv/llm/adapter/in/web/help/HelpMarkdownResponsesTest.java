package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.help;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import ar.edu.utn.frc.tup.piv.llm.application.service.help.HelpChatGuide;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpHighlightZone;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpPublishReport;
import ar.edu.utn.frc.tup.piv.llm.domain.help.HelpStepImage;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class HelpMarkdownResponsesTest {
  private final ObjectMapper mapper = new ObjectMapper().setSerializationInclusion(JsonInclude.Include.NON_NULL);

  @Test
  void legacyChatHasExactlyTwoFields() throws Exception {
    UUID id = UUID.randomUUID();
    JsonNode node = mapper.valueToTree(new HelpChatResponse(id, "hello"));
    assertEquals(2, node.size());
    assertEquals(id.toString(), node.get("session_id").asText());
    assertEquals("hello", node.get("reply").asText());
  }

  @Test
  void guideMapsSnakeCaseAndImage() {
    UUID id = UUID.randomUUID();
    HelpStepImage image = new HelpStepImage(id, "alt", List.of(new HelpHighlightZone(1, 2, 3, 4)), 800, 500);
    HelpChatGuide guide = new HelpChatGuide("15.20", "title", null, 1, List.of(), null, null,
        List.of(new HelpChatGuide.Step("STEP", 1, "**text**", null, image)), List.of());
    JsonNode node = mapper.valueToTree(HelpChatGuideResponse.fromDomain(guide));
    assertEquals("15.20", node.get("feature_number").asText());
    assertEquals(1, node.get("step_count").asInt());
    assertFalse(node.has("purpose"));
    assertEquals(id.toString(), node.path("steps").get(0).path("image").path("id").asText());
    assertEquals(3, node.path("steps").get(0).path("image").path("zones").get(0).path("width").asInt());
  }

  @Test
  void legacyItemsOmitRichFieldsButRetainNullLabel() {
    JsonNode node = mapper.valueToTree(new HelpFeatureDetailResponse.Item(null, "text", List.of()));
    assertTrue(node.has("label"));
    assertTrue(node.get("label").isNull());
    assertFalse(node.has("image"));
    assertFalse(node.has("rich_text"));
  }

  @Test
  void pdfManualAddsOnlySourceFormat() {
    HelpManualResponse manual = new HelpManualResponse(UUID.randomUUID(), "PLATFORM", null, "STUDENT", 1,
        "ACTIVE", "file.pdf", 1, 1, 1, null, UUID.randomUUID(), null, null, "PDF", null);
    JsonNode node = mapper.valueToTree(manual);
    assertEquals("PDF", node.get("source_format").asText());
    assertFalse(node.has("report"));
  }
  @Test
  void reportUsesSnakeCaseAndOmitsAbsentEntryFields() {
    HelpPublishReport report = new HelpPublishReport(1, 2, 3, 4,
        List.of(new HelpPublishReport.Entry("SKIPPED", "FEATURE_WITHOUT_BLOCKS", "1.1", null, "error", null)));
    JsonNode node = mapper.valueToTree(HelpPublishReportResponse.fromDomain(report));
    assertEquals(1, node.path("published_features").asInt());
    assertEquals(2, node.path("skipped_features").asInt());
    assertEquals(3, node.path("image_count").asInt());
    assertEquals(4, node.path("warning_count").asInt());
    assertEquals("1.1", node.path("entries").get(0).path("feature_number").asText());
    assertFalse(node.path("entries").get(0).has("feature_title"));
    assertFalse(node.path("entries").get(0).has("line"));
  }

}
