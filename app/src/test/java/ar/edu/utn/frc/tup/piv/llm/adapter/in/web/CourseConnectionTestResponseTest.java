package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.ProviderCredentialAdminService;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import org.junit.jupiter.api.Test;

/** "Probar conexión" del curso y de "Mis keys" comparten esta respuesta: tiene que
 * llevar {@code recommended_for} igual que la del admin. */
class CourseConnectionTestResponseTest {
  @Test
  void courseAndMyKeysCarryTheRecommendedFunctions() throws Exception {
    var result = new ProviderCredentialAdminService.ConnectionResult(210, List.of(
        new ProviderCredentialAdminService.DiscoveredModel("qwen/qwen3.8-27b", "Qwen", "chat", List.of("evaluator")),
        new ProviderCredentialAdminService.DiscoveredModel("z-ai/glm-4.5", "GLM", "chat", List.of())));

    var response = CourseProviderCredentialController.response(result);
    var json = new ObjectMapper().writeValueAsString(response);

    assertThat(response.models()).extracting(ProviderCredentialAdminController.DiscoveredModel::recommendedFor)
        .containsExactly(List.of("evaluator"), List.of());
    assertThat(json).contains("\"recommended_for\":[\"evaluator\"]");
    assertThat(json).containsOnlyOnce("recommended_for");
  }
}
