package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationRoutingMode;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayAnswers;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ReplayClassifiers;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.BreakerWrappedClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * H05-05: el {@link ModerationRoundRobinConfig} asigna a cada clasificador el provider que reporta
 * su adapter, para que coincida con las claves de severidad del YAML (omni-moderation, llama-guard),
 * y envuelve cada clasificador con el breaker (H04-04 fix).
 */
class ModerationRoundRobinConfigTest {

  /** Política de prueba: umbrales por defecto, sin categorías. */
  private static final SeverityClassifier POLICY = new SeverityClassifier(java.util.Map.of());

  @Test
  void adaptersReportTheProviderIdUsedAsSeverityKey() {
    assertThat(new OpenAiModerationAdapter("http://127.0.0.1:1", "", "m", 300).providerId())
        .isEqualTo("omni-moderation");
    assertThat(new GroqSafeguardAdapter("http://127.0.0.1:1", "k", "m", 300).providerId())
        .isEqualTo("llama-guard");
  }

  @Test
  void unknownClassifierFallsBackToSimpleNameAndTheWrapperKeepsTheId() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 2, 50, 30000, new SimpleMeterRegistry());

    assertThat(new CustomClassifier().providerId()).isEqualTo("customclassifier");
    assertThat(new BreakerWrappedClassifier("x", new CustomClassifier(), resilience).providerId())
        .isEqualTo("x");
  }

  @Test
  void routerWrapsClassifiersSoBreakerOpensAfterFailures() {
    ModerationRoundRobinConfig config = new ModerationRoundRobinConfig(POLICY);
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 2, 50, 30000, new SimpleMeterRegistry());

    // Un clasificador que siempre falla: con minimum-calls=2 el breaker debe abrirse.
    var router = config.moderationRouter(List.of(new CustomClassifier()), resilience);

    var request = new ClassificationRequest("x", List.of(), "curso", "student");
    for (int i = 0; i < 2; i++) {
      router.classify(request);
    }

    assertThat(resilience.stateOf("customclassifier")).isEqualTo(CircuitBreaker.State.OPEN);
  }

  /** H05-05: by default the safeguard goes first and answers every candidate; omni is only the fallback. */
  @Test
  void theConfiguredRouterUsesPriorityInTheConfiguredOrder() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 5, 50, 30000, new SimpleMeterRegistry());
    ModerationRoutingProperties routing = new ModerationRoutingProperties();
    routing.setCallTimeoutMs(java.util.Map.of("llama-guard", 2000L));

    var router = new ModerationRoundRobinConfig(POLICY).moderationRouter(
        List.of(new Named("omni-moderation"), new Named("other"), new Named("llama-guard")), resilience, routing);

    var request = new ClassificationRequest("x", List.of(), "curso", "student");
    for (int i = 0; i < 3; i++) {
      assertThat(router.classify(request)).get().extracting(ProviderVerdict::provider).isEqualTo("llama-guard");
    }
    assertThat(router.mode()).isEqualTo(ModerationRoutingMode.PRIORITY);
    assertThat(router.candidateCount()).isEqualTo(3);
  }

  /** Sin el perfil moderacion-fake no hay {@link ReplayClassifiers}: el router usa los reales, como siempre. */
  @Test
  void withoutReplayClassifiersTheRouterUsesTheRegisteredOnes() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 5, 50, 30000, new SimpleMeterRegistry());

    var router =
        new ModerationRoundRobinConfig(POLICY)
            .moderationRouter(
                List.of(new Named("llama-guard")),
                resilience,
                new ModerationRoutingProperties(),
                providerOf(null));

    var request = new ClassificationRequest("hola", List.of(), "curso", "student");
    assertThat(router.classify(request)).get().extracting(ProviderVerdict::rawScore).isEqualTo(0.0);
    assertThat(router.candidateCount()).isEqualTo(1);
  }

  /** Con el perfil, el router ignora a los reales y contesta con lo grabado, en el orden configurado. */
  @Test
  void withReplayClassifiersTheRouterIgnoresTheRegisteredOnesAndAnswersWhatWasRecorded() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 5, 50, 30000, new SimpleMeterRegistry());
    ReplayClassifiers replay =
        new ReplayClassifiers(
            ReplayAnswers.load("llama-guard"), ReplayAnswers.load("omni-moderation"));

    var router =
        new ModerationRoundRobinConfig(POLICY)
            .moderationRouter(
                List.of(new CustomClassifier()),
                resilience,
                new ModerationRoutingProperties(),
                providerOf(replay));

    var known = new ClassificationRequest("boludazo, te extrañamos en la clase", List.of(), "curso", "student");
    assertThat(router.classify(known)).get().extracting(ProviderVerdict::provider).isEqualTo("llama-guard");
    assertThat(router.candidateCount()).isEqualTo(2);
    var unknown = new ClassificationRequest("texto que nunca se grabó", List.of(), "curso", "student");
    assertThat(router.classify(unknown)).contains(POLICY.assess(ClassificationResult.allow("llama-guard")));
  }

  private static ObjectProvider<ReplayClassifiers> providerOf(ReplayClassifiers replay) {
    StaticListableBeanFactory factory = new StaticListableBeanFactory();
    if (replay != null) {
      factory.addBean("replayClassifiers", replay);
    }
    return factory.getBeanProvider(ReplayClassifiers.class);
  }

  /** The queue worker has more time per provider than the live path: nobody (chat) waits for it. */
  @Test
  void theWorkerRouterWaitsLongerThanTheLiveOne() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(100, 5, 50, 30000, new SimpleMeterRegistry());
    ModerationRoutingProperties routing = new ModerationRoutingProperties();
    ModerationRoundRobinConfig config = new ModerationRoundRobinConfig(POLICY);
    List<ModerationClassifierPort> classifiers = List.of(new Slow());
    var request = new ClassificationRequest("x", List.of(), "curso", "student");

    assertThat(config.moderationRouter(classifiers, resilience, routing).classify(request)).isEmpty();
    assertThat(config.moderationWorkerRouter(classifiers, resilience, routing, 3000L).classify(request))
        .get().extracting(ProviderVerdict::provider).isEqualTo("slow");
  }

  /** Sin el perfil, el router de la cola usa los clasificadores registrados, como siempre. */
  @Test
  void withoutReplayClassifiersTheWorkerRouterUsesTheRegisteredOnes() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 5, 50, 30000, new SimpleMeterRegistry());

    var router =
        new ModerationRoundRobinConfig(POLICY)
            .moderationWorkerRouter(
                List.of(new Named("llama-guard")),
                resilience,
                new ModerationRoutingProperties(),
                3000L,
                providerOf(null));

    var request = new ClassificationRequest("hola", List.of(), "curso", "student");
    assertThat(router.classify(request)).get().extracting(ProviderVerdict::rawScore).isEqualTo(0.0);
    assertThat(router.candidateCount()).isEqualTo(1);
  }

  /** Con el perfil, el router de la cola también contesta con lo grabado y nunca llama a los reales. */
  @Test
  void withReplayClassifiersTheWorkerRouterAnswersWhatWasRecordedAndSkipsTheRegisteredOnes() {
    ModerationProviderResilience resilience =
        new ModerationProviderResilience(300, 5, 50, 30000, new SimpleMeterRegistry());
    ReplayClassifiers replay =
        new ReplayClassifiers(
            ReplayAnswers.load("llama-guard"), ReplayAnswers.load("omni-moderation"));

    var router =
        new ModerationRoundRobinConfig(POLICY)
            .moderationWorkerRouter(
                List.of(new Named("llama-guard")),
                resilience,
                new ModerationRoutingProperties(),
                3000L,
                providerOf(replay));

    var known = new ClassificationRequest("boludazo, te extrañamos en la clase", List.of(), "curso", "student");
    var answer = router.classify(known);
    assertThat(answer).get().extracting(ProviderVerdict::provider).isEqualTo("llama-guard");
    assertThat(answer).get().extracting(ProviderVerdict::rawScore).isEqualTo(1.0);
    assertThat(router.candidateCount()).isEqualTo(2);
    var unknown = new ClassificationRequest("texto que nunca se grabó", List.of(), "curso", "student");
    assertThat(router.classify(unknown)).contains(POLICY.assess(ClassificationResult.allow("llama-guard")));
  }

  @Test
  void routingPropertiesDefaultToPriorityAndSafeguardFirst() {
    ModerationRoutingProperties routing = new ModerationRoutingProperties();
    assertThat(routing.getMode()).isEqualTo(ModerationRoutingMode.PRIORITY);
    assertThat(routing.getOrder()).containsExactly("llama-guard", "omni-moderation");
    assertThat(routing.getCallTimeoutMs()).isEmpty();

    routing.setMode(null);
    routing.setOrder(null);
    routing.setCallTimeoutMs(null);
    assertThat(routing.getMode()).isEqualTo(ModerationRoutingMode.PRIORITY);
    assertThat(routing.getOrder()).containsExactly("llama-guard", "omni-moderation");
    assertThat(routing.getCallTimeoutMs()).isEmpty();

    routing.setMode(ModerationRoutingMode.ROUND_ROBIN);
    routing.setOrder(List.of("omni-moderation"));
    assertThat(routing.getMode()).isEqualTo(ModerationRoutingMode.ROUND_ROBIN);
    assertThat(routing.getOrder()).containsExactly("omni-moderation");
  }

  /** Clasificador que siempre responde, con el id que se le pase. */
  record Named(String providerId) implements ModerationClassifierPort {
    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      return ClassificationResult.allow(providerId);
    }
  }

  /** Responde bien, pero tarda más que el timeout general de los tests. */
  record Slow() implements ModerationClassifierPort {
    @Override
    public String providerId() {
      return "slow";
    }

    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      try {
        Thread.sleep(400);
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
      }
      return ClassificationResult.allow("slow");
    }
  }

  /** Clase con nombre propio para que {@code getSimpleName()} no sea vacío. */
  static class CustomClassifier implements ModerationClassifierPort {
    @Override
    public ClassificationResult classify(ClassificationRequest request) {
      throw new RuntimeException("provider down");
    }
  }
}