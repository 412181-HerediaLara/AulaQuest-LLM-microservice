package ar.edu.utn.frc.tup.piv.llm.adapter.out.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationCredential;
import ar.edu.utn.frc.tup.piv.llm.application.model.CalibrationProviderInvocation;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.ProviderCredentialPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudgetProperties;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.provider.spi.ProviderReply;
import java.lang.reflect.Modifier;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** Las llamadas de calibración no pasan por GatewayBudget: no gastan el tope
 * diario del evaluador de intentos (su cuota es la de CalibrationBudgetService). */
class CalibrationDoesNotConsumeEvaluatorBudgetTest {
  private static final UUID DEPLOYMENT = UUID.randomUUID();

  @Test
  void calibrationCallsLeaveTheEvaluatorBudgetUntouched() {
    var gateway = mock(ProviderInvocationGateway.class);
    when(gateway.invoke(eq(DEPLOYMENT), any(), any())).thenReturn(new ProviderReply("{}", 3, 2, "fp"));
    var adapter = new CalibrationProviderAdapter(gateway, mock(ProviderRegistry.class),
        mock(ProviderCredentialPort.class), new CalibrationProviderAdapter.Retries(0, Duration.ofMillis(1)),
        millis -> { }, new CalibrationProviderAdapter.Collaborators(null, null, null));
    var budget = new GatewayBudget(new GatewayBudgetProperties());
    var credential = new CalibrationCredential(
        new CalibrationCredential.Identity(UUID.randomUUID(), "openai-compatible", "k"),
        new CalibrationCredential.Secrets(null, null, "****"),
        new CalibrationCredential.Status(Map.of(), "ACTIVE", Instant.now()));

    for (int call = 0; call < 5; call++) {
      adapter.invoke(DEPLOYMENT, credential,
          new CalibrationProviderInvocation("model", "prompt", null, Duration.ofSeconds(5)));
    }

    assertThat(budget.snapshot(ModelFunction.EVALUATOR).calls()).isZero();
    assertThat(budget.snapshot(ModelFunction.EVALUATOR).costUsd()).isZero();
  }

  @Test
  void theCalibrationAdapterHasNoDependencyOnGatewayBudget() {
    var types = Arrays.stream(CalibrationProviderAdapter.class.getDeclaredFields())
        .filter(field -> !Modifier.isStatic(field.getModifiers())).<Class<?>>map(field -> field.getType()).toList();
    var ctorTypes = Arrays.stream(CalibrationProviderAdapter.class.getDeclaredConstructors())
        .flatMap(ctor -> Arrays.<Class<?>>stream(ctor.getParameterTypes())).toList();

    assertThat(types.contains(GatewayBudget.class)).isFalse();
    assertThat(ctorTypes.contains(GatewayBudget.class)).isFalse();
  }
}
