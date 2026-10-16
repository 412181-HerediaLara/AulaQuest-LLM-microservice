package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.ClassificationRequest;
import ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier.MeteredClassifier.Metered;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** MOD-H08: los adapters informan los tokens al gateway sin cambiar el veredicto. */
class MeteredClassifiersTest {

  private static final ClassificationRequest REQUEST =
      new ClassificationRequest("se donde vivis", List.of(), "curso-42", "student");

  private WireMockServer server;

  @BeforeEach
  void setUp() {
    server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
  }

  @AfterEach
  void tearDown() {
    server.stop();
  }

  private GroqSafeguardAdapter groq() {
    return new GroqSafeguardAdapter("http://127.0.0.1:" + server.port(), "k", "m", 2000);
  }

  private void groqAnswers(String body) {
    server.stubFor(post(urlEqualTo("/v1/chat/completions")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json").withBody(body)));
  }

  @Test
  void groqReportsThePromptAndCompletionTokensOfItsAnswer() {
    groqAnswers("""
        {"choices":[{"message":{"role":"assistant","content":"{\\"violation\\":1,\\"category\\":\\"threat\\"}"}}],
         "usage":{"prompt_tokens":812,"completion_tokens":96,"total_tokens":908,"queue_time":0.01}}""");

    Metered metered = groq().classifyMetered(REQUEST);

    assertThat(metered.usage()).isEqualTo(new MeteredClassifier.Usage(812, 96));
    assertThat(metered.result()).isEqualTo(groq().classify(REQUEST));
    assertThat(metered.result().flagged()).isTrue();
    assertThat(metered.result().provider()).isEqualTo("llama-guard");
  }

  @Test
  void groqWithoutUsageReportsNoUsageAndKeepsTheVerdict() {
    groqAnswers("""
        {"choices":[{"message":{"role":"assistant","content":"{\\"violation\\":0,\\"category\\":\\"none\\"}"}}]}""");

    Metered metered = groq().classifyMetered(REQUEST);

    assertThat(metered.usage()).isNull();
    assertThat(metered.result().flagged()).isFalse();
  }

  @Test
  void omniDoesNotReportTokensSoTheGatewayEstimatesThem() {
    server.stubFor(post(urlEqualTo("/v1/moderations")).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody("""
            {"id":"modr-1","model":"omni-moderation-latest","results":[{"flagged":true,
             "categories":{"violence":true},"category_scores":{"violence":0.97,"harassment":0.2}}]}""")));
    OpenAiModerationAdapter omni =
        new OpenAiModerationAdapter(ClassifierHttp.client("http://127.0.0.1:" + server.port(), "k", 2000), "m");

    Metered metered = omni.classifyMetered(REQUEST);

    assertThat(metered.usage()).isNull();
    assertThat(metered.result().flagged()).isTrue();
    assertThat(metered.result().category()).isEqualTo("VIOLENCE");
    assertThat(metered.result()).isEqualTo(omni.classify(REQUEST));
  }
}
