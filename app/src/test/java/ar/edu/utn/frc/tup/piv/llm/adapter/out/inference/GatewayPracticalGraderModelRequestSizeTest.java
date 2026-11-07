package ar.edu.utn.frc.tup.piv.llm.adapter.out.inference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.FunctionModelConfigRepository;
import ar.edu.utn.frc.tup.piv.llm.adapter.out.persistence.ModelDeploymentRepository;
import ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceRequestTooLargeException;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ModelInvocationPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelDeploymentSummary;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelInvocationResult;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceKey;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderException;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailure;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** PRACTICAL_GRADER size handling: the pre-call guard against the deployment's
 * explicit limit and the terminal classification of a provider 413. */
class GatewayPracticalGraderModelRequestSizeTest {
  private static final UUID COURSE = UUID.randomUUID();
  private static final UUID DEPLOYMENT = UUID.randomUUID();
  private static final InferenceKey KEY = new InferenceKey("practical-challenge-service", COURSE, UUID.randomUUID());
  /** "system" and "user" estimate 2 + 1 input tokens; the output cap is 10: 13 in total. */
  private static final InferenceOperation.Payload PAYLOAD =
      new InferenceOperation.Payload("system", "user", "{}", BigDecimal.ZERO);

  private final FunctionModelConfigRepository configs = mock(FunctionModelConfigRepository.class);
  private final ModelDeploymentRepository deployments = mock(ModelDeploymentRepository.class);
  private final GatewayExecutor executor = mock(GatewayExecutor.class);
  private final GatewayUsageLog usage = mock(GatewayUsageLog.class);
  private final GatewayPracticalGraderModel model = new GatewayPracticalGraderModel(configs, deployments,
      mock(ModelInvocationPort.class), executor, usage, new PracticalInferenceLimits(10, Duration.ofSeconds(5)));

  private void assigned(OptionalInt limit) {
    when(configs.find(ModelFunction.PRACTICAL_GRADER, COURSE))
        .thenReturn(Optional.of(new FunctionModelConfigRepository.Config(DEPLOYMENT, true)));
    when(deployments.byId(DEPLOYMENT))
        .thenReturn(Optional.of(new ModelDeploymentSummary(DEPLOYMENT, "GROQ", "openai/gpt-oss-20b", "v1", "ENABLED")));
    when(deployments.maxRequestTokens(DEPLOYMENT)).thenReturn(limit);
    when(usage.costOf(eq("groq"), eq("openai/gpt-oss-20b"), anyInt(), anyInt())).thenReturn(new BigDecimal("0.01"));
    when(executor.run(any())).thenReturn(new ModelInvocationResult("{}", "groq", "openai/gpt-oss-20b", 3, 2));
  }

  @Test
  void aRequestAboveTheDeploymentLimitFailsBeforeCallingTheProviderWithTheNumbers() {
    assigned(OptionalInt.of(12));

    var failure = catchThrowableOfType(InferenceRequestTooLargeException.class, () -> model.invoke(KEY, PAYLOAD));

    assertThat(failure.summary()).isEqualTo("pre-call guard (REQUEST_TOO_LARGE): estimated_input_tokens=3"
        + " + max_output_tokens=10 > max_request_tokens=12 of deployment " + DEPLOYMENT + "; request_bytes=10");
    verify(executor, never()).run(any());
    var recorded = ArgumentCaptor.forClass(GatewayUsageLog.CallOutcome.class);
    var attribution = ArgumentCaptor.forClass(AiCallAttribution.class);
    verify(usage).record(recorded.capture(), attribution.capture());
    assertThat(recorded.getValue().metrics().outcome()).isEqualTo(GatewayUsageLog.Outcome.REQUEST_TOO_LARGE);
    assertThat(recorded.getValue().metrics().attempts()).isZero();
    assertThat(recorded.getValue().metrics().inputTokens()).isEqualTo(3);
    assertThat(recorded.getValue().identity().provider()).isEqualTo("groq");
    assertThat(attribution.getValue().domain()).isEqualTo(AiCallDomain.PRACTICAL_GRADER);
    assertThat(attribution.getValue().courseCohortId()).isEqualTo(COURSE);
  }

  @Test
  void aRequestAtTheLimitOrWithoutAConfiguredLimitReachesTheProvider() {
    assigned(OptionalInt.of(13));
    assertThat(model.invoke(KEY, PAYLOAD).text()).isEqualTo("{}");

    assigned(OptionalInt.empty());
    assertThat(model.invoke(KEY, PAYLOAD).text()).isEqualTo("{}");
    verify(usage, never()).record(any(), any());
  }

  @Test
  void aProvider413IsATerminalTooLargeRejectionCarryingTheSanitizedExcerpt() {
    assigned(OptionalInt.empty());
    when(executor.run(any())).thenThrow(new ProviderException("PROVIDER_INVOCATION_FAILED", "safe", null,
        ProviderFailure.http(413), "type=tokens; code=rate_limit_exceeded; message=Limit 8000, Requested 8188"));

    var failure = catchThrowableOfType(InferenceRequestTooLargeException.class, () -> model.invoke(KEY, PAYLOAD));

    assertThat(failure.summary()).isEqualTo("HTTP 413 (REQUEST_TOO_LARGE); proveedor: type=tokens;"
        + " code=rate_limit_exceeded; message=Limit 8000, Requested 8188");
  }

  @Test
  void aContextLengthRejectionWithoutExcerptStillClassifiesAsTooLarge() {
    var failure = InferenceProviderFailures.classify(KEY, "groq/m", new ProviderException("X", "safe", null,
        new ProviderFailure(ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderFailureCategory.REQUEST_TOO_LARGE, 400)));

    assertThat(failure).isInstanceOf(InferenceRequestTooLargeException.class);
    assertThat(((InferenceRequestTooLargeException) failure).summary()).isEqualTo("HTTP 400 (REQUEST_TOO_LARGE)");
    var guard = new InferenceRequestTooLargeException("guard", null);
    assertThat(InferenceProviderFailures.classify(KEY, "groq/m", guard)).isSameAs(guard);
  }
}
