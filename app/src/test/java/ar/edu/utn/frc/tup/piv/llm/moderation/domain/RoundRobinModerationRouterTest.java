package ar.edu.utn.frc.tup.piv.llm.moderation.domain;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationAvailabilityPort;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H04-03: el router Round Robin reparte por turnos, salta proveedores no disponibles (breaker
 * abierto), hace como máximo 2 intentos y con todos caídos no llama a nadie (CA1-CA4, CA6).
 */
class RoundRobinModerationRouterTest {

  /** Política de prueba: safeguard decide por categoría; el resto, por umbrales por defecto. */
  private static final SeverityClassifier POLICY =
      new SeverityClassifier(
          Map.of(), Map.of("llama-guard", Map.of("THREAT", ModerationSeverity.ALTA)));

  private static final ClassificationRequest REQ =
      new ClassificationRequest("sos un pelotudo", List.of(), "curso-42", "student");

  @Test
  void aRouterFromASourceFollowsTheCandidatesOfEachCall() {
    CountingClassifier first = new CountingClassifier("llama-guard");
    CountingClassifier second = new CountingClassifier("omni");
    java.util.concurrent.atomic.AtomicReference<List<ModerationClassifierCandidate>> current =
        new java.util.concurrent.atomic.AtomicReference<>(null);
    RoundRobinModerationRouter router = RoundRobinModerationRouter.fromSource(
        current::get, allAvailable(), POLICY, RoundRobinModerationRouter.DEFAULT_MAX_ATTEMPTS,
        ModerationRoutingMode.PRIORITY);

    assertThat(router.candidateCount()).isZero();
    assertThat(router.classify(REQ)).isEmpty();
    current.set(List.of(candidate("llama-guard", first)));
    assertThat(router.classify(REQ)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("llama-guard"));
    current.set(List.of(candidate("omni", second), candidate("llama-guard", first)));
    assertThat(router.classify(REQ)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("omni"));

    assertThat(router.candidateCount()).isEqualTo(2);
    assertThat(router.mode()).isEqualTo(ModerationRoutingMode.PRIORITY);
    assertThat(first.calls.get()).isEqualTo(1);
  }

  @Test
  void aRouterNeedsASource() {
    org.assertj.core.api.Assertions.assertThatThrownBy(() -> RoundRobinModerationRouter.fromSource(
            null, allAvailable(), POLICY, 1, null))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void distributesCallsEvenlyAcrossAvailableProviders() {
    CountingClassifier omni = new CountingClassifier("omni");
    CountingClassifier llama = new CountingClassifier("llama_guard");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", omni), candidate("llama_guard", llama)),
        allAvailable(), POLICY);

    for (int i = 0; i < 8; i++) {
      router.classify(REQ);
    }

    assertThat(omni.calls.get()).isEqualTo(4);
    assertThat(llama.calls.get()).isEqualTo(4);
  }

  @Test
  void fallsBackToNextProviderWhenTurnProviderFails() {
    FailingClassifier omni = new FailingClassifier("omni");
    CountingClassifier llama = new CountingClassifier("llama_guard");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", omni), candidate("llama_guard", llama)),
        allAvailable(), POLICY);

    Optional<ProviderVerdict> result = router.classify(REQ);

