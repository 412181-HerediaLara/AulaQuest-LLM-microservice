package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationResult;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ContextMessage;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ModerationReasonCode;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.web.client.RestClientException;

/** Pruebas para el adaptador de moderación de Jev (/alpha/decisions). */
class JevModerationAdapterTest {

  private static final String MODEL = "typesafe/jev-1.13";
  private static final String API_KEY = "test-jev-key";
  private static final ClassificationRequest INSULT_REQUEST = new ClassificationRequest(
      "sos un salame, nabo",
      List.of(
          new ContextMessage(-1, "alumno-1", "que onda con el tp?"),
          new ContextMessage(-2, "alumno-2", "no entiendo nada")),
      "curso-42",
      "student");

  private WireMockServer server;
  private JevModerationAdapter adapter;

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    adapter = new JevModerationAdapter(
        "http://127.0.0.1:" + server.port(),
        API_KEY,
        MODEL,
        500);
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private void respond(String body) {
    server.stubFor(post(urlEqualTo("/alpha/decisions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody(body)));
  }

  @Test
  void flaggedInsultWithConfidenceBecomesFlaggedResultAndVerifiesNineCriteriaInRequest() {
    respond("""
      {
        "model": "typesafe/jev-1.13-20260917",
        "provider": "TypeSafe",
        "id": "gen-dec-1234",
        "answers": {
          "moderation": {
            "type": "choice",
            "choice": "INSULT",
            "confidence": 0.97
          }
        },
        "usage": {
          "input_tokens": 410,
          "output_tokens": 62
        }
      }
      """);

    MeteredClassifier.Metered metered = adapter.classifyMetered(INSULT_REQUEST);
    ClassificationResult result = metered.result();

    assertThat(result.flagged()).isTrue();
    assertThat(result.score()).isEqualTo(0.97);
    assertThat(result.category()).isEqualTo("INSULT");
    assertThat(result.provider()).isEqualTo("jev");

    assertThat(metered.usage()).isNotNull();
    assertThat(metered.usage().inputTokens()).isEqualTo(410);
    assertThat(metered.usage().outputTokens()).isEqualTo(62);

    // Verifica que el POST contenga los 9 criterios y headers requeridos
    server.verify(postRequestedFor(urlEqualTo("/alpha/decisions"))
        .withHeader("Authorization", equalTo("Bearer " + API_KEY))
        .withHeader("Content-Type", equalTo("application/json"))
        .withRequestBody(matchingJsonPath("$.model", equalTo(MODEL)))
        .withRequestBody(matchingJsonPath("$.questions.moderation.type", equalTo("choice")))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.THREAT"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.COERCION"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.DOXXING"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.SELF_HARM"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.HATE"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.SEXUAL"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.HARASSMENT"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.INSULT"))
        .withRequestBody(matchingJsonPath("$.questions.moderation.criteria.none")));
  }

  @Test
  void choiceNoneBecomesCleanWithZeroScore() {
    respond("""
      {
        "model": "typesafe/jev-1.13-20260917",
        "answers": {
          "moderation": {
            "type": "choice",
            "choice": "none"
          }
        }
      }
      """);

    ClassificationResult result = adapter.classify(INSULT_REQUEST);

    assertThat(result.flagged()).isFalse();
    assertThat(result.score()).isEqualTo(0.0);
    assertThat(result.category()).isEqualTo(ModerationReasonCode.CLEAN);
    assertThat(result.provider()).isEqualTo(JevModerationAdapter.PROVIDER);
  }

  @Test
  void responseWithoutUsageOrPartialUsageDoesNotFail() {
    respond("""
      {
        "model": "typesafe/jev-1.13-20260917",
        "answers": {
          "moderation": {
            "type": "choice",
            "choice": "none"
          }
        },
        "usage": {
          "cost": 0.0001
        }
      }
      """);

    MeteredClassifier.Metered metered = adapter.classifyMetered(INSULT_REQUEST);
    assertThat(metered.result().category()).isEqualTo(ModerationReasonCode.CLEAN);
    assertThat(metered.usage()).isNull();
  }

  @Test
  void missingAnswersThrowsIllegalStateException() {
    respond("""
      {
        "model": "typesafe/jev-1.13-20260917",
        "id": "gen-dec-5678"
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("answers");
  }

  @Test
  void nonObjectAnswersThrowsIllegalStateException() {
    respond("""
      {
        "answers": "invalid-string"
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void missingModerationQuestionInAnswersThrowsIllegalStateException() {
    respond("""
      {
        "model": "typesafe/jev-1.13-20260917",
        "answers": {
          "other": { "choice": "none" }
        }
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void nonObjectModerationQuestionThrowsIllegalStateException() {
    respond("""
      {
        "answers": {
          "moderation": "not-an-object"
        }
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void unknownChoiceThrowsIllegalStateException() {
    respond("""
      {
        "answers": {
          "moderation": {
            "choice": "UNKNOWN_CATEGORY",
            "confidence": 0.99
          }
        }
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("unexpected choice");
  }

  @Test
  void nonTextualOrBlankChoiceThrowsIllegalStateException() {
    respond("""
      {
        "answers": {
          "moderation": {
            "choice": 123
          }
        }
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("choice");

    respond("""
      {
        "answers": {
          "moderation": {
            "choice": "   "
          }
        }
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("choice");
  }

  @Test
  void violationWithoutConfidenceThrowsIllegalStateException() {
    respond("""
      {
        "answers": {
          "moderation": {
            "choice": "THREAT"
          }
        }
      }
      """);

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("confidence");
  }

  @ParameterizedTest
  @ValueSource(doubles = {-0.1, 1.1, Double.NaN})
  void invalidConfidenceRangeThrowsIllegalStateException(double invalidConfidence) {
    respond("""
      {
        "answers": {
          "moderation": {
            "choice": "THREAT",
            "confidence": %s
          }
        }
      }
      """.formatted(invalidConfidence));

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void emptyOrUnreadableJsonThrowsIllegalStateException() {
    respond("");
    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);

    respond("{ malformed");
    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);

    respond("[]");
    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void timeoutThrowsRestClientException() {
    server.stubFor(post(urlEqualTo("/alpha/decisions"))
        .willReturn(aResponse()
            .withHeader("Content-Type", "application/json")
            .withBody("{\"answers\":{\"moderation\":{\"choice\":\"none\"}}}")
            .withFixedDelay(1000)));

    assertThatThrownBy(() -> adapter.classify(INSULT_REQUEST))
        .isInstanceOf(RestClientException.class);
  }

  @Test
  void reportsProviderIdAndConfiguration() {
    assertThat(adapter.providerId()).isEqualTo(JevModerationAdapter.PROVIDER);
    assertThat(adapter.config()).hasValueSatisfying(cfg -> {
      assertThat(cfg.provider()).isEqualTo("jev");
      assertThat(cfg.model()).isEqualTo(MODEL);
      assertThat(cfg.fingerprint()).isEqualTo(MODEL);
    });
  }
}
