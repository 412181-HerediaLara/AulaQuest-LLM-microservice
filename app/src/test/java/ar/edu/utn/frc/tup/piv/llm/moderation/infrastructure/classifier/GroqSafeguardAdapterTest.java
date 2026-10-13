package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import com.fasterxml.jackson.databind.node.TextNode;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClientException;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** EP-08 / H04-07: gpt-oss-safeguard-20b (Groq chat completions) verdicts → common {@link ClassificationResult}. */
class GroqSafeguardAdapterTest {

  private static final String MODEL = "openai/gpt-oss-safeguard-20b";
  private static final String PATH = "/v1/chat/completions";
  private static final String VIOLATION_THREAT = "{\"violation\":1,\"category\":\"threat\"}";
  private static final String NO_VIOLATION = "{\"violation\":0,\"category\":\"none\"}";

  private static final ClassificationRequest THREAT = new ClassificationRequest(
      "se donde vivis, cuidate a la salida",
      List.of(new ContextMessage(-1, "alumno-1", "jaja que miedo")),
      "curso-42", "student");

  private WireMockServer server;
  private GroqSafeguardAdapter adapter;

  /** The first RestClient call pays class loading; warm it up so the 300 ms timeout only measures the stub. */
  @BeforeAll
  static void warmUp() {
    WireMockServer warm = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    warm.start();
    warm.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody("{\"choices\":[{\"message\":{\"content\":\"" + NO_VIOLATION.replace("\"", "\\\"") + "\"}}]}")));
    try {
      new GroqSafeguardAdapter("http://127.0.0.1:" + warm.port(), "k", "m", 2000)
          .classify(new ClassificationRequest("warmup", null, null, null));
    } finally {
      warm.stop();
    }
  }

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    adapter = new GroqSafeguardAdapter("http://127.0.0.1:" + server.port(), "test-groq-key", MODEL, 300);
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  /** Stubs a Groq answer whose message content is {@code content}, plus the reasoning the model also returns. */
  private void verdict(String content) {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody("""
          { "id": "chatcmpl-1", "object": "chat.completion", "model": "openai/gpt-oss-safeguard-20b",
            "choices": [ { "index": 0, "finish_reason": "stop",
                  "message": { "role": "assistant", "content": %s, "reasoning": "it is a threat" } } ],
            "usage": { "total_tokens": 313 } }
          """.formatted(TextNode.valueOf(content).toString()))));
  }

  @Test
  void violationWithACategoryBlocksWithThatCategory() {
    verdict(VIOLATION_THREAT);

    ClassificationResult result = adapter.classify(THREAT);

    assertThat(result.flagged()).isTrue();
    assertThat(result.score()).isEqualTo(1.0);
    assertThat(result.category()).isEqualTo("THREAT");
    assertThat(result.provider()).isEqualTo(GroqSafeguardAdapter.PROVIDER);
  }

  @Test
  void noViolationAllowsWithZeroScore() {
    verdict(NO_VIOLATION);

    ClassificationResult result = adapter.classify(THREAT);

    assertThat(result.flagged()).isFalse();
    assertThat(result.score()).isZero();
  }

  @Test
  void aBooleanViolationAndCodeFencesAreTolerated() {
    verdict("```json\n{\"violation\": true, \"category\": \" Insult \"}\n```");

    ClassificationResult result = adapter.classify(THREAT);

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("INSULT");
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"violation\":1,\"category\":\"none\"}",
      "{\"violation\":1,\"category\":\"\"}",
      "{\"violation\":1}"})
  void violationWithoutARecognisableCategoryIsOther(String content) {
    verdict(content);

    ClassificationResult result = adapter.classify(THREAT);

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo(GroqSafeguardAdapter.OTHER);
  }

  @Test
  void sendsPolicyModelKeyAndPositionTaggedText() {
    verdict(NO_VIOLATION);

    adapter.classify(THREAT);

    server.verify(postRequestedFor(urlEqualTo(PATH))
        .withHeader("Authorization", equalTo("Bearer test-groq-key"))
        .withRequestBody(matchingJsonPath("$.model", equalTo(MODEL)))
        .withRequestBody(matchingJsonPath("$.response_format.type", equalTo("json_object")))
        .withRequestBody(matchingJsonPath("$.temperature", equalTo("0")))
        .withRequestBody(matchingJsonPath("$.reasoning_effort", equalTo("low")))
        .withRequestBody(matchingJsonPath("$.max_tokens", equalTo("1024")))
        .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("system")))
        .withRequestBody(matchingJsonPath("$.messages[0].content", containing("violation")))
        .withRequestBody(matchingJsonPath("$.messages[1].role", equalTo("user")))
        .withRequestBody(matchingJsonPath("$.messages[1].content",
            equalTo("[-1] jaja que miedo\n[CANDIDATE] se donde vivis, cuidate a la salida"))));
  }

  @ParameterizedTest
  @ValueSource(strings = {"I think it is fine", "safe", "", "[1]", "{\"category\":\"threat\"}",
      "{\"violation\":\"yes\"}", "{\"violation\":"})
  void anUnrecognisedVerdictIsAFailureNotAGuess(String content) {
    verdict(content);

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void aResponseWithoutChoicesIsAFailure() {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse()
        .withHeader("Content-Type", "application/json").withBody("{\"choices\":[]}")));

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void anEmptyBodyIsAFailure() {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(200)));

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(IllegalStateException.class);
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 401, 404, 429, 500, 503})
  void providerErrorIsThrownSoTheRouterTriesTheNextOne(int status) {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withStatus(status)));

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(RestClientException.class);
  }

  @Test
  void aSlowProviderTimesOut() {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse().withFixedDelay(1500).withStatus(200)));

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(RestClientException.class);
  }

  /** H05-05: the policy lives in a versioned resource and is sent verbatim as the system message. */
  @Test
  void thePolicyComesFromItsResourceWithEveryCategory() {
    assertThat(GroqSafeguardAdapter.POLICY)
        .isEqualTo(GroqSafeguardAdapter.loadPolicy(GroqSafeguardAdapter.POLICY_RESOURCE))
        .contains("threat:", "coercion:", "doxxing:", "self_harm:", "hate:", "sexual:", "harassment:",
            "insult:", "category \"none\"");
  }

  @Test
  void aMissingPolicyFailsAtStartupInsteadOfSendingAnEmptySystemMessage() {
    assertThatThrownBy(() -> GroqSafeguardAdapter.loadPolicy("prompts/moderation/missing.txt"))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("missing.txt");
  }

  @Test
  void reportsItsProviderId() {
    assertThat(adapter.providerId()).isEqualTo(GroqSafeguardAdapter.PROVIDER);
  }

  @Test
  void blankModelFailsAtStartup() {
    assertThatThrownBy(() -> new GroqSafeguardAdapter("http://127.0.0.1:1", "k", " ", 300))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llama-guard.model");
    assertThatThrownBy(() -> GroqSafeguardAdapter.requireModel(null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void blankApiKeyFailsAtStartupInsteadOfAnsweringEveryCallWith401() {
    assertThatThrownBy(() -> new GroqSafeguardAdapter("http://127.0.0.1:1", " ", MODEL, 300))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llama-guard.api-key");
    assertThatThrownBy(() -> GroqSafeguardAdapter.requireApiKey(null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void offByDefaultAndRegisteredOnlyWhenEnabledWithAKeyWithoutOneTheServiceStillStarts() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner()
            .withUserConfiguration(
                GroqSafeguardAdapter.class, GroqSafeguardMissingKeyWarning.class);

    runner.run(
        ctx -> {
          assertThat(ctx).doesNotHaveBean(GroqSafeguardAdapter.class);
          assertThat(ctx).doesNotHaveBean(GroqSafeguardMissingKeyWarning.class);
        });
    runner
        .withPropertyValues(
            "llm.moderation.classifiers.llama-guard.enabled=true",
            "llm.moderation.classifiers.llama-guard.api-key=some-key")
        .run(
            ctx -> {
              assertThat(ctx).hasSingleBean(GroqSafeguardAdapter.class);
              assertThat(ctx).doesNotHaveBean(GroqSafeguardMissingKeyWarning.class);
            });
    // Encendido sin key: el servicio arranca, sin el proveedor y con el aviso.
    runner
        .withPropertyValues("llm.moderation.classifiers.llama-guard.enabled=true")
        .run(
            ctx -> {
              assertThat(ctx).hasNotFailed();
              assertThat(ctx).doesNotHaveBean(GroqSafeguardAdapter.class);
              assertThat(ctx).hasSingleBean(GroqSafeguardMissingKeyWarning.class);
            });
    runner
        .withPropertyValues(
            "llm.moderation.classifiers.llama-guard.enabled=true",
            "llm.moderation.classifiers.llama-guard.api-key=   ")
        .run(
            ctx -> {
              assertThat(ctx).hasNotFailed();
              assertThat(ctx).doesNotHaveBean(GroqSafeguardAdapter.class);
            });
    runner
        .withPropertyValues(
            "llm.moderation.classifiers.llama-guard.enabled=true",
            "llm.moderation.classifiers.llama-guard.api-key=some-key",
            "llm.moderation.classifiers.llama-guard.model= ")
        .run(ctx -> assertThat(ctx).hasFailed());
  }

  @Test
  void theFingerprintChangesWithTheModelAndIsStable() {
    String base = GroqSafeguardAdapter.fingerprint(MODEL);

    assertThat(base).matches("[0-9a-f]{8}").isEqualTo(GroqSafeguardAdapter.fingerprint(MODEL));
    assertThat(GroqSafeguardAdapter.fingerprint("another/model")).isNotEqualTo(base);
  }

  @ParameterizedTest
  @ValueSource(strings = {
      "{\"violation\":2,\"category\":\"insult\"}",
      "{\"violation\":-1}",
      "{\"violation\":1.0}",
      "{\"violation\":0.5}",
      "{\"violation\":null}",
      "{\"violation\":\"1\"}",
      "{\"violation\":[1]}",
      "{\"violation\":12345678901}"})
  void aViolationThatIsNotZeroOneOrABooleanIsNeverReadAsNoViolation(String content) {
    assertThatThrownBy(() -> GroqSafeguardAdapter.parse(content)).isInstanceOf(IllegalStateException.class);
  }
}
