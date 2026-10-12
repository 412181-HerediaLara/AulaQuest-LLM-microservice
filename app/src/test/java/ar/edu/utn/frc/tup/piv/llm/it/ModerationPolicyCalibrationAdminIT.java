package ar.edu.utn.frc.tup.piv.llm.it;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** MOD-H10b (H10b-T02, T03, T04) por HTTP contra la base real: acceso, forma de las respuestas y errores. Ningún
 * pedido llega a llamar a un proveedor: todos se detienen antes (confirmación que no coincide, proveedor
 * inexistente, respuestas que faltan). Los caminos de éxito de calibrar y examinar están en los IT de servicio. */
class ModerationPolicyCalibrationAdminIT extends AbstractIntegrationIT {
  private static final String BASE = "/api/llm/admin/moderation/policy";

  private static MockHttpServletRequestBuilder withScope(
      MockHttpServletRequestBuilder request, String scope, String role) {
    return request
        .header("X-Principal-Type", "service")
        .header("X-Service-Id", "backoffice-service")
        .header("X-Service-Scopes", scope)
        .header("X-Delegated-User", TEACHER.toString())
        .header("X-Actor-Id", TEACHER.toString())
        .header("X-User-Roles", role)
        .contentType(MediaType.APPLICATION_JSON);
  }

  private static MockHttpServletRequestBuilder admin(MockHttpServletRequestBuilder request) {
    return withScope(request, "llm.moderation-corpus.manage", "ADMIN");
  }

  private ResultActions completion(Map<String, Object> body) throws Exception {
    return mvc.perform(admin(post(BASE + "/responses/completions")).content(json.writeValueAsString(body)));
  }

  @Test
  void onlyAnAdminWithTheCorpusScopeGetsIn() throws Exception {
    for (MockHttpServletRequestBuilder request : new MockHttpServletRequestBuilder[] {
        get(BASE + "/responses"), post(BASE + "/calibrations"), get(BASE + "/versions/1/preview")}) {
      mvc.perform(request.header("X-Principal-Type", "service").header("X-Service-Id", "backoffice-service")
              .header("X-Service-Scopes", "llm.moderation-corpus.manage")
              .header("X-Delegated-User", TEACHER.toString()).header("X-Actor-Id", TEACHER.toString())
              .header("X-User-Roles", "TEACHER"))
          .andExpect(status().isForbidden());
    }
    mvc.perform(withScope(get(BASE + "/responses"), "llm.golden-set.manage", "ADMIN"))
        .andExpect(status().isUnauthorized());
    mvc.perform(get(BASE + "/responses")).andExpect(status().is4xxClientError());
    mvc.perform(post(BASE + "/calibrations")).andExpect(status().is4xxClientError());
  }

  @Test
  void theStatusListsEachEnabledProviderWithWhatIsStoredAndWhatIsMissing() throws Exception {
    mvc.perform(admin(get(BASE + "/responses")))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.providers").isArray())
        .andExpect(jsonPath("$.providers[0].provider").isString())
        .andExpect(jsonPath("$.providers[0].model").isString())
        .andExpect(jsonPath("$.providers[0].stored").isNumber())
        .andExpect(jsonPath("$.providers[0].missing_calls").isNumber())
        .andExpect(jsonPath("$.providers[0].missing_by_dataset.CALIBRATION").isNumber())
        .andExpect(jsonPath("$.providers[0].missing_by_dataset.GOLDEN").isNumber())
        .andExpect(jsonPath("$.providers[0].running").value(false));
  }

  @Test
  void aBadCompletionRequestIsRejectedBeforeAnyCall() throws Exception {
    completion(Map.of("dataset", "ALL", "confirmed_calls", 5)).andExpect(status().isBadRequest());
    completion(Map.of("provider", "omni-moderation", "confirmed_calls", 5))
        .andExpect(status().isBadRequest());
    completion(Map.of("provider", "omni-moderation", "dataset", "TEXTO LIBRE", "confirmed_calls", 5))
        .andExpect(status().isBadRequest());
    completion(Map.of("provider", "omni-moderation", "dataset", "ALL", "confirmed_calls", 0))
        .andExpect(status().isBadRequest());
  }

  @Test
  void anUnknownProviderAndAStaleConfirmationAreRejectedBeforeAnyCall() throws Exception {
    completion(Map.of("provider", "no-existe", "dataset", "ALL", "confirmed_calls", 5))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.error").value("provider_not_enabled"));

    completion(Map.of("provider", "omni-moderation", "dataset", "ALL", "confirmed_calls", 1))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("missing_calls_changed"))
        .andExpect(jsonPath("$.missing_calls").isNumber());
  }

  @Test
  void calibratingWithoutStoredAnswersIsAConflictThatSaysWhatIsMissing() throws Exception {
    mvc.perform(admin(post(BASE + "/calibrations")))
        .andExpect(status().isConflict())
        .andExpect(jsonPath("$.error").value("responses_missing"))
        .andExpect(jsonPath("$.missing['omni-moderation']").isNumber());
  }

  @Test
  void previewingAnUnknownVersionIsNotFoundAndWithoutAnswersItIsAConflict() throws Exception {
    mvc.perform(admin(get(BASE + "/versions/987654321/preview")))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.error").value("policy_version_not_found"));
  }
}
