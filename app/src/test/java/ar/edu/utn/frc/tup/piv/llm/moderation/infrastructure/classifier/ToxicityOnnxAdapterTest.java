package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ar.edu.utn.frc.tup.piv.llm.application.port.out.AiModelPricePort;
import ar.edu.utn.frc.tup.piv.llm.application.port.out.PhysicalAttemptPort;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.EconomicTelemetry;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalAccounting;
import ar.edu.utn.frc.tup.piv.llm.application.service.gateway.economy.GatewayPhysicalScope;
import ar.edu.utn.frc.tup.piv.llm.configuration.TraceContext;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.AiCallAttribution;
import ar.edu.utn.frc.tup.piv.llm.domain.ai.ModelFunction;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationCategory;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.http.Fault;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.MDC;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

/** Pruebas del adapter del servicio de toxicidad (contrato v1 del servicio). */
class ToxicityOnnxAdapterTest {

  private static final String MODEL = "multilingual-toxicity-small";
  private static final String API_KEY = "test-onnx-key";
  /** Holgado: la primera llamada de una JVM fría tarda más de 500 ms y vencía. */
  private static final int RESPONSE_TIMEOUT_MS = 5000;
  private static final String CONTEXT_TEXT = "que onda con el tp";
  private static final ClassificationRequest REQUEST = new ClassificationRequest(
      "sos un inutil",
      List.of(new ContextMessage(-1, "alumno-1", CONTEXT_TEXT)),
      "curso-42",
      "student");

  private WireMockServer server;
  private AtomicInteger unauthorized;
  private ToxicityOnnxAdapter adapter;

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    unauthorized = new AtomicInteger();
    adapter = adapter(ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX, RESPONSE_TIMEOUT_MS);
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private ToxicityOnnxAdapter adapter(ToxicityOnnxAdapter.ScoreMode mode, int timeoutMs) {
    return new ToxicityOnnxAdapter(
        "http://127.0.0.1:" + server.port(), API_KEY, MODEL,
        new ToxicityOnnxConfig(timeoutMs, mode, ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR, unauthorized::incrementAndGet));
  }

  private static String scores(
      double toxicity, double severe, double obscene, double threat,
      double insult, double identity, double sexual) {
    return "{\"model\":\"" + MODEL + "\",\"scores\":{\"toxicity\":" + toxicity
        + ",\"severe_toxicity\":" + severe + ",\"obscene\":" + obscene + ",\"threat\":" + threat
        + ",\"insult\":" + insult + ",\"identity_attack\":" + identity
        + ",\"sexual_explicit\":" + sexual + "}}";
  }

