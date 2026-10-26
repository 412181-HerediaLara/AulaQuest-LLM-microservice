package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialConflictException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.CredentialInUseException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.ModelLimitException;
import ar.edu.utn.frc.tup.piv.llm.application.exception.SecretStoreUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CalibrationRunService;
import java.util.List;
import java.util.Map;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.GoldenSetSizeException;
import ar.edu.utn.frc.tup.piv.llm.application.service.CourseGoldenSetService.InvalidReferenceScoresException;
import ar.edu.utn.frc.tup.piv.llm.application.service.RubricDraftService.OptimisticLockException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.mock.web.MockHttpServletRequest;

class ApiExceptionHandlerCoverageTest {
  private static final String REQUEST_ID = "request-id-42";
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = requestWith(REQUEST_ID);

  @Test
  void aRepeatedNameOrUrlIsA409WithTheFieldToMark() {
    var problem = handler.credentialConflict(
        new CredentialConflictException(
            "baseUrl", "Ya hay un proveedor con esa URL."),
        request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("error", "credential_duplicated").containsEntry("field", "baseUrl");
  }

  @Test
  void aProviderInUseIsA409ListingWhoUsesIt() {
    var problem = handler.credentialInUse(
        new CredentialInUseException(
            "No se puede quitar mientras una función lo use.", List.of("TUTOR · principal · llama")),
        request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("error", "credential_in_use")
        .containsEntry("usages", List.of("TUTOR · principal · llama"));
  }

  @Test
  void aProviderWithThreeModelsIsA409() {
    var problem = handler.modelLimit(
        new ModelLimitException("Ya tiene 3 modelos."), request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("error", "model_limit");
  }

  @Test
  void aModelThatCannotBeRegisteredIsA400WithTheFieldToMark() {
    var problem = handler.modelNotRegistrable(
        new ar.edu.utn.frc.tup.piv.llm.application.exception.ModelNotRegistrableException(
            "El modelo x/y no está disponible en «OpenRouter»."),
        request);

    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getProperties()).containsEntry("error", "validation_error").containsEntry("field", "model_id");
    assertThat(problem.getDetail()).isEqualTo("El modelo x/y no está disponible en «OpenRouter».");
  }

  @Test
  void anUnreachableVaultIsA503WithoutInternalDetail() {
    var problem =
        handler.secretStoreUnavailable(
            new SecretStoreUnavailableException(
                new IllegalStateException("connection refused to tpi-vault:8200")),
            request);

    assertThat(problem.getStatus()).isEqualTo(503);
    assertThat(problem.getProperties()).containsEntry("error", "secret_store_unavailable");
    assertThat(problem.getDetail()).doesNotContain("tpi-vault").contains("No se guardó nada");
  }

  @Test
  void goldenSetSizeMapsToConflictCarryingTheRequestId() {
    var problem = handler.goldenSetSize(new GoldenSetSizeException("too many cases"), request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("request_id", REQUEST_ID);
  }

  @Test
  void incompleteGoldenSetMapsToBadRequest() {
    var problem =
        handler.incompleteGoldenSet(
            new CalibrationRunService
                .IncompleteGoldenSetException("incomplete"),
            request);
    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getProperties()).containsEntry("error", "validation_error");
    assertThat(problem.getProperties()).containsEntry("request_id", REQUEST_ID);
  }

  @Test
  void invalidReferenceScoresMapsToBadRequestWithOffendingField() {
    var problem =
        handler.invalidReferenceScores(new InvalidReferenceScoresException("AUTONOMY"), request);

    assertThat(problem.getStatus()).isEqualTo(400);
    assertThat(problem.getProperties()).containsEntry("error", "validation_error");
    assertThat(problem.getProperties()).containsEntry("field", "AUTONOMY");
    assertThat(problem.getProperties()).containsEntry("request_id", REQUEST_ID);
  }

  @Test
  void invalidReferenceScoresExtensionsUseExactlyTheSnakeCaseKeys() {
    var problem =
        handler.invalidReferenceScores(new InvalidReferenceScoresException("AUTONOMY"), request);

    assertThat(problem.getProperties())
        .containsEntry("error", "validation_error")
        .containsEntry("field", "AUTONOMY")
        .containsEntry("request_id", REQUEST_ID)
        .containsEntry("code", "LLM_GOLDEN_SET_REFERENCE_SCORES_INVALID")
        .containsEntry("params", Map.of("field", "AUTONOMY"))
        .containsEntry("errors", List.of())
        .containsKey("timestamp")
        .doesNotContainKey("requestId");
  }

  @Test
  void staleDraftMapsToConflict() {
    assertThat(handler.staleDraft(new OptimisticLockException("cambió"), request).getStatus())
        .isEqualTo(409);
  }

  @Test
  void integrityViolationAboutReferenceScoresGetsASpecialDetail() {
    var exception =
        exceptionWithCause("constraint golden_set_cases_reference_scores_check violated");

    var problem = handler.invalidData(exception, request);

    assertThat(problem.getStatus()).isEqualTo(422);
    assertThat(problem.getDetail()).contains("puntajes de referencia");
  }

  @Test
  void integrityViolationAboutDuplicateModelDeploymentGetsItsOwnDetail() {
    var exception =
        exceptionWithCause(
            "constraint model_deployments_adapter_id_model_id_model_version_key violated");

    var problem = handler.invalidData(exception, request);

    assertThat(problem.getStatus()).isEqualTo(422);
    assertThat(problem.getDetail()).contains("Ese modelo ya existe");
  }

  @Test
  void integrityViolationWithoutKnownConstraintFallsBackToGenericDetail() {
    var exception = exceptionWithCause("some other constraint");

    var problem = handler.invalidData(exception, request);

    assertThat(problem.getDetail()).contains("formato requerido");
  }

  private DataIntegrityViolationException exceptionWithCause(String message) {
    return new DataIntegrityViolationException(message, new RuntimeException(message));
  }

  private MockHttpServletRequest requestWith(String requestId) {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", requestId);
    return request;
  }
}
