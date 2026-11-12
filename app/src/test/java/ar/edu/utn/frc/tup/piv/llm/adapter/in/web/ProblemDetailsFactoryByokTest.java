package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.functiongate.FunctionGateException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.AssistantTokenCapException;
import ar.edu.utn.frc.tup.piv.llm.application.service.assistant.ClassifierUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.NextTurnSource;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.SkippedKey;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyException;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyFailure;
import ar.edu.utn.frc.tup.piv.llm.application.studentkey.StudentKeyRateLimitException;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;

class ProblemDetailsFactoryByokTest {
  @Test
  void tokenCapAndFunctionFailuresHaveTheirContractFields() {
    var cap = ProblemDetailsFactory.coded(new AssistantTokenCapException(101, 100, "AGENT"), null);
    assertThat(cap.getStatus()).isEqualTo(409);
    assertThat(cap.getProperties()).containsEntry("code", "LLM_ASSISTANT_TOKEN_CAP_REACHED")
        .containsEntry("reason", "CHALLENGE_TOKEN_CAP_REACHED").containsEntry("used_tokens", 101L)
        .containsEntry("cap_tokens", 100L).containsEntry("assistance", "AGENT");
    for (var gate : List.of(FunctionGateException.disabled("tutor"),
        FunctionGateException.teacherKeyOnly("tutor"), FunctionGateException.moderatorUnavailable("tutor"))) {
      var problem = ProblemDetailsFactory.coded(gate, null);
      assertThat(problem.getStatus()).isEqualTo(409);
      assertThat(problem.getProperties()).containsEntry("code", gate.code()).containsEntry("function", "tutor");
    }
  }

  @Test
  void turnFailureCarriesSourceAndSkippedKeysWithoutRemovingLegacySupport() {
    var skipped = List.of(new SkippedKey("gemini", "provider_not_admitted"));
    var failure = StudentKeyException.inTurn(StudentKeyFailure.STUDENT_KEY_CHANGED, NextTurnSource.STUDENT_BACKUP, skipped);
    var problem = ProblemDetailsFactory.coded(failure, null);
    assertThat(problem.getStatus()).isEqualTo(424);
    assertThat(problem.getProperties()).containsEntry("reason", "STUDENT_KEY_CHANGED")
        .containsEntry("next_turn_source", NextTurnSource.STUDENT_BACKUP).containsEntry("skipped_keys", skipped)
        .doesNotContainKey("fallback_next_turn");
    var legacy = ProblemDetailsFactory.coded(StudentKeyException.inTurn(StudentKeyFailure.STUDENT_KEY_FAILED, true), null);
    assertThat(legacy.getProperties()).containsEntry("fallback_next_turn", true);
  }

  @Test
  void classifierUnavailableHasTheSocraticContractAndCorrelation() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "request-1");
    request.addHeader("traceparent", "trace-1");
    var exception = new ClassifierUnavailableException();
    var problem = ProblemDetailsFactory.coded(exception, request);
    assertThat(problem.getStatus()).isEqualTo(409);
    assertThat(problem.getDetail()).isEqualTo("El clasificador del asistente no está disponible.");
    assertThat(problem.getProperties())
        .containsEntry("code", "LLM_ASSISTANT_CLASSIFIER_UNAVAILABLE")
        .containsEntry("reason", "ASSISTANT_CLASSIFIER_UNAVAILABLE")
        .containsEntry("assistance", "SOCRATIC_TUTOR")
        .containsEntry("request_id", "request-1").containsEntry("traceparent", "trace-1");
  }

  @Test
  void rateLimitResponseHasRetryHeaderAndBody() {
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "request-1");
    request.addHeader("traceparent", "trace-1");
    var response = new ApiExceptionHandler().studentKeyRateLimited(new StudentKeyRateLimitException("SAVE", 37), request);
    assertThat(response.getStatusCode().value()).isEqualTo(429);
    assertThat(response.getHeaders().getFirst("Retry-After")).isEqualTo("37");
    assertThat(response.getBody().getProperties()).containsEntry("code", "LLM_STUDENT_KEY_RATE_LIMITED")
        .containsEntry("action", "SAVE").containsEntry("retry_after", 37L)
        .containsEntry("request_id", "request-1").containsEntry("traceparent", "trace-1");
  }
}
