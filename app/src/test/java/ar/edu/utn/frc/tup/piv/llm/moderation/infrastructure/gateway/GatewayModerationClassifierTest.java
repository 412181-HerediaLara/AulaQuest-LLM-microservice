package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.application.model.AiCallEntry;
import ar.edu.utn.frc.tup.piv.llm.application.model.AiDailyUsage;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiCallLogPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallCostCalculator;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallLogWriter;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.AiCallScope;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayBudget;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayExecutor;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayPolicy;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayProperties;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.GatewayUsageLog;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallDomain;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.BudgetExceededException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationQuotaExhaustedException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelTimeoutException;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ProviderUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier.Metered;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier.Usage;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientResponseException;

/** MOD-H08: un clasificador de moderación corriendo dentro del AI Gateway. */
class GatewayModerationClassifierTest {

  private static final UUID COURSE = UUID.fromString("c0a80101-0000-4000-8000-000000000001");
  private static final UUID USER = UUID.fromString("7b1d6c1e-4d7a-4f4e-9a55-0c2f1d3b8a10");
  private static final Duration TIMEOUT = Duration.ofMillis(500);
  private static final ClassificationRequest REQUEST =
      new ClassificationRequest("che boludo", List.of(), COURSE.toString(), "student");

  private final List<AiCallEntry> saved = new ArrayList<>();
  private final GatewayBudget budget = new GatewayBudget();
  private GatewayExecutor executor = executor(2);

