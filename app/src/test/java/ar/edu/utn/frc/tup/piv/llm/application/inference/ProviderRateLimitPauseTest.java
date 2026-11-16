package ar.edu.utn.frc.tup.piv.llm.application.inference;

import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.KEY;
import static ar.edu.utn.frc.tup.piv.llm.application.inference.InferenceTestDoubles.PAYLOAD;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.domain.ai.CourseAiMode;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceOperation.WaitReason;
import ar.edu.utn.frc.tup.piv.llm.domain.inference.InferenceStatus;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import org.junit.jupiter.api.Test;

/** Pausa del despacho ante un 429: frena toda la fila sin gastar la ventana. */
class ProviderRateLimitPauseTest {
  private static final Instant START = Instant.parse("2026-11-13T12:00:00Z");
  private Instant now = START;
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
  private final ProviderRateLimitPause pause =
      new ProviderRateLimitPause(Duration.ofSeconds(15), Duration.ofSeconds(60), clock);
  private final InferenceTestDoubles.Operations operations = new InferenceTestDoubles.Operations();
  private final InferenceTestDoubles.Budget budget = new InferenceTestDoubles.Budget();
  private final InferenceTestDoubles.Model model = new InferenceTestDoubles.Model();
  private final ExecuteInference execute = new ExecuteInference(
      new InferencePorts(operations, id -> CourseAiMode.AI_ENABLED, budget, model), new ObjectMapper(),
      new ProviderRetryWindow(Duration.ofMinutes(25), clock), pause);

  private void accepted() {
    operations.createdAt = START;
    operations.insert(InferenceOperation.accepted(KEY, "h", PAYLOAD));
    budget.reserve(KEY, PAYLOAD.estimatedUsd());
  }

  private InferenceOperation run() {
    return execute.execute(KEY).orElseThrow();
  }

  private void providerAnswers429() {
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, "HTTP 429 (CAPACITY_LIMITED)",
          new IllegalStateException("429"), true);
    };
  }

  @Test
  void theWaitDoublesWithEveryConsecutiveLimitUpToTheMaximumAndRestartsOnRecovery() {
    assertThat(pause.active()).isFalse();
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(15));
    assertThat(pause.active()).isTrue();

    now = START.plusSeconds(15);
    assertThat(pause.active()).isFalse();
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(30));
    now = now.plusSeconds(30);
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(60));
    now = now.plusSeconds(60);
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(60));

    pause.recovered(now);
    assertThat(pause.active()).isFalse();
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(15));
  }

  @Test
  void aCallStartedBeforeTheLimitDoesNotClearThePauseNorRestartTheWait() {
    var inFlight = pause.now();
    now = START.plusSeconds(1);
    pause.limited();

    pause.recovered(inFlight);

    assertThat(pause.active()).isTrue();
    now = START.plusSeconds(16);
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(30));
  }

  @Test
  void aCallStartedAfterTheLimitClearsThePauseAndRestartsTheWait() {
    pause.limited();
    now = START.plusSeconds(2);
    var later = pause.now();

    pause.recovered(later);

    assertThat(pause.active()).isFalse();
    assertThat(pause.limited()).isEqualTo(Duration.ofSeconds(15));
  }

  @Test
  void aSuccessfulCallWithoutAnyLimitLeavesTheStateUntouched() {
    pause.recovered(pause.now());

    assertThat(pause.active()).isFalse();
    assertThat(ProviderRateLimitPause.off().now()).isNotNull();
  }

  @Test
  void limitsReportedWhileThePauseIsActiveDoNotExtendIt() {
    pause.limited();

    assertThat(pause.limited()).isZero();
    now = START.plusSeconds(15);
    assertThat(pause.active()).isFalse();
  }

  @Test
  void aZeroBaseNeverPausesAndAnInvalidRangeIsRejected() {
    var off = ProviderRateLimitPause.off();

    assertThat(off.limited()).isZero();
    assertThat(off.active()).isFalse();
    assertThatThrownBy(() -> new ProviderRateLimitPause(Duration.ofSeconds(-1), Duration.ofSeconds(60), clock))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(() -> new ProviderRateLimitPause(Duration.ofSeconds(90), Duration.ofSeconds(60), clock))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void aRateLimitPausesTheQueueAndTheNextOperationsDoNotCallTheProvider() {
    accepted();
    providerAnswers429();

    var limited = run();
    var paused = run();

    assertThat(limited.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(paused.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(paused.detail().waitReason()).isEqualTo(WaitReason.MODEL_UNAVAILABLE);
    assertThat(model.invocations).isEqualTo(1);
  }

  @Test
  void onceThePauseEndsTheOperationRunsAgainAndCompletesWithTheSameId() {
    accepted();
    providerAnswers429();
    run();

    now = START.plusSeconds(15);
    model.next = () -> InferenceTestDoubles.Model.reply("{\"score\":80}");
    var done = run();

    assertThat(done.status()).isEqualTo(InferenceStatus.COMPLETED);
    assertThat(model.invocations).isEqualTo(2);
    assertThat(pause.active()).isFalse();
  }

  @Test
  void anOperationThatNeverDispatchedDoesNotFailWhileItWaitsForThePause() {
    pause.limited();
    accepted();

    now = START.plusSeconds(5);
    var waiting = run();

    assertThat(waiting.status()).isEqualTo(InferenceStatus.WAITING);
    assertThat(model.invocations).isZero();
    assertThat(budget.held).containsKey(KEY);
  }

  @Test
  void aTransientErrorThatIsNotARateLimitDoesNotPauseTheQueue() {
    accepted();
    model.next = () -> {
      throw new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, "HTTP 502 (PROVIDER_FAILURE)",
          new IllegalStateException("502"));
    };

    run();

    assertThat(pause.active()).isFalse();
    assertThat(new InferenceProviderUnavailableException(WaitReason.MODEL_UNAVAILABLE, null).rateLimited()).isFalse();
  }
}