  private void respond(String body) {
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody(body)));
  }

  private void respondStatus(int status) {
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .willReturn(aResponse()
            .withStatus(status)
            .withHeader("Content-Type", "application/json")
            .withBody("{\"error\":\"x\",\"message\":\"x\"}")));
  }

  private ClassificationResult classify() {
    return adapter.classifyMetered(REQUEST).result();
  }

  @Test
  void sendsOnlyTheCandidateWithTheApiKeyHeaderAndNoBearer() {
    respond(scores(0.9, 0.0, 0.0, 0.0, 0.9, 0.0, 0.0));

    adapter.classifyMetered(REQUEST);

    server.verify(postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .withHeader("X-API-Key", equalTo(API_KEY))
        .withHeader("Authorization", absent())
        .withHeader("Content-Type", equalTo("application/json"))
        .withRequestBody(matchingJsonPath("$.text", equalTo("sos un inutil"))));
    String body = server.getAllServeEvents().getFirst().getRequest().getBodyAsString();
    assertThat(body).doesNotContain(CONTEXT_TEXT).doesNotContain("alumno-1").doesNotContain("curso-42");
  }

  @Test
  void anInsultIsFlaggedAsPublicOffensiveCategoryWithoutUsage() {
    respond(scores(0.92, 0.04, 0.17, 0.0, 0.92, 0.02, 0.0));

    MeteredClassifier.Metered metered = adapter.classifyMetered(REQUEST);

    assertThat(metered.usage()).isNull();
    assertThat(metered.result().flagged()).isTrue();
    assertThat(metered.result().score()).isEqualTo(0.92);
    assertThat(metered.result().category()).isEqualTo("INSULT");
    assertThat(metered.result().provider()).isEqualTo(ToxicityOnnxAdapter.PROVIDER);
    assertThat(ModerationCategory.fromProvider(metered.result().category()))
        .isEqualTo(ModerationCategory.OFFENSIVE);
  }

  @Test
  void theScoreIsTheHighestOfTheScoredCategoriesAndNamesItsCategory() {
    respond(scores(0.7, 0.1, 0.0, 0.6, 0.3, 0.8, 0.0));

    ClassificationResult result = classify();

    assertThat(result.score()).isEqualTo(0.8);
    assertThat(result.category()).isEqualTo("HATE");
    assertThat(ModerationCategory.fromProvider(result.category())).isEqualTo(ModerationCategory.OFFENSIVE);
  }

  @Test
  void aTieIsBrokenByTheMoreSeriousCategory() {
    respond(scores(0.7, 0.0, 0.0, 0.7, 0.7, 0.0, 0.0));

    assertThat(classify().category()).isEqualTo("THREAT");
    assertThat(ModerationCategory.fromProvider("THREAT")).isEqualTo(ModerationCategory.THREAT);
  }

  @Test
  void sexualContentMapsToTheSexualCategory() {
    respond(scores(0.8, 0.0, 0.3, 0.0, 0.1, 0.0, 0.88));

    ClassificationResult result = classify();

    assertThat(ModerationCategory.fromProvider(result.category())).isEqualTo(ModerationCategory.SEXUAL);
  }

  @Test
  void severeToxicityAloneIsOtherNotHarassment() {
    respond(scores(0.9, 0.9, 0.0, 0.0, 0.1, 0.0, 0.0));

    ClassificationResult result = classify();

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("OTHER");
    assertThat(ModerationCategory.fromProvider(result.category())).isEqualTo(ModerationCategory.OTHER);
  }

  @Test
  void profanityAloneDoesNotRaiseTheScore() {
    respond(scores(0.6, 0.0, 0.99, 0.0, 0.02, 0.0, 0.0));

    ClassificationResult result = classify();

    assertThat(result.flagged()).isFalse();
    assertThat(result.category()).isEqualTo(ModerationReasonCode.CLEAN);
    assertThat(result.score()).isEqualTo(0.02);
  }

  @Test
  void aScoreBelowTheFloorIsNotFlagged() {
    respond(scores(0.05, 0.0, 0.0, 0.0, 0.05, 0.0, 0.0));

    ClassificationResult result = classify();

    assertThat(result.flagged()).isFalse();
    assertThat(result.category()).isEqualTo(ModerationReasonCode.CLEAN);
  }

  @Test
  void globalToxicityModeUsesTheGlobalScoreAndKeepsTheTopCategory() {
    respond(scores(0.8, 0.0, 0.0, 0.0, 0.3, 0.0, 0.0));
    adapter = adapter(ToxicityOnnxAdapter.ScoreMode.GLOBAL_TOXICITY, RESPONSE_TIMEOUT_MS);

    ClassificationResult result = classify();

    assertThat(result.score()).isEqualTo(0.8);
    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("INSULT");
  }

  @Test
  void globalToxicityWithOnlyTinyCategoryScoresIsOtherNotThatCategory() {
    respond(scores(0.9, 0.0, 0.0, 0.002, 0.001, 0.0, 0.0));
    adapter = adapter(ToxicityOnnxAdapter.ScoreMode.GLOBAL_TOXICITY, RESPONSE_TIMEOUT_MS);

    ClassificationResult result = classify();

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("OTHER");
  }

  @Test
  void globalToxicityWithNoCategoryScoreIsOther() {
    respond(scores(0.8, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
    adapter = adapter(ToxicityOnnxAdapter.ScoreMode.GLOBAL_TOXICITY, RESPONSE_TIMEOUT_MS);

    assertThat(classify().category()).isEqualTo("OTHER");
  }

  @Test
  void aBlankCandidateIsNotSentAndHasNothingToJudge() {
    ClassificationResult result =
        adapter.classifyMetered(new ClassificationRequest("   ", List.of(), "curso-42", "student"))
            .result();

    assertThat(result.flagged()).isFalse();
    assertThat(server.getAllServeEvents()).isEmpty();
  }

  @Test
  void aLongCandidateWithinTheLimitIsSentInWindowsTheModelCanRead() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));

    adapter.classifyMetered(
        new ClassificationRequest(
            "a".repeat(ToxicityOnnxAdapter.MAX_TEXT_CHARS), List.of(), "curso-42", "student"));

    // 5000 caracteres en ventanas de 800 que avanzan de a 700: 7 pedidos.
    server.verify(7, postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT)));
    server.verify(0, postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .withRequestBody(matchingJsonPath(
            "$.text", com.github.tomakehurst.wiremock.client.WireMock.matching("a{801,}"))));
  }

  @Test
  void anInsultBeyondTheFirstWindowIsStillFlagged() {
    String tail = "sos un inutil";
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .willReturn(aResponse().withHeader("Content-Type", "application/json")
            .withBody(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))));
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .withRequestBody(matchingJsonPath(
            "$.text", com.github.tomakehurst.wiremock.client.WireMock.containing(tail)))
        .willReturn(aResponse().withHeader("Content-Type", "application/json")
            .withBody(scores(0.9, 0.0, 0.0, 0.0, 0.9, 0.0, 0.0))));

    ClassificationResult result = adapter.classifyMetered(
        new ClassificationRequest("a".repeat(3000) + " " + tail, List.of(), "curso-42", "student")).result();

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("INSULT");
  }

  @Test
  void windowsOverlapCoverTheWholeTextAndNeverSplitASurrogatePair() {
    assertThat(ToxicityOnnxAdapter.windows("corto")).containsExactly("corto");
    String exact = "a".repeat(ToxicityOnnxAdapter.WINDOW_CHARS);
    assertThat(ToxicityOnnxAdapter.windows(exact)).containsExactly(exact);

    String text = "a".repeat(ToxicityOnnxAdapter.WINDOW_CHARS - 1) + "😀" + "b".repeat(1000);
    List<String> windows = ToxicityOnnxAdapter.windows(text);
    assertThat(windows).allSatisfy(window -> {
      assertThat(window.length()).isLessThanOrEqualTo(ToxicityOnnxAdapter.WINDOW_CHARS);
      assertThat(Character.isLowSurrogate(window.charAt(0))).isFalse();
      assertThat(Character.isHighSurrogate(window.charAt(window.length() - 1))).isFalse();
    });
    assertThat(windows.getFirst()).hasSize(ToxicityOnnxAdapter.WINDOW_CHARS - 1);
    assertThat(windows.getLast()).endsWith("b".repeat(ToxicityOnnxAdapter.WINDOW_OVERLAP_CHARS));
    assertThat(String.join("", windows)).contains("😀");
  }

  @Test
  void aTextOverTheLimitFailsWithoutBeingCutOrSent() {
    String secret = "texto-que-no-debe-aparecer";
    String text = secret + "a".repeat(ToxicityOnnxAdapter.MAX_TEXT_CHARS);

    assertThatThrownBy(() -> adapter.classifyMetered(
        new ClassificationRequest(text, List.of(), "curso-42", "student")))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(secret);

    assertThat(server.getAllServeEvents()).isEmpty();
  }

  @Test
  void aTextExactlyAtTheLimitIsStillClassified() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));

    ClassificationResult result = adapter.classifyMetered(new ClassificationRequest(
        "a".repeat(ToxicityOnnxAdapter.MAX_TEXT_CHARS), List.of(), "curso-42", "student")).result();

    assertThat(result.flagged()).isFalse();
    ToxicityOnnxAdapter.requireWithinLimit("corto");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "",
      "no es json",
      "[]",
      "{}",
      "{\"scores\":[]}",
      "{\"scores\":{\"toxicity\":0.1}}",
      "{\"scores\":{\"toxicity\":\"alto\",\"severe_toxicity\":0,\"obscene\":0,\"threat\":0,"
          + "\"insult\":0,\"identity_attack\":0,\"sexual_explicit\":0}}",
      "{\"scores\":{\"toxicity\":1.2,\"severe_toxicity\":0,\"obscene\":0,\"threat\":0,"
          + "\"insult\":0,\"identity_attack\":0,\"sexual_explicit\":0}}",
      "{\"scores\":{\"toxicity\":-0.1,\"severe_toxicity\":0,\"obscene\":0,\"threat\":0,"
          + "\"insult\":0,\"identity_attack\":0,\"sexual_explicit\":0}}",
      "{\"scores\":{\"toxicity\":0.1,\"severe_toxicity\":0,\"obscene\":0,\"threat\":0,"
          + "\"insult\":0,\"identity_attack\":0,\"sexual_explicit\":0}} basura"
  })
  void anInvalidResponseIsAFailureNeverAnAllow(String body) {
    respond(body);

    assertThatThrownBy(this::classify).isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 404, 405, 413, 415, 429, 500, 502, 503, 504})
  void anHttpErrorIsRaisedSoTheRouterTriesTheNextProvider(int status) {
    respondStatus(status);

    assertThatThrownBy(this::classify)
        .isInstanceOfSatisfying(
            RestClientResponseException.class,
            failure -> assertThat(failure.getStatusCode().value()).isEqualTo(status));
  }

  @Test
  void onlyA401CountsAsUnauthorized() {
    respondStatus(503);
    assertThatThrownBy(this::classify).isInstanceOf(RestClientResponseException.class);
    assertThat(unauthorized.get()).isZero();

    respondStatus(401);
    assertThatThrownBy(this::classify).isInstanceOf(RestClientResponseException.class);
    assertThat(unauthorized.get()).isEqualTo(1);
  }

  @Test
  void aSlowServiceThrowsInsteadOfWaiting() {
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .willReturn(aResponse().withFixedDelay(1500).withBody(scores(0, 0, 0, 0, 0, 0, 0))));
    adapter = adapter(ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX, 200);

    assertThatThrownBy(this::classify).isInstanceOf(RestClientException.class);
  }

  @Test
  void aDroppedConnectionThrows() {
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .willReturn(aResponse().withFault(Fault.CONNECTION_RESET_BY_PEER)));

    assertThatThrownBy(this::classify).isInstanceOf(RestClientException.class);
  }

  @Test
  void theCounterOfUnauthorizedResponsesIsRegisteredByProvider() {
    SimpleMeterRegistry registry = new SimpleMeterRegistry();

    ToxicityOnnxAdapter.unauthorizedCounter(registry).run();
    ToxicityOnnxAdapter.unauthorizedCounter(registry).run();

    assertThat(registry.get(ToxicityOnnxAdapter.UNAUTHORIZED_METRIC)
        .tag("provider", ToxicityOnnxAdapter.PROVIDER).counter().count()).isEqualTo(2.0);
    ToxicityOnnxAdapter.unauthorizedCounter(null).run();
  }

  @Test
  void reportsProviderIdAndConfiguration() {
    assertThat(adapter.providerId()).isEqualTo("onnx-toxicity");
    assertThat(adapter.config()).hasValueSatisfying(config -> {
      assertThat(config.provider()).isEqualTo("onnx-toxicity");
      assertThat(config.model()).isEqualTo(MODEL);
      assertThat(config.fingerprint()).contains("CATEGORY_MAX");
    });
  }

  @Test
  void aMissingModeOrCallbackFallsBackToTheDefaults() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.9, 0.0, 0.0));
    ToxicityOnnxAdapter plain = new ToxicityOnnxAdapter(
        "http://127.0.0.1:" + server.port(), API_KEY, MODEL,
        new ToxicityOnnxConfig(RESPONSE_TIMEOUT_MS, null, ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR, (Runnable) null));

    assertThat(plain.classifyMetered(REQUEST).result().score()).isEqualTo(0.9);
    assertThat(plain.config().orElseThrow().fingerprint()).contains("CATEGORY_MAX");
  }

  @Test
  void aBlankUrlKeyOrModelIsRefusedAtConstruction() {
    for (String[] bad : new String[][] {
        {"", API_KEY, MODEL}, {"http://x", " ", MODEL}, {"http://x", API_KEY, null}}) {
      assertThatThrownBy(() -> new ToxicityOnnxAdapter(bad[0], bad[1], bad[2], ToxicityOnnxConfig.defaults()))
          .isInstanceOf(IllegalStateException.class);
    }
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "http://tpi-llm-toxicity.example.azurecontainerapps.io",
      "http://10.0.0.5:8080",
      "ftp://tpi-llm-toxicity.example.com",
      "no-es-una-url",
      "https://"})
  void aUrlThatWouldSendTheKeyInClearOrIsNotAUrlIsRefused(String baseUrl) {
    assertThatThrownBy(() -> new ToxicityOnnxAdapter(baseUrl, API_KEY, MODEL, ToxicityOnnxConfig.defaults()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining(API_KEY);
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "https://tpi-llm-toxicity.example.azurecontainerapps.io",
      "  https://tpi-llm-toxicity.example.azurecontainerapps.io/  ",
      "http://localhost:8080",
      "http://127.0.0.1:8080"})
  void httpsOrHttpToLoopbackIsAccepted(String baseUrl) {
    assertThat(ToxicityOnnxSettings.requireSafeUrl(baseUrl)).isEqualTo(baseUrl.trim());
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://[::1]:8080", "http://127.0.0.2:8080", "http://LOCALHOST:8080"})
  void loopbackOverHttpIsAcceptedIncludingIpv6(String baseUrl) {
    assertThat(ToxicityOnnxSettings.isSafeUrl(baseUrl)).isTrue();
  }

  @ParameterizedTest
  @ValueSource(strings = {"http://127.example.com", "http://[2001:db8::1]:8080", "http://10.0.0.1", ""})
  void otherHostsOverHttpAreRefused(String baseUrl) {
    assertThat(ToxicityOnnxSettings.isSafeUrl(baseUrl)).isFalse();
  }

  @Test
  void aKeyCopiedWithANewlineIsSentClean() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.9, 0.0, 0.0));
    ToxicityOnnxAdapter pasted = new ToxicityOnnxAdapter(
        "http://127.0.0.1:" + server.port(), "  " + API_KEY + "\n", MODEL, ToxicityOnnxConfig.defaults());

    pasted.classifyMetered(REQUEST);

    server.verify(postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT)).withHeader("X-API-Key", equalTo(API_KEY)));
  }

  @Test
  void aKeyWithControlCharactersInsideIsRefusedWithoutShowingIt() {
    assertThatThrownBy(() -> ToxicityOnnxSettings.requireHeaderSafeKey("abc\r\ndef"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageNotContaining("abc");
  }

  @Test
  void theModeAndFloorAreReadTolerantly() {
    assertThat(ToxicityOnnxSettings.parseScoreMode(" global_toxicity ")).isEqualTo(ToxicityOnnxAdapter.ScoreMode.GLOBAL_TOXICITY);
    assertThat(ToxicityOnnxSettings.parseScoreMode("otra-cosa")).isEqualTo(ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX);
    assertThat(ToxicityOnnxSettings.parseScoreMode(null)).isEqualTo(ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX);
    assertThat(ToxicityOnnxSettings.parseFlagFloor("0,3")).isEqualTo(0.3);
    assertThat(ToxicityOnnxSettings.parseFlagFloor("1.5")).isEqualTo(ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR);
    assertThat(ToxicityOnnxSettings.parseFlagFloor("NaN")).isEqualTo(ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR);
    assertThat(ToxicityOnnxSettings.parseFlagFloor("  ")).isEqualTo(ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR);
  }

  @Test
  void propagatesTraceparentAndRequestIdFromTheCurrentRequest() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
    String traceparent = "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01";
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, traceparent);
    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-123");
    try {
      classify();
    } finally {
      MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
      MDC.remove(TraceContext.REQUEST_ID_MDC_KEY);
    }
    server.verify(postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .withHeader(ToxicityOnnxAdapter.TRACEPARENT_HEADER, equalTo(traceparent))
        .withHeader(ToxicityOnnxAdapter.REQUEST_ID_HEADER, equalTo("req-123")));
  }

  @Test
  void omitsTraceHeadersWhenThereIsNoValidContext() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "no-es-un-traceparent");
    try {
      classify();
    } finally {
      MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
    }
    server.verify(postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .withHeader(ToxicityOnnxAdapter.TRACEPARENT_HEADER, absent())
        .withHeader(ToxicityOnnxAdapter.REQUEST_ID_HEADER, absent()));
  }

  @ParameterizedTest
  @ValueSource(strings = {"\"model\":\"otro-modelo\",", "", "\"model\":7,"})
  void rejectsAResponseFromAnotherModel(String modelField) {
    respond(scores(0, 0, 0, 0, 0, 0, 0).replace("\"model\":\"" + MODEL + "\",", modelField));
    assertThatThrownBy(this::classify)
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("unexpected model");
  }

  @Test
  void allWindowsShareOneGatewayAttempt() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
    PhysicalAttemptPort physical = mock(PhysicalAttemptPort.class);
    AiModelPricePort prices = mock(AiModelPricePort.class);
    when(physical.prepare(any())).thenReturn(true);
    when(prices.findSnapshot(any(), any(), any())).thenReturn(Optional.empty());
    GatewayPhysicalAccounting accounting = new GatewayPhysicalAccounting(
        physical, prices, new EconomicTelemetry(new SimpleMeterRegistry()), true);
    ClassificationRequest longText =
        new ClassificationRequest("a".repeat(2000), List.of(), "curso-42", "student");

    MDC.put(TraceContext.REQUEST_ID_MDC_KEY, "req-windows");
    MDC.put(TraceContext.TRACEPARENT_MDC_KEY, "00-4bf92f3577b34da6a3ce929d0e0e4736-00f067aa0ba902b7-01");
    ClassificationResult result;
    try {
      result = GatewayPhysicalScope.operation(() -> accounting.execute(
          ModelFunction.SOCIAL_MODERATION, AiCallAttribution.NONE, Duration.ofSeconds(5),
          session -> adapter.classifyMetered(longText).result()));
    } finally {
      MDC.remove(TraceContext.REQUEST_ID_MDC_KEY);
      MDC.remove(TraceContext.TRACEPARENT_MDC_KEY);
    }

    assertThat(result.flagged()).isFalse();
    server.verify(3, postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT)));
    verify(physical, times(1)).prepare(any());
  }

  @Test
  void aFailingWindowFailsTheWholeClassificationWithItsStatus() {
    respond(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0));
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .withRequestBody(matchingJsonPath(
            "$.text", com.github.tomakehurst.wiremock.client.WireMock.containing("zzz")))
        .willReturn(aResponse().withStatus(401).withBody("{\"error\":\"x\",\"message\":\"x\"}")));

    assertThatThrownBy(() -> adapter.classifyMetered(
        new ClassificationRequest("a".repeat(1500) + "zzz", List.of(), "curso-42", "student")))
        .isInstanceOfSatisfying(RestClientResponseException.class,
            failure -> assertThat(failure.getStatusCode().value()).isEqualTo(401));
    assertThat(unauthorized.get()).isEqualTo(1);
  }

  @Test
  void aSingle401IsCountedOncePerClassificationEvenWithManyWindows() {
    respondStatus(401);

    assertThatThrownBy(() -> adapter.classifyMetered(
        new ClassificationRequest("a".repeat(3000), List.of(), "curso-42", "student")))
        .isInstanceOf(RestClientResponseException.class);

    assertThat(unauthorized.get()).isEqualTo(1);
  }

  @Test
  void aFailingWindowIsRethrownWithoutACircularSuppressedReference() {
    respondStatus(500);

    assertThatThrownBy(() -> adapter.classifyMetered(
        new ClassificationRequest("a".repeat(3000), List.of(), "curso-42", "student")))
        .isInstanceOfSatisfying(RestClientResponseException.class, failure -> {
          assertThat(failure.getStatusCode().value()).isEqualTo(500);
          assertThat(failure.getSuppressed()).isEmpty();
        });
  }

  @Test
  void neverMoreThanTheServiceLimitOfWindowsAreInFlightAtOnce() {
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT))
        .willReturn(aResponse().withFixedDelay(150).withHeader("Content-Type", "application/json")
            .withBody(scores(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0))));
    AtomicInteger current = new AtomicInteger();
    AtomicInteger peak = new AtomicInteger();
    RestClient counting = ClassifierHttp
        .clientWithApiKeyHeader("http://127.0.0.1:" + server.port(), "X-API-Key", API_KEY, 5000)
        .mutate()
        .requestInterceptor((request, body, execution) -> {
          peak.accumulateAndGet(current.incrementAndGet(), Math::max);
          try {
            return execution.execute(request, body);
          } finally {
            current.decrementAndGet();
          }
        })
        .build();
    ToxicityOnnxAdapter capped =
        new ToxicityOnnxAdapter(counting, MODEL, ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX, 0.10, null);

    capped.classifyMetered(new ClassificationRequest(
        "a".repeat(ToxicityOnnxAdapter.MAX_TEXT_CHARS), List.of(), "curso-42", "student"));

    server.verify(7, postRequestedFor(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT)));
    assertThat(peak.get()).isBetween(2, ToxicityOnnxAdapter.MAX_CONCURRENT_REQUESTS);
  }
}
