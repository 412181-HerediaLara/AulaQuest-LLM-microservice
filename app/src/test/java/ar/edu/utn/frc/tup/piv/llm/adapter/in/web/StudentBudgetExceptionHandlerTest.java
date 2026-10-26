package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.economy.StudentBudgetRejected;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.support.DefaultListableBeanFactory;
import org.springframework.mock.web.MockHttpServletRequest;
import static org.assertj.core.api.Assertions.assertThat;

class StudentBudgetExceptionHandlerTest {
  @ParameterizedTest
  @EnumSource(StudentBudgetRejected.Code.class)
  void recordsOneHttpRejectionWithoutClaimingThatAnAttemptOrDebitOccurred(StudentBudgetRejected.Code code) {
    var beans = new DefaultListableBeanFactory();
    var meters = new SimpleMeterRegistry();
    beans.registerSingleton("meters", meters);
    var handler = new StudentBudgetExceptionHandler(beans.getBeanProvider(MeterRegistry.class));
    var request = new MockHttpServletRequest("POST", "/api/llm/tutor/interactions");
    var result = handler.rejected(new StudentBudgetRejected(code, null), request);
    int expected = switch (code) {
      case AI_BALANCE_EXHAUSTED -> 429;
      case OPERATION_UNAVAILABLE -> 409;
      default -> 503;
    };
    assertThat(result.getStatus()).isEqualTo(expected);
    assertThat(result.getProperties()).containsEntry("error", code.name().toLowerCase(Locale.ROOT));
    String sharedCode = switch (code) {
      case AI_BALANCE_EXHAUSTED -> "LLM_AI_BALANCE_EXHAUSTED";
      case AI_PRICING_UNAVAILABLE -> "LLM_AI_PRICING_UNAVAILABLE";
      case OPERATION_UNAVAILABLE -> "LLM_OPERATION_UNAVAILABLE";
      case DEPENDENCY_UNAVAILABLE -> "SERVICE_UNAVAILABLE";
    };
    assertThat(result.getProperties()).containsEntry("code", sharedCode);
    assertThat(result.getInstance().toString()).isEqualTo(request.getRequestURI());
    assertThat(meters.counter("llm.gateway.economy.http.rejections", "reason", code.name().toLowerCase(Locale.ROOT)).count())
        .isEqualTo(1);
    assertThat(meters.getMeters()).hasSize(1);
  }

  @Test
  void aWebSliceWithoutMetricsStillReturnsTheSameSafeProblem() {
    var beans = new DefaultListableBeanFactory();
    var handler = new StudentBudgetExceptionHandler(beans.getBeanProvider(MeterRegistry.class));
    var result = handler.rejected(new StudentBudgetRejected(StudentBudgetRejected.Code.AI_BALANCE_EXHAUSTED, null),
        new MockHttpServletRequest("POST", "/api/llm/tutor/interactions"));
    assertThat(result.getStatus()).isEqualTo(429);
    assertThat(result.getDetail()).doesNotContain("student", "credential", "token");
  }
}
