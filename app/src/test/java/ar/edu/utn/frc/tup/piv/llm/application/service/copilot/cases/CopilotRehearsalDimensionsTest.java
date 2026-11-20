package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.authoring.RubricDimensionSpec;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Las dimensiones del borrador con sus anclas y la nota fija del código para el ensayo. */
class CopilotRehearsalDimensionsTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void cadaDimensionTrae25_60_90ComoReferenciaDeSusAnclas() {
    List<RubricDimensionSpec> specs = CopilotRehearsalDimensions.specsOf(bundle("conducta"));

    assertThat(specs).hasSize(1);
    assertThat(specs.get(0).key()).isEqualTo("claridad");
    assertThat(specs.get(0).anchors().low().referenceScore()).isEqualTo(25);
    assertThat(specs.get(0).anchors().medium().referenceScore()).isEqualTo(60);
    assertThat(specs.get(0).anchors().high().referenceScore()).isEqualTo(90);
    assertThat(specs.get(0).anchors().low().behavior()).isEqualTo("conducta");
  }

  @Test
  void unNivelConNotaDeReferenciaPropiaLaConservaYElQueNoLaTraeUsaLaFija() {
    ObjectNode bundle = bundle("conducta");
    ObjectNode levels = (ObjectNode) bundle.path("dimensions").get(0).path("levels");
    ((ObjectNode) levels.get("low")).put("reference_score", 20);
    ((ObjectNode) levels.get("high")).put("reference_score", 95);

    var anchors = CopilotRehearsalDimensions.specsOf(bundle).get(0).anchors();

    assertThat(anchors.scores()).containsExactly(20, 60, 95);
  }

  @Test
  void conTresNivelesConConductaYEjemploEstaCompleto() {
    assertThat(CopilotRehearsalDimensions.levelsComplete(bundle("conducta"))).isTrue();
  }

  @Test
  void unaConductaVaciaOUnNivelFaltanteLoDejanIncompleto() {
    assertThat(CopilotRehearsalDimensions.levelsComplete(bundle(" "))).isFalse();
    ObjectNode sinNivel = bundle("conducta");
    ((ObjectNode) sinNivel.path("dimensions").get(0).path("levels")).remove("high");
    assertThat(CopilotRehearsalDimensions.levelsComplete(sinNivel)).isFalse();
  }

  @Test
  void unBorradorSinDimensionesEstaCompletoYNoTieneEspecificaciones() {
    ObjectNode empty = mapper.createObjectNode();

    assertThat(CopilotRehearsalDimensions.levelsComplete(empty)).isTrue();
    assertThat(CopilotRehearsalDimensions.specsOf(empty)).isEmpty();
  }

  private ObjectNode bundle(String behavior) {
    ObjectNode bundle = mapper.createObjectNode();
    ObjectNode dimension = bundle.putArray("dimensions").addObject().put("key", "claridad").put("name", "Claridad")
        .put("weight", 100).put("description", "Explica.");
    ObjectNode levels = dimension.putObject("levels");
    for (String level : List.of("low", "medium", "high")) {
      levels.putObject(level).put("behavior", behavior).put("example", "Ejemplo " + level);
    }
    return bundle;
  }
}
