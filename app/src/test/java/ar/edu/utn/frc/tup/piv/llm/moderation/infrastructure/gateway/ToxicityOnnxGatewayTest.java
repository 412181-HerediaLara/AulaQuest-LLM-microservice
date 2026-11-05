package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.gateway;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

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
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelUnavailableException;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ToxicityOnnxAdapter;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.ToxicityOnnxConfig;
import com.github.tomakehurst.wiremock.WireMockServer;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.client.RestClientResponseException;

/** El clasificador de toxicidad real (contra un servicio simulado) corriendo dentro
 * del AI Gateway: su clave de breaker y de costo es propia y no toca la de los demás. */
class ToxicityOnnxGatewayTest {

  private static final ClassificationRequest REQUEST =
      new ClassificationRequest("sos un inutil", List.of(), "curso-42", "student");
  private static final String INSULT =
      "{\"model\":\"multilingual-toxicity-small\",\"scores\":{\"toxicity\":0.9,\"severe_toxicity\":0.1,"
          + "\"obscene\":0.1,\"threat\":0.0,\"insult\":0.9,\"identity_attack\":0.0,\"sexual_explicit\":0.0}}";

  private final List<AiCallEntry> saved = new ArrayList<>();
  private final AtomicInteger unauthorized = new AtomicInteger();
  private WireMockServer server;
  private GatewayExecutor executor;
  private GatewayModerationClassifier classifier;

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    GatewayProperties properties = new GatewayProperties();
    properties.getPricing().setUsdPer1kTokens(Map.of(
        ModerationGatewayProviders.ONNX_KEY, 0.0,
        ModerationGatewayProviders.GROQ_KEY, 0.0006));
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
    executor = new GatewayExecutor(
        new GatewayPolicy(1, Duration.ZERO, 2, 50f, Duration.ofSeconds(30)), new GatewayBudget(), usageLog);
    ToxicityOnnxAdapter adapter = new ToxicityOnnxAdapter(
        "http://127.0.0.1:" + server.port(), "test-onnx-key", "multilingual-toxicity-small",
        new ToxicityOnnxConfig(5000, ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX, 0.10, unauthorized::incrementAndGet));
    classifier = new GatewayModerationClassifier(
        // Holgado: el primer pedido de un JVM recién arrancado puede pasar los 1800 ms del chat.
        adapter, executor, ModelFunction.SOCIAL_MODERATION, Duration.ofSeconds(10));
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private void respond(int status, String body) {
    server.stubFor(post(urlEqualTo("/api/v1/toxicity/classify")).willReturn(aResponse()
        .withStatus(status).withHeader("Content-Type", "application/json").withBody(body)));
  }

  private static int statusOf(Throwable failure) {
    for (Throwable current = failure; current != null; current = current.getCause()) {
      if (current instanceof RestClientResponseException response) {
        return response.getStatusCode().value();
      }
    }
    return -1;
  }

  @Test
  void aVerdictIsRecordedUnderItsOwnGatewayKeyAtNoCost() {
    respond(200, INSULT);

    ClassificationResult result = classifier.classify(REQUEST);

    assertThat(result.provider()).isEqualTo("onnx-toxicity");
    assertThat(result.flagged()).isTrue();
    AiCallEntry entry = saved.getFirst();
    assertThat(entry.call().provider()).isEqualTo("onnx-toxicity-moderation");
    assertThat(entry.call().model()).isEqualTo("multilingual-toxicity-small");
    assertThat(entry.measure().outcome()).isEqualTo("OK");
    assertThat(entry.measure().costUsd()).isEqualByComparingTo(BigDecimal.ZERO);
  }

  @Test
  void aBusyServiceOpensOnlyItsOwnBreaker() {
    respond(503, "{\"error\":\"service_busy\",\"message\":\"x\"}");

    for (int i = 0; i < 2; i++) {
      assertThatThrownBy(() -> classifier.classify(REQUEST))
          .isInstanceOf(ModelUnavailableException.class)
          .hasRootCauseInstanceOf(RestClientResponseException.class)
          .satisfies(failure -> assertThat(statusOf(failure)).isEqualTo(503));
    }

    assertThat(executor.breakerState("onnx-toxicity-moderation")).contains(CircuitBreaker.State.OPEN);
    assertThat(executor.breakerState("groq-moderation")).isEmpty();
  }

  @Test
  void aWrongKeyIsCountedAndRaisedSoTheRouterTriesTheNextProvider() {
    respond(401, "{\"error\":\"unauthorized\",\"message\":\"x\"}");

    assertThatThrownBy(() -> classifier.classify(REQUEST))
        .isInstanceOf(ModelUnavailableException.class)
        .hasRootCauseInstanceOf(RestClientResponseException.class)
        .satisfies(failure -> assertThat(statusOf(failure)).isEqualTo(401));

    assertThat(unauthorized.get()).isEqualTo(1);
    assertThat(saved.getFirst().call().provider()).isEqualTo("onnx-toxicity-moderation");
  }
}
