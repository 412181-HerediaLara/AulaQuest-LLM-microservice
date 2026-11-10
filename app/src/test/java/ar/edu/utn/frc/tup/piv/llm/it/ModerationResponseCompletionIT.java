package ar.edu.utn.frc.tup.piv.llm.it;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.awaitility.Awaitility.await;

import ar.edu.utn.frc.tup.piv.llm.moderation.application.CompletionRates;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.ModerationResponseCompletionService;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.CompletionScope;
import ar.edu.utn.frc.tup.piv.llm.moderation.application.dto.ResponsesStatus;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.PolicyRuleViolation;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCompletionLockPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationCorpusPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProviderResponsePort;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationProvidersPort;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** MOD-H10b (H10b-T02) contra la base real: completar en segundo plano lo que falta, con confirmación, ritmo, candado entre
 * corridas y reanudación. El proveedor es un falso con su propio modelo (no comparte caché con nadie); no hay llamadas reales. */
class ModerationResponseCompletionIT extends AbstractIntegrationIT {

  private static final String PROVIDER = "fake-ai";

  @Autowired private ModerationProviderResponsePort responses;
  @Autowired private ModerationCorpusPort corpus;
  @Autowired private ModerationCompletionLockPort lock;

  private ModerationResponseCompletionService service;

  /** Un proveedor falso con modelo propio: cada prueba parte de un caché vacío. */
  private final class Fake implements ModerationClassifierPort {
    private final ProviderConfig config = new ProviderConfig(PROVIDER, "fake-" + UUID.randomUUID(), "fp");
    private final AtomicInteger calls = new AtomicInteger();
    private volatile Function<Integer, ClassificationResult> behaviour =
        n -> new ClassificationResult(0.5, false, "none", PROVIDER);

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      return behaviour.apply(calls.incrementAndGet());
    }

    @Override
    public String providerId() {
      return PROVIDER;
    }

