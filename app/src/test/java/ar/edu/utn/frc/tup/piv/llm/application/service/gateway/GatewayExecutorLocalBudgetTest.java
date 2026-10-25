package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** EP-09: la exención del proveedor en proceso se sostiene a través del
 * Gateway completo, no solo de {@link GatewayBudget}. */
class GatewayExecutorLocalBudgetTest {

  private static final GatewayPolicy ONE_ATTEMPT =
      new GatewayPolicy(1, Duration.ZERO, 1, 50f, Duration.ofMinutes(1));

  private final GatewayBudget budget = new GatewayBudget();
  private final GatewayUsageLog usage = new GatewayUsageLog();
  private final GatewayExecutor executor = new GatewayExecutor(ONE_ATTEMPT, budget, usage);
  private final AtomicInteger calls = new AtomicInteger();

  @BeforeEach
  void exhaustEmbeddingBudget() {
    budget.setLimit(ModelFunction.EMBEDDING, new GatewayBudget.Limit(0, BigDecimal.ZERO));
  }

  private GatewayExecutor.Spec<String> spec(String provider) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.EMBEDDING, provider, "e5"),
        new GatewayExecutor.Execution<>(
            1,
            Duration.ofSeconds(1),
            new GatewayExecutor.Callbacks<>(
                () -> {
                  calls.incrementAndGet();
                  return "ok";
                },
                ignored -> new int[] {1, 0},
                ignored -> { })),
        new GatewayExecutor.FailurePolicy(
            "timeout", "failure", ModelTimeoutException::new, false));
  }

  @ParameterizedTest
  @ValueSource(strings = {"onnx-local", "ONNX-LOCAL", "Onnx-Local", " onnx-local "})
  void anInProcessCallRunsWithTheBudgetExhaustedAndDoesNotConsumeIt(String provider) {
    assertThat(executor.run(spec(provider))).isEqualTo("ok");

    assertThat(calls).hasValue(1);
    assertThat(budget.snapshot(ModelFunction.EMBEDDING).calls()).isZero();
    assertThat(budget.snapshot(ModelFunction.EMBEDDING).costUsd()).isEqualByComparingTo("0");
    // El uso sí se registra: la exención es del tope, no del panel de costos.
    assertThat(usage.recent(10)).hasSize(1);
  }

  @Test
  void anExternalCallIsRejectedWhenTheBudgetIsExhausted() {
    assertThatThrownBy(() -> executor.run(spec("openai")))
        .isInstanceOf(BudgetExceededException.class);

    assertThat(calls).hasValue(0);
  }
}
