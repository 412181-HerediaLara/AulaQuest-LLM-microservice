package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClientResponseException;

/** El adaptador usa HTTP local real: evidencia ambigua nunca equivale a CLEAN. */
class OpenAiModerationEvidenceRegressionTest {
  private static final String PATH = "/v1/moderations";
  private static final String KEY = "synthetic-key-for-wiremock";
  private static final String MODEL = "synthetic-moderation-model";
  private static final String CLEAN = "{\"results\":[{\"flagged\":false}]}";
  private static final ClassificationRequest REQUEST =
      new ClassificationRequest("candidato sintético", List.of(), "cohorte de laboratorio", "STUDENT");
  private static WireMockServer server;
  private OpenAiModerationAdapter adapter;

  @BeforeAll
  static void start() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
  }

  @AfterAll
  static void stop() {
    server.stop();
  }

  @BeforeEach
  void setup() {
    server.resetAll();
    adapter = new OpenAiModerationAdapter("http://127.0.0.1:" + server.port(), KEY, MODEL, 2000);
  }

  @ParameterizedTest(name = "Evidencia ambigua: {0}")
  @MethodSource("ambiguousEvidence")
  void repeatedJsonPropertiesAreRejectedBeforeAClassificationCanBeReturned(String label, String response) {
    stub(200, response);

    assertThatThrownBy(() -> adapter.classify(REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessage("Invalid moderation provider response")
        .hasMessageNotContaining(KEY)
        .hasMessageNotContaining(REQUEST.candidate());
    server.verify(1, postRequestedFor(urlEqualTo(PATH)));
  }

  static Stream<Arguments> ambiguousEvidence() {
    return Stream.of(
        Arguments.of("flagged true luego false",
            "{\"results\":[{\"flagged\":true,\"flagged\":false}]}"),
        Arguments.of("flagged false luego true",
            "{\"results\":[{\"flagged\":false,\"flagged\":true}]}"),
        Arguments.of("flagged duplicado aun con el mismo valor",
            "{\"results\":[{\"flagged\":false,\"flagged\":false}]}"),
        Arguments.of("resultados reemplazados", "{\"results\":[],\"results\":[{\"flagged\":false}]}"),
        Arguments.of("categoría repetida",
            "{\"results\":[{\"flagged\":false,\"categories\":{\"hate\":true,\"hate\":false}}]}"),
        Arguments.of("score repetido",
            "{\"results\":[{\"flagged\":false,\"category_scores\":{\"hate\":1,\"hate\":0}}]}"),
        Arguments.of("mapa de scores repetido",
            "{\"results\":[{\"flagged\":false,\"category_scores\":{\"hate\":1},\"category_scores\":{}}]}"),
        Arguments.of("propiedad escapada que repite flagged",
            "{\"results\":[{\"flagged\":true,\"fl\\u0061gged\":false}]}"));
  }

  @ParameterizedTest
  @ValueSource(ints = {401, 403, 429, 500, 502, 503})
  void anHttpFailureIsNotParsedAsACleanProviderAnswer(int status) {
    stub(status, CLEAN);

    assertThatThrownBy(() -> adapter.classify(REQUEST))
        .isInstanceOfSatisfying(RestClientResponseException.class,
            error -> assertThat(error.getStatusCode().value()).isEqualTo(status));
    server.verify(1, postRequestedFor(urlEqualTo(PATH)));
  }

  @Test
  void aFreshValidResponseCanBeUsedAfterAmbiguousEvidence() {
    stub(200, "{\"results\":[{\"flagged\":true,\"flagged\":false}]}");
    assertThatThrownBy(() -> adapter.classify(REQUEST)).isInstanceOf(IllegalStateException.class);
    server.resetAll();
    stub(200, CLEAN);

    var result = adapter.classify(REQUEST);

    assertThat(result.flagged()).isFalse();
    assertThat(result.category()).isEqualTo(ModerationReasonCode.CLEAN);
    server.verify(1, postRequestedFor(urlEqualTo(PATH)).withHeader("Authorization", equalTo("Bearer " + KEY)));
  }

  @Test
  void aFlaggedResponseWithValidEvidenceRetainsTheHighestRelevantScore() {
    stub(200, """
        {"results":[{"flagged":true,"categories":{"hate":true},
          "category_scores":{"hate":0.91,"harassment":0.15,"violence":0.02}}]}
        """);

    var result = adapter.classify(REQUEST);

    assertThat(result.flagged()).isTrue();
    assertThat(result.category()).isEqualTo("HATE");
    assertThat(result.score()).isEqualTo(0.91);
  }

  @Test
  void cleanFlagContradictedByAMarkedCategoryFailsEvenWithAValidNumber() {
    stub(200, """
        {"results":[{"flagged":false,"categories":{"hate":true},"category_scores":{"hate":0.99}}]}
        """);

    assertThatThrownBy(() -> adapter.classify(REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("contradictory evidence");
  }

  @Test
  void flaggedWithoutUsableScoresDoesNotBecomeALowSeverityCleanResult() {
    stub(200, "{\"results\":[{\"flagged\":true,\"categories\":{\"hate\":true}}]}");

    assertThatThrownBy(() -> adapter.classify(REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("without usable scores");
  }

  private void stub(int status, String body) {
    server.stubFor(post(urlEqualTo(PATH)).willReturn(aResponse()
        .withStatus(status).withHeader("Content-Type", "application/json").withBody(body)));
  }
}