    assertThat(result).isPresent();
    assertThat(omni.calls.get()).isEqualTo(1);
    assertThat(llama.calls.get()).isEqualTo(1);
    assertThat(result.get().provider()).isEqualTo("llama_guard");
  }

  @Test
  void skipsProviderWithOpenBreakerWithoutCallingIt() {
    CountingClassifier omni = new CountingClassifier("omni");
    CountingClassifier llama = new CountingClassifier("llama_guard");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", omni), candidate("llama_guard", llama)),
        availableSet(Set.of("llama_guard")), POLICY);

    // Aunque el turno (0) sea omni, está caído: se saltea sin llamarlo.
    for (int i = 0; i < 4; i++) {
      router.classify(REQ);
    }

    assertThat(omni.calls.get()).isZero();
    assertThat(llama.calls.get()).isEqualTo(4);
  }

  @Test
  void returnsEmptyAndMakesZeroCallsWhenAllBreakersOpen() {
    CountingClassifier omni = new CountingClassifier("omni");
    CountingClassifier llama = new CountingClassifier("llama_guard");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", omni), candidate("llama_guard", llama)),
        availableSet(Set.of()), POLICY);

    Optional<ProviderVerdict> result = router.classify(REQ);

    assertThat(result).isEmpty();
    assertThat(omni.calls.get()).isZero();
    assertThat(llama.calls.get()).isZero();
  }

  @Test
  void neverMakesMoreThanTwoAttempts() {
    FailingClassifier omni = new FailingClassifier("omni");
    FailingClassifier llama = new FailingClassifier("llama_guard");
    FailingClassifier perspective = new FailingClassifier("perspective");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(
            candidate("omni", omni),
            candidate("llama_guard", llama),
            candidate("perspective", perspective)),
        allAvailable(), POLICY);

    Optional<ProviderVerdict> result = router.classify(REQ);

    assertThat(result).isEmpty();
    assertThat(omni.calls.get() + llama.calls.get() + perspective.calls.get())
        .isLessThanOrEqualTo(2);
  }

  @Test
  void returnsEmptyWhenNoCandidatesConfigured() {
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(List.of(), allAvailable(), POLICY);
    assertThat(router.classify(REQ)).isEmpty();
  }

  @Test
  void balancesDistributionUnderConcurrency() throws InterruptedException {
    int threads = 50;
    int perThread = 20;
    CountingClassifier omni = new CountingClassifier("omni");
    CountingClassifier llama = new CountingClassifier("llama_guard");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", omni), candidate("llama_guard", llama)),
        allAvailable(), POLICY);

    ExecutorService pool = Executors.newFixedThreadPool(threads);
    CountDownLatch ready = new CountDownLatch(threads);
    CountDownLatch start = new CountDownLatch(1);
    CountDownLatch done = new CountDownLatch(threads);
    for (int t = 0; t < threads; t++) {
      pool.submit(() -> {
        ready.countDown();
        try {
          start.await();
          for (int i = 0; i < perThread; i++) {
            router.classify(REQ);
          }
        } catch (InterruptedException e) {
          Thread.currentThread().interrupt();
        } finally {
          done.countDown();
        }
      });
    }
    ready.await(5, TimeUnit.SECONDS);
    start.countDown();
    done.await(10, TimeUnit.SECONDS);
    pool.shutdown();

    int total = threads * perThread;
    assertThat(omni.calls.get() + llama.calls.get()).isEqualTo(total);
    assertThat(Math.abs(omni.calls.get() - llama.calls.get())).isLessThanOrEqualTo(1);
  }

  /** H05-05: in PRIORITY the first provider answers every candidate; the second one is only a fallback. */
  @Test
  void priorityAlwaysAsksTheFirstProvider() {
    CountingClassifier safeguard = new CountingClassifier("llama-guard");
    CountingClassifier omni = new CountingClassifier("omni");
    RoundRobinModerationRouter router = priority(
        List.of(candidate("llama-guard", safeguard), candidate("omni", omni)), allAvailable());

    for (int i = 0; i < 8; i++) {
      assertThat(router.classify(REQ)).get().extracting(ProviderVerdict::provider).isEqualTo("llama-guard");
    }

    assertThat(safeguard.calls.get()).isEqualTo(8);
    assertThat(omni.calls.get()).isZero();
    assertThat(router.mode()).isEqualTo(ModerationRoutingMode.PRIORITY);
  }

  @Test
  void priorityFallsBackToTheSecondWhenTheFirstFailsOrItsBreakerIsOpen() {
    FailingClassifier failing = new FailingClassifier("llama-guard");
    CountingClassifier omni = new CountingClassifier("omni");
    assertThat(priority(List.of(candidate("llama-guard", failing), candidate("omni", omni)), allAvailable())
        .classify(REQ)).get()
        .extracting(ProviderVerdict::provider).isEqualTo("omni");

    CountingClassifier skipped = new CountingClassifier("llama-guard");
    assertThat(priority(List.of(candidate("llama-guard", skipped), candidate("omni", omni)),
        availableSet(Set.of("omni"))).classify(REQ)).get()
        .extracting(ProviderVerdict::provider).isEqualTo("omni");
    assertThat(skipped.calls.get()).isZero();
  }

  @Test
  void returnsTheVerdictWithTheSeverityOfThePolicy() {
    ModerationClassifierPortStub threat = request -> ClassificationResult.block("THREAT", 1.0, "llama-guard");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("llama-guard", threat)), allAvailable(), POLICY);

    assertThat(router.classify(REQ))
        .contains(new ProviderVerdict(ModerationSeverity.ALTA, "THREAT", 1.0, "llama-guard"));
  }

  @Test
  void priorityIsEmptyWhenBothFailAndANullModeKeepsTheTurns() {
    assertThat(priority(List.of(candidate("llama-guard", new FailingClassifier("llama-guard")),
        candidate("omni", new FailingClassifier("omni"))), allAvailable()).classify(REQ)).isEmpty();
    assertThat(new RoundRobinModerationRouter(List.of(), allAvailable(), POLICY, 2, null).mode())
        .isEqualTo(ModerationRoutingMode.ROUND_ROBIN);
    assertThat(new RoundRobinModerationRouter(List.of(), allAvailable(), POLICY).mode())
        .isEqualTo(ModerationRoutingMode.ROUND_ROBIN);
  }

  private static RoundRobinModerationRouter priority(
      List<ModerationClassifierCandidate> candidates, ModerationAvailabilityPort availability) {
    return new RoundRobinModerationRouter(
        candidates,
        availability,
        POLICY,
        RoundRobinModerationRouter.DEFAULT_MAX_ATTEMPTS,
        ModerationRoutingMode.PRIORITY);
  }

  @Test
  void validatesAvailabilityAndCandidateAreRequired() {
    assertThat(org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new RoundRobinModerationRouter(
            List.of(candidate("omni", new CountingClassifier("omni"))), null, POLICY)))
        .isNotNull();
    assertThat(org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new RoundRobinModerationRouter(List.of(), allAvailable(), null)))
        .isNotNull();
    assertThat(org.junit.jupiter.api.Assertions.assertThrows(
        IllegalArgumentException.class,
        () -> new ModerationClassifierCandidate("omni", null)))
        .isNotNull();
  }

  @Test
  void everyBreakerOpenIsNotOutOfService() {
    // Un breaker se abre por errores pasajeros: no alcanza para publicar sin IA (revisión PR #285).
    CountingClassifier omni = new CountingClassifier("omni");
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", omni)), availableSet(Set.of()), POLICY);

    RoundRobinModerationRouter.Routing routing = router.route(REQ);

    assertThat(routing).isEqualTo(RoundRobinModerationRouter.Routing.UNANSWERED);
    assertThat(omni.calls.get()).isZero();
  }

  @Test
  void withoutQuotaOnTheOnlyProviderLeftTheAiIsOutOfService() {
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", new CountingClassifier("omni")),
            candidate("llama-guard", request -> { throw new ModerationQuotaExhaustedException(null); })),
        availableSet(Set.of("llama-guard")), POLICY);

    assertThat(router.route(REQ)).isEqualTo(RoundRobinModerationRouter.Routing.OUT_OF_SERVICE);
  }

  @Test
  void withoutQuotaOnEveryProviderTheAiIsOutOfService() {
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", request -> { throw new ModerationQuotaExhaustedException(null); }),
            candidate("llama-guard", request -> { throw new ModerationQuotaExhaustedException(null); })),
        allAvailable(), POLICY);

    assertThat(router.route(REQ).outOfService()).isTrue();
    assertThat(router.classify(REQ)).isEmpty();
  }

  @Test
  void aProviderThatFailsForAnyOtherReasonIsOnlyABlip() {
    RoundRobinModerationRouter router = new RoundRobinModerationRouter(
        List.of(candidate("omni", new FailingClassifier("omni")),
            candidate("llama-guard", request -> { throw new ModerationQuotaExhaustedException(null); })),
        allAvailable(), POLICY, 2, ModerationRoutingMode.PRIORITY);

    RoundRobinModerationRouter.Routing routing = router.route(REQ);

    assertThat(routing.verdict()).isNull();
    assertThat(routing.outOfService()).isFalse();
  }

  @Test
  void withoutCandidatesItFailsOnTheSafeSideAndAnAnswerIsNotOutOfService() {
    // Sin candidatos es un error de configuración: PENDING, nunca publicar (revisión PR #285).
    RoundRobinModerationRouter none = new RoundRobinModerationRouter(List.of(), allAvailable(), POLICY);
    RoundRobinModerationRouter answering = new RoundRobinModerationRouter(
        List.of(candidate("omni", new CountingClassifier("omni"))), allAvailable(), POLICY);

    assertThat(none.route(REQ)).isEqualTo(RoundRobinModerationRouter.Routing.UNANSWERED);
    assertThat(answering.route(REQ).outOfService()).isFalse();
    assertThat(answering.route(REQ).verdict().provider()).isEqualTo("omni");
  }

  private static ModerationClassifierCandidate candidate(String provider, ModerationClassifierPortStub classifier) {
    return new ModerationClassifierCandidate(provider, classifier);
  }

  private static ModerationAvailabilityPort allAvailable() {
    return provider -> true;
  }

  private static ModerationAvailabilityPort availableSet(Set<String> available) {
    return available::contains;
  }

  /** Stub mínimo para contar llamadas y devolver un resultado del provider dado. */
  private interface ModerationClassifierPortStub extends ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort {
  }

  private static class CountingClassifier implements ModerationClassifierPortStub {
    final String provider;
    final AtomicInteger calls = new AtomicInteger();

    CountingClassifier(String provider) {
      this.provider = provider;
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      calls.incrementAndGet();
      return ClassificationResult.allow(provider);
    }
  }

  private static class FailingClassifier implements ModerationClassifierPortStub {
    final String provider;
    final AtomicInteger calls = new AtomicInteger();

    FailingClassifier(String provider) {
      this.provider = provider;
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      calls.incrementAndGet();
      throw new RuntimeException("provider down: " + provider);
    }
  }
}