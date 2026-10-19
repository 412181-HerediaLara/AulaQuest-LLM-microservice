package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;

/** LLM-EP12-H02: la ruta legacy dentro del plazo de una operación que encadena llamadas. */
class GatewayDeadlineRunTest {

  private static final Duration PER_CALL = Duration.ofSeconds(5);
  // Tres intentos con backoff, como la política por defecto, sin breaker.
  private static final GatewayPolicy RETRYING =
      new GatewayPolicy(3, Duration.ofMillis(50), Integer.MAX_VALUE, 100, Duration.ofSeconds(1));

  private final GatewayBudget budget = new GatewayBudget();
  private final GatewayExecutor executor =
      new GatewayExecutor(RETRYING, budget, new GatewayUsageLog());
  private final AtomicInteger calls = new AtomicInteger();

  private GatewayExecutor.Spec<String> spec(Supplier<String> call) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.OPEN_ANSWER_GRADER, "synthetic", "model"),
        new GatewayExecutor.Execution<>(1, PER_CALL, new GatewayExecutor.Callbacks<>(() -> {
          calls.incrementAndGet();
          return call.get();
        }, null, ignored -> { })),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, true));
  }

  // Sin tiempo al empezar no se llama al proveedor ni se gasta presupuesto.
  @Test
  void withoutTimeLeftTheProviderIsNotCalled() {
    assertThatThrownBy(() -> executor.run(spec(() -> "ok"), () -> Duration.ZERO))
        .isInstanceOf(ModelTimeoutException.class);
    assertThat(calls).hasValue(0);
    assertThat(budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls()).isZero();
  }

  // Con tiempo responde igual que sin plazo y cuenta en su presupuesto.
  @Test
  void withTimeLeftItAnswersAsUsual() {
    assertThat(executor.run(spec(() -> "ok"), () -> Duration.ofSeconds(10))).isEqualTo("ok");
    assertThat(budget.snapshot(ModelFunction.OPEN_ANSWER_GRADER).calls()).isEqualTo(1);
  }

  // Cada intento espera lo que queda del plazo, no el timeout por llamada.
  @Test
  void eachAttemptWaitsAtMostWhatIsLeft() {
    long started = System.nanoTime();

    assertThatThrownBy(() -> executor.run(spec(GatewayDeadlineRunTest::slow), remaining(
            Duration.ofMillis(100), Duration.ZERO)))
        .isInstanceOf(ModelTimeoutException.class);
    // Sin el plazo esperaría el timeout por llamada (5 s): el margen es amplio a propósito.
    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(Duration.ofSeconds(4));
    assertThat(calls).hasValue(1);
  }

  // No se reintenta si el plazo no deja tiempo para el backoff.
  @Test
  void itDoesNotRetryWhenTheDeadlineDoesNotReachTheBackoff() {
    assertThatThrownBy(() -> executor.run(spec(GatewayDeadlineRunTest::failing), remaining(
            Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofMillis(50))))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("failure");
    assertThat(calls).hasValue(1);
  }

  // Si el backoff se pasa del margen y el plazo vence mientras espera, no se reintenta.
  @Test
  void aDeadlineThatEndsDuringTheBackoffStopsTheRetry() {
    assertThatThrownBy(() -> executor.run(spec(GatewayDeadlineRunTest::failing), remaining(
            Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ZERO)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("failure");
    assertThat(calls).hasValue(1);
  }

  // Con tiempo de sobra conserva los reintentos de siempre.
  @Test
  void withTimeLeftItKeepsTheUsualRetries() {
    assertThatThrownBy(() -> executor.run(spec(GatewayDeadlineRunTest::failing),
            () -> Duration.ofSeconds(10)))
        .isInstanceOf(IllegalStateException.class);
    assertThat(calls).hasValue(RETRYING.maxAttempts());
  }

  // Sin plazo (null) es la ruta de siempre.
  @Test
  void aNullDeadlineIsTheUsualRoute() {
    assertThat(executor.run(spec(() -> "ok"), null)).isEqualTo("ok");
  }

  // Devuelve los valores en orden y repite el último.
  private static OperationDeadline remaining(Duration... values) {
    Deque<Duration> left = new ArrayDeque<>(List.of(values));
    return () -> left.size() > 1 ? left.pop() : left.peek();
  }

  private static String slow() {
    try {
      Thread.sleep(PER_CALL);
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
    }
    return "late";
  }

  private static String failing() {
    throw new IllegalArgumentException("caído");
  }
}
