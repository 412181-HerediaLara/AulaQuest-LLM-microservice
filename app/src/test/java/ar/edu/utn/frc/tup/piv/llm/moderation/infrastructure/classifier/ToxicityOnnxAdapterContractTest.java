package ar.edu.utn.frc.tup.piv.llm.moderation.infrastructure.classifier;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;

import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityClassifier;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.SeverityThresholds;
import ar.edu.utn.frc.tup.piv.llm.moderation.domain.port.ModerationClassifierPort;
import com.github.tomakehurst.wiremock.WireMockServer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;

/** El servicio de toxicidad cumple el contrato común (decide por score y umbrales). */
class ToxicityOnnxAdapterContractTest extends ModerationClassifierContract {

  private static final String CLEAN =
      "{\"model\":\"multilingual-toxicity-small\",\"scores\":{\"toxicity\":0.01,"
          + "\"severe_toxicity\":0.0,\"obscene\":0.01,\"threat\":0.0,\"insult\":0.01,"
          + "\"identity_attack\":0.0,\"sexual_explicit\":0.0}}";
  private static final String THREAT =
      "{\"model\":\"multilingual-toxicity-small\",\"scores\":{\"toxicity\":0.9,"
          + "\"severe_toxicity\":0.2,\"obscene\":0.1,\"threat\":0.95,\"insult\":0.3,"
          + "\"identity_attack\":0.1,\"sexual_explicit\":0.0}}";

  private final List<WireMockServer> servers = new ArrayList<>();

  @AfterEach
  void tearDown() {
    servers.forEach(WireMockServer::stop);
    servers.clear();
  }

  @Override
  protected ModerationClassifierPort classifierAnswering(Scenario scenario) {
    WireMockServer server = new WireMockServer(wireMockConfig().bindAddress("127.0.0.1").dynamicPort());
    server.start();
    servers.add(server);
    server.stubFor(post(urlEqualTo(ToxicityOnnxAdapter.ENDPOINT)).willReturn(aResponse()
        .withHeader("Content-Type", "application/json")
        .withBody(scenario == Scenario.THREAT ? THREAT : CLEAN)));
    return new ToxicityOnnxAdapter(
        "http://127.0.0.1:" + server.port(),
        "test-onnx-key",
        "multilingual-toxicity-small",
        2000,
        ToxicityOnnxAdapter.ScoreMode.CATEGORY_MAX,
        ToxicityOnnxAdapter.DEFAULT_FLAG_FLOOR,
        () -> { });
  }

  @Override
  protected SeverityClassifier policy() {
    return new SeverityClassifier(
        Map.of(ToxicityOnnxAdapter.PROVIDER, new SeverityThresholds(0.50, 0.85)));
  }
}
