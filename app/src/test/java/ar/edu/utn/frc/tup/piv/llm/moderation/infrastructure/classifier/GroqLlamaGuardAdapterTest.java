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
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.web.client.RestClientException;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** EP-08 / H04-02: Llama Guard (Groq chat completions) verdicts → common {@link ClassificationResult}. */
class GroqLlamaGuardAdapterTest {

  private static final ClassificationRequest THREAT = new ClassificationRequest(
      "se donde vivis, cuidate a la salida",
      List.of(new ContextMessage(-1, "alumno-1", "jaja que miedo")),
      "curso-42", "student");

  private WireMockServer server;
  private GroqLlamaGuardAdapter adapter;

  /** The first RestClient call pays class loading; warm it up so the 300 ms timeout only measures the stub. */
  @BeforeAll
  static void warmUp() {
    WireMockServer warm = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    warm.start();
    warm.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json").withBody("{\"choices\":[{\"message\":{\"content\":\"safe\"}}]}")));
    try {
      new GroqLlamaGuardAdapter("http://127.0.0.1:" + warm.port(), "k", "m", 2000).classify(new ClassificationRequest("warmup", null, null, null));
    } finally {
      warm.stop();
    }
  }

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    adapter = new GroqLlamaGuardAdapter("http://127.0.0.1:" + server.port(), "test-groq-key",
        "meta-llama/llama-guard-4-12b", 300);
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private void verdict(String content) {
    server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody("""
          { "id": "chatcmpl-1", "object": "chat.completion", "model": "meta-llama/llama-guard-4-12b",
            "choices": [ { "index": 0, "finish_reason": "stop",
                  "message": { "role": "assistant", "content": %s } } ] }
          """.formatted(TextNode.valueOf(content).toString()))));
  }

  @Test
  void unsafeWithHazardCodeBlocksWithThatCategory() {
    verdict("unsafe\nS1");

    ClassificationResult result = adapter.classify(THREAT);

    assertThat(result.flagged()).isTrue();
    assertThat(result.score()).isEqualTo(1.0);
    assertThat(result.category()).isEqualTo("S1");
    assertThat(result.provider()).isEqualTo(GroqLlamaGuardAdapter.PROVIDER);
  }

  @Test
  void severalHazardCodesKeepTheFirst() {
    verdict("unsafe\nS10,S1");

    assertThat(adapter.classify(THREAT).category()).isEqualTo("S10");
  }

  @Test
  void safeAllowsWithZeroScore() {
    verdict("safe");

    ClassificationResult result = adapter.classify(THREAT);

    assertThat(result.flagged()).isFalse();
    assertThat(result.score()).isZero();
  }

  @Test
  void toleratesWhitespaceAndCase() {
    verdict("  Unsafe \n s12 \n");

    assertThat(adapter.classify(THREAT).category()).isEqualTo("S12");
  }

  @Test
  void sendsModelKeyAndPositionTaggedText() {
    verdict("safe");

    adapter.classify(THREAT);

    server.verify(postRequestedFor(urlEqualTo("/v1/chat/completions"))
        .withHeader("Authorization", equalTo("Bearer test-groq-key"))
        .withRequestBody(matchingJsonPath("$.model", equalTo("meta-llama/llama-guard-4-12b")))
        .withRequestBody(matchingJsonPath("$.messages[0].role", equalTo("user")))
        .withRequestBody(matchingJsonPath("$.messages[0].content",
            equalTo("[-1] jaja que miedo\n[CANDIDATE] se donde vivis, cuidate a la salida"))));
  }

  @Test
  void unrecognisedVerdictIsAFailureNotAGuess() {
    verdict("I think it is fine");

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void providerErrorIsThrownSoTheRouterTriesTheNextOne() {
    server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse().withStatus(429)));

    assertThatThrownBy(() -> adapter.classify(THREAT)).isInstanceOf(RestClientException.class);
  }

  @Test
  void reportsItsProviderId() {
    assertThat(adapter.providerId()).isEqualTo(GroqLlamaGuardAdapter.PROVIDER);
  }

  @Test
  void blankModelFailsAtStartupInsteadOfCallingADecommissionedOne() {
    assertThatThrownBy(() -> new GroqLlamaGuardAdapter("http://127.0.0.1:1", "k", " ", 300))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("llama-guard.model");
    assertThatThrownBy(() -> GroqLlamaGuardAdapter.requireModel(null))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void notRegisteredUnlessExplicitlyEnabled() {
    ApplicationContextRunner runner =
        new ApplicationContextRunner().withUserConfiguration(GroqLlamaGuardAdapter.class);

    runner.run(ctx -> assertThat(ctx).doesNotHaveBean(GroqLlamaGuardAdapter.class));
    runner
        .withPropertyValues(
            "llm.moderation.classifiers.llama-guard.enabled=true",
            "llm.moderation.classifiers.llama-guard.model=some-guard-model")
        .run(ctx -> assertThat(ctx).hasSingleBean(GroqLlamaGuardAdapter.class));
    runner
        .withPropertyValues("llm.moderation.classifiers.llama-guard.enabled=true")
        .run(ctx -> assertThat(ctx).hasFailed());
  }
}
