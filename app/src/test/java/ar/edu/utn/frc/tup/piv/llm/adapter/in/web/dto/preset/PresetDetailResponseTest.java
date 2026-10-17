package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.dto.preset;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetDetail;
import ar.edu.utn.frc.tup.piv.llm.domain.evaluation.PresetVisibility;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class PresetDetailResponseTest {
  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void rubricSnapshotTravelsWithStructuralKeysInSnakeCase() {
    ObjectNode source = rubricSnapshot();
    PresetDetailResponse response = responseWith(source, null);

    JsonNode wire = response.rubricSnapshot();
    assertThat(keys(wire)).containsExactlyInAnyOrder("kind", "name", "user_prompt", "dimensions");
    assertThat(keys(wire)).doesNotContain("userPrompt");

    JsonNode dimension = wire.path("dimensions").get(0);
    assertThat(keys(dimension))
        .containsExactlyInAnyOrder("key", "label", "criterion", "anchors", "weight", "display_order");
    assertThat(keys(dimension)).doesNotContain("displayOrder");

    JsonNode anchor = dimension.path("anchors").path("low");
    assertThat(keys(anchor)).containsExactlyInAnyOrder("behavior", "reference_score", "example");
    assertThat(keys(anchor)).doesNotContain("referenceScore");

    // La conversión es de frontera: el JSONB interno no se muta.
    assertThat(keys(source)).contains("userPrompt");
  }

  @Test
  void goldenSetSnapshotRenamesStructureButKeepsDataSubtreesIntact() {
    ObjectNode source = goldenSetSnapshot();
    PresetDetailResponse response = responseWith(null, source);

    JsonNode caseNode = response.goldenSetSnapshot().path("cases").get(0);
    assertThat(keys(caseNode))
        .containsExactlyInAnyOrder("transcript", "challengeContext", "reference_scores", "review_state");
    assertThat(keys(caseNode)).doesNotContain("referenceScores", "reviewState");

    // Las claves del mapa de puntajes son nombres de dimensión: dato, no estructura.
    assertThat(caseNode.path("reference_scores").path("AUTONOMY").asInt()).isEqualTo(80);
    assertThat(caseNode.path("reference_scores").path("CLARITY").asInt()).isEqualTo(70);

    // transcript y challengeContext son opacos: sus claves internas quedan tal cual.
    assertThat(caseNode.path("transcript").get(0).path("occurredAt").asText()).isNotEmpty();
    assertThat(caseNode.path("transcript").get(0).path("role").asText()).isEqualTo("STUDENT");
    assertThat(caseNode.path("challengeContext").path("externalChallengeId").asText()).isEqualTo("abc");
    assertThat(caseNode.path("challengeContext").path("statement").asText()).isEqualTo("x");

    // La clave challengeContext sigue exenta y el original no se toca.
    assertThat(keys(caseNode)).contains("challengeContext");
    assertThat(keys(source.path("cases").get(0))).contains("referenceScores");
  }

  @Test
  void absentSnapshotsStayNull() {
    PresetDetailResponse response = responseWith(null, null);

    assertThat(response.rubricSnapshot()).isNull();
    assertThat(response.goldenSetSnapshot()).isNull();
  }

  private PresetDetailResponse responseWith(JsonNode rubric, JsonNode goldenSet) {
    return PresetDetailResponse.from(
        new PresetDetail(
            UUID.randomUUID(),
            "Titulo",
            "Descripcion",
            UUID.randomUUID(),
            "Ana",
            PresetVisibility.PUBLIC,
            null,
            rubric,
            "Guia",
            goldenSet,
            Instant.parse("2026-09-27T10:00:00Z")));
  }

  private ObjectNode rubricSnapshot() {
    ObjectNode anchors = mapper.createObjectNode();
    anchors.set("low", anchor("copia", 10));
    anchors.set("medium", anchor("adapta", 50));
    anchors.set("high", anchor("razona", 90));
    ObjectNode dimension = mapper.createObjectNode();
    dimension.put("key", "uso_ia");
    dimension.put("label", "Uso de IA");
    dimension.put("criterion", "Usa la IA para aprender");
    dimension.set("anchors", anchors);
    dimension.put("weight", 100);
    dimension.put("displayOrder", 0);
    ObjectNode rubric = mapper.createObjectNode();
    rubric.put("kind", "MODULAR_CUSTOM");
    rubric.put("name", "Rubrica");
    rubric.put("userPrompt", "Guia");
    rubric.set("dimensions", mapper.createArrayNode().add(dimension));
    return rubric;
  }

  private ObjectNode anchor(String behavior, int referenceScore) {
    ObjectNode anchor = mapper.createObjectNode();
    anchor.put("behavior", behavior);
    anchor.put("referenceScore", referenceScore);
    anchor.put("example", "ejemplo");
    return anchor;
  }

  private ObjectNode goldenSetSnapshot() {
    ObjectNode transcript = mapper.createObjectNode();
    transcript.put("role", "STUDENT");
    transcript.put("content", "hola");
    transcript.put("occurredAt", "2026-09-27T10:00:00Z");
    ObjectNode challengeContext = mapper.createObjectNode();
    challengeContext.put("externalChallengeId", "abc");
    challengeContext.put("statement", "x");
    ObjectNode referenceScores = mapper.createObjectNode();
    referenceScores.put("AUTONOMY", 80);
    referenceScores.put("CLARITY", 70);
    ObjectNode caseNode = mapper.createObjectNode();
    caseNode.set("transcript", mapper.createArrayNode().add(transcript));
    caseNode.set("challengeContext", challengeContext);
    caseNode.set("referenceScores", referenceScores);
    caseNode.put("reviewState", "REVIEWED");
    ObjectNode goldenSet = mapper.createObjectNode();
    goldenSet.set("cases", mapper.createArrayNode().add(caseNode));
    return goldenSet;
  }

  private static List<String> keys(JsonNode node) {
    List<String> keys = new ArrayList<>();
    node.fieldNames().forEachRemaining(keys::add);
    return keys;
  }
}
