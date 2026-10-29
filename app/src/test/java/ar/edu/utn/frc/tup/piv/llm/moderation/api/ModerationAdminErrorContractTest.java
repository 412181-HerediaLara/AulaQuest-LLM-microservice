package ar.edu.utn.frc.tup.piv.llm.moderation.api;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import ar.edu.utn.frc.tup.piv.llm.adapter.in.web.ApiExceptionHandler;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.dto.ModerationPolicyVersionRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.api.mapper.ModerationPolicyApiMapper;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ActivePolicyReloader;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationCorpusService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationPolicyService;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import java.util.Map;
import java.util.UUID;
import org.assertj.core.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/** Fija el status, el detail y la forma común de los errores de entrada de la API admin. */
class ModerationAdminErrorContractTest {

  private static final String CORPUS = "/api/llm/admin/moderation/corpus";
  private static final String POLICY = "/api/llm/admin/moderation/policy";

  private final ModerationCorpusAuthorization authorization = mock(ModerationCorpusAuthorization.class);
  private final ModerationCorpusService corpus = mock(ModerationCorpusService.class);
  private final MockMvc mvc =
      MockMvcBuilders.standaloneSetup(
              new ModerationCorpusAdminController(authorization, corpus),
              new ModerationPolicyAdminController(
                  authorization, mock(ModerationPolicyService.class), mock(ActivePolicyReloader.class)))
          .setControllerAdvice(new ApiExceptionHandler())
          .build();

  @Test
  void invalidPagingIs400WithAnErrorPerOutOfRangeParameter() throws Exception {
    mvc.perform(get(CORPUS + "/cases").param("page", "-1").param("size", "0"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("page must be >= 0 and size between 1 and 100"))
        .andExpect(jsonPath("$.error").value("validation_error"))
        .andExpect(jsonPath("$.code").value("VALIDATION_ERROR"))
        .andExpect(jsonPath("$.errors[0].field").value("page"))
        .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_OUT_OF_RANGE"))
        .andExpect(jsonPath("$.errors[1].field").value("size"));
  }

  @Test
  void anUnknownSeverityIs400OnTheSeverityField() throws Exception {
    mvc.perform(get(CORPUS + "/cases").param("severity", "BAJA"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("severity must be LOW, MEDIUM or HIGH"))
        .andExpect(jsonPath("$.errors[0].field").value("severity"))
        .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_INVALID_VALUE"));
  }

  @Test
  void anUnknownDatasetIs400OnTheDatasetField() throws Exception {
    mvc.perform(get(CORPUS + "/cases").param("dataset", "calibration"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("dataset must be CALIBRATION or GOLDEN"))
        .andExpect(jsonPath("$.errors[0].field").value("dataset"));
  }

  @Test
  void exportWithoutDatasetIs400() throws Exception {
    mvc.perform(get(CORPUS + "/export"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("dataset is required: CALIBRATION or GOLDEN"))
        .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_REQUIRED"));
  }

  @Test
  void aTooShortSuggestionQueryKeepsTheServiceMessage() throws Exception {
    when(corpus.suggest("a"))
        .thenThrow(new IllegalArgumentException("q must have at least 2 letters or digits"));

    mvc.perform(get(CORPUS + "/suggestions").param("q", "a"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("q must have at least 2 letters or digits"))
        .andExpect(jsonPath("$.errors[0].field").value("q"))
        .andExpect(jsonPath("$.errors[0].code").value("VALIDATION_TOO_SHORT"));
  }

  @Test
  void anActivationWithoutAUuidKeyIs400() throws Exception {
    when(authorization.requirePermittedUserOrManager()).thenReturn(new CallerIdentity("svc", UUID.randomUUID(), null, null));

    mvc.perform(
            post(POLICY + "/activations")
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":1,\"reason\":\"motivo\"}"))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.detail").value("Idempotency-Key es obligatoria y debe ser un UUID"))
        .andExpect(jsonPath("$.errors[0].field").value("Idempotency-Key"));
  }

  @Test
  void aMediaThresholdAboveAltaIsRejected() {
    var request =
        new ModerationPolicyVersionRequest(
            Map.of("openai", new ModerationPolicyVersionRequest.Threshold(0.9, 0.5)),
            Map.of(),
            Map.of(),
            "motivo");

    Assertions.assertThatThrownBy(() -> ModerationPolicyApiMapper.toCommand(request, null))
        .isInstanceOfSatisfying(
            CodedException.class,
            e -> {
              Assertions.assertThat(e.getMessage()).isEqualTo("media must not exceed alta");
              Assertions.assertThat(e.code()).isEqualTo("VALIDATION_ERROR");
              Assertions.assertThat(e.errors().get(0))
                  .containsEntry("field", "media")
                  .containsEntry("code", "VALIDATION_OUT_OF_RANGE");
            });
  }
}
