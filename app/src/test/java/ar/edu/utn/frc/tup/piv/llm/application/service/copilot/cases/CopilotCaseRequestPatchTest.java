package ar.edu.utn.frc.tup.piv.llm.application.service.copilot.cases;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** El pedido de casos como parche: se arma con objetivos en orden de clave y se lee igual. */
class CopilotCaseRequestPatchTest {

  private final ObjectMapper mapper = new ObjectMapper();

  @Test
  void armaUnaOperacionRequestCasesConLosObjetivosEnOrdenDeClave() {
    JsonNode patch = CopilotCaseRequestPatch.build(mapper, List.of(Map.of("b", 20, "a", 10)));

    assertThat(patch).hasSize(1);
    assertThat(patch.get(0).path("op").asText()).isEqualTo("request_cases");
    assertThat(patch.get(0).path("cases").get(0).path("targets").fieldNames()).toIterable().containsExactly("a", "b");
  }

  @Test
  void leeLosObjetivosQueArmo() {
    List<Map<String, Integer>> targets = List.of(Map.of("a", 10, "b", 20), Map.of("a", 90, "b", 5));

    assertThat(CopilotCaseRequestPatch.targetsOf(CopilotCaseRequestPatch.build(mapper, targets)))
        .isEqualTo(targets);
  }

  @Test
  void sinPedidosArmaUnaListaVaciaDeCasos() {
    JsonNode patch = CopilotCaseRequestPatch.build(mapper, null);

    assertThat(patch.get(0).path("cases")).isEmpty();
    assertThat(CopilotCaseRequestPatch.targetsOf(patch)).isEmpty();
  }

  @Test
  void ignoraLoQueNoEsUnArregloNiOtraOperacion() {
    assertThat(CopilotCaseRequestPatch.targetsOf(null)).isEmpty();
    assertThat(CopilotCaseRequestPatch.targetsOf(mapper.createObjectNode())).isEmpty();
    assertThat(CopilotCaseRequestPatch.targetsOf(mapper.createArrayNode().add(mapper.createObjectNode()
        .put("op", "set_field")))).isEmpty();
  }
}
