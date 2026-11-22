package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.ProposedGoldenCase;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Lo que sale del borrador hacia el generador y el caso que vuelve al bundle. */
class CopilotCaseDraftBuilderTest {

  private final ObjectMapper mapper = new ObjectMapper();
  private final CopilotCaseDraftBuilder builder = new CopilotCaseDraftBuilder(mapper);

  @Test
  void laRubricaDelGeneradorLlevaLosNivelesSinNota() throws Exception {
    ObjectNode bundle = mapper.createObjectNode();
    ObjectNode dimension = bundle.putArray("dimensions").addObject().put("key", "claridad").put("name", "Claridad")
        .put("weight", 60).put("description", "Explica");
    dimension.putObject("levels").putObject("low").put("behavior", "poca").put("example", "ej")
        .put("reference_score", 25);

    JsonNode rubric = mapper.readTree(builder.rubricJson(bundle));

    assertThat(rubric.get(0).path("key").asText()).isEqualTo("claridad");
    assertThat(rubric.get(0).path("levels").path("low").path("behavior").asText()).isEqualTo("poca");
    assertThat(rubric.get(0).path("levels").path("low").has("reference_score")).isFalse();
    assertThat(rubric.get(0).path("levels").has("high")).isTrue();
  }

  @Test
  void elCasoDelBundleLlevaLaReferenciaConProcedenciaTarget() {
    ProposedGoldenCase golden = new ProposedGoldenCase("HIGH",
        List.of(new ProposedGoldenCase.Turn("STUDENT", "Hola"), new ProposedGoldenCase.Turn("TUTOR", "Chau")),
        Map.of("b", 20, "a", 80), Map.of("a", "porque sí", "b", "porque no"));

    JsonNode json = builder.goldenJson(golden, "El enunciado");

    assertThat(json.path("level_hint").asText()).isEqualTo("HIGH");
    assertThat(json.path("transcript")).hasSize(2);
    assertThat(json.path("reference_scores").path("a").asInt()).isEqualTo(80);
    assertThat(json.path("score_justifications").path("b").asText()).isEqualTo("porque no");
    assertThat(json.path("score_source").path("a").asText()).isEqualTo(ProposedGoldenCase.TARGET_SOURCE);
    assertThat(json.path("challenge_context").asText()).isEqualTo("El enunciado");
  }

  @Test
  void sinEnunciadoElCasoNoLlevaContextoDelDesafio() {
    ProposedGoldenCase golden = new ProposedGoldenCase("LOW",
        List.of(new ProposedGoldenCase.Turn("STUDENT", "Hola"), new ProposedGoldenCase.Turn("TUTOR", "Chau")),
        Map.of("a", 10), Map.of("a", "poca"));

    assertThat(builder.goldenJson(golden, null).has("challenge_context")).isFalse();
  }
}
