package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.security.GoldenSetAuthorization;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.RagSupportSettingsPort.RagSupportSettings;
import ar.edu.utn.frc.tup.piv.llm.application.service.RagSupportPolicyService;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.SupportPolicy;
import java.time.OffsetDateTime;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.server.ResponseStatusException;

/** Borde HTTP de la política de respaldo RAG: caso exitoso, validación 400 y
 * fallo controlado del servicio, con los nombres de cable en snake_case. */
class RagSupportPolicyControllerTest {
  private static final String URL = "/api/llm/admin/rag/support-policy";

  private RagSupportPolicyService policies;
  private GoldenSetAuthorization authorization;
  private MockMvc mvc;

  @BeforeEach
  void setUp() {
    policies = mock(RagSupportPolicyService.class);
    authorization = mock(GoldenSetAuthorization.class);
    when(authorization.requirePermittedAdminOrService())
        .thenReturn(new CallerIdentity("admin-service", UUID.randomUUID(), "req-1", null));
    mvc =
        MockMvcBuilders.standaloneSetup(new RagSupportPolicyController(policies, authorization))
            .setControllerAdvice(new ApiExceptionHandler())
            .addPlaceholderValue("app.api.private-path", "/api/llm")
            .build();
  }

  private static RagSupportSettings settings(
      double minScore, int topK, int minChunks, boolean excludeSuspectChunks, UUID updatedBy) {
    return new RagSupportSettings(
        new SupportPolicy(minScore, topK, minChunks),
        excludeSuspectChunks,
        OffsetDateTime.parse("2026-10-04T12:00:00Z"),
        updatedBy);
  }

  @Test
  void getReturnsThePolicyWithExactlyTheSnakeCaseWireNames() throws Exception {
    UUID updatedBy = UUID.randomUUID();
    when(policies.current()).thenReturn(settings(-0.5, 8, 2, true, updatedBy));

    mvc.perform(get(URL))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.min_score").value(-0.5))
        .andExpect(jsonPath("$.top_k").value(8))
        .andExpect(jsonPath("$.min_chunks").value(2))
        .andExpect(jsonPath("$.exclude_suspect_chunks").value(true))
        .andExpect(jsonPath("$.updated_at").exists())
        .andExpect(jsonPath("$.updated_by").value(updatedBy.toString()))
        .andExpect(jsonPath("$.minScore").doesNotExist())
        .andExpect(jsonPath("$.topK").doesNotExist())
        .andExpect(jsonPath("$.minChunks").doesNotExist())
        .andExpect(jsonPath("$.excludeSuspectChunks").doesNotExist())
        .andExpect(jsonPath("$.updatedAt").doesNotExist())
        .andExpect(jsonPath("$.updatedBy").doesNotExist());
  }

  @Test
  void putReplacesThePolicyFromASnakeCaseBody() throws Exception {
    when(policies.replace(any(), any(), any())).thenReturn(settings(0.8, 5, 2, false, null));

    mvc.perform(
            put(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"min_score\":0.8,\"top_k\":5,\"min_chunks\":2}"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.min_score").value(0.8))
        .andExpect(jsonPath("$.top_k").value(5))
        .andExpect(jsonPath("$.min_chunks").value(2));
  }

  @Test
  void putWithAMissingRequiredFieldIsAValidationError() throws Exception {
    mvc.perform(
            put(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"min_score\":0.5,\"top_k\":2}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.error").value("validation_error"));
  }

  @Test
  void putWithAnOutOfRangePolicyIsUnprocessableWithTheOffendingFields() throws Exception {
    mvc.perform(
            put(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"min_score\":1.5,\"top_k\":0,\"min_chunks\":3}"))
        .andExpect(status().isUnprocessableEntity())
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[?(@.field=='min_score')].code").value("VALIDATION_OUT_OF_RANGE"))
        .andExpect(jsonPath("$.errors[?(@.field=='top_k')].code").value("VALIDATION_OUT_OF_RANGE"))
        .andExpect(jsonPath("$.errors[?(@.field=='min_chunks')].code").value("VALIDATION_OUT_OF_RANGE"));
  }

  @Test
  void aServiceFailureIsAnsweredAsAControlledProblem() throws Exception {
    when(policies.replace(any(), any(), any()))
        .thenThrow(
            new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, "persistencia no disponible"));

    mvc.perform(
            put(URL)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"min_score\":0.5,\"top_k\":4,\"min_chunks\":1}"))
        .andExpect(status().isServiceUnavailable())
        .andExpect(jsonPath("$.detail").value("persistencia no disponible"));
  }
}
