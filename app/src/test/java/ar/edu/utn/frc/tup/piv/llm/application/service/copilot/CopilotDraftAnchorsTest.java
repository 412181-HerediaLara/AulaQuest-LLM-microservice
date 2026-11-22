package ar.edu.utn.frc.tup.piv.llm.application.service.copilot;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.domain.copilot.patch.CopilotLevel;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Las notas de las anclas del borrador: las del docente y, si faltan, las fijas del código. */
class CopilotDraftAnchorsTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void unBorradorVacioONuloNoTieneAnclas() {
    assertThat(CopilotDraftAnchors.of(null)).isEmpty();
    assertThat(CopilotDraftAnchors.of(mapper.createObjectNode())).isEmpty();
  }

  @Test
  void cadaDimensionDevuelveLasNotasDeSusTresNiveles() {
    ObjectNode bundle = mapper.createObjectNode();
    var dimensions = bundle.putArray("dimensions");
    ObjectNode own = dimensions.addObject().put("key", "claridad");
    own.putObject("levels").putObject("low").put("reference_score", 20);
    ((ObjectNode) own.get("levels")).putObject("medium").put("reference_score", 55);
    ((ObjectNode) own.get("levels")).putObject("high").put("reference_score", 95);
    dimensions.addObject().put("key", "autonomia");
    dimensions.addObject().put("key", " ");

    var anchors = CopilotDraftAnchors.of(bundle);

    assertThat(anchors).containsOnlyKeys("claridad", "autonomia");
    assertThat(anchors.get("claridad")).isEqualTo(List.of(20, 55, 95));
    assertThat(anchors.get("autonomia")).isEqualTo(List.of(25, 60, 90));
  }

  @Test
  void unaNotaInvalidaOFueraDeRangoCaeEnLaFijaDelNivel() {
    ObjectNode level = mapper.createObjectNode();

    assertThat(CopilotDraftAnchors.scoreOf(null, CopilotLevel.HIGH)).isEqualTo(90);
    assertThat(CopilotDraftAnchors.scoreOf(level.put("reference_score", 101), CopilotLevel.LOW)).isEqualTo(25);
    assertThat(CopilotDraftAnchors.scoreOf(level.put("reference_score", "20"), CopilotLevel.LOW)).isEqualTo(25);
    assertThat(CopilotDraftAnchors.scoreOf(level.put("reference_score", 0), CopilotLevel.LOW)).isZero();
  }
}
