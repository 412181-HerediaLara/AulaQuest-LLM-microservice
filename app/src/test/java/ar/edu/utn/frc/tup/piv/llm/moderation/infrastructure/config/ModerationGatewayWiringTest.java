package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayClassifiers;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.GatewayModerationAvailability;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway.ModerationGatewayFactory;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;

/** MOD-H08: los routers del Round Robin con los clasificadores dentro del AI Gateway. */
class ModerationGatewayWiringTest {

  private static final SeverityClassifier POLICY = new SeverityClassifier(Map.of());
  private static final ClassificationRequest REQUEST =
      new ClassificationRequest("che boludo", List.of(), "curso", "student");

  private final List<AiCallEntry> saved = new ArrayList<>();
  private final GatewayExecutor executor = executor();
  private final GatewayModerationAvailability availability = new GatewayModerationAvailability(executor, null);
  private final ModerationGatewayFactory gateway = new ModerationGatewayFactory(executor, availability, 300, 10_000);
  private final ModerationRoutingProperties routing = new ModerationRoutingProperties();
  private final ModerationRoundRobinConfig config = new ModerationRoundRobinConfig(POLICY);

  private GatewayExecutor executor() {
    AiCallLogPort port = new AiCallLogPort() {
      @Override
      public void save(AiCallEntry entry) {
        saved.add(entry);
      }

      @Override
      public List<AiDailyUsage> successfulUsageSince(Instant since) {
        return List.of();
      }
    };
    GatewayUsageLog usageLog = new GatewayUsageLog(
        null, new AiCallCostCalculator(new GatewayProperties(), null, null), AiCallLogWriter.synchronous(port), null);
    return new GatewayExecutor(
        new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(30)), new GatewayBudget(), usageLog);
  }

  @SuppressWarnings("unchecked")
  private static ObjectProvider<ReplayClassifiers> replay(ReplayClassifiers recorded) {
    ObjectProvider<ReplayClassifiers> provider = mock(ObjectProvider.class);
    when(provider.getIfAvailable()).thenReturn(recorded);
    return provider;
  }

  private RoundRobinModerationRouter live(List<ModerationClassifierPort> classifiers, ReplayClassifiers recorded) {
    return config.gatewayModerationRouter(classifiers, gateway, routing, replay(recorded));
  }

  private RoundRobinModerationRouter worker(
      List<ModerationClassifierPort> classifiers, long workerTimeoutMs) {
    return config.gatewayModerationWorkerRouter(
        classifiers, gateway, routing, workerTimeoutMs, replay(null));
  }

  @Test
  void aFailingSafeguardFallsOverToOmniAndItsBreakerOpensInTheGatewayNotInTheModerationBreaker() {
    AtomicInteger safeguardCalls = new AtomicInteger();
    var safeguard = new Fake("llama-guard", () -> {
      safeguardCalls.incrementAndGet();
      throw new IllegalStateException("429");
    });
    var omni = new Fake("omni-moderation", () -> ClassificationResult.allow("omni-moderation"));
    var router = live(List.of(omni, safeguard), null);

    for (int i = 0; i < 2; i++) {
      assertThat(router.classify(REQUEST)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("omni-moderation"));
    }
    assertThat(safeguardCalls).hasValue(2);
    assertThat(executor.breakerState("groq-moderation")).contains(CircuitBreaker.State.OPEN);
    assertThat(availability.isAvailable("llama-guard")).isFalse();

    // Con el breaker abierto el router lo salta sin intentar la llamada.
    assertThat(router.classify(REQUEST)).isPresent();
    assertThat(safeguardCalls).hasValue(2);
    assertThat(saved).noneMatch(entry -> entry.call().function() != ModelFunction.SOCIAL_MODERATION);
    assertThat(saved).extracting(entry -> entry.call().provider())
        .contains("groq-moderation", "openai-moderation");
  }

  @Test
  void theLiveRouterUsesTheProviderTimeoutAndTheWorkerRouterTheQueueTimeout() {
    routing.setCallTimeoutMs(Map.of("llama-guard", 50L));
    var slowSafeguard = new Fake("llama-guard", () -> {
      sleep(1000);
      return ClassificationResult.block("THREAT", 1.0, "llama-guard");
    });
    var omni = new Fake("omni-moderation", () -> ClassificationResult.allow("omni-moderation"));

    var liveVerdict = live(List.of(slowSafeguard, omni), null).classify(REQUEST);
    var workerVerdict = worker(List.of(slowSafeguard, omni), 3000).classify(REQUEST);

    assertThat(liveVerdict).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("omni-moderation"));
    assertThat(workerVerdict).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("llama-guard"));
  }

  @Test
  void anExhaustedBudgetMakesTheRouterFallBackToTheNextProvider() {
    var exhausted = new Fake("llama-guard", () -> ClassificationResult.allow("llama-guard"));
    var omni = new Fake("omni-moderation", () -> ClassificationResult.allow("omni-moderation"));
    GatewayBudget budget = new GatewayBudget();
    budget.setLimit(ModelFunction.SOCIAL_MODERATION, new GatewayBudget.Limit(1, java.math.BigDecimal.TEN));
    GatewayExecutor limited = new GatewayExecutor(
        new GatewayPolicy(1, Duration.ZERO, 5, 50f, Duration.ofSeconds(30)), budget, new GatewayUsageLog());
    var router = config.gatewayModerationRouter(
        List.of(exhausted, omni),
        new ModerationGatewayFactory(limited, new GatewayModerationAvailability(limited, null), 300, 10_000),
        routing,
        replay(null));

    router.classify(REQUEST);

    assertThat(router.classify(REQUEST)).isEmpty();
    assertThat(router.route(REQUEST).outOfService()).as("sin cuota la IA queda fuera de servicio").isTrue();
  }

  @Test
  void recordedClassifiersOfTheFakeProfileNeverGoThroughTheGateway() {
    ReplayClassifiers recorded = mock(ReplayClassifiers.class);
    when(recorded.all()).thenReturn(List.of(new Fake("llama-guard", () -> ClassificationResult.allow("llama-guard"))));

    var verdict = live(List.of(), recorded).classify(REQUEST);

    assertThat(verdict).isPresent();
    assertThat(saved).isEmpty();
    assertThat(executor.breakerState("groq-moderation")).isEmpty();
  }

  @Test
  void batchProvidersRunAsTheBatchFunctionAndKeepTheirConfigForTheCachedAnswers() {
    @SuppressWarnings("unchecked")
    ObjectProvider<ModerationClassifierPort> beans = mock(ObjectProvider.class);
    var safeguard = new Fake("llama-guard", () -> ClassificationResult.allow("llama-guard"));
    when(beans.stream()).thenAnswer(call -> List.<ModerationClassifierPort>of(safeguard).stream());

    var withGateway = new ModerationProvidersAdapter(beans, routing, gateway);
    var direct = new ModerationProvidersAdapter(beans, routing);

    ModerationClassifierPort batch = withGateway.cacheable().get(0);
    assertThat(batch.providerId()).isEqualTo("llama-guard");
    assertThat(batch.config()).isPresent();
    batch.classify(REQUEST);
    assertThat(saved).singleElement().satisfies(entry -> {
      assertThat(entry.call().function()).isEqualTo(ModelFunction.SOCIAL_MODERATION_BATCH);
      assertThat(entry.call().provider()).isEqualTo("groq-moderation-batch");
    });
    assertThat(direct.cacheable().get(0)).isSameAs(safeguard);
    assertThat(withGateway.deciding()).containsExactly("llama-guard");
  }

  @Test
  void theRoutersFollowTheAssignmentAndFallBackToTheConfigurationWithoutIt() {
    var configuredOmni = new Fake("omni-moderation", () -> ClassificationResult.allow("omni-moderation"));
    var assignedSafeguard = new Fake("llama-guard", () -> ClassificationResult.block("THREAT", 1.0, "llama-guard"));
    java.util.concurrent.atomic.AtomicReference<Optional<List<ModerationClassifierPort>>> assignment =
        new java.util.concurrent.atomic.AtomicReference<>(Optional.empty());
    var source = ModerationClassifierSource.of(List.of(configuredOmni), routing, assignment::get);
    var live = config.assignedModerationRouter(source, gateway, routing, replay(null));
    var queue = config.assignedModerationWorkerRouter(source, gateway, routing, 3000, replay(null));

    assertThat(live.classify(REQUEST)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("omni-moderation"));
    assignment.set(Optional.of(List.of(assignedSafeguard)));
    assertThat(live.classify(REQUEST)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("llama-guard"));
    assertThat(queue.classify(REQUEST)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("llama-guard"));
    assertThat(source.order()).containsExactly("llama-guard");
    assignment.set(Optional.empty());
    assertThat(live.classify(REQUEST)).hasValueSatisfying(v -> assertThat(v.provider()).isEqualTo("omni-moderation"));

    assertThat(saved).extracting(entry -> entry.call().function()).containsExactly(
        ModelFunction.SOCIAL_MODERATION, ModelFunction.SOCIAL_MODERATION, ModelFunction.SOCIAL_MODERATION_QUEUE,
        ModelFunction.SOCIAL_MODERATION);
  }

  @Test
  void theWrappedCandidatesAreReusedWhileTheAssignmentDoesNotChange() {
    var safeguard = new Fake("llama-guard", () -> ClassificationResult.allow("llama-guard"));
    List<ModerationClassifierPort> assignedList = List.of(safeguard);
    AtomicInteger wraps = new AtomicInteger();
    var candidates = new WrappedCandidates(() -> assignedList, c -> {
      wraps.incrementAndGet();
      return c;
    });

    var first = candidates.get();

    assertThat(candidates.get()).isSameAs(first);
    assertThat(wraps).hasValue(1);
  }

  @Test
  void batchProvidersFollowTheAssignmentToo() {
    var configured = new Fake("omni-moderation", () -> ClassificationResult.allow("omni-moderation"));
    var assignedSafeguard = new Fake("llama-guard", () -> ClassificationResult.allow("llama-guard"));
    var source = ModerationClassifierSource.of(
        List.of(configured), routing, () -> Optional.of(List.of(assignedSafeguard)));

    var providers = new ModerationProvidersAdapter(source, routing, gateway);

    assertThat(providers.cacheable()).extracting(ModerationClassifierPort::providerId).containsExactly("llama-guard");
    assertThat(providers.deciding()).containsExactly("llama-guard");
  }

  @Test
  void theQueueRouterUsesItsOwnBudget() {
    GatewayBudget budget = new GatewayBudget();
    budget.setLimit(ModelFunction.SOCIAL_MODERATION, new GatewayBudget.Limit(1, java.math.BigDecimal.TEN));
    GatewayExecutor limited = new GatewayExecutor(
        new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(30)), budget, new GatewayUsageLog());
    var factory = new ModerationGatewayFactory(limited, new GatewayModerationAvailability(limited, null), 300, 10_000);
    var classifier = new Fake("llama-guard", () -> ClassificationResult.allow("llama-guard"));
    var chat = factory.live(classifier, null);
    var queue = factory.queue(classifier, 3000);
    chat.classify(REQUEST);

    assertThatThrownBy(() -> chat.classify(REQUEST))
        .isInstanceOf(ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationQuotaExhaustedException.class)
        .hasCauseInstanceOf(BudgetExceededException.class);

    assertThat(queue.classify(REQUEST).flagged()).isFalse();
    assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION_QUEUE).calls()).isEqualTo(1);
    assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION).calls()).isEqualTo(1);
  }

  @Test
  void aFailingQueueProviderOpensOnlyTheQueueBreaker() {
    GatewayExecutor strict = new GatewayExecutor(
        new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(30)), new GatewayBudget(),
        new GatewayUsageLog());
    var availability = new GatewayModerationAvailability(strict, null);
    var factory = new ModerationGatewayFactory(strict, availability, 300, 10_000);
    var failing = new Fake("llama-guard", () -> {
      throw new IllegalStateException("503");
    });
    var queue = factory.queue(failing, 3000);

    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> queue.classify(REQUEST)).isInstanceOf(RuntimeException.class);
    }

    assertThat(factory.queueAvailability().isAvailable("llama-guard")).isFalse();
    assertThat(availability.isAvailable("llama-guard")).isTrue();
    assertThat(strict.breakerState("groq-moderation")).isEmpty();
  }

  @Test
  void aFailingBatchProviderDoesNotOpenTheChatBreaker() {
    var failing = new Fake("llama-guard", () -> {
      throw new IllegalStateException("429");
    });
    var batch = gateway.batch(failing);
    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> batch.classify(REQUEST)).isInstanceOf(IllegalStateException.class);
    }

    assertThat(executor.breakerState("groq-moderation-batch")).contains(CircuitBreaker.State.OPEN);
    assertThat(availability.isAvailable("llama-guard")).isTrue();
    assertThat(executor.breakerState("groq-moderation")).isEmpty();
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** Clasificador real simulado. */
  @Test
  void batchLeavesNonMeteredClassifiersOutOfTheGateway() {
    @SuppressWarnings("unchecked")
    ObjectProvider<ModerationClassifierPort> beans = mock(ObjectProvider.class);
    ModerationClassifierPort demo = mock(ModerationClassifierPort.class);
    when(demo.providerId()).thenReturn("llama-guard");
    when(demo.config()).thenReturn(Optional.of(new ProviderConfig("llama-guard", "model", "fp")));
    when(beans.stream()).thenAnswer(call -> List.of(demo).stream());

    var withGateway = new ModerationProvidersAdapter(beans, routing, gateway);

    assertThat(withGateway.cacheable().get(0)).isSameAs(demo);
    assertThat(saved).isEmpty();
  }

  private record Fake(String id, Supplier<ClassificationResult> behavior) implements MeteredClassifier {
    @Override
    public Metered classifyMetered(ClassificationRequest request) {
      return new Metered(behavior.get(), null);
    }

    @Override
    public String providerId() {
      return id;
    }

    @Override
    public Optional<ProviderConfig> config() {
      return Optional.of(new ProviderConfig(id, "model", "fp"));
    }
  }
}