    @Override
    public Optional<ProviderConfig> config() {
      return Optional.of(config);
    }
  }

  private Fake fake;

  @Test
  void aRejectedJobReleasesTheSessionLockWithoutCallingTheProvider() {
    start(null);
    int missing = status().missing().total();
    service.shutdown();
    org.assertj.core.api.Assertions.assertThatThrownBy(
        () -> service.complete(PROVIDER, CompletionScope.ALL, missing))
        .isInstanceOf(java.util.concurrent.RejectedExecutionException.class);
    assertThat(lock.isHeld(PROVIDER)).isFalse();
    assertThat(fake.calls.get()).isZero();
  }

  private void start(Double callsPerMinute) {
    fake = new Fake();
    ModerationProvidersPort providers = new ModerationProvidersPort() {
      @Override
      public List<ModerationClassifierPort> cacheable() {
        return List.of(fake);
      }

      @Override
      public List<String> deciding() {
        return List.of(PROVIDER);
      }
    };
    Map<String, Double> rates = callsPerMinute == null ? Map.of() : Map.of(PROVIDER, callsPerMinute);
    service = new ModerationResponseCompletionService(
        providers, responses, corpus, lock, new CompletionRates(rates));
  }

  @AfterEach
  void stopTheBackground() {
    if (service != null) {
      service.shutdown();
    }
  }

  private ResponsesStatus.ProviderStatus status() {
    // El sondeo corre en otro hilo: se le fija la organización de la prueba.
    try (var ignored = new ar.edu.utn.frc.tup.piv.llm.configuration.OrganizationScopeContext()
        .bindOrganization(ar.edu.utn.frc.tup.piv.llm.support.TestOrganization.ID)) {
      return service.status().providers().get(0);
    }
  }

  private void awaitFinished() {
    await().atMost(Duration.ofSeconds(60)).until(() -> !status().run().running());
  }

  private static String violationOf(Runnable action) {
    PolicyRuleViolation violation = catchThrowableOfType(PolicyRuleViolation.class, action::run);
    assertThat(violation).isNotNull();
    return violation.kind() + ":" + violation.code();
  }

  @Test
  void theStatusCountsWhatIsMissingPerSetAndEstimatesTheTimeWhenThereIsARate() {
    start(2.0);

    ResponsesStatus.ProviderStatus before = status();

    assertThat(before.provider()).isEqualTo(PROVIDER);
    assertThat(before.stored()).isZero();
    assertThat(before.missing().total()).isPositive();
    assertThat(before.missing().calibration()).isPositive();
    assertThat(before.missing().golden()).isPositive();
    assertThat(before.missing().oldest()).isNull();
    assertThat(before.pace().callsPerMinute()).isEqualTo(2.0);
    assertThat(before.pace().estimatedMinutes()).isEqualTo(before.missing().total() / 2.0);
    assertThat(before.run().running()).isFalse();
    assertThat(before.run().stoppedReason()).isNull();
  }

  @Test
  void withoutARateThereIsNoEstimate() {
    start(null);

    assertThat(status().pace().callsPerMinute()).isNull();
    assertThat(status().pace().estimatedMinutes()).isNull();
  }

  @Test
  void aConfirmedCompletionAsksOnlyForWhatIsMissingAndStoresEverything() {
    start(60_000.0);
    int missing = status().missing().total();

    service.complete(PROVIDER, CompletionScope.ALL, missing);
    awaitFinished();

    assertThat(fake.calls.get()).isEqualTo(missing);
    assertThat(status().missing().total()).isZero();
    assertThat(status().stored()).isEqualTo(missing);
    assertThat(status().missing().oldest()).isNotNull();
    assertThat(violationOf(() -> service.complete(PROVIDER, CompletionScope.ALL, 1)))
        .isEqualTo("INVALID:nothing_to_complete");
    assertThat(fake.calls.get()).isEqualTo(missing);
  }

  @Test
  void anUnconfirmedOrStaleNumberAndAnUnknownProviderAreRejectedBeforeAnyCall() {
    start(60_000.0);
    int missing = status().missing().total();

    PolicyRuleViolation stale = catchThrowableOfType(PolicyRuleViolation.class,
        () -> service.complete(PROVIDER, CompletionScope.ALL, missing - 1));

    assertThat(stale.kind()).isEqualTo(PolicyRuleViolation.Kind.CONFLICT);
    assertThat(stale.code()).isEqualTo("missing_calls_changed");
    assertThat(stale.extras()).containsEntry("missing_calls", missing);
    assertThat(violationOf(() -> service.complete("otro", CompletionScope.ALL, missing)))
        .isEqualTo("INVALID:provider_not_enabled");
    assertThat(fake.calls.get()).isZero();
  }

  @Test
  void aSingleSetIsCompletedWithoutTouchingTheOther() {
    start(60_000.0);
    int onlyCalibration = status().missing().calibration();

    service.complete(PROVIDER, CompletionScope.CALIBRATION, onlyCalibration);
    awaitFinished();

    assertThat(fake.calls.get()).isEqualTo(onlyCalibration);
    assertThat(status().missing().calibration()).isZero();
    assertThat(status().missing().golden()).isPositive();
  }

  @Test
  void aRateLimitStopsTheRunKeepsWhatWasStoredAndTheNextRunOnlyAsksForTheRest() {
    start(60_000.0);
    int missing = status().missing().total();
    fake.behaviour = n -> {
      if (n > 3) {
        throw new IllegalStateException("429 Too Many Requests");
      }
      return new ClassificationResult(0.5, false, "none", PROVIDER);
    };

    service.complete(PROVIDER, CompletionScope.ALL, missing);
    awaitFinished();

    assertThat(status().stored()).isEqualTo(3);
    assertThat(status().missing().total()).isEqualTo(missing - 3);
    assertThat(status().run().stoppedReason()).isEqualTo("RATE_LIMITED");

    fake.behaviour = n -> new ClassificationResult(0.5, false, "none", PROVIDER);
    int callsSoFar = fake.calls.get();
    service.complete(PROVIDER, CompletionScope.ALL, missing - 3);
    awaitFinished();

    assertThat(fake.calls.get() - callsSoFar).isEqualTo(missing - 3);
    assertThat(status().missing().total()).isZero();
    assertThat(status().run().stoppedReason()).isNull();
  }

  @Test
  void aProviderFailureStopsTheRunWithAnotherReason() {
    start(60_000.0);
    int missing = status().missing().total();
    fake.behaviour = n -> {
      throw new IllegalStateException("connection refused");
    };

    service.complete(PROVIDER, CompletionScope.ALL, missing);
    awaitFinished();

    assertThat(status().stored()).isZero();
    assertThat(status().run().stoppedReason()).isEqualTo("PROVIDER_DOWN");
  }

  @Test
  void whileOneRunIsGoingAnotherForTheSameProviderIsRefusedAndTheLockIsReleasedAtTheEnd() {
    start(60_000.0);
    int missing = status().missing().total();
    CountDownLatch release = new CountDownLatch(1);
    fake.behaviour = n -> {
      try {
        release.await();
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      return new ClassificationResult(0.5, false, "none", PROVIDER);
    };

    service.complete(PROVIDER, CompletionScope.ALL, missing);

    await().atMost(Duration.ofSeconds(10)).until(() -> status().run().running());
    assertThat(violationOf(() -> service.complete(PROVIDER, CompletionScope.ALL, missing)))
        .isEqualTo("CONFLICT:completion_in_progress");
    release.countDown();
    awaitFinished();

    assertThat(status().missing().total()).isZero();
    assertThat(lock.isHeld(PROVIDER)).isFalse();
  }
}
