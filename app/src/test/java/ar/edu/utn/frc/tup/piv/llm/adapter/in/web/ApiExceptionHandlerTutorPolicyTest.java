package ar.edu.utn.frc.tup.piv.llm.adapter.in.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Duration;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.mock.web.MockHttpServletRequest;

class ApiExceptionHandlerTutorPolicyTest {
  @ParameterizedTest
  @EnumSource(ProviderFailureCategory.class)
  void newProfileKeepsTheLegacyPublicProblemWithoutExposingCauseOrPolicy(ProviderFailureCategory category) throws Exception {
    var original = new ProviderException("PROVIDER_INVOCATION_FAILED", "safe",
        new RuntimeException("synthetic-private-body-key-prompt"), ProviderFailure.of(category));
    var spec = new GatewayExecutor.Spec<String>(
        new GatewayExecutor.Target(ModelFunction.TUTOR, "fake", "model"),
        new GatewayExecutor.Execution<>(1, Duration.ofSeconds(1), new GatewayExecutor.Callbacks<>(() -> {
          throw original;
        }, ignored -> new int[] {1, 1}, ignored -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "controlled public failure", ModelTimeoutException::new, false));
    var legacy = catchThrowableOfType(() -> GatewayExecutor.disabled().run(spec), ModelUnavailableException.class);
    var tutor = catchThrowableOfType(() -> GatewayExecutor.disabled().runTutor(spec, ignored -> { }), ModelUnavailableException.class);
    var request = new MockHttpServletRequest();
    request.addHeader("X-Request-Id", "req-policy");
    var handler = new ApiExceptionHandler();
    var oldProblem = handler.modelUnavailable(legacy, request);
    var newProblem = handler.modelUnavailable(tutor, request);
    assertThat(newProblem.getStatus()).isEqualTo(oldProblem.getStatus()).isEqualTo(503);
    assertThat(newProblem.getDetail()).isEqualTo(oldProblem.getDetail())
        .isEqualTo("El modelo de IA no está disponible en este momento. Intentá de nuevo más tarde.");
    assertThat(newProblem.getProperties()).isEqualTo(oldProblem.getProperties());
    assertThat(new ObjectMapper().writeValueAsString(newProblem))
        .doesNotContain("synthetic-private-body-key-prompt", category.name(), "NEXT_CANDIDATE", "credential",
            "controlled public failure");
  }
}