  private GatewayExecutor executor(int breakerMinCalls) {
    GatewayProperties properties = new GatewayProperties();
    properties.getPricing().setUsdPer1kTokens(Map.of(
        ModerationGatewayProviders.GROQ_KEY, 0.0006,
        ModerationGatewayProviders.OPENAI_KEY, 0.0,
        "openai-compatible", 0.0006));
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
        null, new AiCallCostCalculator(properties, null, null), AiCallLogWriter.synchronous(port), null);
    GatewayPolicy policy =
        new GatewayPolicy(1, Duration.ZERO, breakerMinCalls, 50f, Duration.ofSeconds(30));
    return new GatewayExecutor(policy, budget, usageLog);
  }

  private GatewayModerationClassifier groq(Supplier<Metered> behavior, ModelFunction function) {
    return new GatewayModerationClassifier(
        new Stub("llama-guard", "openai/gpt-oss-safeguard-20b", behavior), executor, function, TIMEOUT);
  }

  private static Metered flagged(Usage usage) {
    return new Metered(ClassificationResult.block("THREAT", 1.0, "llama-guard"), usage);
  }

  @Test
  void successKeepsProviderIdAndRecordsUsageCostAndAttributionInTheCallersThread() {
    GatewayModerationClassifier classifier = groq(() -> flagged(new Usage(120, 30)), ModelFunction.SOCIAL_MODERATION);

    ClassificationResult result = AiCallScope.with(
        AiCallAttribution.lenient(AiCallDomain.MODERATION, COURSE.toString(), USER.toString()),
        () -> classifier.classify(REQUEST));

    assertThat(result.provider()).isEqualTo("llama-guard");
    assertThat(result.flagged()).isTrue();
    assertThat(classifier.providerId()).isEqualTo("llama-guard");
    assertThat(classifier.config()).contains(new ProviderConfig("llama-guard", "openai/gpt-oss-safeguard-20b", "fp"));
    assertThat(saved).hasSize(1);
    AiCallEntry entry = saved.get(0);
    assertThat(entry.call().function()).isEqualTo(ModelFunction.SOCIAL_MODERATION);
    assertThat(entry.call().provider()).isEqualTo("groq-moderation");
    assertThat(entry.call().model()).isEqualTo("openai/gpt-oss-safeguard-20b");
    assertThat(entry.attribution().domain()).isEqualTo(AiCallDomain.MODERATION);
    assertThat(entry.attribution().courseCohortId()).isEqualTo(COURSE);
    assertThat(entry.attribution().userId()).isEqualTo(USER);
    assertThat(entry.measure().inputTokens()).isEqualTo(120);
    assertThat(entry.measure().outputTokens()).isEqualTo(30);
    assertThat(entry.measure().outcome()).isEqualTo("OK");
    assertThat(entry.measure().costUsd()).isEqualByComparingTo(new BigDecimal("0.00009"));
    assertThat(budget.snapshot(ModelFunction.SOCIAL_MODERATION).calls()).isEqualTo(1);
  }

  // Los lotes del corpus corren sin alcance: igual se registran como moderación, sin curso.
  @Test
  void withoutACallerScopeTheCallIsRecordedAsModeration() {
    GatewayModerationClassifier classifier =
        groq(() -> flagged(new Usage(10, 2)), ModelFunction.SOCIAL_MODERATION_BATCH);

    classifier.classify(REQUEST);

    AiCallEntry entry = saved.get(0);
    assertThat(entry.attribution().domain()).isEqualTo(AiCallDomain.MODERATION);
    assertThat(entry.attribution().courseCohortId()).isNull();
  }

  @Test
  void aProviderThatReportsNoTokensIsChargedTheEstimatedInput() {
    GatewayModerationClassifier classifier = new GatewayModerationClassifier(
        new Stub("omni-moderation", "omni-moderation-latest",
            () -> new Metered(ClassificationResult.allow("omni-moderation"), null)),
        executor, ModelFunction.SOCIAL_MODERATION, TIMEOUT);

    classifier.classify(REQUEST);

    AiCallEntry entry = saved.get(0);
    assertThat(entry.call().provider()).isEqualTo("openai-moderation");
    assertThat(entry.measure().inputTokens()).isPositive();
    assertThat(entry.measure().outputTokens()).isZero();
  }

  @Test
  void aClassifierThatIsNotMeteredStillRunsInsideTheGateway() {
    ModerationClassifierPort plain = new ModerationClassifierPort() {
      @Override
      public ClassificationResult classify(ClassificationRequest request) {
        return ClassificationResult.allow("plain");
      }

      @Override
      public String providerId() {
        return "plain";
      }
    };
    GatewayModerationClassifier classifier =
        new GatewayModerationClassifier(plain, executor, ModelFunction.SOCIAL_MODERATION_BATCH, TIMEOUT);

    assertThat(classifier.classify(REQUEST).flagged()).isFalse();
    assertThat(classifier.config()).isEmpty();

    AiCallEntry entry = saved.get(0);
    assertThat(entry.call().function()).isEqualTo(ModelFunction.SOCIAL_MODERATION_BATCH);
    assertThat(entry.call().provider()).isEqualTo("plain-moderation-batch");
    assertThat(entry.call().model()).isEqualTo("plain");
  }

  @Test
  void aServerErrorPropagatesAsAFailureTheRouterFallsBackOn() {
    GatewayModerationClassifier classifier = groq(() -> {
      throw new RestClientResponseException("boom", 503, "Service Unavailable", null, null, null);
    }, ModelFunction.SOCIAL_MODERATION);

    assertThatThrownBy(() -> classifier.classify(REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llama-guard")
        .hasMessageNotContaining("boludo");

    assertThat(saved.get(0).measure().outcome()).isEqualTo("PROVIDER_ERROR");
  }

  @Test
  void aBrokenVerdictIsATransientFailureAndCountsAgainstTheBreaker() {
    GatewayModerationClassifier classifier = groq(() -> {
      throw new IllegalStateException("llama-guard returned an unrecognised verdict");
    }, ModelFunction.SOCIAL_MODERATION);

    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> classifier.classify(REQUEST)).isInstanceOf(IllegalStateException.class);
    }

    assertThat(executor.breakerState("groq-moderation")).contains(io.github.resilience4j.circuitbreaker.CircuitBreaker.State.OPEN);
  }

  @Test
  void aSlowProviderTimesOutWithModelTimeoutException() {
    GatewayModerationClassifier classifier = new GatewayModerationClassifier(
        new Stub("llama-guard", "m", () -> {
          sleep(5000);
          return flagged(null);
        }),
        executor, ModelFunction.SOCIAL_MODERATION, Duration.ofMillis(50));

    assertThatThrownBy(() -> classifier.classify(REQUEST)).isInstanceOf(ModelTimeoutException.class);

    assertThat(saved.get(0).measure().outcome()).isEqualTo("TIMEOUT");
  }

  @Test
  void anExhaustedBudgetStopsTheCallBeforeReachingTheProvider() {
    budget.setLimit(ModelFunction.SOCIAL_MODERATION, new GatewayBudget.Limit(1, BigDecimal.TEN));
    AtomicInteger calls = new AtomicInteger();
    GatewayModerationClassifier classifier = groq(() -> {
      calls.incrementAndGet();
      return flagged(null);
    }, ModelFunction.SOCIAL_MODERATION);
    classifier.classify(REQUEST);

    // Sin cuota sale como señal propia de moderación: el Round Robin la toma como IA fuera de servicio.
    assertThatThrownBy(() -> classifier.classify(REQUEST))
        .isInstanceOf(ModerationQuotaExhaustedException.class)
        .hasCauseInstanceOf(BudgetExceededException.class);

    assertThat(calls).hasValue(1);
    assertThat(saved.get(1).measure().outcome()).isEqualTo("BUDGET_EXCEEDED");
  }

  @Test
  void liveAndBatchBudgetsAreIndependent() {
    budget.setLimit(ModelFunction.SOCIAL_MODERATION, new GatewayBudget.Limit(1, BigDecimal.TEN));
    GatewayModerationClassifier live = groq(() -> flagged(null), ModelFunction.SOCIAL_MODERATION);
    GatewayModerationClassifier batch = groq(() -> flagged(null), ModelFunction.SOCIAL_MODERATION_BATCH);
    live.classify(REQUEST);

    assertThatThrownBy(() -> live.classify(REQUEST)).isInstanceOf(ModerationQuotaExhaustedException.class);
    assertThat(batch.classify(REQUEST).flagged()).isTrue();
  }

  @Test
  void anOpenBreakerRejectsTheCallWithoutReachingTheProvider() {
    AtomicInteger calls = new AtomicInteger();
    GatewayModerationClassifier classifier = groq(() -> {
      calls.incrementAndGet();
      throw new IllegalStateException("down");
    }, ModelFunction.SOCIAL_MODERATION);
    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> classifier.classify(REQUEST)).isInstanceOf(IllegalStateException.class);
    }
    int callsWhenOpened = calls.get();

    assertThatThrownBy(() -> classifier.classify(REQUEST)).isInstanceOf(ProviderUnavailableException.class);

    assertThat(calls).hasValue(callsWhenOpened);
    assertThat(saved.get(saved.size() - 1).measure().outcome()).isEqualTo("BREAKER_OPEN");
  }

  @Test
  void theModerationBreakerAndTheTutorBreakerAreIndependent() {
    GatewayModerationClassifier classifier = groq(() -> {
      throw new IllegalStateException("down");
    }, ModelFunction.SOCIAL_MODERATION);
    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> classifier.classify(REQUEST)).isInstanceOf(IllegalStateException.class);
    }
    assertThat(executor.breakerState("groq-moderation")).isPresent();

    String tutorAnswer = executor.run(new GatewayExecutor.Spec<>(
        new GatewayExecutor.Target(ModelFunction.TUTOR, "openai-compatible", "gpt"),
        new GatewayExecutor.Execution<>(10, TIMEOUT,
            new GatewayExecutor.Callbacks<String>(() -> "ok", null, text -> { })),
        new GatewayExecutor.FailurePolicy("t", "f", ModelTimeoutException::new, false)));

    assertThat(tutorAnswer).isEqualTo("ok");
    assertThat(executor.breakerState("openai-compatible"))
        .contains(io.github.resilience4j.circuitbreaker.CircuitBreaker.State.CLOSED);
  }

  private static void sleep(long millis) {
    try {
      Thread.sleep(millis);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }

  /** Clasificador real simulado: responde lo que diga el comportamiento. */
  private record Stub(String id, String model, Supplier<Metered> behavior) implements MeteredClassifier {
    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      return classifyMetered(request).result();
    }

    @Override
    public Metered classifyMetered(ClassificationRequest request) {
      return behavior.get();
    }

    @Override
    public String providerId() {
      return id;
    }

    @Override
    public Optional<ProviderConfig> config() {
      return Optional.of(new ProviderConfig(id, model, "fp"));
    }
  }
}
