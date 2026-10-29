package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.application.service.agent.QuotaExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.IngestionQualityBelowThresholdException;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.QualityReport;
import ar.edu.utn.frc.tup.piv.llm.domain.rag.RagDocumentNotFoundException;
import ar.edu.utn.frc.tup.piv.llm.domain.tutor.ConversationOwnershipException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.server.ResponseStatusException;

class ApiExceptionHandlerTest {
  private final ApiExceptionHandler handler = new ApiExceptionHandler();
  private final MockHttpServletRequest request = new MockHttpServletRequest();

  private static List<Class<?>> handledTypes() {
    return Arrays.stream(ApiExceptionHandler.class.getDeclaredMethods())
        .map(method -> method.getAnnotation(ExceptionHandler.class))
        .filter(Objects::nonNull)
        .flatMap(annotation -> Arrays.stream(annotation.value()))
        .<Class<?>>map(type -> type)
        .toList();
  }

  @Test
  void illegalArgumentAndStateHaveNoDedicatedHandlerAndKeepTheSkillKeyProblem() {
    assertThat(handledTypes())
        .doesNotContain(IllegalArgumentException.class, IllegalStateException.class);
    var skillProblem =
        handler.unknownSkillKey(
            new EvaluatorSkillsController.UnknownSkillKeyException("unknown"), request);
    assertThat(skillProblem.getStatus()).isEqualTo(422);
    assertThat(skillProblem.getProperties()).containsEntry("code", "UNKNOWN_SKILL_KEY");
  }

  @Test
  void codedCalibrationErrorsKeepTheirSpanishDetailAndAddTheCode() {
    ProblemDetail conflict = handler.calibrationConflict(
        new ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationConflictException(
            "CALIBRATION_REBASE_REQUIRED", "Actualizá el borrador antes de correrlo"),
        request);
    ProblemDetail rejected = handler.calibrationRejected(
        new ar.edu.utn.frc.tup.piv.llm.application.exception.CalibrationRejectedException(
            "CALIBRATION_OVERLAY_CHANGE_UNSUPPORTED", "Solo se reemplaza el Golden Set"),
        request);

    assertThat(conflict.getStatus()).isEqualTo(409);
    assertThat(conflict.getDetail()).isEqualTo("Actualizá el borrador antes de correrlo");
    assertThat(conflict.getProperties()).containsEntry("code", "CALIBRATION_REBASE_REQUIRED");
    assertThat(conflict.getType().toString())
        .isEqualTo("urn:tpi:llm:problem:calibration-rebase-required");
    assertThat(rejected.getStatus()).isEqualTo(422);
    assertThat(rejected.getDetail()).isEqualTo("Solo se reemplaza el Golden Set");
    assertThat(rejected.getProperties())
        .containsEntry("code", "CALIBRATION_OVERLAY_CHANGE_UNSUPPORTED");
  }

  @Test
  void mapsMissingCalibrationPolicyToExplicit409() {
    ProblemDetail problem = handler.calibrationPolicyNotConfigured(request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getDetail()).isEqualTo("Política de calibración no configurada");
    assertThat(problem.getProperties()).containsEntry("code", "CALIBRATION_POLICY_NOT_CONFIGURED");
  }

  @Test
  void mapsResourceNotFoundTo404AndKeepsConflictFor409() {
    request.addHeader("X-Request-Id", "req-test-404");
    ProblemDetail problem =
        handler.notFound(
            new ResourceNotFoundException(
                "El Golden Set no existe"),
            request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getDetail()).isEqualTo("El Golden Set no existe");
    assertThat(problem.getProperties())
        .containsEntry("error", "not_found")
        .containsEntry("request_id", "req-test-404");
    assertThat(handledTypes()).doesNotContain(IllegalStateException.class);
  }

  @Test
  void mapsARetiredOrForeignRagDocumentToNotFound() {
    UUID id = UUID.randomUUID();
    ProblemDetail problem =
        handler.ragDocumentNotFound(
            new RagDocumentNotFoundException(id), request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getDetail()).isEqualTo("Fuente no encontrada: " + id);
  }

