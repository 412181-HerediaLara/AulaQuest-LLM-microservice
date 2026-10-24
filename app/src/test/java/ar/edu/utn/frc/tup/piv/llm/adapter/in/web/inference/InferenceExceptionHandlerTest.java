package ar.edu.utn.frc.tup.piv.llm.adapter.in.web.inference;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceRejectedException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.server.ResponseStatusException;

class InferenceExceptionHandlerTest {
  private final InferenceExceptionHandler handler = new InferenceExceptionHandler();

  @ParameterizedTest
  @EnumSource(InferenceRejectedException.Reason.class)
  void temporaryRejectionPreservesLegacyReasonAndAddsCommonContract(InferenceRejectedException.Reason reason) {
    var response = handler.rejected(new InferenceRejectedException(reason), request());
    boolean disabled = reason == InferenceRejectedException.Reason.EVALUATOR_DISABLED;
    assertThat(response.getStatusCode().value()).isEqualTo(disabled ? 409 : 503);
    assertThat(response.getBody().getProperties()).containsEntry("error", reason.code())
        .containsEntry("code", disabled ? "CONFLICT" : "SERVICE_UNAVAILABLE")
        .containsEntry("request_id", "inference-regression")
        .containsKeys("timestamp", "params", "errors", "traceparent");
    assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo(disabled ? null : "30");
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403, 404, 409, 422, 500, 503})
  void responseStatusIsNotAccidentallyChangedToUnauthorized(int status) {
    var response = handler.identity(new ResponseStatusException(HttpStatus.valueOf(status), "secret-sentinel"), request());
    assertThat(response.getStatusCode().value()).isEqualTo(status);
    assertThat(response.getBody().getDetail()).doesNotContain("secret-sentinel");
    assertThat(response.getBody().getProperties()).containsKeys("error", "code", "timestamp", "params", "errors");
  }

  @Test
  void invalidRequestAndMalformedBodyUseCommonFormatWithoutLeakingBody() {
    var invalid = handler.invalid(new InferenceRequestException(HttpStatus.NOT_FOUND,
        "inference_not_found", "No se encontró la inferencia."), request());
    assertThat(invalid.getBody().getProperties()).containsEntry("code", "NOT_FOUND")
        .containsEntry("error", "inference_not_found");
    var malformed = handler.malformed(new IllegalArgumentException("private-body"), request());
    assertThat(malformed.getStatusCode().value()).isEqualTo(400);
    assertThat(malformed.getBody().getDetail()).doesNotContain("private-body");
    assertThat(malformed.getBody().getProperties()).containsEntry("code", "VALIDATION_ERROR");
  }

  private MockHttpServletRequest request() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "inference-regression");
    request.addHeader("traceparent", "00-11111111111111111111111111111111-2222222222222222-01");
    return request;
  }
}
