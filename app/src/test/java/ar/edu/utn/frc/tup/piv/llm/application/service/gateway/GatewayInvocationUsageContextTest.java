package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import ar.edu.utn.frc.tup.piv.llm.application.model.CallerIdentity;
import ar.edu.utn.frc.tup.piv.llm.application.model.InvocationUsageContext;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog.CallOutcome;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class GatewayInvocationUsageContextTest {

  @Test
  void forwardsAttributionAndCorrelationToTheUsageOutcome() {
    GatewayUsageLog usage = mock(GatewayUsageLog.class);
    GatewayExecutor executor = new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), usage);
    UUID course = UUID.randomUUID();
    UUID learner = UUID.randomUUID();
    CallerIdentity actor = new CallerIdentity("practice-service", UUID.randomUUID(), "request-7847", null);
    InvocationUsageContext context = new InvocationUsageContext(course, learner, null, actor);

    executor.run(spec(context));

    ArgumentCaptor<CallOutcome> outcome = ArgumentCaptor.forClass(CallOutcome.class);
    verify(usage).record(outcome.capture());
    assertThat(outcome.getValue().usageContext()).isEqualTo(context);
    assertThat(outcome.getValue().usageContext().aiEnabled()).isNull();
    assertThat(outcome.getValue().usageContext().toString()).doesNotContain("prompt", "response");
  }

  @Test
  void legacySpecUsesAnExplicitEmptyContext() {
    GatewayUsageLog usage = mock(GatewayUsageLog.class);
    GatewayExecutor executor = new GatewayExecutor(GatewayPolicy.disabled(), new GatewayBudget(), usage);

    executor.run(spec(null));

    ArgumentCaptor<CallOutcome> outcome = ArgumentCaptor.forClass(CallOutcome.class);
    verify(usage).record(outcome.capture());
    assertThat(outcome.getValue().usageContext()).isEqualTo(InvocationUsageContext.empty());
  }

  private static GatewayExecutor.Spec<String> spec(InvocationUsageContext context) {
    GatewayExecutor.Spec<String> spec = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.TUTOR, "fake", "model"),
        new GatewayExecutor.Execution<>(
            1,
            Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(() -> "ok", ignored -> new int[] {1, 1}, ignored -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", IllegalStateException::new, false));
    return context == null
        ? spec
        : new GatewayExecutor.Spec<>(spec.target(), spec.execution(), spec.failure(), context);
  }
}
