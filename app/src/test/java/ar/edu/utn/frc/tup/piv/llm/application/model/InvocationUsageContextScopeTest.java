package ar.edu.utn.frc.tup.piv.llm.application.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class InvocationUsageContextScopeTest {

  @Test
  void restoresThePreviousContextAfterTheInvocation() {
    InvocationUsageContext context = new InvocationUsageContext(
        UUID.randomUUID(), UUID.randomUUID(), null,
        new CallerIdentity("practice-service", UUID.randomUUID(), "request-7847", "trace-7847"));

    InvocationUsageContext observed = InvocationUsageContextScope.call(
        context, InvocationUsageContextScope::current);

    assertThat(observed).isEqualTo(context);
    assertThat(observed.aiEnabled()).isNull();
    assertThat(InvocationUsageContextScope.current()).isEqualTo(InvocationUsageContext.empty());
  }
}
