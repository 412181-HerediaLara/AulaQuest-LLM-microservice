package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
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

/** EP-08 / H04-02: omni-moderation responses (shape of the public API) → common {@link ClassificationResult}. */
class OpenAiModerationAdapterTest {

  private static final ClassificationRequest INSULT = new ClassificationRequest(
      "sos un pelotudo",
      List.of(new ContextMessage(-1, "alumno-1", "y vos que sabes"),
          new ContextMessage(-2, "alumno-2", "no tenes idea de nada")),
      "curso-42", "student");

  private WireMockServer server;
  private OpenAiModerationAdapter adapter;

  /** The first RestClient call pays class loading; warm it up so the 300 ms timeout only measures the stub. */
  @BeforeAll
  static void warmUp() {
    WireMockServer warm = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    warm.start();
    warm.stubFor(post(urlEqualTo("/v1/moderations")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json").withBody("{\"results\":[{\"flagged\":false}]}")));
    try {
      new OpenAiModerationAdapter("http://127.0.0.1:" + warm.port(), "k", "m", 2000).classify(new ClassificationRequest("warmup", null, null, null));
    } finally {
      warm.stop();
    }
  }

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    adapter = new OpenAiModerationAdapter("http://127.0.0.1:" + server.port(), "test-omni-key",
        "omni-moderation-latest", 300);
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private void respond(String body) {
    server.stubFor(post(urlEqualTo("/v1/moderations"))
        .willReturn(aResponse().withHeader("Content-Type", "application/json").withBody(body)));
  }

  @Test
  void flaggedInsultBecomesHighestScoredCategory() {
    respond("""
      { "id": "modr-1", "model": "omni-moderation-latest", "results": [ {
        "flagged": true,
        "categories": { "harassment": true, "hate": false, "violence": false, "sexual": false },
        "category_scores": { "harassment": 0.83, "harassment/threatening": 0.04, "hate": 0.12,
                  "violence": 0.02, "sexual": 0.91 } } ] }
    """);

    ClassificationResult result = adapter.classify(INSULT);

    assertThat(result.flagged()).isTrue();
    assertThat(result.score()).isEqualTo(0.83);
    assertThat(result.category()).isEqualTo("HARASSMENT");
    assertThat(result.provider()).isEqualTo(OpenAiModerationAdapter.PROVIDER);
  }

  /** Must fail if a flag outside harassment/hate/violence keeps the low harassment score (it would publish as BAJA). */
  @Test
  void flagOutsideTheCalibratedCategoriesDrivesScoreAndCategory() {
    respond("""
      { "results": [ { "flagged": true,
        "categories": { "harassment": false, "self-harm": true, "self-harm/intent": true },
        "category_scores": { "harassment": 0.06, "hate": 0.01, "violence": 0.02,
                  "self-harm": 0.88, "self-harm/intent": 0.93 } } ] }
    """);

    ClassificationResult result = adapter.classify(INSULT);

    assertThat(result.flagged()).isTrue();
    assertThat(result.score()).isEqualTo(0.93);
    assertThat(result.category()).isEqualTo("SELF-HARM_INTENT");
  }

  @Test
  void notFlaggedStillKeepsTheScoreForCalibration() {
    respond("""
      { "results": [ { "flagged": false,
        "category_scores": { "harassment": 0.18, "hate": 0.01, "violence": 0.0 } } ] }
    """);

    ClassificationResult result = adapter.classify(INSULT);

    assertThat(result.flagged()).isFalse();
    assertThat(result.score()).isEqualTo(0.18);
    assertThat(result.category()).isEqualTo(ModerationReasonCode.CLEAN);
  }

  @Test
  void threateningVariantIsNormalisedAsCategory() {
    respond("""
      { "results": [ { "flagged": true,
        "category_scores": { "harassment": 0.40, "harassment/threatening": 0.93, "violence": 0.61 } } ] }
    """);

    assertThat(adapter.classify(INSULT).category()).isEqualTo("HARASSMENT_THREATENING");
  }

  @Test
  void sendsModelKeyAndPositionTaggedText() {
    respond("""
      { "results": [ { "flagged": false, "category_scores": {} } ] }
    """);

    adapter.classify(INSULT);

    server.verify(postRequestedFor(urlEqualTo("/v1/moderations"))
        .withHeader("Authorization", equalTo("Bearer test-omni-key"))
        .withRequestBody(matchingJsonPath("$.model", equalTo("omni-moderation-latest")))
        .withRequestBody(matchingJsonPath("$.input",
            equalTo("[-2] no tenes idea de nada\n[-1] y vos que sabes\n[CANDIDATE] sos un pelotudo"))));
  }

  @Test
  void providerErrorIsThrownSoTheRouterTriesTheNextOne() {
    server.stubFor(post(urlEqualTo("/v1/moderations")).willReturn(aResponse().withStatus(500)));

    assertThatThrownBy(() -> adapter.classify(INSULT)).isInstanceOf(RestClientException.class);
  }

  @Test
  void slowProviderTimesOut() {
    server.stubFor(post(urlEqualTo("/v1/moderations")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody("{\"results\":[{\"flagged\":false}]}")
        .withFixedDelay(600)));

    assertThatThrownBy(() -> adapter.classify(INSULT)).isInstanceOf(RestClientException.class);
  }

  @Test
  void emptyResultIsAFailureNotAnAllow() {
    respond("""
      { "results": [] }
    """);

    assertThatThrownBy(() -> adapter.classify(INSULT)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void flaggedWithoutScoresTakesTheMarkedCategoryNeverClean() {
    respond("""
      { "results": [ { "flagged": true, "categories": { "violence": false, "self-harm": true, "hate": true } } ] }
    """);

    assertThatThrownBy(() -> adapter.classify(INSULT))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void flaggedWithoutAnyCategoryIsAFailureNotAClean() {
    respond("""
      { "results": [ { "flagged": true } ] }
    """);

    assertThatThrownBy(() -> adapter.classify(INSULT)).isInstanceOf(IllegalStateException.class);
  }

  @org.junit.jupiter.params.ParameterizedTest
  @org.junit.jupiter.params.provider.ValueSource(strings = {
      "{\"results\":[{}]}", "{\"results\":[null]}",
      "{\"results\":[{\"flagged\":null}]}",
      "{\"results\":[{\"flagged\":true,\"category_scores\":{\"hate\":-1}}]}",
      "{\"results\":[{\"flagged\":true,\"category_scores\":{\"hate\":2}}]}"})
  void malformedEvidenceNeverBecomesAnAllow(String body) {
    respond(body);
    assertThatThrownBy(() -> adapter.classify(INSULT)).isInstanceOf(IllegalStateException.class);
  }

  @Test
  void reportsItsProviderId() {
    assertThat(adapter.providerId()).isEqualTo(OpenAiModerationAdapter.PROVIDER);
  }
}
