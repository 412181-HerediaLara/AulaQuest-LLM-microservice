package ar.edu.utn.frc.tup.piv.llm.application.service.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.OperationDeadline;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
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

  // Un intento y un breaker que abre con la primera falla: deja ver qué cuenta como falla.
  private static final GatewayPolicy BREAKING =
      new GatewayPolicy(1, Duration.ZERO, 1, 50, Duration.ofMinutes(5));
  // Igual, con un reintento sin backoff.
  private static final GatewayPolicy BREAKING_WITH_RETRY =
      new GatewayPolicy(2, Duration.ZERO, 1, 50, Duration.ofMinutes(5));
  private static final String PROVIDER = "synthetic";

  private final GatewayBudget budget = new GatewayBudget();
  private final GatewayUsageLog usageLog = new GatewayUsageLog();
  private final GatewayExecutor executor = new GatewayExecutor(RETRYING, budget, usageLog);
  private final AtomicInteger calls = new AtomicInteger();

  private GatewayExecutor.Spec<String> spec(Supplier<String> call) {
    return spec(call, PER_CALL);
  }

  private GatewayExecutor.Spec<String> spec(Supplier<String> call, Duration timeout) {
    return new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.OPEN_ANSWER_GRADER, PROVIDER, "model"),
        new GatewayExecutor.Execution<>(1, timeout, new GatewayExecutor.Callbacks<>(() -> {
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
    assertThat(usageLog.recent(10)).as("no hubo llamada que registrar").isEmpty();
  }

  // Un intento acortado por el plazo que vence no prueba que el proveedor esté caído: no abre el
  // breaker que comparte con el evaluador.
  @Test
  void aCutByTheDeadlineDoesNotCountAsAProviderFailure() {
    var breaking = new GatewayExecutor(BREAKING, budget, usageLog);

    assertThatThrownBy(() -> breaking.run(spec(GatewayDeadlineRunTest::slow), () -> Duration.ofMillis(100)))
        .isInstanceOf(ModelTimeoutException.class);

    assertThat(breaking.breakerState(PROVIDER)).contains(CircuitBreaker.State.CLOSED);
    assertThat(usageLog.recent(10)).singleElement()
        .satisfies(call -> assertThat(call.outcome()).isEqualTo(GatewayUsageLog.Outcome.TIMEOUT));
  }

  // Un timeout con el tope por intento completo sí cuenta, igual que sin plazo.
  @Test
  void aTimeoutWithTheFullPerAttemptTopStillCountsAsAFailure() {
    var breaking = new GatewayExecutor(BREAKING, budget, usageLog);

    assertThatThrownBy(() -> breaking.run(spec(GatewayDeadlineRunTest::slow, Duration.ofMillis(100)),
            () -> Duration.ofSeconds(10)))
        .isInstanceOf(ModelTimeoutException.class);

    assertThat(breaking.breakerState(PROVIDER)).contains(CircuitBreaker.State.OPEN);
  }

  // Un timeout real con el tope completo cuenta aunque después el plazo corte el reintento: el
  // último intento cortado no tapa la falla del primero.
  @Test
  void aFullTimeoutStillCountsWhenALaterRetryIsCutByTheDeadline() {
    var breaking = new GatewayExecutor(BREAKING_WITH_RETRY, budget, usageLog);

    assertThatThrownBy(() -> breaking.run(spec(GatewayDeadlineRunTest::slow, Duration.ofMillis(100)),
            remaining(Duration.ofSeconds(10), Duration.ofSeconds(10), Duration.ofSeconds(10),
                Duration.ofSeconds(10), Duration.ofMillis(50))))
        .isInstanceOf(ModelTimeoutException.class);

    assertThat(calls).hasValue(2);
    assertThat(breaking.breakerState(PROVIDER)).contains(CircuitBreaker.State.OPEN);
  }

  // Con timedCall (el juez), el proveedor recibe el tiempo del intento: lo que queda del plazo o el
  // tope, lo que sea menor. La llamada sin tiempo no se usa.
  @Test
  void withATimedCallTheProviderGetsTheTimeOfTheAttempt() {
    var received = new ArrayList<Duration>();
    var timed = new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.OPEN_ANSWER_GRADER, PROVIDER, "model"),
        new GatewayExecutor.Execution<>(1, PER_CALL, new GatewayExecutor.Callbacks<>(() -> {
          calls.incrementAndGet();
          return "legacy";
        }, null, ignored -> { }), effective -> {
          received.add(effective);
          return "timed";
        }),
        new GatewayExecutor.FailurePolicy("timeout", "failure", ModelTimeoutException::new, true));

    assertThat(executor.run(timed, () -> Duration.ofSeconds(2))).isEqualTo("timed");
    assertThat(executor.run(timed, () -> Duration.ofSeconds(10))).isEqualTo("timed");

    assertThat(received).containsExactly(Duration.ofSeconds(2), PER_CALL);
    assertThat(calls).hasValue(0);
  }

  // Una falla del proveedor dentro del plazo también cuenta: solo se perdona el corte del plazo.
  @Test
  void aProviderFailureWithinTheDeadlineStillCounts() {
    var breaking = new GatewayExecutor(BREAKING, budget, usageLog);

    assertThatThrownBy(() -> breaking.run(spec(GatewayDeadlineRunTest::failing),
            () -> Duration.ofSeconds(10)))
        .isInstanceOf(IllegalStateException.class);

    assertThat(breaking.breakerState(PROVIDER)).contains(CircuitBreaker.State.OPEN);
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
