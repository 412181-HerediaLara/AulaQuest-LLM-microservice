package ar.edu.utn.frc.tup.piv.llm.moderation;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ProviderVerdict;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.RoundRobinModerationRouter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.GroqSafeguardAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.OpenAiModerationAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config.ModerationRoundRobinConfig;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.config.ModerationRoutingProperties;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.resilience.ModerationProviderResilience;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * EP-08 / H04-05 — the Round Robin assembled end to end: the real router (H04-03), the real per-provider breakers
 * (H04-04) and the real omni and safeguard adapters (H04-02), wired by the production
 * {@link ModerationRoundRobinConfig}, against two WireMock providers.
 */
class RoundRobinProvidersIT {

  private static final String OMNI_PATH = "/v1/moderations";
  private static final String GROQ_PATH = "/v1/chat/completions";
  /** Política de prueba: umbrales por defecto, sin categorías. */
  private static final SeverityClassifier POLICY = new SeverityClassifier(java.util.Map.of());
  private static final String OMNI_KEY = "sk-test-omni-SECRET";
  private static final String GROQ_KEY = "gsk-test-groq-SECRET";
  private static final ClassificationRequest CANDIDATE =
      new ClassificationRequest("sos un pelotudo", List.of(), "curso-42", "student");

  private WireMockServer omni;
  private WireMockServer groq;
  private ModerationProviderResilience resilience;
  private RoundRobinModerationRouter router;

