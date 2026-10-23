package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.mock.web.MockHttpServletRequest;

class ProblemDetailsFactoryTest {

  @Test
  void decorateAddsCodeEmptyParamsErrorsAndUtcTimestamp() {
    ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, "detalle");

    ProblemDetail decorated =
        ProblemDetailsFactory.decorate(problem, LlmErrorCode.LLM_DRAFT_NOT_EDITABLE.code());

    assertThat(decorated.getProperties())
        .containsEntry("code", "LLM_DRAFT_NOT_EDITABLE")
        .containsEntry("params", Map.of())
        .containsEntry("errors", List.of());
    String timestamp = (String) decorated.getProperties().get("timestamp");
    assertThat(Instant.parse(timestamp).toString()).isEqualTo(timestamp);
    assertThat(timestamp).endsWith("Z");
  }

  @Test
  void decorateKeepsParamsAndErrors() {
    ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.UNPROCESSABLE_ENTITY);

    ProblemDetail decorated =
        ProblemDetailsFactory.decorate(
            problem,
            LlmErrorCode.VALIDATION_ERROR.code(),
            Map.of("min", 1, "max", 20),
            List.of(ProblemDetailsFactory.validationError("questionCount",
                LlmErrorCode.VALIDATION_OUT_OF_RANGE, Map.of("min", 1, "max", 20))));

    assertThat(decorated.getProperties())
        .containsEntry("params", Map.of("min", 1, "max", 20));
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> errors =
        (List<Map<String, Object>>) decorated.getProperties().get("errors");
    assertThat(errors).hasSize(1);
    assertThat(errors.get(0))
        .containsEntry("field", "questionCount")
        .containsEntry("code", "VALIDATION_OUT_OF_RANGE");
  }

  @Test
  void buildCopiesCorrelationHeadersFromTheRequest() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "req-9");
    request.addHeader("traceparent", "00-trace-span-01");

    ProblemDetail problem =
        ProblemDetailsFactory.build(
            HttpStatus.BAD_REQUEST, "detalle", LlmErrorCode.BAD_REQUEST.code(), request);

    assertThat(problem.getProperties())
        .containsEntry("request_id", "req-9")
        .containsEntry("traceparent", "00-trace-span-01");
  }

  @Test
  void buildFallsBackToTheRequestAttributeForTheRequestId() {
    MockHttpServletRequest request = new MockHttpServletRequest();
    request.setAttribute("X-Request-Id", "req-attr");

    ProblemDetail problem =
        ProblemDetailsFactory.build(
            HttpStatus.NOT_FOUND, "detalle", LlmErrorCode.NOT_FOUND.code(), request);

    assertThat(problem.getProperties()).containsEntry("request_id", "req-attr");
  }

  @Test
  void buildWithoutRequestStillHasTheCommonShape() {
    ProblemDetail problem =
        ProblemDetailsFactory.build(
            HttpStatus.SERVICE_UNAVAILABLE, null, LlmErrorCode.SERVICE_UNAVAILABLE.code(), null);
    ProblemDetailsFactory.decorate(problem, LlmErrorCode.SERVICE_UNAVAILABLE.code(),
        Map.of("dependency", "courses"));

    assertThat(problem.getStatus()).isEqualTo(503);
    assertThat(problem.getProperties())
        .containsEntry("code", "SERVICE_UNAVAILABLE")
        .containsEntry("params", Map.of("dependency", "courses"))
        .containsEntry("errors", List.of());
  }

  @Test
  void validationErrorWithoutParamsDefaultsToEmptyMap() {
    assertThat(ProblemDetailsFactory.validationError("email", LlmErrorCode.VALIDATION_REQUIRED))
        .containsEntry("field", "email")
        .containsEntry("code", "VALIDATION_REQUIRED")
        .containsEntry("params", Map.of());
  }
}