  @Test
  void mapsResponseStatusExceptionToProblemDetailWithStatusDetailAndRequestId() {
    request.addHeader("X-Request-Id", "req-test-401");
    ResponseStatusException unauthorized =
        new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Falta el permiso requerido");
    ProblemDetail problem401 = handler.statusException(unauthorized, request);

    assertThat(problem401.getStatus()).isEqualTo(401);
    assertThat(problem401.getDetail()).isEqualTo("Falta el permiso requerido");
    assertThat(problem401.getProperties()).containsEntry("request_id", "req-test-401");

    MockHttpServletRequest requestWithoutHeader = new MockHttpServletRequest();
    requestWithoutHeader.setAttribute("X-Request-Id", "req-attr-403");
    ResponseStatusException forbidden =
        new ResponseStatusException(HttpStatus.FORBIDDEN, "Identidad delegada ausente");
    ProblemDetail problem403 = handler.statusException(forbidden, requestWithoutHeader);

    assertThat(problem403.getStatus()).isEqualTo(403);
    assertThat(problem403.getDetail()).isEqualTo("Identidad delegada ausente");
    assertThat(problem403.getProperties()).containsEntry("request_id", "req-attr-403");
  }

  @Test
  void mapsConversationOwnershipExceptionToProblemDetail404NotFound() {
    request.addHeader("X-Request-Id", "req-test-ownership");
    UUID conversationId = UUID.randomUUID();
    var exception =
        new ConversationOwnershipException(conversationId);

    ProblemDetail problem = handler.conversationOwnership(exception, request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getDetail()).isEqualTo("Conversación no encontrada: " + conversationId);
    assertThat(problem.getProperties()).containsEntry("error", "not_found");
    assertThat(problem.getProperties()).containsEntry("request_id", "req-test-ownership");
  }

  @Test
  void missingAndForeignConversationsProduceTheSameNotFoundBody() throws Exception {
    request.addHeader("X-Request-Id", "req-conversation-404");
    java.util.UUID conversationId = java.util.UUID.randomUUID();
    String detail = "Conversación no encontrada: " + conversationId;
    var missing =
        handler.notFound(
            new ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException(detail),
            request);
    var foreign =
        handler.notFound(
            new ar.edu.utn.frc.tup.piv.llm.application.exception.ResourceNotFoundException(detail),
            request);

    ObjectMapper mapper = new ObjectMapper();
    assertThat(mapper.writeValueAsString(foreign)).isEqualTo(mapper.writeValueAsString(missing));
  }

  @Test
  void unresolvedOrganizationContextIsHiddenAsGenericNotFound() {
    request.addHeader("X-Request-Id", "req-no-organization");

    ProblemDetail problem =
        handler.organizationScopeUnavailable(
            new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext
                    .OrganizationScopeUnavailableException(),
            request);

    assertThat(problem.getStatus()).isEqualTo(404);
    assertThat(problem.getDetail()).isEqualTo("El recurso solicitado no está disponible");
    assertThat(problem.getProperties())
        .containsEntry("error", "not_found")
        .containsEntry("request_id", "req-no-organization");
  }

  @Test
  void problemExtensionsUseExactlyTheSnakeCaseKeys() {
    request.addHeader("X-Request-Id", "req-exact-keys");
    ProblemDetail problem =
        handler.notFound(
            new ResourceNotFoundException("x"),
            request);

    assertThat(problem.getProperties())
        .containsEntry("error", "not_found")
        .containsEntry("request_id", "req-exact-keys")
        .containsEntry("code", "NOT_FOUND")
        .containsEntry("params", Map.of())
        .containsEntry("errors", List.of())
        .containsKey("timestamp")
        .doesNotContainKey("requestId");
  }

  @Test
  void aQuotaExceededProblemCarriesRetryAfterHeaderAndSnakeCaseExtensions() {
    request.addHeader("X-Request-Id", "req-quota");
    var exception =
        new QuotaExceededException(
            "agent", 3600L, "Cuota diaria agotada");

    var response = handler.quotaExceeded(exception, request);

    assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("3600");
    assertThat(response.getBody()).isNotNull();
    assertThat(response.getBody().getProperties())
        .containsEntry("error", "quota_exceeded")
        .containsEntry("function", "agent")
        .containsEntry("retry_after", 3600L)
        .containsEntry("request_id", "req-quota")
        .containsEntry("code", "LLM_QUOTA_EXCEEDED")
        .containsEntry(
            "params",
            Map.of("function", "agent", "retryAfterSeconds", 3600L))
        .containsEntry("errors", List.of())
        .containsKey("timestamp")
        .doesNotContainKey("retryAfter");
  }

  @Test
  void mapsAnIngestionQualityFailureTo409WithItsReport() {
    var report =
        new QualityReport(
            UUID.randomUUID(), UUID.randomUUID(), "c", 1, 1, 10.0, 0.0, 0, 100,
            false, null);
    ProblemDetail problem =
        handler.qualityBelowThreshold(
            new IngestionQualityBelowThresholdException(
                report, List.of("MIN_CHARS_PER_PAGE")),
            request);

    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getProperties()).containsEntry("error", "quality_below_threshold");
    assertThat(problem.getProperties()).containsKey("quality_report");
  }
}