  @BeforeAll
  static void warmUp() {
    WireMockServer warm = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    warm.start();
    warm.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(okJson("{\"results\":[{\"flagged\":false}]}")));
    try {
      new OpenAiModerationAdapter("http://127.0.0.1:" + warm.port(), "k", "m", 2000).classify(CANDIDATE);
    } finally {
      warm.stop();
    }
  }

  @BeforeEach
  void setUp() {
    omni = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    groq = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    omni.start();
    groq.start();
    omniHealthy();
    groqHealthy();

    // Breaker opens after 2 recorded calls with >= 50 % failures, stays open for 30 s.
    resilience = new ModerationProviderResilience(300, 2, 50f, 30_000, new SimpleMeterRegistry());
    router = new ModerationRoundRobinConfig(POLICY).moderationRouter(List.of(
        new OpenAiModerationAdapter("http://127.0.0.1:" + omni.port(), OMNI_KEY, "omni-moderation-latest", 300),
        new GroqSafeguardAdapter("http://127.0.0.1:" + groq.port(), GROQ_KEY, "openai/gpt-oss-safeguard-20b", 300)),
        resilience);
  }

  @AfterEach
  void tearDown() {
    omni.stop();
    groq.stop();
  }

  private static com.github.tomakehurst.wiremock.client.ResponseDefinitionBuilder okJson(String body) {
    return aResponse().withHeader("Content-Type", "application/json").withBody(body);
  }

  private void omniHealthy() {
    omni.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(okJson(
        "{\"results\":[{\"flagged\":true,\"category_scores\":{\"harassment\":0.74}}]}")));
  }

  private void groqHealthy() {
    groq.stubFor(post(urlEqualTo(GROQ_PATH)).willReturn(okJson(
        "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"{\\\"violation\\\":1,\\\"category\\\":\\\"insult\\\"}\"}}]}")));
  }

  private int omniCalls() {
    return omni.countRequestsMatching(postRequestedFor(urlEqualTo(OMNI_PATH)).build()).getCount();
  }

  private int groqCalls() {
    return groq.countRequestsMatching(postRequestedFor(urlEqualTo(GROQ_PATH)).build()).getCount();
  }

  /** H05-05: the production default (PRIORITY, safeguard first) wired with the real adapters and breakers. */
  @Test
  void priorityRoutingAsksTheSafeguardAndUsesOmniOnlyWhenTheSafeguardFails() {
    RoundRobinModerationRouter priority = new ModerationRoundRobinConfig(POLICY).moderationRouter(List.of(
        new OpenAiModerationAdapter("http://127.0.0.1:" + omni.port(), OMNI_KEY, "omni-moderation-latest", 300),
        new GroqSafeguardAdapter("http://127.0.0.1:" + groq.port(), GROQ_KEY, "openai/gpt-oss-safeguard-20b", 500)),
        resilience, new ModerationRoutingProperties());

    for (int i = 0; i < 4; i++) {
      assertThat(priority.classify(CANDIDATE)).map(ProviderVerdict::provider)
          .contains(GroqSafeguardAdapter.PROVIDER);
    }
    assertThat(groqCalls()).isEqualTo(4);
    assertThat(omniCalls()).isZero();

    groq.stubFor(post(urlEqualTo(GROQ_PATH)).willReturn(aResponse().withStatus(503)));
    assertThat(priority.classify(CANDIDATE)).map(ProviderVerdict::provider)
        .contains(OpenAiModerationAdapter.PROVIDER);
    assertThat(omniCalls()).isEqualTo(1);
  }

  @Test
  void rotationSplitsCallsEvenly() {
    for (int i = 0; i < 8; i++) {
      assertThat(router.classify(CANDIDATE)).isPresent();
    }

    assertThat(omniCalls()).isEqualTo(4);
    assertThat(groqCalls()).isEqualTo(4);
  }

  @Test
  void slowProviderOnTurnFailsOverToTheOtherWithin800Ms() {
    omni.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(okJson("{\"results\":[]}").withFixedDelay(500)));

    long started = System.nanoTime();
    Optional<ProviderVerdict> result = router.classify(CANDIDATE); // turn 0 = omni
    long elapsedMs = (System.nanoTime() - started) / 1_000_000;

    assertThat(result).map(ProviderVerdict::provider).contains(GroqSafeguardAdapter.PROVIDER);
    assertThat(elapsedMs).isLessThan(800);
  }

  @Test
  void failingProviderGetsItsBreakerOpenedAndStopsReceivingCalls() {
    omni.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(aResponse().withStatus(503)));

    for (int i = 0; i < 10; i++) {
      assertThat(router.classify(CANDIDATE)).isPresent(); // the safeguard keeps answering
    }

    assertThat(omniCalls()).as("omni must stop being called once its breaker is open").isLessThanOrEqualTo(2);
  }

  @Test
  void everyBreakerOpenMeansZeroOutgoingCalls() {
    omni.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(aResponse().withStatus(503)));
    groq.stubFor(post(urlEqualTo(GROQ_PATH)).willReturn(aResponse().withStatus(503)));
    for (int i = 0; i < 4; i++) {
      router.classify(CANDIDATE);
    }
    int omniBefore = omniCalls();
    int groqBefore = groqCalls();

    Optional<ProviderVerdict> result = router.classify(CANDIDATE);

    assertThat(result).isEmpty();
    assertThat(omniCalls() - omniBefore + groqCalls() - groqBefore).isZero();
  }

  @Test
  void neverMoreThanTwoAttemptsPerDecision() {
    omni.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(aResponse().withStatus(500)));
    groq.stubFor(post(urlEqualTo(GROQ_PATH)).willReturn(aResponse().withStatus(500)));

    assertThat(router.classify(CANDIDATE)).isEmpty();
    assertThat(omniCalls() + groqCalls()).isEqualTo(2);
  }

  @Test
  void failuresAreLoggedWithoutApiKeysOrMessageText() {
    Logger root = (Logger) LoggerFactory.getLogger(org.slf4j.Logger.ROOT_LOGGER_NAME);
    ListAppender<ILoggingEvent> logs = new ListAppender<>();
    logs.start();
    root.addAppender(logs);
    try {
      omni.stubFor(post(urlEqualTo(OMNI_PATH)).willReturn(aResponse().withStatus(401)
          .withBody("{\"error\":\"invalid key " + OMNI_KEY + "\"}")));
      groq.stubFor(post(urlEqualTo(GROQ_PATH)).willReturn(aResponse().withStatus(500)));
      router.classify(CANDIDATE);
    } finally {
      root.detachAppender(logs);
    }

    assertThat(logs.list).isNotEmpty();
    assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage())
        .doesNotContain(OMNI_KEY, GROQ_KEY, "SECRET", "pelotudo"));
  }
}
