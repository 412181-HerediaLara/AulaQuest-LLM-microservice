package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.InferenceOperationRepository;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.FailureReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/** La ventana de reintento medida desde el primer fallo del proveedor: el
 * tiempo que la operación pasó en la fila sin fallar no la consume. */
class ProviderRetryWindowFromFirstFailureTest {
  private static final Instant ACCEPTED = Instant.parse("2026-11-13T12:00:00Z");
  private Instant now = ACCEPTED;
  private final Clock clock = new Clock() {
    @Override
    public ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  };
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final ExecuteInference execute = new ExecuteInference(
      new InferencePorts(operations, id -> CourseAiMode.AI_ENABLED, budget, model), new ObjectMapper(),
      new ProviderRetryWindow(Duration.ofMinutes(25), clock, true));

  private void accepted() {
    operations.createdAt = ACCEPTED;
    operations.waitClock = () -> now;
    operations.insert(InferenceOperation.accepted(KEY, "h", PAYLOAD));
    budget.reserve(KEY, PAYLOAD.estimatedUsd());
  }

  private InferenceOperation runAt(long minutesAfterAcceptance) {
    now = ACCEPTED.plus(Duration.ofMinutes(minutesAfterAcceptance));
    return execute.execute(KEY).orElseThrow();
  }

  private void providerFails() {
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, "HTTP 502 (PROVIDER_FAILURE)",
          new IllegalStateException("502"));
    };
  }

  @Test
  void anOperationThatQueuedPastTheWindowStillWaitsOnItsFirstProviderError() {
    accepted();
    providerFails();

    var firstError = runAt(40);

    // Medida desde la aceptación ya habría fallado: lleva 40 min y la ventana es de 25.
    assertThat(firstError.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(firstError.detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(operations.providerWaitStartedAt).isEqualTo(ACCEPTED.plus(Duration.ofMinutes(40)));
  }

  @Test
  void theWindowRunsFromTheFirstErrorAndThenTheOperationFailsWithoutCallingAgain() {
    accepted();
    providerFails();
    runAt(40);

    var stillWaiting = runAt(64);
    var failed = runAt(65);

    assertThat(stillWaiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(failed.detail().failureReason()).isEqualTo(FailureReason.PROVIDER_ERROR);
    assertThat(model.invocations).isEqualTo(2);
    assertThat(budget.held).doesNotContainKey(KEY);
  }

  @Test
  void aLaterErrorDoesNotRestartTheWindowAndARecoveryCompletesTheSameOperation() {
    accepted();
    providerFails();
    runAt(40);
    runAt(50);

    assertThat(operations.providerWaitStartedAt).isEqualTo(ACCEPTED.plus(Duration.ofMinutes(40)));

    model.next = () -> InferenceTestDoubles.Model.reply("{\"score\":80}");
    assertThat(runAt(55).status()).isEqualTo(InferenceStatus.COMPLETED);
  }

  @Test
  void anOpenBreakerAlsoStartsTheWindowInsteadOfFailingAnOldOperation() {
    accepted();
    model.ready = false;

    var waiting = runAt(40);
    var failed = runAt(66);

    assertThat(waiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(failed.status()).isEqualTo(InferenceStatus.FAILED);
    assertThat(model.invocations).isZero();
  }

  @Test
  void aRepositoryWithoutTheRecordNeverExpiresTheWindowFromTheFirstFailure() {
    var bare = Mockito.mock(InferenceOperationRepository.class, Mockito.CALLS_REAL_METHODS);

    bare.markProviderWait(KEY);

    assertThat(bare.providerWaitStartedAt(KEY)).isEmpty();
    assertThat(new ProviderRetryWindow(Duration.ofMinutes(25), clock).fromFirstFailure()).isFalse();
  }
}
