package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.exception.CodedException;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

@ExtendWith(OutputCaptureExtension.class)
class ApiExceptionHandlerCodedExceptionTest {
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  @Test
  void usesTheCatalogStatusAndExposesCodeParamsAndErrors() {
    request.addHeader("X-Request-Id", "req-coded-1");
    var error = ProblemDetailsFactory.validationError("actor", LlmErrorCode.VALIDATION_REQUIRED);

    ProblemDetail problem = handler.codedException(
        new CodedException(
            "LLM_RAG_DOCUMENT_NOT_FOUND", "Fuente inexistente",
            Map.of("documentId", "d-1"), List.of(error)),
        request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getDetail()).isEqualTo("Fuente inexistente");
    assertThat(problem.getProperties())
        .containsEntry("code", "LLM_RAG_DOCUMENT_NOT_FOUND")
        .containsEntry("params", Map.of("documentId", "d-1"))
        .containsEntry("errors", List.of(error))
        .containsEntry("request_id", "req-coded-1")
        .containsKey("timestamp");
  }

  @Test
  void explicitStatusOverridesTheCatalogStatus() {
    ProblemDetail problem = handler.codedException(
        CodedException.withStatus(
            401, "LLM_DELEGATED_IDENTITY_INVALID", "Falta el permiso requerido"),
        request);

    assertThat(problem.getStatus()).isEqualTo(401);
    assertThat(problem.getProperties()).containsEntry("code", "LLM_DELEGATED_IDENTITY_INVALID");
    assertThat(problem.getProperties()).doesNotContainKey("error");
  }

  @Test
  void keepsTheLegacyErrorPropertyForForbiddenAndBadRequest() {
    ProblemDetail forbidden =
        handler.codedException(new CodedException("FORBIDDEN", "Requiere rol ADMIN"), request);
    ProblemDetail invalid =
        handler.codedException(new CodedException("VALIDATION_ERROR", "Dato inválido"), request);

    assertThat(forbidden.getStatus()).isEqualTo(403);
    assertThat(forbidden.getProperties()).containsEntry("error", "forbidden");
    assertThat(invalid.getStatus()).isEqualTo(400);
    assertThat(invalid.getProperties()).containsEntry("error", "validation_error");
  }

  @Test
  void unknownCodeNeverLeaksItsMessage() {
    ProblemDetail problem =
        handler.codedException(new CodedException("NOT_IN_CATALOG", "secreto interno"), request);

    assertThat(problem.getStatus()).isEqualTo(500);
    assertThat(problem.getDetail()).isNull();
    assertThat(problem.getProperties()).containsEntry("code", "INTERNAL_ERROR");
  }

  @Test
  void logsOneInfoLineWithoutTheDetail(CapturedOutput output) {
    request.setMethod("PUT");
    request.setRequestURI("/api/llm/v1/admin/byok-models");

    handler.codedException(CodedException.withStatus(422, "VALIDATION_INVALID_VALUE", "detalle-privado"), request);

    assertThat(output.getAll().lines().filter(line -> line.contains("event=problem_response")))
        .singleElement().satisfies(line -> assertThat(line)
            .contains("code=VALIDATION_INVALID_VALUE", "status=422", "method=PUT",
                "path=/api/llm/v1/admin/byok-models")
            .doesNotContain("detalle-privado"));
  }
}
